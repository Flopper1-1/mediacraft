package com.flopper.mediacraft.core;

/**
 * Audio filters unlocked by Diamond (tier 1) and Netherite (tier 2) Audio Modules.
 */
public enum AudioFilter {
	NONE("none", "None", 0),
	// Tier 1: Diamond Audio Module
	BASS_BOOST("bass_boost", "Bass Boost", 1),
	ECHO("echo", "Echo", 1),
	TELEPHONE("telephone", "Telephone", 1),
	REVERB("reverb", "Reverb", 1),
	// Tier 2: Netherite Audio Module
	CATHEDRAL_REVERB("cathedral_reverb", "Cathedral Reverb", 2),
	RADIO_STATIC("radio_static", "Radio Static", 2),
	UNDERWATER("underwater", "Underwater", 2),
	BITCRUSH("bitcrush", "Bitcrush", 2),
	HIGH_PASS("high_pass", "High-Pass Clarity", 2),
	WARM_VINYL("warm_vinyl", "Warm Vinyl", 2);

	private final String id;
	private final String displayName;
	private final int requiredTier;

	AudioFilter(String id, String displayName, int requiredTier) {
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

	public static AudioFilter fromId(String id) {
		for (AudioFilter f : values()) {
			if (f.id.equalsIgnoreCase(id)) {
				return f;
			}
		}
		return NONE;
	}
}
