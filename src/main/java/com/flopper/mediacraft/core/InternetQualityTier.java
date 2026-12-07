package com.flopper.mediacraft.core;

/**
 * Tiered wireless Internet upgrade modules for Monitors connecting to Security Cameras:
 * - No Module: Redstone wire connection required
 * - Copper: 40 blocks
 * - Iron: 100 blocks
 * - Gold: 250 blocks
 * - Diamond: 500 blocks
 * - Netherite: 2000 blocks
 */
public enum InternetQualityTier {
	COPPER("copper", "Copper", 40),
	IRON("iron", "Iron", 100),
	GOLD("gold", "Gold", 250),
	DIAMOND("diamond", "Diamond", 500),
	NETHERITE("netherite", "Netherite", 2000);

	private final String id;
	private final String displayName;
	private final int maxRangeBlocks;

	InternetQualityTier(String id, String displayName, int maxRangeBlocks) {
		this.id = id;
		this.displayName = displayName;
		this.maxRangeBlocks = maxRangeBlocks;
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

	public String formatSpec() {
		return maxRangeBlocks + " blocks";
	}

	public static InternetQualityTier fromId(String id) {
		for (InternetQualityTier tier : values()) {
			if (tier.id.equalsIgnoreCase(id)) {
				return tier;
			}
		}
		return COPPER;
	}
}
