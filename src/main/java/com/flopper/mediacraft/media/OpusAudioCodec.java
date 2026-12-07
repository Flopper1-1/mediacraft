package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.AudioQualityTier;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-Java Opus audio encoder/decoder via Concentus at 48 kHz, 20 ms frames (960 samples/ch).
 */
public final class OpusAudioCodec {
	public static final int SAMPLE_RATE = 48_000;
	public static final int FRAME_SIZE = 960; // 20 ms at 48 kHz
	public static final int FRAME_MS = 20;
	public static final long MAX_DURATION_MS = 20L * 60L * 1000L; // 20 minutes (1,200,000 ms)
	private static final int MAX_PACKET_BYTES = 4000;

	private OpusAudioCodec() {
	}

	/**
	 * Converts arbitrary 1- or 2-channel PCM into target channel count (1=mono, 2=stereo).
	 */
	public static short[] convertChannels(short[] pcm, int inputChannels, int targetChannels) {
		if (inputChannels == targetChannels) {
			return pcm;
		}
		if (inputChannels == 2 && targetChannels == 1) {
			int frames = pcm.length / 2;
			short[] mono = new short[frames];
			for (int i = 0; i < frames; i++) {
				int sum = pcm[i * 2] + pcm[i * 2 + 1];
				mono[i] = (short) (sum >> 1);
			}
			return mono;
		}
		if (inputChannels == 1 && targetChannels == 2) {
			short[] stereo = new short[pcm.length * 2];
			for (int i = 0; i < pcm.length; i++) {
				short s = pcm[i];
				stereo[i * 2] = s;
				stereo[i * 2 + 1] = s;
			}
			return stereo;
		}
		throw new IllegalArgumentException("Unsupported channel conversion: " + inputChannels + " -> " + targetChannels);
	}

	/**
	 * Linearly resamples interleaved PCM from srcSampleRate to 48,000 Hz.
	 */
	public static short[] resampleTo48k(short[] pcm, int srcSampleRate, int channels) {
		if (srcSampleRate == SAMPLE_RATE || pcm.length == 0) {
			return pcm;
		}
		int srcFrames = pcm.length / channels;
		int dstFrames = (int) Math.max(1, Math.round((double) srcFrames * SAMPLE_RATE / srcSampleRate));
		short[] out = new short[dstFrames * channels];
		double ratio = (double) (srcFrames - 1) / Math.max(1, dstFrames - 1);
		for (int i = 0; i < dstFrames; i++) {
			double srcPos = i * ratio;
			int idx0 = (int) srcPos;
			int idx1 = Math.min(idx0 + 1, srcFrames - 1);
			double frac = srcPos - idx0;
			for (int c = 0; c < channels; c++) {
				short s0 = pcm[idx0 * channels + c];
				short s1 = pcm[idx1 * channels + c];
				out[i * channels + c] = (short) Math.round(s0 + (s1 - s0) * frac);
			}
		}
		return out;
	}

	/**
	 * Encodes 48 kHz PCM into Opus packets using the exact bitrate and channel layout of {@code tier},
	 * clamping total length to {@code maxDurationMs}.
	 */
	public static List<byte[]> encodePcm(short[] pcm48k, int inputChannels, AudioQualityTier tier, long maxDurationMs)
			throws OpusException {
		int targetChannels = tier.getChannels();
		short[] normalized = convertChannels(pcm48k, inputChannels, targetChannels);
		long effectiveMaxMs = Math.min(Math.max(0L, maxDurationMs), MAX_DURATION_MS);
		int maxSamples = (int) Math.min(
				normalized.length,
				(effectiveMaxMs * SAMPLE_RATE / 1000L) * targetChannels
		);

		OpusEncoder encoder = createEncoder(tier);
		int samplesPerFrame = FRAME_SIZE * targetChannels;
		byte[] packetBuf = new byte[MAX_PACKET_BYTES];
		short[] frameBuf = new short[samplesPerFrame];
		List<byte[]> packets = new ArrayList<>((maxSamples + samplesPerFrame - 1) / samplesPerFrame);

		for (int offset = 0; offset < maxSamples; offset += samplesPerFrame) {
			int copyLen = Math.min(samplesPerFrame, maxSamples - offset);
			System.arraycopy(normalized, offset, frameBuf, 0, copyLen);
			if (copyLen < samplesPerFrame) {
				Arrays.fill(frameBuf, copyLen, samplesPerFrame, (short) 0);
			}
			int encodedBytes = encoder.encode(frameBuf, 0, FRAME_SIZE, packetBuf, 0, MAX_PACKET_BYTES);
			packets.add(Arrays.copyOf(packetBuf, encodedBytes));
		}
		return packets;
	}

	/**
	 * Decodes Opus packets at 48 kHz into interleaved PCM with {@code channels}.
	 */
	public static short[] decodePackets(List<byte[]> packets, int channels) throws OpusException {
		OpusDecoder decoder = new OpusDecoder(SAMPLE_RATE, channels);
		int samplesPerFrame = FRAME_SIZE * channels;
		short[] out = new short[packets.size() * samplesPerFrame];
		short[] frameOut = new short[samplesPerFrame];
		int pos = 0;
		for (byte[] packet : packets) {
			int decodedPerChannel = decoder.decode(packet, 0, packet.length, frameOut, 0, FRAME_SIZE, false);
			int total = decodedPerChannel * channels;
			System.arraycopy(frameOut, 0, out, pos, total);
			pos += total;
		}
		return pos == out.length ? out : Arrays.copyOf(out, pos);
	}

	/**
	 * Applies a preview quality limit (only degrades when {@code previewLimit < recordedTier}).
	 * Downmixes to mono if preview tier is mono and runs an Opus pass at the limited bitrate.
	 */
	public static short[] applyPreviewAudioLimit(
			short[] pcm48k,
			int inputChannels,
			AudioQualityTier recordedTier,
			AudioQualityTier previewLimit
	) throws OpusException {
		if (previewLimit == null || previewLimit.ordinal() >= recordedTier.ordinal()) {
			return pcm48k;
		}
		return applyCustomAudioDownscale(pcm48k, inputChannels, previewLimit.getBitrateKbps(), previewLimit.getChannels() == 1);
	}

	/**
	 * Downscales 48 kHz PCM to an arbitrary target bitrate (kbps) and optional mono downmix for optimization.
	 */
	public static short[] applyCustomAudioDownscale(
			short[] pcm48k,
			int inputChannels,
			int targetBitrateKbps,
			boolean forceMono
	) throws OpusException {
		if (pcm48k.length == 0 || (targetBitrateKbps <= 0 && !forceMono)) {
			return pcm48k;
		}
		int encodeChannels = forceMono ? 1 : inputChannels;
		short[] normalized = convertChannels(pcm48k, inputChannels, encodeChannels);
		if (targetBitrateKbps <= 0) {
			return convertChannels(normalized, encodeChannels, inputChannels);
		}
		int clampedBps = Math.max(8_000, Math.min(256_000, targetBitrateKbps * 1000));
		OpusEncoder encoder = new OpusEncoder(SAMPLE_RATE, encodeChannels, OpusApplication.OPUS_APPLICATION_AUDIO);
		encoder.setBitrate(clampedBps);
		encoder.setComplexity(4);

		int samplesPerFrame = FRAME_SIZE * encodeChannels;
		byte[] pktBuf = new byte[MAX_PACKET_BYTES];
		short[] frameBuf = new short[samplesPerFrame];
		List<byte[]> packets = new ArrayList<>((normalized.length + samplesPerFrame - 1) / samplesPerFrame);
		for (int offset = 0; offset < normalized.length; offset += samplesPerFrame) {
			int copyLen = Math.min(samplesPerFrame, normalized.length - offset);
			System.arraycopy(normalized, offset, frameBuf, 0, copyLen);
			if (copyLen < samplesPerFrame) {
				Arrays.fill(frameBuf, copyLen, samplesPerFrame, (short) 0);
			}
			int encodedBytes = encoder.encode(frameBuf, 0, FRAME_SIZE, pktBuf, 0, MAX_PACKET_BYTES);
			packets.add(Arrays.copyOf(pktBuf, encodedBytes));
		}
		short[] decoded = decodePackets(packets, encodeChannels);
		short[] restored = convertChannels(decoded, encodeChannels, inputChannels);
		return restored.length > pcm48k.length ? Arrays.copyOf(restored, pcm48k.length) : restored;
	}

	public static OpusEncoder createEncoder(AudioQualityTier tier) throws OpusException {
		return createEncoder(tier.getBitrateBps(), tier.getChannels());
	}

	public static OpusEncoder createEncoder(int bitrateBps, int channels) throws OpusException {
		OpusEncoder encoder = new OpusEncoder(SAMPLE_RATE, channels, OpusApplication.OPUS_APPLICATION_AUDIO);
		encoder.setBitrate(Math.max(8_000, Math.min(256_000, bitrateBps)));
		encoder.setComplexity(5);
		return encoder;
	}

	public static long computeDurationMs(int packetCount) {
		return (long) packetCount * FRAME_MS;
	}
}
