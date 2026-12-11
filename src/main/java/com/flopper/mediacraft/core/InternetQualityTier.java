package com.flopper.mediacraft.core;

/**
 * Tiered wireless Internet upgrade modules for Monitors, Video Cameras, Wireless Access Points,
 * and Server blocks:
 * - No Module: Redstone wire connection required (Monitors <-> Security Cameras), no wireless streaming
 * - Copper: 40 blocks, max 3 Server devices
 * - Iron: 100 blocks, max 6 Server devices
 * - Gold: 250 blocks, max 9 Server devices
 * - Diamond: 500 blocks, max 16 Server devices + cross-dimensional streaming
 * - Netherite: 2000 blocks, max 50 Server devices + cross-dimensional streaming
 */
public enum InternetQualityTier {
	COPPER("copper", "Copper", 40, 3, false),
	IRON("iron", "Iron", 100, 6, false),
	GOLD("gold", "Gold", 250, 9, false),
	DIAMOND("diamond", "Diamond", 500, 16, true),
	NETHERITE("netherite", "Netherite", 2000, 50, true);

	private final String id;
	private final String displayName;
	private final int maxRangeBlocks;
	private final int maxServerDevices;
	private final boolean crossDimension;

	InternetQualityTier(String id, String displayName, int maxRangeBlocks, int maxServerDevices, boolean crossDimension) {
		this.id = id;
		this.displayName = displayName;
		this.maxRangeBlocks = maxRangeBlocks;
		this.maxServerDevices = maxServerDevices;
		this.crossDimension = crossDimension;
	}

	public String getId() {
		return id;
	}

	public String getDisplayName() {
		return displayName;
	}

	public int getMaxRangeBlocks() {
		return maxRangeBlocks;
	}

	public int getMaxServerDevices() {
		return maxServerDevices;
	}

	public boolean supportsCrossDimension() {
		return crossDimension;
	}

	public VideoQualityTier matchingVideoTier() {
		return VideoQualityTier.values()[ordinal()];
	}

	public AudioQualityTier matchingAudioTier() {
		return AudioQualityTier.values()[ordinal()];
	}

	public boolean matchesVideoTier(VideoQualityTier vt) {
		return vt != null && vt.ordinal() == ordinal();
	}

	public boolean matchesAudioTier(AudioQualityTier at) {
		return at != null && at.ordinal() == ordinal();
	}

	public String formatSpec() {
		return maxRangeBlocks + " blocks" + (crossDimension ? " + Cross-Dim" : "");
	}

	public static InternetQualityTier fromId(String id) {
		for (InternetQualityTier tier : values()) {
			if (tier.id.equalsIgnoreCase(id)) {
				return tier;
			}
		}
		return COPPER;
	}

	public static InternetQualityTier max(InternetQualityTier a, InternetQualityTier b) {
		if (a == null) return b;
		if (b == null) return a;
		return a.ordinal() >= b.ordinal() ? a : b;
	}
}
