package com.flopper.mediacraft.core;

/**
 * Video editing filters unlocked by Diamond (tier 1) and Netherite (tier 2) Audio Modules.
 */
public enum VideoFilter {
	NONE("none", "None", 0),
	// Tier 1: Diamond Audio Module
	GRAYSCALE("grayscale", "Grayscale", 1),
	SEPIA("sepia", "Sepia", 1),
	INVERT("invert", "Invert", 1),
	VIGNETTE("vignette", "Vignette", 1),
	HIGH_CONTRAST("high_contrast", "High Contrast", 1),
	WARM_TONE("warm_tone", "Warm Tone", 1),
	COOL_TONE("cool_tone", "Cool Tone", 1),
	// Tier 2: Netherite Audio Module
	VHS_SCANLINES("vhs_scanlines", "VHS Scanlines", 2),
	PIXELATE("pixelate", "Pixelate", 2),
	CHROMATIC_ABERRATION("chromatic_aberration", "Chromatic Shift", 2),
	FILM_GRAIN("film_grain", "Film Grain", 2),
	NIGHT_VISION("night_vision", "Night Vision", 2),
	THERMAL("thermal", "Thermal", 2),
	POSTERIZE("posterize", "Posterize", 2);

	private final String id;
	private final String displayName;
	private final int requiredTier;

	VideoFilter(String id, String displayName, int requiredTier) {
		this.id = id;
		this.displayName = displayName;
		this.requiredTier = requiredTier;
	}

	public String getId() {
		return id;
	}

	public String getDisplayName() {
		return displayName;
	}

	public int getRequiredTier() {
		return requiredTier;
	}

	public static VideoFilter fromId(String id) {
		for (VideoFilter f : values()) {
			if (f.id.equalsIgnoreCase(id)) {
				return f;
			}
		}
		return NONE;
	}
}
