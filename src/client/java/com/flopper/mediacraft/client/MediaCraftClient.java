package com.flopper.mediacraft.client;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.audio.ServerFanSoundManager;
import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.audio.StreamingOpenAlPlayer;
import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.client.hud.MediaHudOverlay;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.live.LiveStreamClientCache;
import com.flopper.mediacraft.client.live.MonitorVideoPlaybackManager;
import com.flopper.mediacraft.client.live.SecurityCameraRecorder;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.client.media.ClientMediaPrefetcher;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.client.render.MonitorBlockEntityRenderer;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.client.render.PhotoFrameEntityRenderer;
import com.flopper.mediacraft.client.screen.JukeboxScreen;
import com.flopper.mediacraft.client.screen.MonitorScreen;
import com.flopper.mediacraft.client.screen.PhotoCameraScreen;
import com.flopper.mediacraft.client.screen.PhotoViewerScreen;
import com.flopper.mediacraft.client.screen.PortableMusicPlayerScreen;
import com.flopper.mediacraft.client.screen.SecurityCameraScreen;
import com.flopper.mediacraft.client.screen.ServerScreen;
import com.flopper.mediacraft.client.screen.VideoCameraScreen;
import com.flopper.mediacraft.client.screen.WirelessAccessPointScreen;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlayerData;
import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import com.flopper.mediacraft.core.ModDataComponents.VideoCameraData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.media.AudioFileImporter;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.network.ModNetworking;
import com.flopper.mediacraft.network.ModNetworking.MusicPlayerActionC2SPayload;
import com.flopper.mediacraft.registry.ModBlockEntities;
import com.flopper.mediacraft.registry.ModEntities;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.BufferUtils;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MediaCraftClient implements ClientModInitializer {
	private static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category.register(MediaCraftMod.id("controls"));
	private static KeyMapping recordToggleKey;
	private static KeyMapping snapPhotoKey;

	private static final Map<UUID, Runnable> PENDING_PLAYBACK_CALLBACKS = new ConcurrentHashMap<>();

	private static volatile BlockPos activeJukeboxPos = null;
	private static volatile UUID activeJukeboxMediaId = null;
	private static volatile AudioQualityTier activeJukeboxTier = AudioQualityTier.COPPER;

	@Override
	public void onInitializeClient() {
		registerOggDecoder();
		registerClientHooks();
		registerNetworking();

		EntityRendererProvider<com.flopper.mediacraft.entity.PhotoFrameEntity> photoRenderer =
				PhotoFrameEntityRenderer::new;
		Registry.register(
				BuiltInClientRegistries.ENTITY_RENDERER,
				Objects.requireNonNull(BuiltInRegistries.ENTITY_TYPE.getKey(ModEntities.PHOTO_FRAME)),
				photoRenderer
		);
		BlockEntityRendererProvider<com.flopper.mediacraft.block.MonitorBlockEntity, MonitorBlockEntityRenderer.MonitorRenderState> monitorRenderer =
				MonitorBlockEntityRenderer::new;
		Registry.register(
				BuiltInClientRegistries.BLOCK_ENTITY_RENDERER,
				Objects.requireNonNull(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(ModBlockEntities.MONITOR)),
				monitorRenderer
		);
		HudElementRegistry.addLast(MediaCraftMod.id("hud_overlay"), new MediaHudOverlay());

		ItemTooltipCallback.EVENT.register((stack, ctx, type, lines) -> {
			if (Boolean.TRUE.equals(stack.get(ModDataComponents.BODYCAM_ATTACHED))) {
				lines.add(Component.literal("Bodycam Trim Installed (Hands-free Video)")
						.withStyle(ChatFormatting.LIGHT_PURPLE));
			}
		});

		recordToggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.mediacraft.record_toggle",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_V,
				KEY_CATEGORY
		));

		snapPhotoKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.mediacraft.snap_photo",
				InputConstants.Type.KEYBOARD,
				InputConstants.KEY_P,
				KEY_CATEGORY
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			StreamingOpenAlPlayer.getInstance().tick();
			ServerFanSoundManager.tick();
			ClientMediaPrefetcher.tick();
			SecurityCameraRecorder.tick();
			MonitorVideoPlaybackManager.tick();

			for (UUID id : PENDING_PLAYBACK_CALLBACKS.keySet()) {
				if (ClientMediaCache.hasLocal(MediaStorageManager.TYPE_AUDIO, id)) {
					Runnable cb = PENDING_PLAYBACK_CALLBACKS.remove(id);
					if (cb != null) cb.run();
				}
			}

			while (recordToggleKey.consumeClick()) {
				if (client.player != null) {
					ItemStack main = client.player.getMainHandItem();
					if (main.getItem() instanceof VideoCameraItem) {
						MediaCraftClientHooks.get().toggleVideoRecording(InteractionHand.MAIN_HAND);
					} else if (client.player.getOffhandItem().getItem() instanceof VideoCameraItem) {
						MediaCraftClientHooks.get().toggleVideoRecording(InteractionHand.OFF_HAND);
					}
				}
			}

			while (snapPhotoKey.consumeClick()) {
				if (client.player != null) {
					InteractionHand hand = InteractionHand.MAIN_HAND;
					ItemStack held = client.player.getMainHandItem();
					if (!(held.getItem() instanceof PhotoCameraItem) && !(held.getItem() instanceof VideoCameraItem)) {
						held = client.player.getOffhandItem();
						hand = InteractionHand.OFF_HAND;
					}
					if (held.getItem() instanceof PhotoCameraItem) {
						Optional<VideoQualityTier> vt = PhotoCameraItem.getVideoTier(held);
						if (vt.isEmpty()) {
							client.player.sendOverlayMessage(Component.literal("Insert a Video Upgrade Module first!")
									.withStyle(ChatFormatting.RED));
						} else {
							MediaCraftClientHooks.get().triggerPhotoCapture(hand, vt.get(),
									PhotoCameraItem.getData(held).optMaxHeight());
						}
					} else if (held.getItem() instanceof VideoCameraItem) {
						Optional<VideoQualityTier> vt = VideoCameraItem.getVideoTier(held);
						if (vt.isEmpty()) {
							client.player.sendOverlayMessage(Component.literal("Insert a Video Upgrade Module first!")
									.withStyle(ChatFormatting.RED));
						} else {
							MediaCraftClientHooks.get().triggerPhotoCapture(hand, vt.get(),
									VideoCameraItem.getData(held).optMaxHeight());
						}
					}
				}
			}
		});

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			if (ShaderFramebufferCapture.getInstance().isVideoRecording()) {
				ShaderFramebufferCapture.getInstance().stopVideoRecording();
			}
			StreamingOpenAlPlayer.getInstance().stopAll();
			ServerFanSoundManager.clear();
			SecurityCameraRecorder.stopAll();
			MonitorVideoPlaybackManager.clearAll();
			LiveSecurityCameraRenderer.clear();
			LiveStreamClientCache.clear();
			ClientNetworkDirectory.clear();
			ClientMediaCache.clearTextureCache();
			ClientMediaPrefetcher.clear();
			PENDING_PLAYBACK_CALLBACKS.clear();
		});
	}

	private static void registerOggDecoder() {
		AudioFileImporter.registerOggDecoder(oggBytes -> {
			ByteBuffer nativeBuf = BufferUtils.createByteBuffer(oggBytes.length);
			nativeBuf.put(oggBytes).flip();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				IntBuffer channelsBuf = stack.mallocInt(1);
				IntBuffer rateBuf = stack.mallocInt(1);
				ShortBuffer decoded = STBVorbis.stb_vorbis_decode_memory(nativeBuf, channelsBuf, rateBuf);
				if (decoded == null) {
					throw new IOException("STBVorbis failed to decode OGG audio");
				}
				int ch = Math.min(2, Math.max(1, channelsBuf.get(0)));
				int rate = rateBuf.get(0);
				short[] samples = new short[decoded.remaining()];
				decoded.get(samples);
				return new AudioFileImporter.DecodedPcm(samples, rate, ch);
			}
		});
	}

	private static void registerClientHooks() {
		MediaCraftClientHooks.register(new MediaCraftClientHooks() {
			@Override
			public void openMusicPlayerScreen(InteractionHand hand) {
				Minecraft.getInstance().gui.setScreen(new PortableMusicPlayerScreen(hand));
			}

			@Override
			public void togglePortablePlayerPlayback(InteractionHand hand) {
				Minecraft mc = Minecraft.getInstance();
				if (mc.player == null) return;
				ItemStack dev = mc.player.getItemInHand(hand);
				MusicPlayerData data = PortableMusicPlayerItem.getData(dev);
				ClientPlayNetworking.send(new MusicPlayerActionC2SPayload(
						hand.ordinal(), MusicPlayerActionC2SPayload.ACTION_SET_PLAY, -1,
						!data.playing(), data.looping(), data.volume(), ""
				));
			}

			@Override
			public void triggerPhotoCapture(InteractionHand hand, VideoQualityTier tier, int optMaxHeight) {
				ShaderFramebufferCapture.getInstance().requestPhoto(tier, optMaxHeight);
			}

			@Override
			public void openPhotoCameraScreen(InteractionHand hand) {
				Minecraft.getInstance().gui.setScreen(new PhotoCameraScreen(hand));
			}

			@Override
			public void openPhotoViewerScreen(PrintedPhotoData data) {
				Minecraft.getInstance().gui.setScreen(new PhotoViewerScreen(data));
			}

			@Override
			public void openVideoCameraScreen(InteractionHand hand) {
				Minecraft.getInstance().gui.setScreen(new VideoCameraScreen(hand));
			}

			@Override
			public void openJukeboxScreen(BlockPos pos) {
				Minecraft.getInstance().gui.setScreen(new JukeboxScreen(pos));
			}

			@Override
			public void openSecurityCameraScreen(BlockPos pos) {
				Minecraft.getInstance().gui.setScreen(new SecurityCameraScreen(pos));
			}

			@Override
			public void openMonitorScreen(BlockPos pos) {
				Minecraft.getInstance().gui.setScreen(new MonitorScreen(pos));
			}

			@Override
			public void openServerScreen(BlockPos pos) {
				Minecraft.getInstance().gui.setScreen(new ServerScreen(pos));
			}

			@Override
			public void openWapScreen(BlockPos pos) {
				Minecraft.getInstance().gui.setScreen(new WirelessAccessPointScreen(pos));
			}

			@Override
			public WirelessNetworkGraph.EffectiveConnection resolveClientMonitorConnection(
					BlockPos monPos, String monDim, Optional<InternetQualityTier> localTier,
					Optional<UUID> serverId, UUID monDevId, BlockPos targetPos, String targetDim
			) {
				var mbe = Minecraft.getInstance().level != null
						&& Minecraft.getInstance().level.getBlockEntity(monPos) instanceof com.flopper.mediacraft.block.MonitorBlockEntity m
						? m : null;
				if (mbe != null) {
					return ClientNetworkDirectory.resolveMonitorConnection(mbe, targetPos, targetDim);
				}
				return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
			}

			@Override
			public WirelessNetworkGraph.EffectiveConnection inspectClientMonitorCoverage(
					BlockPos monPos, String monDim, Optional<InternetQualityTier> localTier,
					Optional<UUID> serverId, UUID monDevId
			) {
				var mbe = Minecraft.getInstance().level != null
						&& Minecraft.getInstance().level.getBlockEntity(monPos) instanceof com.flopper.mediacraft.block.MonitorBlockEntity m
						? m : null;
				if (mbe != null) {
					return ClientNetworkDirectory.inspectMonitorCoverage(mbe);
				}
				return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
			}

			@Override
			public Optional<VideoQualityTier> resolveClientServerVideoTier(ItemStack stack) {
				return ClientNetworkDirectory.resolveForHeldItem(stack).videoTier();
			}

			@Override
			public Optional<AudioQualityTier> resolveClientServerAudioTier(ItemStack stack) {
				return ClientNetworkDirectory.resolveForHeldItem(stack).audioTier();
			}

			@Override
			public Optional<InternetQualityTier> resolveClientServerInternetTier(ItemStack stack) {
				return ClientNetworkDirectory.resolveForHeldItem(stack).internetTier();
			}

			@Override
			public void toggleVideoRecording(InteractionHand hand) {
				Minecraft mc = Minecraft.getInstance();
				if (mc.player == null) return;
				ShaderFramebufferCapture cap = ShaderFramebufferCapture.getInstance();
				if (cap.isVideoRecording()) {
					cap.stopVideoRecording();
					return;
				}
				ItemStack cam = mc.player.getItemInHand(hand);
				var link = com.flopper.mediacraft.item.DeviceSlotHelper.readLinkData(cam);
				Optional<VideoQualityTier> vTier = VideoCameraItem.getVideoTier(cam);
				if (vTier.isEmpty()) {
					String err = link.linkedServerId().isPresent()
							? "Cannot record via Server: " + ClientNetworkDirectory.resolveForHeldItem(cam).reason()
							: "Insert a Video Upgrade Module or connect to a Server with a Video Module!";
					mc.player.sendOverlayMessage(Component.literal(err).withStyle(ChatFormatting.RED));
					return;
				}
				long remainingMs;
				Optional<UUID> targetServerId = Optional.empty();
				if (link.useServerStorage()) {
					if (link.linkedServerId().isEmpty()) {
						mc.player.sendOverlayMessage(Component.literal("Link a Server to record to Server Storage!")
								.withStyle(ChatFormatting.RED));
						return;
					}
					var resolved = ClientNetworkDirectory.resolveForHeldItem(cam);
					var srvEntry = ClientNetworkDirectory.getServer(link.linkedServerId().get());
					if (!resolved.connected() || srvEntry == null) {
						mc.player.sendOverlayMessage(Component.literal("Server unreachable: " + resolved.reason())
								.withStyle(ChatFormatting.RED));
						return;
					}
					if (srvEntry.hardDriveTier() == null) {
						mc.player.sendOverlayMessage(Component.literal("Connected Server has no Hard Drive Module!")
								.withStyle(ChatFormatting.RED));
						return;
					}
					long srvMax = srvEntry.maxStorageDurationMs();
					long srvRemaining = srvEntry.remainingStorageDurationMs();
					if (srvRemaining <= 0L && !srvEntry.autoDeleteOldest) {
						mc.player.sendOverlayMessage(Component.literal("Server Hard Drive is full (Auto-Delete OFF)!")
								.withStyle(ChatFormatting.RED));
						return;
					}
					remainingMs = srvEntry.autoDeleteOldest ? Math.min(McavAsyncWriter.MAX_VIDEO_DURATION_MS, Math.max(1000L, srvMax)) : srvRemaining;
					targetServerId = link.linkedServerId();
				} else {
					ItemStack drive = VideoCameraItem.getFlashDrive(cam);
					if (drive.isEmpty()) {
						mc.player.sendOverlayMessage(
								Component.literal("Insert a Flash Drive or switch to Server Storage!")
										.withStyle(ChatFormatting.RED)
						);
						return;
					}
					remainingMs = FlashDriveItem.getData(drive).remainingDurationMs();
					if (remainingMs <= 0L) {
						mc.player.sendOverlayMessage(
								Component.literal("Inserted Flash Drive is full (20:00 total limit)!")
										.withStyle(ChatFormatting.RED)
						);
						return;
					}
				}
				VideoCameraData camData = VideoCameraItem.getData(cam);
				cap.startVideoRecording(
						hand,
						vTier.get(),
						VideoCameraItem.getAudioTier(cam).orElse(null),
						camData.optMaxHeight(),
						camData.optMaxFps(),
						camData.optAudioKbps(),
						remainingMs,
						targetServerId
				);
			}
		});
	}

	private static void registerNetworking() {
		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.MediaDownloadChunkS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> ClientMediaCache.onDownloadChunk(payload));
		});

		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.PortableAudioStateS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> {
				String key = "player:" + payload.playerEntityId();
				if (!payload.playing()) {
					StreamingOpenAlPlayer.getInstance().stop(key);
					StreamingOpenAlPlayer.getInstance().stopVanillaOnPlayer(payload.playerEntityId());
					return;
				}
				if (payload.vanillaSoundId().isPresent()) {
					StreamingOpenAlPlayer.getInstance().playVanillaDiscOnPlayer(
							payload.playerEntityId(),
							payload.vanillaSoundId().get(),
							payload.volume(),
							!payload.playlistMode() && payload.looping()
					);
					return;
				}
				if (payload.mediaId().isPresent()) {
					UUID id = payload.mediaId().get();
					Runnable onFinished = null;
					Minecraft mc = Minecraft.getInstance();
					if (payload.playlistMode() && mc.player != null && mc.player.getId() == payload.playerEntityId()) {
						onFinished = () -> {
							Minecraft m = Minecraft.getInstance();
							if (m.player == null || m.getConnection() == null) return;
							int handOrd = (m.player.getOffhandItem().getItem() instanceof PortableMusicPlayerItem
									&& !(m.player.getMainHandItem().getItem() instanceof PortableMusicPlayerItem)) ? 1 : 0;
							ClientPlayNetworking.send(new MusicPlayerActionC2SPayload(
									handOrd, MusicPlayerActionC2SPayload.ACTION_PLAYLIST_NEXT,
									0, true, payload.looping(), payload.volume(), ""
							));
						};
					}
					final Runnable finalCb = onFinished;
					final boolean streamLoop = !payload.playlistMode() && payload.looping();
					Runnable start = () -> StreamingOpenAlPlayer.getInstance().playMca(
							key,
							ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_AUDIO, id),
							payload.audioFilter(),
							payload.volume(),
							streamLoop,
							null,
							payload.playerEntityId(),
							finalCb
					);
					if (ClientMediaCache.hasLocal(MediaStorageManager.TYPE_AUDIO, id)) {
						start.run();
					} else {
						PENDING_PLAYBACK_CALLBACKS.put(id, start);
						ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_AUDIO, id);
					}
				}
			});
		});

		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.JukeboxAudioS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> {
				String key = "jukebox:" + payload.pos().toShortString();
				if (!payload.playing() || payload.mediaId().isEmpty()) {
					StreamingOpenAlPlayer.getInstance().stop(key);
					return;
				}
				UUID id = payload.mediaId().get();
				Vec3 pos = Vec3.atCenterOf(payload.pos());
				Runnable start = () -> StreamingOpenAlPlayer.getInstance().playMca(
						key,
						ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_AUDIO, id),
						payload.audioFilter(),
						1.0f,
						payload.looping(),
						pos,
						-1
				);
				if (ClientMediaCache.hasLocal(MediaStorageManager.TYPE_AUDIO, id)) {
					start.run();
				} else {
					PENDING_PLAYBACK_CALLBACKS.put(id, start);
					ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_AUDIO, id);
				}
			});
		});

		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.ToggleJukeboxRecordS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> handleJukeboxRecordToggle(payload.pos(), payload.writerTier()));
		});

		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.NetworkDirectoryS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> ClientNetworkDirectory.applySnapshot(payload.jsonSnapshot()));
		});

		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.ServerActionFeedbackS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> ClientNetworkDirectory.notifyOpenScreen(payload.ok(), payload.message()));
		});

		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.StreamLiveFrameS2CPayload.ID, (payload, ctx) -> {
			ctx.client().execute(() -> LiveStreamClientCache.onFrame(payload));
		});
	}

	private static void handleJukeboxRecordToggle(BlockPos pos, Optional<AudioQualityTier> tierOpt) {
		Minecraft mc = Minecraft.getInstance();
		SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
		if (mixer.isRecording() && activeJukeboxPos != null) {
			UUID id = activeJukeboxMediaId;
			BlockPos savedPos = activeJukeboxPos;
			AudioQualityTier savedTier = activeJukeboxTier;
			activeJukeboxPos = null;
			activeJukeboxMediaId = null;

			long dur = mixer.stopDiskRecording(ClientMediaCache.getCacheRoot());
			if (id != null && dur > 0) {
				Path file = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_AUDIO, id);
				if (Files.isRegularFile(file)) {
					ClientMediaCache.uploadFile(MediaStorageManager.TYPE_AUDIO, id, file);
					ClientPlayNetworking.send(new ModNetworking.FinalizeDiskC2SPayload(
							true, savedPos, 0, id, "Jukebox Track", dur, savedTier, AudioFilter.NONE
					));
				}
			}
			return;
		}

		if (tierOpt.isEmpty()) {
			if (mc.player != null) {
				mc.player.sendOverlayMessage(Component.literal("Carry an Audio Upgrade Module to record on a Jukebox!")
						.withStyle(ChatFormatting.RED));
			}
			return;
		}
		long remainingMs = ModDataComponents.AudioDiscData.MAX_TOTAL_DURATION_MS;
		if (mc.level != null && mc.level.getBlockEntity(pos) instanceof JukeboxBlockEntity jbe
				&& jbe.getTheItem().getItem() instanceof CustomMusicDiscItem) {
			remainingMs = CustomMusicDiscItem.getData(jbe.getTheItem()).remainingDurationMs();
		}
		if (remainingMs <= 0L) {
			if (mc.player != null) {
				mc.player.sendOverlayMessage(Component.literal("Custom Disk in Jukebox is full (20:00 total)!")
						.withStyle(ChatFormatting.RED));
			}
			return;
		}

		AudioQualityTier tier = tierOpt.get();
		UUID newId = UUID.randomUUID();
		activeJukeboxPos = pos;
		activeJukeboxMediaId = newId;
		activeJukeboxTier = tier;
		mixer.startDiskRecording(newId, "Jukebox Track", tier, AudioFilter.NONE, 0, true,
				Vec3.atCenterOf(pos), remainingMs, (finishedId, dur) -> {
					activeJukeboxPos = null;
					activeJukeboxMediaId = null;
					Path file = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_AUDIO, finishedId);
					ClientMediaCache.uploadFile(MediaStorageManager.TYPE_AUDIO, finishedId, file);
					ClientPlayNetworking.send(new ModNetworking.FinalizeDiskC2SPayload(
							true, pos, 0, finishedId, "Jukebox Track", dur, tier, AudioFilter.NONE
					));
				});
		if (mc.player != null) {
			mc.player.sendOverlayMessage(
					Component.literal("Jukebox Recording Started (" + tier.formatSpec() + ")")
							.withStyle(ChatFormatting.RED)
			);
		}
	}
}
