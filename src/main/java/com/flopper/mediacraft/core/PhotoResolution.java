package com.flopper.mediacraft.core;

/**
 * Free still-photo camera resolutions (no upgrade module required).
 */
public enum PhotoResolution {
	P480("480p", 854, 480),
	P720("720p", 1280, 720);

	private final String id;
	private final int width;
	private final int height;

	PhotoResolution(String id, int width, int height) {
		this.id = id;
		this.width = width;
		this.height = height;
	}

	public String getId() {
		return id;
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public PhotoResolution next() {
		return this == P480 ? P720 : P480;
	}

	public static PhotoResolution fromId(String id) {
		for (PhotoResolution res : values()) {
			if (res.id.equalsIgnoreCase(id)) {
				return res;
			}
		}
		return P720;
	}
}
