package com.flopper.mediacraft.client.audio;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.screen.VideoCameraScreen;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.media.AudioFilterProcessor;
import com.flopper.mediacraft.media.McaAudioContainer;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.OpusAudioCodec;
import io.github.jaredmdobson.concentus.OpusDecoder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL10;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Streaming OpenAL player for custom .mca disks (Jukebox & Portable Music Player)
 * and .mcav video audio tracks (Video Camera & Monitor playback).
 * Properly pauses when the game pauses and stops video_preview cleanly when leaving VideoCameraScreen.
 */
public final class StreamingOpenAlPlayer {
	private static final StreamingOpenAlPlayer INSTANCE = new StreamingOpenAlPlayer();
	private final Map<String, ActiveStream> activeStreams = new ConcurrentHashMap<>();
	private final Map<Integer, PortableVanillaDiscSound> activeVanillaSounds = new ConcurrentHashMap<>();
	private volatile boolean gamePaused = false;

	private StreamingOpenAlPlayer() {
	}

	public static StreamingOpenAlPlayer getInstance() {
		return INSTANCE;
	}

	public boolean isGamePaused() {
		return gamePaused;
	}

	public void playMca(
			String streamKey,
			Path mcaPath,
			AudioFilter filter,
			float volume,
			boolean looping,
			@Nullable Vec3 staticPos,
			int trackingEntityId
	) {
		playMca(streamKey, mcaPath, filter, volume, looping, staticPos, trackingEntityId, null);
	}

	public void playMca(
			String streamKey,
			Path mcaPath,
			AudioFilter filter,
			float volume,
			boolean looping,
			@Nullable Vec3 staticPos,
			int trackingEntityId,
			@Nullable Runnable onFinished
	) {
		String mediaTag = mcaPath.toAbsolutePath() + "|" + filter.name();
		ActiveStream existing = activeStreams.get(streamKey);
		if (existing != null && existing.running && mediaTag.equals(existing.mediaTag)) {
			// Toggling loop or volume updates active stream in-place without restarting the song!
			existing.setLooping(looping);
			existing.setVolume(volume);
			existing.setOnFinished(onFinished);
			return;
		}
		stop(streamKey);
		try {
			McaAudioContainer.McaFile file = McaAudioContainer.read(mcaPath);
			ActiveStream stream = new ActiveStream(
					streamKey,
					mediaTag,
					file.packets(),
					file.tier(),
					file.channels(),
					filter,
					0,
					false,
					volume,
					looping,
					staticPos,
					trackingEntityId,
					0L,
					onFinished
			);
			activeStreams.put(streamKey, stream);
			stream.start();
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed to play .mca stream {}", mcaPath, e);
		}
	}

	public void playMcavAudio(
			String streamKey,
			List<McavContainer.AudioChunk> chunks,
			AudioQualityTier recordedTier,
			AudioFilter filter,
			int customMaxAudioKbps,
			boolean forceMono,
			float volume,
			boolean looping,
			long startTimeMs,
			@Nullable Vec3 staticPos
	) {
		stop(streamKey);
		if (chunks == null || chunks.isEmpty() || recordedTier == null) {
			return;
		}
		List<byte[]> packets = chunks.stream().map(McavContainer.AudioChunk::opusBytes).toList();
		ActiveStream stream = new ActiveStream(
				streamKey,
				"",
				packets,
				recordedTier,
				recordedTier.getChannels(),
				filter,
				customMaxAudioKbps,
				forceMono,
				volume,
				looping,
				staticPos,
				-1,
				startTimeMs,
				null
		);
		activeStreams.put(streamKey, stream);
		stream.start();
	}

	public void playVanillaDiscOnPlayer(int entityId, Identifier soundId, float volume, boolean looping) {
		PortableVanillaDiscSound existing = activeVanillaSounds.get(entityId);
		if (existing != null && !existing.isStopped() && soundId.equals(existing.soundId)) {
			existing.updateOptions(volume, looping);
			return;
		}
		stopVanillaOnPlayer(entityId);
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		SoundEvent event = SoundEvent.createVariableRangeEvent(soundId);
		PortableVanillaDiscSound inst = new PortableVanillaDiscSound(soundId, event, entityId, volume, looping);
		activeVanillaSounds.put(entityId, inst);
		mc.getSoundManager().play(inst);
	}

	public void stopVanillaOnPlayer(int entityId) {
		PortableVanillaDiscSound old = activeVanillaSounds.remove(entityId);
		if (old != null) {
			old.forceStop();
		}
	}

	public void stop(String streamKey) {
		ActiveStream s = activeStreams.remove(streamKey);
		if (s != null) {
			s.stopStream();
		}
	}

	public void setVolume(String streamKey, float volume) {
		ActiveStream s = activeStreams.get(streamKey);
		if (s != null) {
			s.setVolume(volume);
		}
	}

	public void stopAll() {
		for (String key : List.copyOf(activeStreams.keySet())) {
			stop(key);
		}
		for (Integer id : List.copyOf(activeVanillaSounds.keySet())) {
			stopVanillaOnPlayer(id);
		}
	}

	public void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			stopAll();
			return;
		}
		this.gamePaused = mc.isPaused();

		// Guard against lingering video preview audio after closing/switching away from VideoCameraScreen
		if (activeStreams.containsKey("video_preview") && !(mc.gui.screen() instanceof VideoCameraScreen)) {
			stop("video_preview");
		}

		for (ActiveStream s : activeStreams.values()) {
			if (s.trackingEntityId >= 0) {
				Entity ent = mc.level.getEntity(s.trackingEntityId);
				if (ent != null) {
					s.updatePosition(ent.getEyePosition());
				}
			}
		}
	}

	public long getCurrentPlaybackMs(String streamKey) {
		ActiveStream s = activeStreams.get(streamKey);
		return s != null ? s.getElapsedMs() : 0L;
	}

	public boolean isPlaying(String streamKey) {
		ActiveStream s = activeStreams.get(streamKey);
		return s != null && s.running;
	}

	private final class ActiveStream {
		private final String key;
		private final String mediaTag;
		private final List<byte[]> packets;
		private final AudioQualityTier recordedTier;
		private final int channels;
		private final AudioFilter filter;
		private final int customMaxAudioKbps;
		private final boolean forceMono;
		private volatile float volume;
		private volatile boolean looping;
		private volatile @Nullable Runnable onFinished;
		private volatile Vec3 position;
		private final int trackingEntityId;
		private volatile boolean running = true;
		private volatile int currentPacketIdx;
		private int alSource = -1;
		private Thread thread;

		ActiveStream(
				String key,
				String mediaTag,
				List<byte[]> packets,
				AudioQualityTier recordedTier,
				int channels,
				AudioFilter filter,
				int customMaxAudioKbps,
				boolean forceMono,
				float volume,
				boolean looping,
				@Nullable Vec3 staticPos,
				int trackingEntityId,
				long startTimeMs,
				@Nullable Runnable onFinished
		) {
			this.key = key;
			this.mediaTag = mediaTag;
			this.packets = packets;
			this.recordedTier = recordedTier;
			this.channels = channels;
			this.filter = filter;
			this.customMaxAudioKbps = customMaxAudioKbps;
			this.forceMono = forceMono;
			this.volume = volume;
			this.looping = looping;
			this.onFinished = onFinished;
			this.position = staticPos;
			this.trackingEntityId = trackingEntityId;
			this.currentPacketIdx = Math.max(0, Math.min(packets.size(), (int) (startTimeMs / OpusAudioCodec.FRAME_MS)));
		}

		void setLooping(boolean looping) {
			this.looping = looping;
		}

		void setOnFinished(@Nullable Runnable onFinished) {
			this.onFinished = onFinished;
		}

		void start() {
			this.thread = new Thread(this::runLoop, "MediaCraft-AL-" + key);
			this.thread.setDaemon(true);
			this.thread.start();
		}

		void updatePosition(Vec3 pos) {
			this.position = pos;
		}

		void setVolume(float vol) {
			this.volume = Math.max(0.0f, Math.min(2.0f, vol));
		}

		long getElapsedMs() {
			return (long) currentPacketIdx * OpusAudioCodec.FRAME_MS;
		}

		void stopStream() {
			this.running = false;
			if (this.thread != null) {
				this.thread.interrupt();
			}
		}

		private void runLoop() {
			int[] buffers = new int[4];
			boolean wasPaused = false;
			boolean naturalEnd = false;
			try {
				alSource = AL10.alGenSources();
				AL10.alGenBuffers(buffers);
				AL10.alSourcef(alSource, AL10.AL_GAIN, volume);
				if (position == null && trackingEntityId < 0) {
					AL10.alSourcei(alSource, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
					AL10.alSource3f(alSource, AL10.AL_POSITION, 0f, 0f, 0f);
				} else {
					AL10.alSourcei(alSource, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
					AL10.alSourcef(alSource, AL10.AL_ROLLOFF_FACTOR, 1.0f);
					AL10.alSourcef(alSource, AL10.AL_REFERENCE_DISTANCE, 6.0f);
					AL10.alSourcef(alSource, AL10.AL_MAX_DISTANCE, 48.0f);
				}

				OpusDecoder decoder = new OpusDecoder(OpusAudioCodec.SAMPLE_RATE, channels);
				int bufCursor = 0;
				int queuedInit = 0;

				while (running) {
					boolean pausedNow = gamePaused;
					if (pausedNow) {
						if (!wasPaused) {
							AL10.alSourcePause(alSource);
							wasPaused = true;
						}
						Thread.sleep(30);
						continue;
					} else if (wasPaused) {
						wasPaused = false;
						if (AL10.alGetSourcei(alSource, AL10.AL_BUFFERS_QUEUED) > 0) {
							AL10.alSourcePlay(alSource);
						}
					}

					if (position != null) {
						AL10.alSource3f(alSource, AL10.AL_POSITION, (float) position.x, (float) position.y, (float) position.z);
					}
					AL10.alSourcef(alSource, AL10.AL_GAIN, volume);

					int processed = AL10.alGetSourcei(alSource, AL10.AL_BUFFERS_PROCESSED);
					while (processed > 0) {
						int unqueued = AL10.alSourceUnqueueBuffers(alSource);
						if (currentPacketIdx >= packets.size() && looping) {
							currentPacketIdx = 0;
						}
						if (currentPacketIdx < packets.size()) {
							fillAndQueueBuffer(unqueued, decoder);
						}
						processed--;
					}

					while (queuedInit < buffers.length && running && currentPacketIdx < packets.size()) {
						if (fillAndQueueBuffer(buffers[bufCursor++], decoder)) {
							queuedInit++;
						} else {
							break;
						}
					}

					int state = AL10.alGetSourcei(alSource, AL10.AL_SOURCE_STATE);
					int remainingQueued = AL10.alGetSourcei(alSource, AL10.AL_BUFFERS_QUEUED);

					if (currentPacketIdx >= packets.size()) {
						if (looping && remainingQueued < buffers.length) {
							currentPacketIdx = 0;
						} else if (!looping && (remainingQueued == 0 || state == AL10.AL_STOPPED)) {
							naturalEnd = true;
							break;
						}
					}

					if (state != AL10.AL_PLAYING && remainingQueued > 0 && running) {
						AL10.alSourcePlay(alSource);
					}

					Thread.sleep(15);
				}
			} catch (InterruptedException ignored) {
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("OpenAL playback error on {}", key, e);
			} finally {
				running = false;
				if (alSource > 0) {
					AL10.alSourceStop(alSource);
					int queued = AL10.alGetSourcei(alSource, AL10.AL_BUFFERS_QUEUED);
					for (int i = 0; i < queued; i++) {
						AL10.alSourceUnqueueBuffers(alSource);
					}
					AL10.alDeleteSources(alSource);
				}
				for (int b : buffers) {
					if (b > 0) AL10.alDeleteBuffers(b);
				}
				activeStreams.remove(key, this);
				Runnable cb = onFinished;
				if (naturalEnd && cb != null) {
					Minecraft.getInstance().execute(cb);
				}
			}
		}

		private boolean fillAndQueueBuffer(int alBuffer, OpusDecoder decoder) throws Exception {
			if (currentPacketIdx >= packets.size()) {
				return false;
			}
			int batchEnd = Math.min(packets.size(), currentPacketIdx + 5);
			List<byte[]> slice = packets.subList(currentPacketIdx, batchEnd);
			currentPacketIdx = batchEnd;

			int samplesPerFrame = OpusAudioCodec.FRAME_SIZE * channels;
			short[] pcm = new short[slice.size() * samplesPerFrame];
			short[] frameBuf = new short[samplesPerFrame];
			int pos = 0;
			for (byte[] pkt : slice) {
				int decoded = decoder.decode(pkt, 0, pkt.length, frameBuf, 0, OpusAudioCodec.FRAME_SIZE, false);
				System.arraycopy(frameBuf, 0, pcm, pos, decoded * channels);
				pos += decoded * channels;
			}

			boolean needsBitrateDownscale = customMaxAudioKbps > 0 && customMaxAudioKbps < recordedTier.getBitrateKbps();
			boolean needsMono = forceMono && channels > 1;
			if (needsBitrateDownscale || needsMono) {
				int targetKbps = needsBitrateDownscale ? customMaxAudioKbps : recordedTier.getBitrateKbps();
				pcm = OpusAudioCodec.applyCustomAudioDownscale(pcm, channels, targetKbps, forceMono);
			}
			if (filter != null && filter != AudioFilter.NONE) {
				pcm = AudioFilterProcessor.process(pcm, channels, filter);
			}

			ByteBuffer byteBuf = BufferUtils.createByteBuffer(pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
			for (short s : pcm) {
				byteBuf.putShort(s);
			}
			byteBuf.flip();

			int alFmt = channels == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16;
			AL10.alBufferData(alBuffer, alFmt, byteBuf, OpusAudioCodec.SAMPLE_RATE);
			AL10.alSourceQueueBuffers(alSource, alBuffer);
			return true;
		}
	}

	private static final class PortableVanillaDiscSound extends AbstractTickableSoundInstance {
		private final Identifier soundId;
		private final int entityId;

		PortableVanillaDiscSound(Identifier soundId, SoundEvent sound, int entityId, float volume, boolean looping) {
			super(sound, SoundSource.RECORDS, net.minecraft.util.RandomSource.create());
			this.soundId = soundId;
			this.entityId = entityId;
			this.volume = volume;
			this.looping = looping;
			this.attenuation = Attenuation.LINEAR;
			Entity ent = Minecraft.getInstance().level != null ? Minecraft.getInstance().level.getEntity(entityId) : null;
			if (ent != null) {
				this.x = ent.getX();
				this.y = ent.getEyeY();
				this.z = ent.getZ();
			}
		}

		void updateOptions(float volume, boolean looping) {
			this.volume = volume;
			this.looping = looping;
		}

		@Override
		public void tick() {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level == null) {
				stop();
				return;
			}
			Entity ent = mc.level.getEntity(entityId);
			if (ent == null || !ent.isAlive()) {
				stop();
				return;
			}
			this.x = ent.getX();
			this.y = ent.getEyeY();
			this.z = ent.getZ();
		}

		void forceStop() {
			this.stop();
		}
	}
}
