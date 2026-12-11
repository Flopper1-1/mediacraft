package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AdvancementHelper;
import com.flopper.mediacraft.core.BodycamHelper;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.ModNetworking;
import com.flopper.mediacraft.network.ServerCrossDimCameraRenderer;
import com.flopper.mediacraft.recipe.BodycamSmithingRecipe;
import com.flopper.mediacraft.registry.ModBlockEntities;
import com.flopper.mediacraft.registry.ModBlocks;
import com.flopper.mediacraft.registry.ModEntities;
import com.flopper.mediacraft.registry.ModItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MediaCraftMod implements ModInitializer {
	public static final String MOD_ID = "mediacraft";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static int advancementTickCounter = 0;

	@Override
	public void onInitialize() {
		ModDataComponents.initialize();
		ModBlocks.initialize();
		ModBlockEntities.initialize();
		ModEntities.initialize();
		ModItems.initialize();
		BodycamSmithingRecipe.initialize();
		ModNetworking.initialize();

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			MediaNetworkState state = MediaNetworkState.getServerState();
			state.loadForWorld(server.getWorldPath(LevelResource.ROOT));
			state.setOnChangeCallback(() -> ModNetworking.scheduleNetworkDirectorySync());
			ModNetworking.scheduleNetworkDirectorySync();
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			MediaNetworkState state = MediaNetworkState.getServerState();
			state.setOnChangeCallback(null);
			state.saveToDisk();
			state.clearMemory();
			ServerCrossDimCameraRenderer.clear();
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
				ModNetworking.sendNetworkDirectoryToPlayer(handler.player));

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			ModNetworking.flushScheduledNetworkSync(server);
			ServerCrossDimCameraRenderer.tick(server);

			if (++advancementTickCounter < 40) {
				return;
			}
			advancementTickCounter = 0;
			for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
				if (BodycamHelper.hasBodycamEquipped(sp)) {
					AdvancementHelper.grant(sp, "bodycam_ready");
				}
				if (BodycamHelper.hasHeadphonesEquipped(sp)) {
					AdvancementHelper.grant(sp, "total_silence");
				}
			}
		});

		LOGGER.info("MediaCraft initialized for Minecraft 26.3!");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
