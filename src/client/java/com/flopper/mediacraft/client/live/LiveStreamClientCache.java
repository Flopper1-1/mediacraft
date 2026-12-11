package com.flopper.mediacraft.client.live;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.ModNetworking.StreamLiveFrameS2CPayload;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Client-side cache of live streamed frames received over network (cross-dimensional
 * Security Cameras and live handheld Video Camera -> Monitor streams).
 */
public final class LiveStreamClientCache {
	private static final long FRAME_TTL_MS = 3500L;
	private static final AtomicInteger TEX_SEQ = new AtomicInteger(0);

	private static final class StreamTex {
		final Identifier id;
		final DynamicTexture texture;
		final int w;
		final int h;
		volatile long lastFrameMs;

		StreamTex(int w, int h) {
			this.w = w;
			this.h = h;
			this.id = MediaCraftMod.id("dynamic/stream_" + TEX_SEQ.incrementAndGet());
			this.texture = new DynamicTexture(() -> "mediacraft_stream_" + TEX_SEQ.get(), new NativeImage(w, h, false));
			Minecraft.getInstance().getTextureManager().register(this.id, this.texture);
		}
	}

	private static final Map<String, StreamTex> STREAMS = new ConcurrentHashMap<>();

	private LiveStreamClientCache() {
	}

	public static void onFrame(StreamLiveFrameS2CPayload payload) {
		try {
			BufferedImage bi = ImageIO.read(new ByteArrayInputStream(payload.jpegBytes()));
			if (bi == null) return;
			int w = bi.getWidth();
			int h = bi.getHeight();
			if (w <= 0 || h <= 0) return;

			String key = MediaNetworkState.blockKey(payload.monitorPos(), payload.monitorDim().toString());
			StreamTex existing = STREAMS.get(key);
			if (existing != null && (existing.w != w || existing.h != h)) {
				Minecraft.getInstance().getTextureManager().release(existing.id);
				STREAMS.remove(key);
				existing = null;
			}
			StreamTex tex = existing != null ? existing : STREAMS.computeIfAbsent(key, k -> new StreamTex(w, h));
			NativeImage img = tex.texture.getPixels();
			if (img != null) {
				int[] argb = bi.getRGB(0, 0, w, h, null, 0, w);
				for (int y = 0; y < h; y++) {
					int row = y * w;
					for (int x = 0; x < w; x++) {
						img.setPixel(x, y, 0xFF000000 | (argb[row + x] & 0x00FFFFFF));
					}
				}
				tex.texture.upload();
				tex.lastFrameMs = System.currentTimeMillis();
			}
		} catch (Exception ignored) {
		}
	}

	public static Identifier getTexture(BlockPos monitorPos, Identifier monitorDim) {
		if (monitorPos == null || monitorDim == null) return null;
		String key = MediaNetworkState.blockKey(monitorPos, monitorDim.toString());
		StreamTex tex = STREAMS.get(key);
		if (tex == null) return null;
		if ((System.currentTimeMillis() - tex.lastFrameMs) > FRAME_TTL_MS) {
			return null;
		}
		return tex.id;
	}

	public static void clear() {
		Minecraft mc = Minecraft.getInstance();
		for (StreamTex s : STREAMS.values()) {
			mc.getTextureManager().release(s.id);
		}
		STREAMS.clear();
	}
}
