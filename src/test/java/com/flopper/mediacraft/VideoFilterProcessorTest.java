package com.flopper.mediacraft;

import com.flopper.mediacraft.core.VideoFilter;
import com.flopper.mediacraft.media.VideoFilterProcessor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VideoFilterProcessorTest {
	@Test
	void allVideoFiltersAndSlidersProduceValidArgbFrames() {
		int w = 64;
		int h = 36;
		int[] frame = new int[w * h];
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int r = (x * 4) & 0xFF;
				int g = (y * 6) & 0xFF;
				int b = ((x + y) * 3) & 0xFF;
				frame[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
			}
		}

		for (VideoFilter filter : VideoFilter.values()) {
			int[] out = VideoFilterProcessor.apply(frame, w, h, filter, 0.1f, 1.2f, 1.1f, true, 3);
			assertEquals(frame.length, out.length);
			for (int px : out) {
				assertEquals(0xFF000000, px & 0xFF000000, "Alpha channel corrupted by filter " + filter);
			}
		}
	}
}
