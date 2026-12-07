package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * MediaCraft Audio/Video (.mcav) indexed container format.
 * Stores JPEG-compressed video frames + optional Opus audio packets + trailing frame seek table.
 */
public final class McavContainer {
	public static final int MAGIC = 0x4D434156; // "MCAV"
	public static final byte VERSION = 1;
	public static final byte CHUNK_VIDEO = 1;
	public static final byte CHUNK_AUDIO = 2;
	static final int HEADER_SIZE = 4 + 1 + 4 + 4 + 4 + 1 + 1 + 1 + 8 + 4 + 4 + 8; // 44 bytes

	public record VideoHeader(
			int width,
			int height,
			int targetFps,
			VideoQualityTier videoTier,
			boolean hasAudio,
			AudioQualityTier audioTier,
			long durationMs,
			int videoFrameCount,
			int audioPacketCount,
			long indexOffset
	) {
	}

	public record FrameIndexEntry(long timestampMs, long fileOffset, int length) {
	}

	public record AudioChunk(long timestampMs, byte[] opusBytes) {
	}

	public record DecodedFrame(int width, int height, int[] argbPixels, long timestampMs) {
	}

	private McavContainer() {
	}

	public static byte[] encodeArgbToJpeg(int[] argbPixels, int width, int height, float quality) throws IOException {
		BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		img.setRGB(0, 0, width, height, argbPixels, 0, width);
		ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(4096, (width * height) / 8));
		var writers = ImageIO.getImageWritersByFormatName("jpeg");
		if (writers.hasNext()) {
			var writer = writers.next();
			var param = writer.getDefaultWriteParam();
			if (param.canWriteCompressed()) {
				param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
				param.setCompressionQuality(Math.max(0.1f, Math.min(1.0f, quality)));
			}
			try (var ios = ImageIO.createImageOutputStream(baos)) {
				writer.setOutput(ios);
				writer.write(null, new javax.imageio.IIOImage(img, null, null), param);
			} finally {
				writer.dispose();
			}
		} else {
			ImageIO.write(img, "jpeg", baos);
		}
		return baos.toByteArray();
	}

	public static DecodedFrame decodeJpegFrame(byte[] jpegBytes, long timestampMs, int maxWidth, int maxHeight)
			throws IOException {
		BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpegBytes));
		if (img == null) {
			throw new IOException("Failed to decode JPEG video frame");
		}
		int srcW = img.getWidth();
		int srcH = img.getHeight();
		int[] srcPixels = img.getRGB(0, 0, srcW, srcH, null, 0, srcW);
		if (maxWidth > 0 && maxHeight > 0 && (srcW > maxWidth || srcH > maxHeight)) {
			int[] scaled = scaleArgbNearest(srcPixels, srcW, srcH, maxWidth, maxHeight);
			return new DecodedFrame(maxWidth, maxHeight, scaled, timestampMs);
		}
		return new DecodedFrame(srcW, srcH, srcPixels, timestampMs);
	}

	public static int[] scaleArgbNearest(int[] src, int srcW, int srcH, int dstW, int dstH) {
		if (srcW == dstW && srcH == dstH) {
			return src;
		}
		int[] dst = new int[dstW * dstH];
		for (int y = 0; y < dstH; y++) {
			int sy = (y * srcH) / dstH;
			int srcRow = sy * srcW;
			int dstRow = y * dstW;
			for (int x = 0; x < dstW; x++) {
				int sx = (x * srcW) / dstW;
				dst[dstRow + x] = src[srcRow + sx];
			}
		}
		return dst;
	}

	public static int[] scaleArgbBilinear(int[] src, int srcW, int srcH, int dstW, int dstH) {
		if (srcW == dstW && srcH == dstH) {
			return src;
		}
		int[] dst = new int[dstW * dstH];
		float xRatio = (float) srcW / dstW;
		float yRatio = (float) srcH / dstH;
		for (int y = 0; y < dstH; y++) {
			int sy = Math.min(srcH - 1, (int) (y * yRatio));
			int srcRow = sy * srcW;
			int dstRow = y * dstW;
			for (int x = 0; x < dstW; x++) {
				int sx = Math.min(srcW - 1, (int) (x * xRatio));
				dst[dstRow + x] = src[srcRow + sx];
			}
		}
		return dst;
	}

	/**
	 * Random-access reader for .mcav files with instant frame seeking and preview quality limiting.
	 */
	public static final class McavReader implements AutoCloseable {
		private final RandomAccessFile raf;
		private final VideoHeader header;
		private final List<FrameIndexEntry> frameIndex;
		private final List<AudioChunk> audioChunks;

		private McavReader(
				RandomAccessFile raf,
				VideoHeader header,
				List<FrameIndexEntry> frameIndex,
				List<AudioChunk> audioChunks
		) {
			this.raf = raf;
			this.header = header;
			this.frameIndex = frameIndex;
			this.audioChunks = audioChunks;
		}

		public static McavReader open(Path path) throws IOException {
			RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r");
			try {
				int magic = raf.readInt();
				if (magic != MAGIC) {
					throw new IOException("Invalid .mcav magic: 0x" + Integer.toHexString(magic));
				}
				byte ver = raf.readByte();
				if (ver != VERSION) {
					throw new IOException("Unsupported .mcav version: " + ver);
				}
				int width = raf.readInt();
				int height = raf.readInt();
				int targetFps = raf.readInt();
				int videoOrd = raf.readByte() & 0xFF;
				boolean hasAudio = raf.readBoolean();
				int audioOrd = raf.readByte();
				long durationMs = raf.readLong();
				int videoFrameCount = raf.readInt();
				int audioPacketCount = raf.readInt();
				long indexOffset = raf.readLong();

				VideoQualityTier[] vTiers = VideoQualityTier.values();
				VideoQualityTier videoTier = videoOrd < vTiers.length ? vTiers[videoOrd] : VideoQualityTier.COPPER;
				AudioQualityTier[] aTiers = AudioQualityTier.values();
				AudioQualityTier audioTier = (hasAudio && audioOrd >= 0 && audioOrd < aTiers.length)
						? aTiers[audioOrd] : null;

				VideoHeader header = new VideoHeader(
						width, height, targetFps, videoTier, hasAudio, audioTier,
						durationMs, videoFrameCount, audioPacketCount, indexOffset
				);

				List<FrameIndexEntry> frameIndex = new ArrayList<>(videoFrameCount);
				List<AudioChunk> audioChunks = new ArrayList<>(audioPacketCount);

				// Read seek index at indexOffset
				raf.seek(indexOffset);
				int idxCount = raf.readInt();
				for (int i = 0; i < idxCount; i++) {
					long ts = raf.readLong();
					long offset = raf.readLong();
					int len = raf.readInt();
					frameIndex.add(new FrameIndexEntry(ts, offset, len));
				}

				// If file has audio, scan audio chunk offsets/bytes sequentially between HEADER_SIZE and indexOffset
				if (hasAudio && audioPacketCount > 0) {
					raf.seek(HEADER_SIZE);
					while (raf.getFilePointer() < indexOffset) {
						byte chunkType = raf.readByte();
						long ts = raf.readLong();
						if (chunkType == CHUNK_VIDEO) {
							int len = raf.readInt();
							raf.skipBytes(len);
						} else if (chunkType == CHUNK_AUDIO) {
							int len = raf.readUnsignedShort();
							byte[] opus = new byte[len];
							raf.readFully(opus);
							audioChunks.add(new AudioChunk(ts, opus));
						} else {
							throw new IOException("Unknown .mcav chunk type: " + chunkType);
						}
					}
				}

				return new McavReader(raf, header, frameIndex, audioChunks);
			} catch (IOException e) {
				raf.close();
				throw e;
			}
		}

		public VideoHeader getHeader() {
			return header;
		}

		public List<FrameIndexEntry> getFrameIndex() {
			return frameIndex;
		}

		public List<AudioChunk> getAudioChunks() {
			return audioChunks;
		}

		public int findFrameIndexForTimestamp(long timestampMs) {
			if (frameIndex.isEmpty()) {
				return -1;
			}
			int lo = 0;
			int hi = frameIndex.size() - 1;
			while (lo < hi) {
				int mid = (lo + hi + 1) >>> 1;
				if (frameIndex.get(mid).timestampMs() <= timestampMs) {
					lo = mid;
				} else {
					hi = mid - 1;
				}
			}
			return lo;
		}

		public synchronized DecodedFrame readFrame(int index, VideoQualityTier previewLimit) throws IOException {
			if (previewLimit != null && previewLimit.ordinal() < header.videoTier().ordinal()) {
				return readFrame(index, previewLimit.getWidth(), previewLimit.getHeight());
			}
			return readFrame(index, -1, -1);
		}

		public synchronized byte[] readRawJpegFrame(int index) throws IOException {
			if (index < 0 || index >= frameIndex.size()) {
				return null;
			}
			FrameIndexEntry entry = frameIndex.get(index);
			raf.seek(entry.fileOffset());
			byte[] jpeg = new byte[entry.length()];
			raf.readFully(jpeg);
			return jpeg;
		}

		public synchronized DecodedFrame readFrame(int index, int maxW, int maxH) throws IOException {
			byte[] jpeg = readRawJpegFrame(index);
			if (jpeg == null) {
				return null;
			}
			return decodeJpegFrame(jpeg, frameIndex.get(index).timestampMs(), maxW, maxH);
		}

		/**
		 * Filters frame indices to enforce preview FPS cap without modifying the recorded file.
		 */
		public List<Integer> getEffectiveFrameSequence(VideoQualityTier previewLimit) {
			if (previewLimit == null || previewLimit.ordinal() >= header.videoTier().ordinal()) {
				return getEffectiveFrameSequence(0);
			}
			return getEffectiveFrameSequence(previewLimit.getFps());
		}

		public List<Integer> getEffectiveFrameSequence(int maxFps) {
			List<Integer> seq = new ArrayList<>(frameIndex.size());
			if (frameIndex.isEmpty()) {
				return seq;
			}
			if (maxFps <= 0 || maxFps >= header.targetFps()) {
				for (int i = 0; i < frameIndex.size(); i++) {
					seq.add(i);
				}
				return seq;
			}
			long minIntervalMs = Math.max(1L, 1000L / maxFps);
			long lastAccepted = -minIntervalMs;
			for (int i = 0; i < frameIndex.size(); i++) {
				long ts = frameIndex.get(i).timestampMs();
				if (ts - lastAccepted >= minIntervalMs) {
					seq.add(i);
					lastAccepted = ts;
				}
			}
			return seq;
		}

		@Override
		public void close() throws IOException {
			raf.close();
		}
	}

	/**
	 * Synchronous writer helper for tests or deterministic writing; live recording wraps this in McavAsyncWriter.
	 */
	public static final class McavWriter implements AutoCloseable {
		private final FileChannel channel;
		private final VideoQualityTier videoTier;
		private final AudioQualityTier audioTier;
		private final boolean hasAudio;
		private final List<FrameIndexEntry> indexEntries = new ArrayList<>();
		private int videoFrameCount = 0;
		private int audioPacketCount = 0;
		private long maxTimestampMs = 0L;
		private boolean closed = false;

		public McavWriter(Path path, VideoQualityTier videoTier, AudioQualityTier audioTier) throws IOException {
			Files.createDirectories(path.getParent());
			this.channel = FileChannel.open(
					path,
					StandardOpenOption.CREATE,
					StandardOpenOption.WRITE,
					StandardOpenOption.TRUNCATE_EXISTING,
					StandardOpenOption.READ
			);
			this.videoTier = videoTier;
			this.audioTier = audioTier;
			this.hasAudio = audioTier != null;

			ByteBuffer headerBuf = ByteBuffer.allocate(HEADER_SIZE);
			writeHeader(headerBuf, 0L, 0, 0, 0L);
			headerBuf.flip();
			while (headerBuf.hasRemaining()) {
				channel.write(headerBuf);
			}
		}

		public synchronized void writeVideoFrame(long timestampMs, byte[] jpegBytes) throws IOException {
			if (closed) return;
			ByteBuffer header = ByteBuffer.allocate(1 + 8 + 4);
			header.put(CHUNK_VIDEO);
			header.putLong(timestampMs);
			header.putInt(jpegBytes.length);
			header.flip();
			while (header.hasRemaining()) {
				channel.write(header);
			}
			long dataOffset = channel.position();
			ByteBuffer data = ByteBuffer.wrap(jpegBytes);
			while (data.hasRemaining()) {
				channel.write(data);
			}
			indexEntries.add(new FrameIndexEntry(timestampMs, dataOffset, jpegBytes.length));
			videoFrameCount++;
			if (timestampMs > maxTimestampMs) {
				maxTimestampMs = timestampMs;
			}
		}

		public synchronized void writeAudioPacket(long timestampMs, byte[] opusBytes) throws IOException {
			if (closed || !hasAudio) return;
			ByteBuffer pkt = ByteBuffer.allocate(1 + 8 + 2 + opusBytes.length);
			pkt.put(CHUNK_AUDIO);
			pkt.putLong(timestampMs);
			pkt.putShort((short) opusBytes.length);
			pkt.put(opusBytes);
			pkt.flip();
			while (pkt.hasRemaining()) {
				channel.write(pkt);
			}
			audioPacketCount++;
			if (timestampMs > maxTimestampMs) {
				maxTimestampMs = timestampMs;
			}
		}

		private void writeHeader(ByteBuffer buf, long durationMs, int vFrames, int aPackets, long indexOffset) {
			buf.putInt(MAGIC);
			buf.put(VERSION);
			buf.putInt(videoTier.getWidth());
			buf.putInt(videoTier.getHeight());
			buf.putInt(videoTier.getFps());
			buf.put((byte) videoTier.ordinal());
			buf.put((byte) (hasAudio ? 1 : 0));
			buf.put((byte) (hasAudio ? audioTier.ordinal() : -1));
			buf.putLong(durationMs);
			buf.putInt(vFrames);
			buf.putInt(aPackets);
			buf.putLong(indexOffset);
		}

		public long getDurationMs() {
			return maxTimestampMs;
		}

		public int getVideoFrameCount() {
			return videoFrameCount;
		}

		@Override
		public synchronized void close() throws IOException {
			if (closed) return;
			closed = true;
			long indexOffset = channel.position();
			ByteBuffer idxBuf = ByteBuffer.allocate(4 + indexEntries.size() * (8 + 8 + 4));
			idxBuf.putInt(indexEntries.size());
			for (FrameIndexEntry entry : indexEntries) {
				idxBuf.putLong(entry.timestampMs());
				idxBuf.putLong(entry.fileOffset());
				idxBuf.putInt(entry.length());
			}
			idxBuf.flip();
			while (idxBuf.hasRemaining()) {
				channel.write(idxBuf);
			}
			channel.position(0);
			ByteBuffer hdr = ByteBuffer.allocate(HEADER_SIZE);
			writeHeader(hdr, maxTimestampMs, videoFrameCount, audioPacketCount, indexOffset);
			hdr.flip();
			while (hdr.hasRemaining()) {
				channel.write(hdr);
			}
			channel.close();
		}
	}
}
