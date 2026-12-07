package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.media.AudioFilterProcessor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AudioFilterProcessorTest {
	@Test
	void allAudioFiltersProcessStereoWithoutCorruption() {
		short[] pcm = new short[4800 * 2];
		for (int i = 0; i < 4800; i++) {
			short s = (short) (Math.sin(2.0 * Math.PI * 300.0 * i / 48000.0) * 12000);
			pcm[i * 2] = s;
			pcm[i * 2 + 1] = (short) (s / 2);
		}

		for (AudioFilter filter : AudioFilter.values()) {
			short[] out = AudioFilterProcessor.process(pcm, 2, filter);
			assertEquals(pcm.length, out.length);
			long absSum = 0;
			for (short v : out) {
				absSum += Math.abs(v);
			}
			assertTrue(absSum > 0, "Filter " + filter + " produced completely silent output");
		}
	}
}
