package com.flopper.mediacraft.core;

import com.flopper.mediacraft.MediaCraftMod;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Helper for awarding data-driven MediaCraft advancements from server-side actions.
 */
public final class AdvancementHelper {
	private AdvancementHelper() {
	}

	public static void grant(ServerPlayer player, String advancementName) {
		if (player == null || player.level() == null) {
			return;
		}
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		AdvancementHolder holder = server.getAdvancements().get(MediaCraftMod.id(advancementName));
		if (holder == null) {
			return;
		}
		AdvancementProgress progress = player.getAdvancements().getOrStartProgress(holder);
		if (!progress.isDone()) {
			for (String criterion : progress.getRemainingCriteria()) {
				player.getAdvancements().award(holder, criterion);
			}
		}
	}
}
