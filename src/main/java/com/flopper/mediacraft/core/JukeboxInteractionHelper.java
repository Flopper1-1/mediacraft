package com.flopper.mediacraft.core;

/**
 * Pure interaction rules for opening the Jukebox control screen when sneaking.
 */
public final class JukeboxInteractionHelper {
	private JukeboxInteractionHelper() {
	}

	/**
	 * Returns true when a sneaking right-click on a Jukebox should open JukeboxScreen
	 * rather than letting vanilla perform a secondary item use or block placement.
	 */
	public static boolean shouldOpenJukeboxScreen(boolean shiftDown, boolean hasRecord, boolean holdingBlockItem) {
		return shiftDown && (hasRecord || !holdingBlockItem);
	}

	/**
	 * Prevents an empty off-hand from intercepting a sneaking block-placement attempt
	 * made with a BlockItem in the main hand against an empty Jukebox.
	 */
	public static boolean shouldHandleHand(boolean isOffHand, boolean mainHandIsBlockItem, boolean hasRecord) {
		return !(isOffHand && mainHandIsBlockItem && !hasRecord);
	}
}
