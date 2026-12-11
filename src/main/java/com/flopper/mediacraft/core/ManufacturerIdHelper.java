package com.flopper.mediacraft.core;

import java.security.SecureRandom;

/**
 * Generates and validates 12-character uppercase alphanumeric manufacturer IDs
 * ([A-Z0-9]{12}) assigned to Monitors, Security Cameras, Photo Cameras, and Video Cameras.
 */
public final class ManufacturerIdHelper {
	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
	private static final int LENGTH = 12;
	private static final SecureRandom RNG = new SecureRandom();

	private ManufacturerIdHelper() {
	}

	public static String generate() {
		StringBuilder sb = new StringBuilder(LENGTH);
		for (int i = 0; i < LENGTH; i++) {
			sb.append(ALPHABET.charAt(RNG.nextInt(ALPHABET.length())));
		}
		return sb.toString();
	}

	public static boolean isValid(String code) {
		if (code == null || code.length() != LENGTH) {
			return false;
		}
		for (int i = 0; i < LENGTH; i++) {
			char c = code.charAt(i);
			if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
				return false;
			}
		}
		return true;
	}

	public static String ensureValid(String existing) {
		return isValid(existing) ? existing : generate();
	}
}
