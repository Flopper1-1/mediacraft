package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.PhotoResolution;
import com.flopper.mediacraft.core.VideoFilter;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.media.OpusAudioCodec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QualityTierSpecTest {
	@Test
	void audioTiersMatchExactSpec() {
		assertEquals(16_000, AudioQualityTier.COPPER.getBitrateBps());
		assertEquals(1, AudioQualityTier.COPPER.getChannels());
		assertEquals(0, AudioQualityTier.COPPER.getFilterTier());

		assertEquals(32_000, AudioQualityTier.IRON.getBitrateBps());
		assertEquals(1, AudioQualityTier.IRON.getChannels());
		assertEquals(0, AudioQualityTier.IRON.getFilterTier());

		assertEquals(96_000, AudioQualityTier.GOLD.getBitrateBps());
		assertEquals(2, AudioQualityTier.GOLD.getChannels());
		assertEquals(0, AudioQualityTier.GOLD.getFilterTier());

		assertEquals(128_000, AudioQualityTier.DIAMOND.getBitrateBps());
		assertEquals(2, AudioQualityTier.DIAMOND.getChannels());
		assertEquals(1, AudioQualityTier.DIAMOND.getFilterTier());

		assertEquals(256_000, AudioQualityTier.NETHERITE.getBitrateBps());
		assertEquals(2, AudioQualityTier.NETHERITE.getChannels());
		assertEquals(2, AudioQualityTier.NETHERITE.getFilterTier());
	}

	@Test
	void videoTiersMatchExactSpec() {
		assertEquals(256, VideoQualityTier.COPPER.getWidth());
		assertEquals(144, VideoQualityTier.COPPER.getHeight());
		assertEquals(10, VideoQualityTier.COPPER.getFps());

		assertEquals(854, VideoQualityTier.IRON.getWidth());
		assertEquals(480, VideoQualityTier.IRON.getHeight());
		assertEquals(20, VideoQualityTier.IRON.getFps());

		assertEquals(1280, VideoQualityTier.GOLD.getWidth());
		assertEquals(720, VideoQualityTier.GOLD.getHeight());
		assertEquals(60, VideoQualityTier.GOLD.getFps());

		assertEquals(2560, VideoQualityTier.DIAMOND.getWidth());
		assertEquals(1440, VideoQualityTier.DIAMOND.getHeight());
		assertEquals(120, VideoQualityTier.DIAMOND.getFps());

		assertEquals(3840, VideoQualityTier.NETHERITE.getWidth());
		assertEquals(2160, VideoQualityTier.NETHERITE.getHeight());
		assertEquals(200, VideoQualityTier.NETHERITE.getFps());
	}

	@Test
	void filterUnlocksFollowDiamondAndNetheriteAudioRules() {
		assertFalse(AudioQualityTier.GOLD.canUseVideoFilter(VideoFilter.GRAYSCALE));
		assertFalse(AudioQualityTier.GOLD.canUseAudioFilter(AudioFilter.ECHO));

		assertTrue(AudioQualityTier.DIAMOND.canUseVideoFilter(VideoFilter.GRAYSCALE));
		assertTrue(AudioQualityTier.DIAMOND.canUseAudioFilter(AudioFilter.ECHO));
		assertFalse(AudioQualityTier.DIAMOND.canUseVideoFilter(VideoFilter.VHS_SCANLINES));
		assertFalse(AudioQualityTier.DIAMOND.canUseAudioFilter(AudioFilter.CATHEDRAL_REVERB));
		assertFalse(AudioQualityTier.DIAMOND.canUseColorSliders());

		assertTrue(AudioQualityTier.NETHERITE.canUseVideoFilter(VideoFilter.VHS_SCANLINES));
		assertTrue(AudioQualityTier.NETHERITE.canUseAudioFilter(AudioFilter.CATHEDRAL_REVERB));
		assertTrue(AudioQualityTier.NETHERITE.canUseColorSliders());
	}

	@Test
	void photoResolutionsToggleBetween480pAnd720p() {
		assertEquals(PhotoResolution.P720, PhotoResolution.P480.next());
		assertEquals(PhotoResolution.P480, PhotoResolution.P720.next());
		assertEquals(854, PhotoResolution.P480.getWidth());
		assertEquals(480, PhotoResolution.P480.getHeight());
		assertEquals(1280, PhotoResolution.P720.getWidth());
		assertEquals(720, PhotoResolution.P720.getHeight());
	}

	@Test
	void maxAudioDurationIsExactly20Minutes() {
		assertEquals(20L * 60L * 1000L, OpusAudioCodec.MAX_DURATION_MS);
	}
}
