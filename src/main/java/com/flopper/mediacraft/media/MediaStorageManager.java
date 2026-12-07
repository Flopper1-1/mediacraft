package com.flopper.mediacraft.media;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Resolves safe, UUID-validated paths for server world storage and client local cache.
 */
public final class MediaStorageManager {
	public static final byte TYPE_PHOTO = 1;
	public static final byte TYPE_AUDIO = 2;
	public static final byte TYPE_VIDEO = 3;

	private MediaStorageManager() {
	}

	public static Path resolveMediaPath(Path baseDir, byte mediaType, UUID mediaId) {
		String subdir;
		String ext;
		switch (mediaType) {
			case TYPE_PHOTO -> {
				subdir = "photos";
				ext = ".png";
			}
			case TYPE_AUDIO -> {
				subdir = "audio";
				ext = ".mca";
			}
			case TYPE_VIDEO -> {
				subdir = "videos";
				ext = ".mcav";
			}
			default -> throw new IllegalArgumentException("Unknown mediaType: " + mediaType);
		}
		return baseDir.resolve("mediacraft").resolve(subdir).resolve(mediaId.toString() + ext);
	}

	public static boolean exists(Path baseDir, byte mediaType, UUID mediaId) {
		return Files.isRegularFile(resolveMediaPath(baseDir, mediaType, mediaId));
	}
}
