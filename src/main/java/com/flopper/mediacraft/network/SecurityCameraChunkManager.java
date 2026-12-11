package com.flopper.mediacraft.network;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Reference-counted chunk force-loading manager so placed active Security Cameras
 * keep their own chunk loaded (even when players are far away or in another dimension).
 */
public final class SecurityCameraChunkManager {
	private static final Set<String> ACTIVE_CAMERAS = new HashSet<>();
	private static final Map<String, Integer> CHUNK_REF_COUNTS = new HashMap<>();

	private SecurityCameraChunkManager() {
	}

	private static String camKey(ServerLevel level, BlockPos pos) {
		return level.dimension().identifier() + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
	}

	private static String chunkKey(ServerLevel level, int cx, int cz) {
		return level.dimension().identifier() + "@" + cx + "," + cz;
	}

	public static synchronized void setCameraChunkLoaded(ServerLevel level, BlockPos pos, boolean active) {
		if (level == null || pos == null) return;
		String cKey = camKey(level, pos);
		int cx = pos.getX() >> 4;
		int cz = pos.getZ() >> 4;
		String chKey = chunkKey(level, cx, cz);

		if (active) {
			if (ACTIVE_CAMERAS.add(cKey)) {
				int prev = CHUNK_REF_COUNTS.getOrDefault(chKey, 0);
				CHUNK_REF_COUNTS.put(chKey, prev + 1);
				if (prev == 0) {
					level.setChunkForced(cx, cz, true);
				}
			}
		} else {
			if (ACTIVE_CAMERAS.remove(cKey)) {
				int prev = CHUNK_REF_COUNTS.getOrDefault(chKey, 0);
				if (prev <= 1) {
					CHUNK_REF_COUNTS.remove(chKey);
					level.setChunkForced(cx, cz, false);
				} else {
					CHUNK_REF_COUNTS.put(chKey, prev - 1);
				}
			}
		}
	}

	public static synchronized void clearMemory() {
		ACTIVE_CAMERAS.clear();
		CHUNK_REF_COUNTS.clear();
	}

	public static synchronized void releaseAll(MinecraftServer server) {
		ACTIVE_CAMERAS.clear();
		CHUNK_REF_COUNTS.clear();
	}
}
