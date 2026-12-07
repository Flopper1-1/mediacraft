package com.flopper.mediacraft.client.audio;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.media.AudioFilterProcessor;
import com.flopper.mediacraft.media.McaAudioContainer;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.media.OpusAudioCodec;
import io.github.jaredmdobson.concentus.OpusEncoder;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Real-time 48 kHz stereo software audio mixer combining Minecraft in-game audio
 * and Simple Voice Chat audio (other players + local microphone) during recording.
 * Retains active disk recording metadata independently of any GUI screen lifecycle.
 */
public final class SoftwareAudioMixer {
	private static final int FRAME_SAMPLES = OpusAudioCodec.FRAME_SIZE; // 960 frames/20ms
	private static final int STEREO_SHORTS = FRAME_SAMPLES * 2;
	private static final int BUFFER_SLOTS = 32; // 640 ms ring buffer

	private static final SoftwareAudioMixer INSTANCE = new SoftwareAudioMixer();

	public record DiskRecordingResult(
			UUID mediaId,
			String title,
			AudioQualityTier tier,
			AudioFilter filter,
			int handOrdinal,
			long durationMs
	) {
	}

	private final int[][] ringMix = new int[BUFFER_SLOTS][STEREO_SHORTS];
	private volatile int writeCursor = 0;
	private volatile boolean recording = false;
	private volatile boolean voiceChatActive = false;
	private volatile float vuLevel = 0.0f;

	private volatile Vec3 originOverride = null;
	private volatile AudioQualityTier diskTier = AudioQualityTier.COPPER;
	private volatile AudioFilter diskFilter = AudioFilter.NONE;
	private volatile String diskTitle = "Custom Recording";
	private volatile int diskHandOrdinal = 0;
	private volatile boolean diskFromJukebox = false;
	private volatile McavAsyncWriter activeVideoWriter = null;
	private volatile long recordingStartMs = 0L;
	private volatile long maxDurationMs = OpusAudioCodec.MAX_DURATION_MS;
	private List<byte[]> diskPackets;
	private OpusEncoder diskEncoder;
	private UUID activeMediaId;
	private BiConsumer<UUID, Long> onDiskAutoStopped;
	private ScheduledExecutorService ticker;

	private SoftwareAudioMixer() {
	}

	public static SoftwareAudioMixer getInstance() {
		return INSTANCE;
	}

	public void setVoiceChatActive(boolean active) {
		this.voiceChatActive = active;
	}

	public boolean isVoiceChatActive() {
		return voiceChatActive;
	}

	public boolean isRecording() {
		return recording;
	}

	public boolean isPortableDiskRecording() {
		return recording && activeVideoWriter == null && !diskFromJukebox && activeMediaId != null;
	}

	public float getVuLevel() {
		return vuLevel;
	}

	public long getElapsedMs() {
		return recording ? Math.max(0L, System.currentTimeMillis() - recordingStartMs) : 0L;
	}

	public synchronized void startDiskRecording(
			UUID mediaId,
			AudioQualityTier tier,
			AudioFilter filter,
			@Nullable Vec3 originPos,
			BiConsumer<UUID, Long> onAutoStop
	) {
		startDiskRecording(mediaId, "Custom Recording", tier, filter, 0, originPos != null, originPos, onAutoStop);
	}

	public synchronized void startDiskRecording(
			UUID mediaId,
			String title,
			AudioQualityTier tier,
			AudioFilter filter,
			int handOrdinal,
			boolean fromJukebox,
			@Nullable Vec3 originPos,
			BiConsumer<UUID, Long> onAutoStop
	) {
		startDiskRecording(mediaId, title, tier, filter, handOrdinal, fromJukebox, originPos,
				OpusAudioCodec.MAX_DURATION_MS, onAutoStop);
	}

	public synchronized void startDiskRecording(
			UUID mediaId,
			String title,
			AudioQualityTier tier,
			AudioFilter filter,
			int handOrdinal,
			boolean fromJukebox,
			@Nullable Vec3 originPos,
			long maxDurationMs,
			BiConsumer<UUID, Long> onAutoStop
	) {
		stopInternal(false);
		clearRing();
		this.activeMediaId = mediaId;
		this.diskTitle = (title == null || title.isBlank()) ? "Custom Recording" : title;
		this.diskTier = tier;
		this.diskFilter = tier.canUseAudioFilter(filter) ? filter : AudioFilter.NONE;
		this.diskHandOrdinal = handOrdinal;
		this.diskFromJukebox = fromJukebox;
		this.originOverride = originPos;
		this.activeVideoWriter = null;
		this.onDiskAutoStopped = onAutoStop;
		this.maxDurationMs = Math.max(20L, Math.min(OpusAudioCodec.MAX_DURATION_MS, maxDurationMs));
		this.diskPackets = new ArrayList<>();
		try {
			this.diskEncoder = OpusAudioCodec.createEncoder(tier);
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed to start disk Opus encoder", e);
			return;
		}
		this.recordingStartMs = System.currentTimeMillis();
		this.recording = true;
		startPumpThread();
	}

	public synchronized void startVideoAudioCapture(McavAsyncWriter videoWriter, @Nullable Vec3 originPos) {
		stopInternal(false);
		clearRing();
		this.activeVideoWriter = videoWriter;
		this.originOverride = originPos;
		this.diskPackets = null;
		this.diskEncoder = null;
		this.activeMediaId = null;
		this.diskFromJukebox = false;
		this.recordingStartMs = System.currentTimeMillis();
		this.maxDurationMs = Long.MAX_VALUE;
		this.recording = true;
		startPumpThread();
	}

	public synchronized long stopDiskRecording(Path cacheDir) {
		DiskRecordingResult res = stopDiskRecordingWithMetadata(cacheDir);
		return res != null ? res.durationMs() : 0L;
	}

	public synchronized @Nullable DiskRecordingResult stopDiskRecordingWithMetadata(Path cacheDir) {
		if (diskPackets == null || activeMediaId == null) {
			stopInternal(true);
			return null;
		}
		UUID id = this.activeMediaId;
		String title = this.diskTitle;
		AudioQualityTier tier = this.diskTier;
		AudioFilter filter = this.diskFilter;
		int handOrd = this.diskHandOrdinal;
		List<byte[]> packets = new ArrayList<>(this.diskPackets);

		this.activeMediaId = null;
		this.diskPackets = null;
		this.diskEncoder = null;
		stopInternal(true);

		if (packets.isEmpty()) {
			return null;
		}
		long durationMs = Math.max(20L, OpusAudioCodec.computeDurationMs(packets.size()));
		Path out = MediaStorageManager.resolveMediaPath(cacheDir, MediaStorageManager.TYPE_AUDIO, id);
		try {
			McaAudioContainer.write(out, tier, packets, durationMs);
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed to write .mca recording {}", id, e);
			return null;
		}
		return new DiskRecordingResult(id, title, tier, filter, handOrd, durationMs);
	}

	public synchronized void stopVideoAudioCapture() {
		if (activeVideoWriter != null) {
			stopInternal(true);
		}
	}

	private void stopInternal(boolean resetVu) {
		this.recording = false;
		if (this.ticker != null) {
			this.ticker.shutdownNow();
			this.ticker = null;
		}
		this.activeVideoWriter = null;
		if (resetVu) {
			this.vuLevel = 0.0f;
		}
	}

	private void startPumpThread() {
		this.ticker = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "MediaCraft-AudioMixer");
			t.setDaemon(true);
			return t;
		});
		this.ticker.scheduleAtFixedRate(this::drain20msFrame, 20, 20, TimeUnit.MILLISECONDS);
	}

	private void clearRing() {
		for (int[] slot : ringMix) {
			Arrays.fill(slot, 0);
		}
		writeCursor = 0;
	}

	private synchronized void drain20msFrame() {
		if (!recording) return;
		int slotIdx = writeCursor;
		writeCursor = (writeCursor + 1) % BUFFER_SLOTS;

		int[] raw = ringMix[slotIdx];
		short[] stereo = new short[STEREO_SHORTS];
		int peak = 0;
		for (int i = 0; i < STEREO_SHORTS; i++) {
			int clamped = Math.max(-32768, Math.min(32767, raw[i]));
			stereo[i] = (short) clamped;
			int abs = Math.abs(clamped);
			if (abs > peak) peak = abs;
			raw[i] = 0;
		}
		vuLevel = peak / 32768.0f;

		long elapsed = System.currentTimeMillis() - recordingStartMs;
		McavAsyncWriter video = activeVideoWriter;
		if (video != null) {
			video.submitAudioFrame20ms(stereo, elapsed);
			return;
		}

		if (diskEncoder != null && diskPackets != null) {
			try {
				short[] target = OpusAudioCodec.convertChannels(stereo, 2, diskTier.getChannels());
				if (diskFilter != AudioFilter.NONE) {
					target = AudioFilterProcessor.process(target, diskTier.getChannels(), diskFilter);
				}
				byte[] pkt = new byte[4000];
				int len = diskEncoder.encode(target, 0, FRAME_SAMPLES, pkt, 0, pkt.length);
				diskPackets.add(Arrays.copyOf(pkt, len));
				long currentMs = OpusAudioCodec.computeDurationMs(diskPackets.size());
				if (currentMs >= maxDurationMs) {
					UUID finishedId = activeMediaId;
					BiConsumer<UUID, Long> cb = onDiskAutoStopped;
					recording = false;
					if (cb != null && finishedId != null) {
						Minecraft.getInstance().execute(() -> cb.accept(finishedId, currentMs));
					}
				}
			} catch (Exception ignored) {
			}
		}
	}

	/**
	 * Mixes Simple Voice Chat 48 kHz mono PCM (either remote players or local mic) into the active mix.
	 */
	public void mixVoicePcm(short[] mono48k, @Nullable Vec3 sourcePos, float maxDistance) {
		if (!recording || mono48k == null || mono48k.length == 0) {
			return;
		}
		StereoGain gain = computeSpatialGain(sourcePos, 1.0f, sourcePos == null, maxDistance);
		if (gain.left <= 0.001f && gain.right <= 0.001f) {
			return;
		}
		mixIntoFutureRing(mono48k, 1, gain.left, gain.right);
	}

	/**
	 * Mixes Minecraft in-game OpenAL PCM buffer into the active mix with spatial attenuation & panning.
	 */
	public void mixInGameBytes(
			ByteBuffer buf,
			AudioFormat fmt,
			@Nullable Vec3 sourcePos,
			float volume,
			boolean relative
	) {
		if (!recording || buf == null || fmt == null || !buf.hasRemaining()) {
			return;
		}
		short[] pcm = decodeByteBufferToShorts(buf, fmt);
		if (pcm.length == 0) return;
		int channels = Math.min(2, Math.max(1, fmt.getChannels()));
		int rate = Math.round(fmt.getSampleRate());
		short[] resampled = OpusAudioCodec.resampleTo48k(pcm, rate, channels);
		StereoGain gain = computeSpatialGain(sourcePos, volume, relative, 32.0f);
		if (gain.left <= 0.001f && gain.right <= 0.001f) {
			return;
		}
		mixIntoFutureRing(resampled, channels, gain.left, gain.right);
	}

	public void mixInGameShorts(
			short[] pcm,
			int sampleRate,
			int channels,
			@Nullable Vec3 sourcePos,
			float volume,
			boolean relative
	) {
		if (!recording || pcm == null || pcm.length == 0) {
			return;
		}
		short[] resampled = OpusAudioCodec.resampleTo48k(pcm, sampleRate, channels);
		StereoGain gain = computeSpatialGain(sourcePos, volume, relative, 32.0f);
		if (gain.left <= 0.001f && gain.right <= 0.001f) {
			return;
		}
		mixIntoFutureRing(resampled, channels, gain.left, gain.right);
	}

	private void mixIntoFutureRing(short[] pcm48k, int channels, float gainL, float gainR) {
		int frames = pcm48k.length / channels;
		int slotIdx = (writeCursor + 1) % BUFFER_SLOTS;
		int frameOffsetInSlot = 0;

		for (int f = 0; f < frames; f++) {
			int left;
			int right;
			if (channels == 1) {
				short s = pcm48k[f];
				left = Math.round(s * gainL);
				right = Math.round(s * gainR);
			} else {
				left = Math.round(pcm48k[f * 2] * gainL);
				right = Math.round(pcm48k[f * 2 + 1] * gainR);
			}
			int outPos = frameOffsetInSlot * 2;
			int[] slot = ringMix[slotIdx];
			slot[outPos] += left;
			slot[outPos + 1] += right;

			frameOffsetInSlot++;
			if (frameOffsetInSlot >= FRAME_SAMPLES) {
				frameOffsetInSlot = 0;
				slotIdx = (slotIdx + 1) % BUFFER_SLOTS;
			}
		}
	}

	private record StereoGain(float left, float right) {
	}

	private StereoGain computeSpatialGain(@Nullable Vec3 sourcePos, float volume, boolean relative, float maxDistance) {
		float baseVol = Math.max(0.0f, Math.min(1.5f, volume));
		if (relative || sourcePos == null) {
			return new StereoGain(baseVol, baseVol);
		}
		Minecraft mc = Minecraft.getInstance();
		Vec3 listener = originOverride;
		float yawRad = 0.0f;
		if (mc.player != null) {
			if (listener == null) {
				listener = mc.player.getEyePosition();
			}
			yawRad = (float) Math.toRadians(mc.player.getYRot());
		}
		if (listener == null) {
			return new StereoGain(baseVol, baseVol);
		}
		Vec3 delta = sourcePos.subtract(listener);
		double dist = delta.length();
		if (dist >= maxDistance) {
			return new StereoGain(0f, 0f);
		}
		float atten = (float) Math.max(0.0, 1.0 - (dist / maxDistance));
		if (dist < 0.25) {
			return new StereoGain(baseVol * atten, baseVol * atten);
		}
		double rightX = -Math.cos(yawRad);
		double rightZ = -Math.sin(yawRad);
		double pan = Math.max(-1.0, Math.min(1.0, (delta.x * rightX + delta.z * rightZ) / dist));
		float gainL = baseVol * atten * (float) Math.sqrt(0.5 * (1.0 - pan));
		float gainR = baseVol * atten * (float) Math.sqrt(0.5 * (1.0 + pan));
		return new StereoGain(gainL, gainR);
	}

	public static short[] decodeByteBufferToShorts(ByteBuffer buf, AudioFormat fmt) {
		ByteBuffer dup = buf.duplicate().order(fmt.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
		int bits = fmt.getSampleSizeInBits();
		if (bits == 16) {
			int count = dup.remaining() / 2;
			short[] out = new short[count];
			for (int i = 0; i < count; i++) {
				out[i] = dup.getShort();
			}
			return out;
		} else if (bits == 8) {
			int count = dup.remaining();
			short[] out = new short[count];
			for (int i = 0; i < count; i++) {
				int u = dup.get() & 0xFF;
				out[i] = (short) ((u - 128) << 8);
			}
			return out;
		}
		return new short[0];
	}
}
