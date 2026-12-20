package com.flopper.mediacraft;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import com.flopper.mediacraft.core.AdvancementHelper;
import com.flopper.mediacraft.core.BodycamHelper;
import com.flopper.mediacraft.core.JukeboxInteractionHelper;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.ModNetworking;
import com.flopper.mediacraft.network.SecurityCameraChunkManager;
import com.flopper.mediacraft.network.ServerCrossDimCameraRenderer;
import com.flopper.mediacraft.recipe.BodycamSmithingRecipe;
import com.flopper.mediacraft.registry.ModBlockEntities;
import com.flopper.mediacraft.registry.ModBlocks;
import com.flopper.mediacraft.registry.ModEntities;
import com.flopper.mediacraft.registry.ModItems;
import com.flopper.mediacraft.registry.ModSounds;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MediaCraftMod implements ModInitializer {
	public static final String MOD_ID = "mediacraft";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static final Map<UUID, Identifier> PLAYER_LAST_DIM = new ConcurrentHashMap<>();
	private static int advancementTickCounter = 0;

	@Override
	public void onInitialize() {
		ModDataComponents.initialize();
		ModSounds.initialize();
		ModBlocks.initialize();
		ModBlockEntities.initialize();
		ModEntities.initialize();
		ModItems.initialize();
		BodycamSmithingRecipe.initialize();
		ModNetworking.initialize();

		// Runs before vanilla's secondary-use item bypass so shift-right-clicking a Jukebox
		// while holding a non-block item (e.g. Portable Music Player) still opens JukeboxScreen.
		UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
			if (player.isSpectator() || !player.isShiftKeyDown()) {
				return InteractionResult.PASS;
			}
			BlockPos pos = hitResult.getBlockPos();
			BlockState state = level.getBlockState(pos);
			if (!(state.getBlock() instanceof JukeboxBlock)) {
				return InteractionResult.PASS;
			}
			boolean hasRecord = state.getValue(JukeboxBlock.HAS_RECORD);
			boolean mainIsBlock = player.getMainHandItem().getItem() instanceof BlockItem;
			if (!JukeboxInteractionHelper.shouldHandleHand(hand == InteractionHand.OFF_HAND, mainIsBlock, hasRecord)) {
				return InteractionResult.PASS;
			}
			ItemStack stack = player.getItemInHand(hand);
			if (!JukeboxInteractionHelper.shouldOpenJukeboxScreen(true, hasRecord, stack.getItem() instanceof BlockItem)) {
				return InteractionResult.PASS;
			}
			if (level.isClientSide()) {
				MediaCraftClientHooks.get().openJukeboxScreen(pos);
			}
			return InteractionResult.SUCCESS;
		});

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			PLAYER_LAST_DIM.clear();
			MediaNetworkState state = MediaNetworkState.getServerState();
			state.loadForWorld(server.getWorldPath(LevelResource.ROOT));
			state.setOnChangeCallback(() -> ModNetworking.scheduleNetworkDirectorySync());
			for (ServerBlockEntity sbe : ServerBlockEntity.getLoadedServers()) {
				if (sbe.isController()) sbe.pushToServerRegistry();
			}
			for (MonitorBlockEntity mbe : MonitorBlockEntity.getLoadedMonitors()) {
				if (mbe.isController()) mbe.pushToServerRegistry();
			}
			for (SecurityCameraBlockEntity cam : SecurityCameraBlockEntity.getLoadedCameras()) {
				cam.pushToServerRegistry();
			}
			for (WirelessAccessPointBlockEntity wap : WirelessAccessPointBlockEntity.getLoadedWaps()) {
				wap.pushToServerRegistry();
			}
			ModNetworking.scheduleNetworkDirectorySync();
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			PLAYER_LAST_DIM.clear();
			MediaNetworkState state = MediaNetworkState.getServerState();
			state.setOnChangeCallback(null);
			state.saveToDisk();
			state.clearMemory();
			SecurityCameraChunkManager.releaseAll(server);
			ServerCrossDimCameraRenderer.clear();
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			ServerPlayer sp = handler.player;
			PLAYER_LAST_DIM.put(sp.getUUID(), sp.level().dimension().identifier());
			ModNetworking.sendNetworkDirectoryToPlayer(sp);
		});

		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
				PLAYER_LAST_DIM.remove(handler.player.getUUID()));

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			ModNetworking.flushScheduledNetworkSync(server);
			ServerCrossDimCameraRenderer.tick(server);

			for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
				Identifier curDim = sp.level().dimension().identifier();
				Identifier prevDim = PLAYER_LAST_DIM.put(sp.getUUID(), curDim);
				if (prevDim != null && !prevDim.equals(curDim)) {
					ModNetworking.sendNetworkDirectoryToPlayer(sp);
				}
			}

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

		LOGGER.info("MediaCraft initialized for Minecraft 1.21.11!");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
