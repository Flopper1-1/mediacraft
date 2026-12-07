package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.media.OpusAudioCodec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OpusAudioCodecTest {
	private static short[] generateStereoSine(int durationMs) {
		int frames = (OpusAudioCodec.SAMPLE_RATE * durationMs) / 1000;
		short[] pcm = new short[frames * 2];
		for (int i = 0; i < frames; i++) {
			double t = i / (double) OpusAudioCodec.SAMPLE_RATE;
			pcm[i * 2] = (short) (Math.sin(2.0 * Math.PI * 440.0 * t) * 14000);
			pcm[i * 2 + 1] = (short) (Math.sin(2.0 * Math.PI * 660.0 * t) * 12000);
		}
		return pcm;
	}

	@Test
	void roundTripAllFiveAudioTiers() throws Exception {
		short[] input = generateStereoSine(200);
		for (AudioQualityTier tier : AudioQualityTier.values()) {
			List<byte[]> packets = OpusAudioCodec.encodePcm(input, 2, tier, OpusAudioCodec.MAX_DURATION_MS);
			assertEquals(10, packets.size(), "200ms should encode into 10x 20ms Opus frames");
			short[] decoded = OpusAudioCodec.decodePackets(packets, tier.getChannels());
			assertEquals(10 * OpusAudioCodec.FRAME_SIZE * tier.getChannels(), decoded.length);

			long energy = 0;
			for (short s : decoded) {
				energy += Math.abs(s);
			}
			assertTrue(energy > 0, "Decoded audio must be non-silent for tier " + tier);
		}
	}

	@Test
	void enforcesMaxDurationClamp() throws Exception {
		short[] input = generateStereoSine(500);
		List<byte[]> packets = OpusAudioCodec.encodePcm(input, 2, AudioQualityTier.GOLD, 100);
		assertEquals(5, packets.size(), "100ms clamp must produce exactly 5 frames");
		assertEquals(100L, OpusAudioCodec.computeDurationMs(packets.size()));
	}

	@Test
	void previewAudioLimitPreservesLengthAndDegradesCleanly() throws Exception {
		short[] input = generateStereoSine(200);
		short[] limited = OpusAudioCodec.applyPreviewAudioLimit(
				input, 2, AudioQualityTier.NETHERITE, AudioQualityTier.COPPER
		);
		assertEquals(input.length, limited.length);
		// Verify stereo channels were mono-collapsed under Copper preview limit
		for (int i = 0; i < limited.length; i += 2) {
			assertEquals(limited[i], limited[i + 1]);
		}
	}
}
