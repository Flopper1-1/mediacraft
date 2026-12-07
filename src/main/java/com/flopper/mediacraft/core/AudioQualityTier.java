package com.flopper.mediacraft.core;

/**
 * Tiered audio recording/writing quality modules (Copper through Netherite).
 * Applies when writing/recording audio onto an empty custom disk or recording video audio.
 * Portable music player playback never limits quality.
 */
public enum AudioQualityTier {
	COPPER("copper", "Copper", 16_000, 1, 0),
	IRON("iron", "Iron", 32_000, 1, 0),
	GOLD("gold", "Gold", 96_000, 2, 0),
	DIAMOND("diamond", "Diamond", 128_000, 2, 1),
	NETHERITE("netherite", "Netherite", 256_000, 2, 2);

	private final String id;
	private final String displayName;
	private final int bitrateBps;
	private final int channels;
	private final int filterTier;

	AudioQualityTier(String id, String displayName, int bitrateBps, int channels, int filterTier) {
		this.id = id;
		this.displayName = displayName;
		this.bitrateBps = bitrateBps;
		this.channels = channels;
		this.filterTier = filterTier;
	}

	public String getId() {
		return id;
	}

	public String getDisplayName() {
		return displayName;
	}

	public int getBitrateBps() {
		return bitrateBps;
	}

	public int getBitrateKbps() {
		return bitrateBps / 1000;
	}

	public int getChannels() {
		return channels;
	}

	public boolean isStereo() {
		return channels == 2;
	}

	public int getFilterTier() {
		return filterTier;
	}

	public boolean canUseVideoFilter(VideoFilter filter) {
		return filter != null && filter.getRequiredTier() <= filterTier;
	}

	public boolean canUseAudioFilter(AudioFilter filter) {
		return filter != null && filter.getRequiredTier() <= filterTier;
	}

	public boolean canUseColorSliders() {
		return filterTier >= 2;
	}

	public String formatSpec() {
		return getBitrateKbps() + "kbps, " + (isStereo() ? "Stereo" : "Mono");
	}

	public static AudioQualityTier fromId(String id) {
		for (AudioQualityTier tier : values()) {
			if (tier.id.equalsIgnoreCase(id)) {
				return tier;
			}
		}
		return COPPER;
	}

	public static AudioQualityTier min(AudioQualityTier a, AudioQualityTier b) {
		return a.ordinal() <= b.ordinal() ? a : b;
	}
}
