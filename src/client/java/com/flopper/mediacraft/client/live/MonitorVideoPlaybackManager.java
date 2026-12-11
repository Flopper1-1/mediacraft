package com.flopper.mediacraft.client.live;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.client.audio.StreamingOpenAlPlayer;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.media.VideoFilterProcessor;
import com.flopper.mediacraft.network.ModNetworking.UpdateMonitorC2SPayload;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages live .mcav Flash Drive playback on in-world multi-block Monitor walls.
 * Monitors NEVER emit sound unless a Flash Drive is physically installed in the Monitor!
 * Supports alternating across all saved clips when MonitorBlockEntity.isAlternateClips() is enabled.
 */
public final class MonitorVideoPlaybackManager {
	private static final class PlaybackSession {
		final BlockPos pos;
		UUID mediaId;
		McavContainer.McavReader reader;
		DynamicTexture texture;
		Identifier textureId;
		long posMs = 0L;
		long lastNanos = System.nanoTime();
		int lastFrameIdx = -1;
		boolean audioStarted = false;
		boolean advanceSent = false;
		long lastVisibleMs = System.currentTimeMillis();

		PlaybackSession(BlockPos pos, UUID mediaId) {
			this.pos = pos;
			this.mediaId = mediaId;
		}
	}

	private static final Map<BlockPos, PlaybackSession> SESSIONS = new ConcurrentHashMap<>();

	private MonitorVideoPlaybackManager() {
	}

	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			clearAll();
			return;
		}
		long now = System.currentTimeMillis();
		for (BlockPos pos : java.util.List.copyOf(SESSIONS.keySet())) {
			PlaybackSession s = SESSIONS.get(pos);
			if (!(mc.level.getBlockEntity(pos) instanceof MonitorBlockEntity mbe)
					|| !mbe.isController()
					|| !mbe.isVideoPlaying()
					|| (mbe.getInsertedFlashDrive().isEmpty() && mbe.getServerVideoMediaId().isEmpty())
					|| (s != null && (now - s.lastVisibleMs) > 1500L)) {
				stop(pos);
			}
		}
	}

	public static Identifier getCurrentTexture(MonitorBlockEntity mbe) {
		if (!mbe.isController() || !mbe.isVideoPlaying()) {
			stop(mbe.getBlockPos());
			return null;
		}
		Optional<UUID> srvMedia = mbe.getServerVideoMediaId();
		FlashDriveData fd = mbe.getInsertedFlashDrive().isEmpty()
				? FlashDriveData.BLANK
				: FlashDriveItem.getData(mbe.getInsertedFlashDrive());
		UUID id;
		if (srvMedia.isPresent()) {
			id = srvMedia.get();
		} else {
			if (fd.isBlank() || fd.mediaId().isEmpty()) {
				stop(mbe.getBlockPos());
				return null;
			}
			id = fd.mediaId().get();
		}
		PlaybackSession session = SESSIONS.get(mbe.getBlockPos());
		if (session == null || !id.equals(session.mediaId)) {
			stop(mbe.getBlockPos());
			session = new PlaybackSession(mbe.getBlockPos().immutable(), id);
			SESSIONS.put(mbe.getBlockPos().immutable(), session);
		}
		session.lastVisibleMs = System.currentTimeMillis();
		advanceSession(mbe, session, fd);
		return session.textureId;
	}

	private static void advanceSession(MonitorBlockEntity mbe, PlaybackSession s, FlashDriveData fd) {
		if (Minecraft.getInstance().isPaused()) {
			s.lastNanos = System.nanoTime();
			return;
		}
		if (s.reader == null) {
			Path p = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, s.mediaId);
			if (!Files.isRegularFile(p)) {
				ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_VIDEO, s.mediaId);
				return;
			}
			try {
				s.reader = McavContainer.McavReader.open(p);
				s.posMs = 0L;
				s.lastNanos = System.nanoTime();
				s.lastFrameIdx = -1;
				s.advanceSent = false;
			} catch (Exception e) {
				return;
			}
		}

		long now = System.nanoTime();
		long dtMs = Math.max(0L, (now - s.lastNanos) / 1_000_000L);
		s.lastNanos = now;
		s.posMs += dtMs;
		long dur = Math.max(1L, s.reader.getHeader().durationMs());
		boolean shouldAlternate = mbe.getServerVideoMediaId().isEmpty() && mbe.isAlternateClips() && fd.clipCount() > 1;
		if (s.posMs >= dur) {
			if (shouldAlternate) {
				s.posMs = dur;
				if (!s.advanceSent) {
					s.advanceSent = true;
					int nextIdx = Math.floorMod(fd.safeIndex() + 1, fd.clipCount());
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							mbe.getBlockPos(), UpdateMonitorC2SPayload.ACTION_SELECT_CLIP,
							Optional.empty(), Optional.empty(), nextIdx, true, mbe.isVideoLooping()
					));
				}
			} else if (mbe.isVideoLooping()) {
				s.posMs = 0L;
				s.audioStarted = false;
			} else {
				s.posMs = dur;
			}
		}

		if (!s.audioStarted && (!mbe.getInsertedFlashDrive().isEmpty() || mbe.getServerVideoMediaId().isPresent())
				&& s.reader.getHeader().hasAudio() && s.reader.getHeader().audioTier() != null) {
			s.audioStarted = true;
			StreamingOpenAlPlayer.getInstance().playMcavAudio(
					"monitor:" + mbe.getBlockPos().toShortString(),
					s.reader.getAudioChunks(),
					s.reader.getHeader().audioTier(),
					fd.audioFilter(),
					fd.previewMaxAudioKbps(),
					fd.previewForceMono(),
					1.0f,
					!shouldAlternate && mbe.isVideoLooping(),
					s.posMs,
					Vec3.atCenterOf(mbe.getBlockPos())
			);
		}

		int idx = s.reader.findFrameIndexForTimestamp(s.posMs);
		if (idx < 0 || idx == s.lastFrameIdx) return;

		int capH = fd.previewMaxHeight() > 0 ? fd.previewMaxHeight() : 480;
		int capW = Math.max(128, Math.round(capH * 16.0f / 9.0f) & ~1);
		try {
			var frame = s.reader.readFrame(idx, capW, capH);
			if (frame == null) return;
			s.lastFrameIdx = idx;
			int[] filtered = VideoFilterProcessor.apply(
					frame.argbPixels(), frame.width(), frame.height(),
					fd.videoFilter(), fd.brightness(), fd.contrast(), fd.saturation(), true, idx
			);
			if (s.texture == null || s.texture.getPixels() == null
					|| s.texture.getPixels().getWidth() != frame.width()
					|| s.texture.getPixels().getHeight() != frame.height()) {
				if (s.textureId != null) {
					Minecraft.getInstance().getTextureManager().release(s.textureId);
				}
				NativeImage img = new NativeImage(frame.width(), frame.height(), false);
				for (int y = 0; y < frame.height(); y++) {
					int row = y * frame.width();
					for (int x = 0; x < frame.width(); x++) {
						img.setPixel(x, y, filtered[row + x]);
					}
				}
				s.textureId = MediaCraftMod.id("dynamic/mon_" + s.pos.getX() + "_" + s.pos.getY() + "_" + s.pos.getZ());
				s.texture = new DynamicTexture(() -> "mediacraft_mon_" + s.pos.toShortString(), img);
				Minecraft.getInstance().getTextureManager().register(s.textureId, s.texture);
			} else {
				NativeImage img = s.texture.getPixels();
				for (int y = 0; y < frame.height(); y++) {
					int row = y * frame.width();
					for (int x = 0; x < frame.width(); x++) {
						img.setPixel(x, y, filtered[row + x]);
					}
				}
				s.texture.upload();
			}
		} catch (Exception ignored) {
		}
	}

	public static void stop(BlockPos pos) {
		PlaybackSession s = SESSIONS.remove(pos);
		if (s != null) {
			StreamingOpenAlPlayer.getInstance().stop("monitor:" + pos.toShortString());
			if (s.reader != null) {
				try {
					s.reader.close();
				} catch (Exception ignored) {
				}
			}
			if (s.textureId != null) {
				Minecraft.getInstance().getTextureManager().release(s.textureId);
			}
		}
	}

	public static void clearAll() {
		for (BlockPos p : java.util.List.copyOf(SESSIONS.keySet())) {
			stop(p);
		}
	}
}
