package com.flopper.mediacraft.media;

import com.flopper.mediacraft.core.AudioFilter;

/**
 * Pure-Java 48 kHz PCM audio filter processor supporting Tier 1 (Diamond) and Tier 2 (Netherite) filters.
 */
public final class AudioFilterProcessor {
	private static final int SAMPLE_RATE = OpusAudioCodec.SAMPLE_RATE;

	private AudioFilterProcessor() {
	}

	public static short[] process(short[] pcm, int channels, AudioFilter filter) {
		if (filter == null || filter == AudioFilter.NONE || pcm.length == 0) {
			return pcm;
		}
		short[] out = new short[pcm.length];
		System.arraycopy(pcm, 0, out, 0, pcm.length);

		switch (filter) {
			case BASS_BOOST -> applyLowShelfBoost(out, channels, 180.0, 2.2);
			case ECHO -> applyDelayEcho(out, channels, (int) (SAMPLE_RATE * 0.22), 0.45);
			case TELEPHONE -> applyBandPassAndClip(out, channels, 350.0, 3200.0, 1.4);
			case REVERB -> applyCombReverb(out, channels, 0.38, 1200);
			case CATHEDRAL_REVERB -> applyCombReverb(out, channels, 0.65, 3400);
			case RADIO_STATIC -> {
				applyBandPassAndClip(out, channels, 400.0, 2800.0, 1.5);
				addDeterministicStatic(out, 650);
			}
			case UNDERWATER -> applyLowPass(out, channels, 420.0);
			case BITCRUSH -> applyBitcrush(out, channels, 6, 4);
			case HIGH_PASS -> applyHighPass(out, channels, 650.0);
			case WARM_VINYL -> {
				applyWarmSaturation(out, 1.35);
				addVinylCrackle(out, channels);
			}
			default -> {
			}
		}
		return out;
	}

	private static void applyLowPass(short[] samples, int channels, double cutoffHz) {
		double dt = 1.0 / SAMPLE_RATE;
		double rc = 1.0 / (2.0 * Math.PI * cutoffHz);
		double alpha = dt / (rc + dt);
		for (int c = 0; c < channels; c++) {
			double prev = samples[c];
			for (int i = c; i < samples.length; i += channels) {
				prev = prev + alpha * (samples[i] - prev);
				samples[i] = clamp(prev);
			}
		}
	}

	private static void applyHighPass(short[] samples, int channels, double cutoffHz) {
		double dt = 1.0 / SAMPLE_RATE;
		double rc = 1.0 / (2.0 * Math.PI * cutoffHz);
		double alpha = rc / (rc + dt);
		for (int c = 0; c < channels; c++) {
			double prevOut = 0.0;
			double prevIn = samples[c];
			for (int i = c; i < samples.length; i += channels) {
				double in = samples[i];
				prevOut = alpha * (prevOut + in - prevIn);
				prevIn = in;
				samples[i] = clamp(prevOut);
			}
		}
	}

	private static void applyLowShelfBoost(short[] samples, int channels, double cutoffHz, double boostGain) {
		double dt = 1.0 / SAMPLE_RATE;
		double rc = 1.0 / (2.0 * Math.PI * cutoffHz);
		double alpha = dt / (rc + dt);
		for (int c = 0; c < channels; c++) {
			double low = 0.0;
			for (int i = c; i < samples.length; i += channels) {
				double dry = samples[i];
				low = low + alpha * (dry - low);
				samples[i] = clamp(dry + low * (boostGain - 1.0));
			}
		}
	}

	private static void applyBandPassAndClip(short[] samples, int channels, double lowHz, double highHz, double drive) {
		applyHighPass(samples, channels, lowHz);
		applyLowPass(samples, channels, highHz);
		applyWarmSaturation(samples, drive);
	}

	private static void applyDelayEcho(short[] samples, int channels, int delayFrames, double decay) {
		int delaySamples = delayFrames * channels;
		if (delaySamples <= 0 || delaySamples >= samples.length) {
			return;
		}
		for (int i = delaySamples; i < samples.length; i++) {
			double wet = samples[i] + samples[i - delaySamples] * decay;
			samples[i] = clamp(wet);
		}
	}

	private static void applyCombReverb(short[] samples, int channels, double decay, int baseDelayFrames) {
		int d1 = baseDelayFrames * channels;
		int d2 = (int) (baseDelayFrames * 1.37) * channels;
		int d3 = (int) (baseDelayFrames * 1.91) * channels;
		for (int i = 0; i < samples.length; i++) {
			double acc = samples[i] * 0.72;
			if (i >= d1) acc += samples[i - d1] * (decay * 0.45);
			if (i >= d2) acc += samples[i - d2] * (decay * 0.35);
			if (i >= d3) acc += samples[i - d3] * (decay * 0.25);
			samples[i] = clamp(acc);
		}
	}

	private static void applyBitcrush(short[] samples, int channels, int keepBits, int holdFrames) {
		int step = 1 << Math.max(1, 16 - keepBits);
		for (int c = 0; c < channels; c++) {
			short held = 0;
			int frame = 0;
			for (int i = c; i < samples.length; i += channels) {
				if (frame % holdFrames == 0) {
					held = (short) ((samples[i] / step) * step);
				}
				samples[i] = held;
				frame++;
			}
		}
	}

	private static void applyWarmSaturation(short[] samples, double drive) {
		for (int i = 0; i < samples.length; i++) {
			double norm = samples[i] / 32768.0;
			double shaped = Math.tanh(norm * drive) / Math.tanh(drive);
			samples[i] = clamp(shaped * 32767.0);
		}
	}

	private static void addDeterministicStatic(short[] samples, int amplitude) {
		int state = 0x1234567;
		for (int i = 0; i < samples.length; i++) {
			state = state * 1664525 + 1013904223;
			int noise = ((state >> 16) % (amplitude * 2 + 1)) - amplitude;
			samples[i] = clamp(samples[i] + noise);
		}
	}

	private static void addVinylCrackle(short[] samples, int channels) {
		int state = 0x517CC1B7;
		for (int i = 0; i < samples.length; i += channels) {
			state = state * 1664525 + 1013904223;
			if ((state & 0x3FF) == 0) {
				int pop = ((state >> 12) & 0x3FF) - 512;
				for (int c = 0; c < channels && i + c < samples.length; c++) {
					samples[i + c] = clamp(samples[i + c] + pop);
				}
			}
		}
	}

	private static short clamp(double value) {
		if (value > 32767.0) return 32767;
		if (value < -32768.0) return -32768;
		return (short) Math.round(value);
	}
}
