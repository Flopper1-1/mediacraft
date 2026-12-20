package com.flopper.mediacraft.client.media;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.network.ModNetworking;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Manages client-side media cache (<gameDir>/mediacraft_cache/), chunked uploads & downloads
 * with automatic retry, and DynamicTexture registration for PrintedPhotos & PhotoFrames.
 */
public final class ClientMediaCache {
	private static final long RETRY_INTERVAL_MS = 2_500L;

	@FunctionalInterface
	public interface MediaReadyListener {
		void onMediaReady(byte mediaType, UUID mediaId, Path filePath);
	}

	private static final Map<UUID, DownloadAccumulator> DOWNLOADS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> LAST_REQUEST_MS = new ConcurrentHashMap<>();
	private static final Map<UUID, Identifier> PHOTO_TEXTURES = new ConcurrentHashMap<>();
	private static final Map<UUID, TextureResources> PHOTO_RESOURCES = new ConcurrentHashMap<>();
	private static final List<MediaReadyListener> READY_LISTENERS = new CopyOnWriteArrayList<>();

	private static final class DownloadAccumulator {
		final byte mediaType;
		final int totalChunks;
		final byte[][] chunks;
		int received = 0;

		DownloadAccumulator(byte mediaType, int totalChunks) {
			this.mediaType = mediaType;
			this.totalChunks = totalChunks;
			this.chunks = new byte[totalChunks][];
		}

		synchronized byte[] add(int index, byte[] data) {
			if (index < 0 || index >= totalChunks) return null;
			if (chunks[index] == null) {
				chunks[index] = data;
				received++;
			}
			if (received == totalChunks) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				for (byte[] c : chunks) {
					out.writeBytes(c);
				}
				return out.toByteArray();
			}
			return null;
		}
	}

	private ClientMediaCache() {
	}

	public static void addReadyListener(MediaReadyListener listener) {
		if (listener != null) {
			READY_LISTENERS.add(listener);
		}
	}

	public static Path getCacheRoot() {
		return Minecraft.getInstance().gameDirectory.toPath().resolve("mediacraft_cache");
	}

	public static Path getMediaPath(byte mediaType, UUID mediaId) {
		return MediaStorageManager.resolveMediaPath(getCacheRoot(), mediaType, mediaId);
	}

	public static boolean hasLocal(byte mediaType, UUID mediaId) {
		return Files.isRegularFile(getMediaPath(mediaType, mediaId));
	}

	public static void requestIfMissing(byte mediaType, UUID mediaId) {
		if (hasLocal(mediaType, mediaId)) {
			return;
		}
		if (Minecraft.getInstance().getConnection() == null) {
			return;
		}
		long now = System.currentTimeMillis();
		Long last = LAST_REQUEST_MS.get(mediaId);
		if (last == null || now - last >= RETRY_INTERVAL_MS) {
			LAST_REQUEST_MS.put(mediaId, now);
			ClientPlayNetworking.send(new ModNetworking.RequestMediaC2SPayload(mediaId, mediaType));
		}
	}

	public static void uploadFile(byte mediaType, UUID mediaId, Path filePath) {
		if (!Files.isRegularFile(filePath)) return;
		Thread t = new Thread(() -> {
			try {
				byte[] all = Files.readAllBytes(filePath);
				int totalChunks = Math.max(1, (all.length + ModNetworking.CHUNK_SIZE - 1) / ModNetworking.CHUNK_SIZE);
				for (int i = 0; i < totalChunks; i++) {
					int start = i * ModNetworking.CHUNK_SIZE;
					int end = Math.min(all.length, start + ModNetworking.CHUNK_SIZE);
					byte[] slice = new byte[end - start];
					System.arraycopy(all, start, slice, 0, slice.length);
					var pkt = new ModNetworking.MediaUploadChunkC2SPayload(mediaId, mediaType, i, totalChunks, slice);
					Minecraft.getInstance().execute(() -> {
						if (Minecraft.getInstance().getConnection() != null) {
							ClientPlayNetworking.send(pkt);
						}
					});
					if (i % 8 == 7) {
						Thread.sleep(5);
					}
				}
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("Failed to upload media {}", mediaId, e);
			}
		}, "MediaCraft-Upload-" + mediaId);
		t.setDaemon(true);
		t.start();
	}

	public static void onDownloadChunk(ModNetworking.MediaDownloadChunkS2CPayload payload) {
		if (payload.totalChunks() <= 0) return;
		DownloadAccumulator acc = DOWNLOADS.computeIfAbsent(
				payload.mediaId(),
				id -> new DownloadAccumulator(payload.mediaType(), payload.totalChunks())
		);
		byte[] complete = acc.add(payload.chunkIndex(), payload.data());
		if (complete != null) {
			DOWNLOADS.remove(payload.mediaId());
			LAST_REQUEST_MS.remove(payload.mediaId());
			Path dest = getMediaPath(payload.mediaType(), payload.mediaId());
			try {
				Files.createDirectories(dest.getParent());
				Path tmp = dest.resolveSibling(dest.getFileName().toString() + ".tmp");
				Files.write(tmp, complete);
				Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
				for (MediaReadyListener l : READY_LISTENERS) {
					l.onMediaReady(payload.mediaType(), payload.mediaId(), dest);
				}
			} catch (IOException e) {
				MediaCraftMod.LOGGER.error("Failed saving downloaded media {}", payload.mediaId(), e);
			}
		}
	}

	public static Identifier getOrRequestPhotoTexture(UUID mediaId) {
		Identifier existing = PHOTO_TEXTURES.get(mediaId);
		if (existing != null) {
			return existing;
		}
		Path local = getMediaPath(MediaStorageManager.TYPE_PHOTO, mediaId);
		if (!Files.isRegularFile(local)) {
			requestIfMissing(MediaStorageManager.TYPE_PHOTO, mediaId);
			return null;
		}
		try (var in = Files.newInputStream(local);
			 NativeImage img = NativeImage.read(in)) {
			Identifier texId = MediaCraftMod.id("dynamic/photo/" + mediaId);
			TextureResources res = TextureResources.from2dImage(() -> "mediacraft_photo_" + mediaId, img);
			Minecraft.getInstance().getTextureManager().registerProvider(texId, new ExternalTextureProvider(res));
			PHOTO_RESOURCES.put(mediaId, res);
			PHOTO_TEXTURES.put(mediaId, texId);
			return texId;
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed loading photo texture {}", mediaId, e);
			return null;
		}
	}

	public static void clearTextureCache() {
		Minecraft mc = Minecraft.getInstance();
		for (Identifier id : PHOTO_TEXTURES.values()) {
			mc.getTextureManager().release(id);
		}
		for (TextureResources res : PHOTO_RESOURCES.values()) {
			res.close();
		}
		PHOTO_RESOURCES.clear();
		PHOTO_TEXTURES.clear();
		LAST_REQUEST_MS.clear();
		DOWNLOADS.clear();
	}
}
