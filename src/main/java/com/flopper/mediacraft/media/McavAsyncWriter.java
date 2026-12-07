package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Multi-threaded asynchronous .mcav recorder.
 * Enforces 20-minute (1,200,000 ms) maximum video duration, supports custom optimization resolution caps,
 * writes to a .tmp sibling file, and atomically promotes to the final .mcav on close().
 */
public final class McavAsyncWriter implements AutoCloseable {
	public static final long MAX_VIDEO_DURATION_MS = OpusAudioCodec.MAX_DURATION_MS; // 20 minutes
	private static final int MAX_IN_FLIGHT_FRAMES = 16;
	private static final byte[] TOMBSTONE = new byte[0];

	private final Path finalOutputPath;
	private final Path tmpOutputPath;
	private final McavContainer.McavWriter writer;
	private final VideoQualityTier videoTier;
	private final int targetWidth;
	private final int targetHeight;
	private final AudioQualityTier audioTier;
	private final int audioChannels;
	private final OpusEncoder audioEncoder;
	private final long maxDurationMs;
	private final ExecutorService encoderPool;
	private final Semaphore inFlightLimiter = new Semaphore(MAX_IN_FLIGHT_FRAMES);
	private final Map<Long, byte[]> completedFrames = new ConcurrentHashMap<>();
	private final AtomicLong nextSeqToSubmit = new AtomicLong(0);
	private final AtomicLong nextSeqToWrite = new AtomicLong(0);
	private final AtomicBoolean closed = new AtomicBoolean(false);
	private final Map<Long, Long> seqTimestamps = new ConcurrentHashMap<>();
	private final byte[] opusPacketBuf = new byte[4000];
	private volatile long droppedFrames = 0;

	public McavAsyncWriter(Path outputPath, VideoQualityTier videoTier, AudioQualityTier audioTier)
			throws IOException, OpusException {
		this(outputPath, videoTier, audioTier, 0, 0);
	}

	public McavAsyncWriter(
			Path outputPath,
			VideoQualityTier videoTier,
			AudioQualityTier audioTier,
			int optMaxHeight,
			int optAudioKbps
	) throws IOException, OpusException {
		this(outputPath, videoTier, audioTier, optMaxHeight, optAudioKbps, MAX_VIDEO_DURATION_MS);
	}

	public McavAsyncWriter(
			Path outputPath,
			VideoQualityTier videoTier,
			AudioQualityTier audioTier,
			int optMaxHeight,
			int optAudioKbps,
			long maxDurationMs
	) throws IOException, OpusException {
		this.maxDurationMs = Math.max(1L, Math.min(MAX_VIDEO_DURATION_MS, maxDurationMs));
		this.finalOutputPath = outputPath;
		this.tmpOutputPath = outputPath.resolveSibling(outputPath.getFileName().toString() + ".tmp");
		this.videoTier = videoTier;

		int capH = (optMaxHeight > 0 && optMaxHeight < videoTier.getHeight()) ? optMaxHeight : videoTier.getHeight();
		this.targetHeight = Math.max(72, capH);
		this.targetWidth = (capH == videoTier.getHeight())
				? videoTier.getWidth()
				: Math.max(128, Math.round((float) this.targetHeight * 16.0f / 9.0f) & ~1);

		this.writer = new McavContainer.McavWriter(tmpOutputPath, videoTier, audioTier);
		this.audioTier = audioTier;
		if (audioTier != null) {
			int bps = (optAudioKbps > 0 && optAudioKbps < audioTier.getBitrateKbps())
					? optAudioKbps * 1000 : audioTier.getBitrateBps();
			this.audioChannels = (bps <= 32_000) ? 1 : audioTier.getChannels();
			this.audioEncoder = OpusAudioCodec.createEncoder(bps, this.audioChannels);
		} else {
			this.audioChannels = 0;
			this.audioEncoder = null;
		}
		int threads = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() - 1));
		this.encoderPool = Executors.newFixedThreadPool(threads, r -> {
			Thread t = new Thread(r, "MediaCraft-VideoEncoder");
			t.setDaemon(true);
			return t;
		});
	}

	public int getTargetWidth() {
		return targetWidth;
	}

	public int getTargetHeight() {
		return targetHeight;
	}

	/**
	 * Submits a captured ARGB frame (scaled to targetWidth x targetHeight) for async JPEG encoding.
	 * Drops if past the 20-minute max duration or if the bounded queue is full.
	 */
	public boolean submitFrame(int[] argbPixels, int srcW, int srcH, long timestampMs) {
		if (closed.get() || timestampMs > this.maxDurationMs || !inFlightLimiter.tryAcquire()) {
			droppedFrames++;
			return false;
		}
		long seq = nextSeqToSubmit.getAndIncrement();
		seqTimestamps.put(seq, timestampMs);
		encoderPool.submit(() -> {
			try {
				int[] target = (srcW == targetWidth && srcH == targetHeight)
						? argbPixels
						: McavContainer.scaleArgbBilinear(argbPixels, srcW, srcH, targetWidth, targetHeight);
				float jpegQuality = switch (videoTier) {
					case COPPER, IRON -> 0.85f;
					case GOLD -> 0.82f;
					case DIAMOND -> 0.78f;
					case NETHERITE -> 0.72f;
				};
				byte[] jpeg = McavContainer.encodeArgbToJpeg(target, targetWidth, targetHeight, jpegQuality);
				completedFrames.put(seq, jpeg);
			} catch (Exception e) {
				completedFrames.put(seq, TOMBSTONE);
				droppedFrames++;
			} finally {
				try {
					flushReadyFrames();
				} catch (IOException ignored) {
				}
				inFlightLimiter.release();
			}
		});
		return true;
	}

	/**
	 * Submits a solid dark/black frame (lens covered when video camera is not held and no bodycam is worn).
	 */
	public boolean submitDarkFrame(long timestampMs) {
		int[] black = new int[targetWidth * targetHeight];
		Arrays.fill(black, 0xFF040406);
		return submitFrame(black, targetWidth, targetHeight, timestampMs);
	}

	/**
	 * Submits a 20 ms 48 kHz stereo PCM frame. Ignored if no Audio Upgrade Module is installed or past 20:00.
	 */
	public synchronized void submitAudioFrame20ms(short[] stereo48kPcm, long timestampMs) {
		if (closed.get() || audioEncoder == null || audioTier == null || timestampMs > this.maxDurationMs) {
			return;
		}
		try {
			short[] targetPcm = OpusAudioCodec.convertChannels(stereo48kPcm, 2, audioChannels);
			int encoded = audioEncoder.encode(
					targetPcm,
					0,
					OpusAudioCodec.FRAME_SIZE,
					opusPacketBuf,
					0,
					opusPacketBuf.length
			);
			writer.writeAudioPacket(timestampMs, Arrays.copyOf(opusPacketBuf, encoded));
		} catch (Exception ignored) {
		}
	}

	private synchronized void flushReadyFrames() throws IOException {
		while (true) {
			long seq = nextSeqToWrite.get();
			byte[] jpeg = completedFrames.remove(seq);
			if (jpeg == null) {
				break;
			}
			Long ts = seqTimestamps.remove(seq);
			if (jpeg.length > 0) {
				writer.writeVideoFrame(ts != null ? ts : 0L, jpeg);
			}
			nextSeqToWrite.incrementAndGet();
		}
	}

	public long getDroppedFrames() {
		return droppedFrames;
	}

	public long getDurationMs() {
		return writer.getDurationMs();
	}

	public int getWrittenFrameCount() {
		return writer.getVideoFrameCount();
	}

	@Override
	public void close() throws IOException {
		if (!closed.compareAndSet(false, true)) {
			return;
		}
		encoderPool.shutdown();
		try {
			encoderPool.awaitTermination(20, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		flushReadyFrames();
		writer.close();
		if (Files.exists(tmpOutputPath)) {
			Files.createDirectories(finalOutputPath.getParent());
			Files.move(tmpOutputPath, finalOutputPath, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
