package com.flopper.mediacraft.client.live;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.network.ModNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records actual live 144p@10fps .mcav video (plus optional 16kbps Copper mono spatial audio)
 * directly from placed Security Cameras that have a Flash Drive installed and recording enabled.
 */
public final class SecurityCameraRecorder {
	private static final class RecSession {
		final BlockPos camPos;
		final String camName;
		final UUID mediaId;
		final McavAsyncWriter writer;
		final AudioQualityTier audioTier;
		final long startMs;
		final long maxDurationMs;
		long lastFrameMs = 0L;

		RecSession(
				BlockPos camPos,
				String camName,
				UUID mediaId,
				McavAsyncWriter writer,
				AudioQualityTier audioTier,
				long startMs,
				long maxDurationMs
		) {
			this.camPos = camPos;
			this.camName = camName;
			this.mediaId = mediaId;
			this.writer = writer;
			this.audioTier = audioTier;
			this.startMs = startMs;
			this.maxDurationMs = maxDurationMs;
		}
	}

	private static final Map<BlockPos, RecSession> ACTIVE = new ConcurrentHashMap<>();

	private SecurityCameraRecorder() {
	}

	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			stopAll();
			return;
		}

		for (SecurityCameraBlockEntity cam : SecurityCameraBlockEntity.getLoadedCameras()) {
			if (cam.getLevel() != mc.level) continue;
			BlockPos pos = cam.getBlockPos();
			boolean shouldRecord = cam.isActive() && cam.isRecording() && !cam.getInsertedFlashDrive().isEmpty();

			if (shouldRecord && !ACTIVE.containsKey(pos)) {
				startSession(cam);
			} else if (!shouldRecord && ACTIVE.containsKey(pos)) {
				stopSession(pos);
			}
		}

		long now = System.currentTimeMillis();
		for (BlockPos pos : java.util.List.copyOf(ACTIVE.keySet())) {
			RecSession s = ACTIVE.get(pos);
			if (s == null) continue;
			long elapsed = now - s.startMs;
			if (elapsed >= s.maxDurationMs) {
				stopSession(pos);
				continue;
			}
			if (now - s.lastFrameMs >= 100L) {
				s.lastFrameMs = now;
				LiveSecurityCameraRenderer.CapturedFeed feed = LiveSecurityCameraRenderer.captureFeedFrame(pos);
				if (feed != null) {
					s.writer.submitFrame(feed.pixels(), feed.width(), feed.height(), elapsed);
				}
			}
		}
	}

	private static void startSession(SecurityCameraBlockEntity cam) {
		FlashDriveData fd = FlashDriveItem.getData(cam.getInsertedFlashDrive());
		long remainingMs = fd.remainingDurationMs();
		if (remainingMs <= 0L) {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null) {
				mc.player.displayClientMessage(
						Component.literal("Security Camera Flash Drive is full (20:00 total)!")
								.withStyle(ChatFormatting.RED)
				, true);
			}
			return;
		}

		BlockPos pos = cam.getBlockPos().immutable();
		UUID mediaId = UUID.randomUUID();
		AudioQualityTier aTier = cam.isRecordAudio16kbps() ? AudioQualityTier.COPPER : null;
		Path outPath = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, mediaId);
		try {
			McavAsyncWriter writer = new McavAsyncWriter(
					outPath, VideoQualityTier.COPPER, aTier, 0, 0, remainingMs
			);
			RecSession session = new RecSession(
					pos, cam.getCameraName(), mediaId, writer, aTier, System.currentTimeMillis(), remainingMs
			);
			ACTIVE.put(pos, session);
			if (aTier != null && !SoftwareAudioMixer.getInstance().isRecording()) {
				SoftwareAudioMixer.getInstance().startVideoAudioCapture(writer, Vec3.atCenterOf(pos));
			}
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed starting security camera recording at {}", pos, e);
		}
	}

	public static void stopSession(BlockPos pos) {
		RecSession s = ACTIVE.remove(pos);
		if (s == null) return;
		if (s.audioTier != null) {
			SoftwareAudioMixer.getInstance().stopVideoAudioCapture();
		}
		Thread finisher = new Thread(() -> {
			try {
				s.writer.close();
				long dur = Math.min(s.maxDurationMs, Math.max(200L, s.writer.getDurationMs()));
				Path file = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, s.mediaId);
				ClientMediaCache.uploadFile(MediaStorageManager.TYPE_VIDEO, s.mediaId, file);
				var pkt = new ModNetworking.FinalizeVideoC2SPayload(
						true,
						s.camPos,
						0,
						s.mediaId,
						s.camName + " CCTV",
						dur,
						VideoQualityTier.COPPER,
						Optional.ofNullable(s.audioTier)
				);
				Minecraft mc = Minecraft.getInstance();
				mc.execute(() -> {
					if (mc.getConnection() != null) {
						ClientPlayNetworking.send(pkt);
					}
					if (mc.player != null) {
						mc.player.displayClientMessage(
								Component.literal("Saved 144p CCTV Clip from " + s.camName + " to Flash Drive!")
										.withStyle(ChatFormatting.GREEN)
						, true);
					}
				});
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("Failed finalizing CCTV clip {}", s.mediaId, e);
			}
		}, "MediaCraft-CCTVFinalize");
		finisher.setDaemon(true);
		finisher.start();
	}

	public static void stopAll() {
		for (BlockPos pos : java.util.List.copyOf(ACTIVE.keySet())) {
			stopSession(pos);
		}
	}
}
