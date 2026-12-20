package com.flopper.mediacraft.core;

/**
 * Pure naming defaults shared between SecurityCameraBlockEntity, SecurityCameraScreen, and tests
 * without requiring Minecraft BlockEntity bootstrap initialization.
 */
public final class SecurityCameraHelper {
	private SecurityCameraHelper() {
	}

	public static String defaultCameraName(boolean panoramic) {
		return panoramic ? "CAM-360" : "CAM-01";
	}
}
