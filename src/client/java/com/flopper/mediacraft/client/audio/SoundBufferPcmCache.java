package com.flopper.mediacraft.client.audio;

import com.mojang.blaze3d.audio.SoundBuffer;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Retains decoded PCM samples for static SoundBuffers right before OpenAL upload nulls the source ByteBuffer.
 */
public final class SoundBufferPcmCache {
	public record CachedPcm(short[] samples, int sampleRate, int channels) {
	}

	private static final Map<SoundBuffer, CachedPcm> CACHE = Collections.synchronizedMap(new WeakHashMap<>());

	private SoundBufferPcmCache() {
	}

	public static void captureIfNeeded(SoundBuffer buffer, ByteBuffer data, AudioFormat format) {
		if (data == null || format == null || CACHE.containsKey(buffer)) {
			return;
		}
		short[] pcm = SoftwareAudioMixer.decodeByteBufferToShorts(data, format);
		if (pcm.length > 0) {
			CACHE.put(buffer, new CachedPcm(pcm, Math.round(format.getSampleRate()), Math.max(1, format.getChannels())));
		}
	}

	public static CachedPcm get(SoundBuffer buffer) {
		return CACHE.get(buffer);
	}
}
