package com.flopper.mediacraft.core;

/**
 * Tiered video recording quality modules (Copper through Netherite).
 */
public enum VideoQualityTier {
	COPPER("copper", "Copper", 256, 144, 10),
	IRON("iron", "Iron", 854, 480, 20),
	GOLD("gold", "Gold", 1280, 720, 60),
	DIAMOND("diamond", "Diamond", 2560, 1440, 120),
	NETHERITE("netherite", "Netherite", 3840, 2160, 200);

	private final String id;
	private final String displayName;
	private final int width;
	private final int height;
	private final int fps;

	VideoQualityTier(String id, String displayName, int width, int height, int fps) {
		this.id = id;
		this.displayName = displayName;
		this.width = width;
		this.height = height;
		this.fps = fps;
	}

	public String getId() {
		return id;
	}

	public String getDisplayName() {
		return displayName;
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public int getFps() {
		return fps;
	}

	public long getFrameIntervalNanos() {
		return 1_000_000_000L / fps;
	}

	public String getResolutionLabel() {
		return height == 2160 ? "4K" : height + "p";
	}

	public String formatSpec() {
		return getResolutionLabel() + " (" + width + "x" + height + "), " + fps + "fps";
	}

	public static VideoQualityTier fromId(String id) {
		for (VideoQualityTier tier : values()) {
			if (tier.id.equalsIgnoreCase(id)) {
				return tier;
			}
		}
		return COPPER;
	}

	public static VideoQualityTier min(VideoQualityTier a, VideoQualityTier b) {
		return a.ordinal() <= b.ordinal() ? a : b;
	}
}
