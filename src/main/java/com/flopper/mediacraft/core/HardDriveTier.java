package com.flopper.mediacraft.core;

/**
 * Tiered Server Hard Drive modules allowing connected Video Cameras and Monitors to record
 * and play/surf videos on Server storage without needing a Flash Drive:
 * - Copper: 5 max minutes (+1 min per adjacent/wired linked Server)
 * - Iron: 10 max minutes (+2 min per linked Server)
 * - Gold: 20 max minutes (+5 min per linked Server)
 * - Diamond: 80 max minutes (+20 min per linked Server)
 * - Netherite: 160 max minutes (+55 min per linked Server)
 */
public enum HardDriveTier {
	COPPER("copper", "Copper", 5, 1),
	IRON("iron", "Iron", 10, 2),
	GOLD("gold", "Gold", 20, 5),
	DIAMOND("diamond", "Diamond", 80, 20),
	NETHERITE("netherite", "Netherite", 160, 55);

	private final String id;
	private final String displayName;
	private final int baseMinutes;
	private final int bonusMinutesPerServer;

	HardDriveTier(String id, String displayName, int baseMinutes, int bonusMinutesPerServer) {
		this.id = id;
		this.displayName = displayName;
		this.baseMinutes = baseMinutes;
		this.bonusMinutesPerServer = bonusMinutesPerServer;
	}

	public String getId() {
		return id;
	}

	public String getDisplayName() {
		return displayName;
	}

	public int getBaseMinutes() {
		return baseMinutes;
	}

	public int getBonusMinutesPerServer() {
		return bonusMinutesPerServer;
	}

	public int getMaxMinutes(int linkedServerCount) {
		int extra = Math.max(0, linkedServerCount - 1);
		return baseMinutes + extra * bonusMinutesPerServer;
	}

	public long getMaxDurationMs(int linkedServerCount) {
		return getMaxMinutes(linkedServerCount) * 60_000L;
	}

	public String formatSpec() {
		return baseMinutes + "m max (+" + bonusMinutesPerServer + "m/srv)";
	}

	public static HardDriveTier fromId(String id) {
		if (id == null) return COPPER;
		for (HardDriveTier tier : values()) {
			if (tier.id.equalsIgnoreCase(id)) {
				return tier;
			}
		}
		return COPPER;
	}
}
