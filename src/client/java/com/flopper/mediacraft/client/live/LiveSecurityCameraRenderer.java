package com.flopper.mediacraft.client.live;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.client.compat.IrisCompat;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.PanoramaProjector;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Renders live 256x144 (144p) CCTV camera feeds using real world rendering from the camera's
 * mounted position, yaw/auto-pan, pitch, and optical zoom (1x..4x), with fast fallback raycasting
 * before the first framebuffer capture completes.
 */
public final class LiveSecurityCameraRenderer {
	public static final int FEED_W = 256;
	public static final int FEED_H = 144;
	private static final int MAX_DIST = 48;
	private static final long FRAME_INTERVAL_MS = 100L; // 10 fps
	private static final long PANO_FACE_INTERVAL_MS = 50L; // 4 faces cycling smoothly
	private static final long ACTIVE_REQUEST_TTL_MS = 350L;

	public record CapturedFeed(int[] pixels, int width, int height) {
	}

	private static final class FeedState {
		final int width;
		final int height;
		final boolean panoramic;
		final DynamicTexture texture;
		final Identifier textureId;
		final int[] pixels;
		final int[] panoStagingPixels;
		final float[] depthBuf;
		long lastUpdateMs = 0L;
		long lastRequestedMs = 0L;
		boolean hasRealFrame = false;
		int nextPanoFace = 0;
		int panoFaceMask = 0;
		float lastPanoCenterYaw = Float.NaN;
		float lastPanoPitch = Float.NaN;

		FeedState(BlockPos pos, boolean panoramic) {
			this.panoramic = panoramic;
			this.width = panoramic ? PanoramaProjector.PANO_W : FEED_W;
			this.height = panoramic ? PanoramaProjector.PANO_H : FEED_H;
			this.pixels = new int[this.width * this.height];
			this.panoStagingPixels = panoramic ? new int[this.width * this.height] : null;
			this.depthBuf = new float[this.width * this.height];
			NativeImage img = new NativeImage(this.width, this.height, false);
			this.textureId = MediaCraftMod.id("dynamic/cam_" + pos.getX() + "_" + pos.getY() + "_" + pos.getZ());
			this.texture = new DynamicTexture(() -> "mediacraft_cam_" + pos.toShortString(), img);
			Minecraft.getInstance().getTextureManager().register(this.textureId, this.texture);
		}
	}

	private static final Map<BlockPos, FeedState> FEEDS = new ConcurrentHashMap<>();
	private static final AtomicBoolean REAL_CAPTURE_IN_FLIGHT = new AtomicBoolean(false);
	private static int roundRobinCursor = 0;

	private static volatile boolean capturing = false;
	private static volatile Vec3 captureOrigin = Vec3.ZERO;
	private static volatile float captureYaw = 0.0f;
	private static volatile float capturePitch = 0.0f;
	private static volatile float captureFov = 70.0f;

	private LiveSecurityCameraRenderer() {
	}

	public static boolean isCapturing() {
		return capturing;
	}

	public static Vec3 getCaptureOrigin() {
		return captureOrigin;
	}

	public static float getCaptureYaw() {
		return captureYaw;
	}

	public static float getCapturePitch() {
		return capturePitch;
	}

	public static float getCaptureFov() {
		return captureFov;
	}

	private static FeedState getOrCreateFeed(SecurityCameraBlockEntity cam) {
		BlockPos key = cam.getBlockPos().immutable();
		boolean pano = cam.isPanoramic();
		FeedState existing = FEEDS.get(key);
		if (existing != null && existing.panoramic != pano) {
			Minecraft.getInstance().getTextureManager().release(existing.textureId);
			FEEDS.remove(key);
			existing = null;
		}
		if (existing == null) {
			existing = new FeedState(key, pano);
			FEEDS.put(key, existing);
		}
		return existing;
	}

	public static boolean hasRealFrame(BlockPos camPos) {
		FeedState state = FEEDS.get(camPos);
		return state != null && state.hasRealFrame;
	}

	public static Identifier getFeedTexture(BlockPos camPos) {
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null) return null;
		if (!(level.getBlockEntity(camPos) instanceof SecurityCameraBlockEntity cam) || !cam.isActive()) {
			return null;
		}
		FeedState state = getOrCreateFeed(cam);
		long now = System.currentTimeMillis();
		state.lastRequestedMs = now;
		long interval = state.panoramic ? PANO_FACE_INTERVAL_MS : FRAME_INTERVAL_MS;
		if (!state.hasRealFrame && now - state.lastUpdateMs >= interval) {
			state.lastUpdateMs = now;
			renderSoftwareWorldFeed(level, cam, state);
		}
		return state.textureId;
	}

	/**
	 * Returns the latest captured ARGB frame (with dimensions) for CCTV recording.
	 */
	public static CapturedFeed captureFeedFrame(BlockPos camPos) {
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null) return null;
		if (!(level.getBlockEntity(camPos) instanceof SecurityCameraBlockEntity cam) || !cam.isActive()) {
			return null;
		}
		FeedState state = getOrCreateFeed(cam);
		long now = System.currentTimeMillis();
		state.lastRequestedMs = now;
		long interval = state.panoramic ? PANO_FACE_INTERVAL_MS : FRAME_INTERVAL_MS;
		if (!state.hasRealFrame && now - state.lastUpdateMs >= interval) {
			state.lastUpdateMs = now;
			renderSoftwareWorldFeed(level, cam, state);
		}
		return new CapturedFeed(state.pixels.clone(), state.width, state.height);
	}

	/**
	 * Returns the latest captured 256x144 ARGB frame for 144p CCTV recording.
	 */
	public static int[] captureFeedPixels(BlockPos camPos) {
		CapturedFeed feed = captureFeedFrame(camPos);
		return feed != null ? feed.pixels() : null;
	}

	/**
	 * Renders 1 active/recording Security Camera per frame using Minecraft's real world & entity
	 * renderer at 256x144@10fps, isolating Iris shader state/textures and restoring the player's
	 * camera and main render target before returning to extract/render.
	 */
	public static void maybeRenderNextCamera(GameRenderer gr, DeltaTracker dt, boolean renderLevel) {
		if (!renderLevel || capturing || ShaderFramebufferCapture.getInstance().isFirstPersonCapturing()
				|| REAL_CAPTURE_IN_FLIGHT.get() || IrisCompat.isRenderingShadowPass()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null || mc.player == null) {
			return;
		}

		long now = System.currentTimeMillis();
		List<SecurityCameraBlockEntity> due = new ArrayList<>();
		for (SecurityCameraBlockEntity cam : SecurityCameraBlockEntity.getLoadedCameras()) {
			if (cam.getLevel() != level || !cam.isActive()) continue;
			FeedState state = FEEDS.get(cam.getBlockPos());
			boolean wanted = cam.isRecording()
					|| (state != null && (now - state.lastRequestedMs) <= ACTIVE_REQUEST_TTL_MS);
			if (!wanted) continue;
			long interval = (cam.isPanoramic() && (state == null || !state.hasRealFrame))
					? 0L
					: (cam.isPanoramic() ? PANO_FACE_INTERVAL_MS : FRAME_INTERVAL_MS);
			if (state == null || (now - state.lastUpdateMs) >= interval) {
				due.add(cam);
			}
		}
		if (due.isEmpty()) {
			return;
		}

		SecurityCameraBlockEntity target = due.get(Math.floorMod(roundRobinCursor++, due.size()));
		FeedState state = getOrCreateFeed(target);
		state.lastUpdateMs = now;

		Direction facing = target.getFacing();
		float baseYaw = switch (facing) {
			case SOUTH -> 0.0f;
			case WEST -> 90.0f;
			case NORTH -> 180.0f;
			case EAST -> -90.0f;
			default -> 0.0f;
		};
		boolean isPano = target.isPanoramic();
		float centerYaw = baseYaw + target.getEffectiveYawOffset();
		float pitch = isPano ? Math.max(-30.0f, Math.min(30.0f, target.getPitch())) : target.getPitch();
		if (isPano && (Float.isNaN(state.lastPanoCenterYaw)
				|| Math.abs(centerYaw - state.lastPanoCenterYaw) > 0.5f
				|| Math.abs(pitch - state.lastPanoPitch) > 0.5f)) {
			state.panoFaceMask = 0;
			state.nextPanoFace = 0;
			state.lastPanoCenterYaw = centerYaw;
			state.lastPanoPitch = pitch;
		}
		int panoFace = state.nextPanoFace & 3;
		float yaw = isPano ? PanoramaProjector.faceCenterYaw(centerYaw, panoFace) : centerYaw;
		float yawRad = (float) Math.toRadians(yaw);
		float pitchRad = (float) Math.toRadians(pitch);
		double cosP = Math.cos(pitchRad);
		Vec3 forward = new Vec3(-Math.sin(yawRad) * cosP, -Math.sin(pitchRad), Math.cos(yawRad) * cosP).normalize();

		AttachFace face = target.getAttachFace();
		if (isPano) {
			double yBias = face == AttachFace.CEILING ? -0.22 : (face == AttachFace.FLOOR ? 0.22 : 0.0);
			double xBias = face == AttachFace.WALL ? facing.getStepX() * 0.25 : 0.0;
			double zBias = face == AttachFace.WALL ? facing.getStepZ() * 0.25 : 0.0;
			double winAspect = (double) Math.max(1, mc.getWindow().getWidth()) / Math.max(1, mc.getWindow().getHeight());
			captureOrigin = Vec3.atCenterOf(target.getBlockPos()).add(xBias, yBias, zBias);
			captureYaw = yaw;
			capturePitch = pitch;
			captureFov = PanoramaProjector.computeVerticalFovForPanoFace(winAspect, pitch);
		} else {
			double yBias = face == AttachFace.CEILING ? -0.15 : (face == AttachFace.FLOOR ? 0.15 : 0.0);
			double zoom = Math.max(1.0, Math.min(4.0, target.getZoom()));
			captureOrigin = Vec3.atCenterOf(target.getBlockPos()).add(forward.scale(0.55)).add(0.0, yBias, 0.0);
			captureYaw = yaw;
			capturePitch = pitch;
			captureFov = (float) (70.0 / zoom);
		}
		final float usedCaptureFov = captureFov;
		final float usedCapturePitch = pitch;

		if (!REAL_CAPTURE_IN_FLIGHT.compareAndSet(false, true)) {
			return;
		}
		AutoCloseable irisIsolation = IrisCompat.beginIsolatedCapture();
		capturing = true;
		try {
			gr.setRenderBlockOutline(false);
			// 1.21.11 has no gr.update
			// 1.21.11 has no gr.extract
			if (gr instanceof GameRendererCaptureHelper helper) {
				helper.mediacraft$prepareOffscreenLevelRender(dt);
			}
			gr.renderLevel(dt);
			Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
				try {
					int srcW = img.getWidth();
					int srcH = img.getHeight();
					int[] raw = img.getPixels();
					if (isPano) {
						PanoramaProjector.projectFaceIntoPanorama(
								raw, srcW, srcH, usedCaptureFov, panoFace, usedCapturePitch,
								state.panoStagingPixels, state.width, state.height
						);
						state.panoFaceMask |= (1 << panoFace);
						state.nextPanoFace = (panoFace + 1) & 3;
						if ((state.panoFaceMask & 0xF) == 0xF) {
							System.arraycopy(state.panoStagingPixels, 0, state.pixels, 0, state.pixels.length);
							PanoramaProjector.stampPanoramaCompass(
									state.pixels, state.width, state.height, target.isRecording()
							);
							uploadStateTexture(state);
							state.hasRealFrame = true;
							state.panoFaceMask = 0;
						}
					} else {
						int[] scaled = McavContainer.scaleArgbBilinear(raw, srcW, srcH, state.width, state.height);
						System.arraycopy(scaled, 0, state.pixels, 0, state.width * state.height);
						stampLiveIndicator(state.pixels, target.isRecording());
						uploadStateTexture(state);
						state.hasRealFrame = true;
					}
				} finally {
					img.close();
					REAL_CAPTURE_IN_FLIGHT.set(false);
				}
			});
			if (gr instanceof GameRendererCaptureHelper helper) {
				helper.mediacraft$clearMainTarget();
			}
		} catch (Throwable t) {
			REAL_CAPTURE_IN_FLIGHT.set(false);
			renderSoftwareWorldFeed(level, target, state);
		} finally {
			if (irisIsolation != null) {
				try {
					irisIsolation.close();
				} catch (Throwable ignored) {
				}
			}
			capturing = false;
			gr.setRenderBlockOutline(true);
			// 1.21.11 has no gr.update
		}
	}

	private static void stampLiveIndicator(int[] pixels, boolean recording) {
		PanoramaProjector.stampStatusBadge(pixels, FEED_W, FEED_H, recording, 5, 5);
	}

	private static void renderSoftwareWorldFeed(ClientLevel level, SecurityCameraBlockEntity cam, FeedState state) {
		if (cam.isPanoramic()) {
			renderSoftwarePanoramaFeed(level, cam, state);
			return;
		}
		Direction facing = cam.getFacing();
		float baseYaw = switch (facing) {
			case SOUTH -> 0.0f;
			case WEST -> 90.0f;
			case NORTH -> 180.0f;
			case EAST -> -90.0f;
			default -> 0.0f;
		};
		float yawRad = (float) Math.toRadians(baseYaw + cam.getEffectiveYawOffset());
		float pitchRad = (float) Math.toRadians(cam.getPitch());

		double cosP = Math.cos(pitchRad);
		Vec3 forward = new Vec3(-Math.sin(yawRad) * cosP, -Math.sin(pitchRad), Math.cos(yawRad) * cosP).normalize();
		Vec3 worldUp = new Vec3(0, 1, 0);
		Vec3 right = forward.cross(worldUp);
		right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
		Vec3 up = right.cross(forward).normalize();

		Vec3 origin = Vec3.atCenterOf(cam.getBlockPos()).add(forward.scale(0.55));
		double zoom = Math.max(1.0, Math.min(4.0, cam.getZoom()));
		double fovScaleX = 0.85 / zoom;
		double fovScaleY = fovScaleX * ((double) FEED_H / FEED_W);

		long dayTime = level.getDayTime() % 24000L;
		float sunFactor = dayTime < 12000L ? 1.0f : (dayTime < 13500L ? 0.45f : (dayTime > 22500L ? 0.55f : 0.14f));

		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		int camBlockX = cam.getBlockPos().getX();
		int camBlockY = cam.getBlockPos().getY();
		int camBlockZ = cam.getBlockPos().getZ();

		for (int py = 0; py < FEED_H; py++) {
			double ny = 1.0 - 2.0 * (py + 0.5) / FEED_H;
			for (int px = 0; px < FEED_W; px++) {
				double nx = 2.0 * (px + 0.5) / FEED_W - 1.0;
				double rx = forward.x + right.x * (nx * fovScaleX) + up.x * (ny * fovScaleY);
				double ry = forward.y + right.y * (nx * fovScaleX) + up.y * (ny * fovScaleY);
				double rz = forward.z + right.z * (nx * fovScaleX) + up.z * (ny * fovScaleY);
				double invLen = 1.0 / Math.sqrt(rx * rx + ry * ry + rz * rz);
				traceRay(level, origin, rx * invLen, ry * invLen, rz * invLen,
						camBlockX, camBlockY, camBlockZ, mpos, state, py * FEED_W + px, ny, sunFactor);
			}
		}

		AABB searchBox = AABB.ofSize(origin, MAX_DIST * 2.0, MAX_DIST * 2.0, MAX_DIST * 2.0);
		List<Entity> entities = level.getEntities((Entity) null, searchBox, e -> e instanceof LivingEntity);
		for (Entity ent : entities) {
			Vec3 rel = ent.position().add(0, ent.getBbHeight() * 0.5, 0).subtract(origin);
			double depth = rel.dot(forward);
			if (depth <= 0.6 || depth > MAX_DIST) continue;
			double sx = rel.dot(right) / (depth * fovScaleX);
			double sy = rel.dot(up) / (depth * fovScaleY);
			int cx = (int) ((sx + 1.0) * 0.5 * FEED_W);
			int cy = (int) ((1.0 - sy) * 0.5 * FEED_H);
			int boxHalfW = Math.max(2, (int) (ent.getBbWidth() * 0.45 * FEED_W / (depth * fovScaleX * 2.0)));
			int boxHalfH = Math.max(3, (int) (ent.getBbHeight() * 0.48 * FEED_H / (depth * fovScaleY * 2.0)));
			int baseColor = ent instanceof Player ? 0xFF4FB8FF : (ent instanceof Monster ? 0xFFE84A4A : 0xFF58D96C);
			int headColor = ent instanceof Player ? 0xFFFFCC99 : (ent instanceof Monster ? 0xFFFF7766 : 0xFF99EE88);

			for (int dy = -boxHalfH; dy <= boxHalfH; dy++) {
				int y = cy + dy;
				if (y < 0 || y >= FEED_H) continue;
				boolean isHead = dy < -boxHalfH / 3;
				for (int dx = -boxHalfW; dx <= boxHalfW; dx++) {
					int x = cx + dx;
					if (x < 0 || x >= FEED_W) continue;
					int idx = y * FEED_W + x;
					if ((float) depth < state.depthBuf[idx]) {
						state.depthBuf[idx] = (float) depth;
						state.pixels[idx] = isHead ? headColor : baseColor;
					}
				}
			}
		}

		stampLiveIndicator(state.pixels, cam.isRecording());
		uploadStateTexture(state);
	}

	private static void uploadStateTexture(FeedState state) {
		NativeImage img = state.texture.getPixels();
		if (img != null) {
			for (int y = 0; y < state.height; y++) {
				int row = y * state.width;
				for (int x = 0; x < state.width; x++) {
					img.setPixel(x, y, state.pixels[row + x]);
				}
			}
			state.texture.upload();
		}
	}

	private static void renderSoftwarePanoramaFeed(ClientLevel level, SecurityCameraBlockEntity cam, FeedState state) {
		int w = state.width;
		int h = state.height;
		Direction facing = cam.getFacing();
		float baseYaw = switch (facing) {
			case SOUTH -> 0.0f;
			case WEST -> 90.0f;
			case NORTH -> 180.0f;
			case EAST -> -90.0f;
			default -> 0.0f;
		};
		double centerYawRad = Math.toRadians(baseYaw + cam.getYawOffset());
		double pitchBiasRad = Math.toRadians(Math.max(-30.0f, Math.min(30.0f, cam.getPitch())));
		double vSpanRad = Math.toRadians(68.0);

		AttachFace face = cam.getAttachFace();
		double yBias = face == AttachFace.CEILING ? -0.22 : (face == AttachFace.FLOOR ? 0.22 : 0.0);
		double xBias = face == AttachFace.WALL ? facing.getStepX() * 0.25 : 0.0;
		double zBias = face == AttachFace.WALL ? facing.getStepZ() * 0.25 : 0.0;
		Vec3 origin = Vec3.atCenterOf(cam.getBlockPos()).add(xBias, yBias, zBias);

		long dayTime = level.getDayTime() % 24000L;
		float sunFactor = dayTime < 12000L ? 1.0f : (dayTime < 13500L ? 0.45f : (dayTime > 22500L ? 0.55f : 0.14f));
		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		int camBlockX = cam.getBlockPos().getX();
		int camBlockY = cam.getBlockPos().getY();
		int camBlockZ = cam.getBlockPos().getZ();

		for (int py = 0; py < h; py++) {
			double ny = 1.0 - 2.0 * (py + 0.5) / h;
			double phi = ny * (vSpanRad * 0.5) - pitchBiasRad;
			double cosPhi = Math.cos(phi);
			double dy = Math.sin(phi);
			for (int px = 0; px < w; px++) {
				double theta = ((px + 0.5) / w - 0.5) * (Math.PI * 2.0) + centerYawRad;
				double dx = -Math.sin(theta) * cosPhi;
				double dz = Math.cos(theta) * cosPhi;
				traceRay(level, origin, dx, dy, dz,
						camBlockX, camBlockY, camBlockZ, mpos, state, py * w + px, ny, sunFactor);
			}
		}

		AABB searchBox = AABB.ofSize(origin, MAX_DIST * 2.0, MAX_DIST * 2.0, MAX_DIST * 2.0);
		List<Entity> entities = level.getEntities((Entity) null, searchBox, e -> e instanceof LivingEntity);
		for (Entity ent : entities) {
			Vec3 rel = ent.position().add(0, ent.getBbHeight() * 0.5, 0).subtract(origin);
			double horiz = Math.sqrt(rel.x * rel.x + rel.z * rel.z);
			double dist = Math.sqrt(horiz * horiz + rel.y * rel.y);
			if (dist <= 0.7 || dist > MAX_DIST) continue;
			double az = Math.atan2(-rel.x, rel.z) - centerYawRad;
			while (az > Math.PI) az -= Math.PI * 2.0;
			while (az < -Math.PI) az += Math.PI * 2.0;
			double elev = Math.atan2(rel.y, Math.max(0.01, horiz)) + pitchBiasRad;
			if (Math.abs(elev) > vSpanRad * 0.6) continue;
			int cx = (int) ((az / (Math.PI * 2.0) + 0.5) * w);
			int cy = (int) ((0.5 - elev / vSpanRad) * h);
			int boxHalfW = Math.max(2, (int) (ent.getBbWidth() * 0.4 * w / (dist * Math.PI * 2.0)));
			int boxHalfH = Math.max(3, (int) (ent.getBbHeight() * 0.45 * h / (dist * vSpanRad)));
			int baseColor = ent instanceof Player ? 0xFF4FB8FF : (ent instanceof Monster ? 0xFFE84A4A : 0xFF58D96C);
			int headColor = ent instanceof Player ? 0xFFFFCC99 : (ent instanceof Monster ? 0xFFFF7766 : 0xFF99EE88);
			for (int dy = -boxHalfH; dy <= boxHalfH; dy++) {
				int y = cy + dy;
				if (y < 0 || y >= h) continue;
				boolean isHead = dy < -boxHalfH / 3;
				for (int dx = -boxHalfW; dx <= boxHalfW; dx++) {
					int x = Math.floorMod(cx + dx, w);
					int idx = y * w + x;
					if ((float) dist < state.depthBuf[idx]) {
						state.depthBuf[idx] = (float) dist;
						state.pixels[idx] = isHead ? headColor : baseColor;
					}
				}
			}
		}

		PanoramaProjector.stampPanoramaCompass(state.pixels, w, h, cam.isRecording());
		uploadStateTexture(state);
	}

	private static void traceRay(
			ClientLevel level, Vec3 origin, double dx, double dy, double dz,
			int camX, int camY, int camZ, BlockPos.MutableBlockPos mpos, FeedState state, int idx, double ny,
			float sunFactor
	) {
		int bx = (int) Math.floor(origin.x);
		int by = (int) Math.floor(origin.y);
		int bz = (int) Math.floor(origin.z);
		int stepX = dx >= 0 ? 1 : -1;
		int stepY = dy >= 0 ? 1 : -1;
		int stepZ = dz >= 0 ? 1 : -1;
		double tDeltaX = Math.abs(dx) < 1e-6 ? 1e6 : Math.abs(1.0 / dx);
		double tDeltaY = Math.abs(dy) < 1e-6 ? 1e6 : Math.abs(1.0 / dy);
		double tDeltaZ = Math.abs(dz) < 1e-6 ? 1e6 : Math.abs(1.0 / dz);
		double tMaxX = Math.abs(dx) < 1e-6 ? 1e6 : ((dx > 0 ? (bx + 1 - origin.x) : (origin.x - bx)) * tDeltaX);
		double tMaxY = Math.abs(dy) < 1e-6 ? 1e6 : ((dy > 0 ? (by + 1 - origin.y) : (origin.y - by)) * tDeltaY);
		double tMaxZ = Math.abs(dz) < 1e-6 ? 1e6 : ((dz > 0 ? (bz + 1 - origin.z) : (origin.z - bz)) * tDeltaZ);
		double t = 0.0;
		int hitAxis = 1;

		for (int step = 0; step < 68 && t < MAX_DIST; step++) {
			if (!(bx == camX && by == camY && bz == camZ)) {
				mpos.set(bx, by, bz);
				BlockState bs = level.getBlockState(mpos);
				if (!bs.isAir()) {
					MapColor mc = bs.getMapColor(level, mpos);
					if (mc != MapColor.NONE) {
						int rgb = mc.col;
						float shade = switch (hitAxis) {
							case 0 -> 0.80f;
							case 2 -> 0.72f;
							default -> stepY < 0 ? 1.0f : 0.62f;
						};
						// Crisp block-edge definition so blocks remain detailed in software CCTV mode
						double hx = origin.x + dx * t - bx;
						double hy = origin.y + dy * t - by;
						double hz = origin.z + dz * t - bz;
						double edge = Math.min(Math.min(Math.min(hx, 1.0 - hx), Math.min(hz, 1.0 - hz)), Math.min(hy, 1.0 - hy));
						if (edge < 0.06) {
							shade *= 0.84f;
						}
						float skyLight = (level.getBrightness(LightLayer.SKY, mpos) / 15.0f) * sunFactor;
						float blkLight = level.getBrightness(LightLayer.BLOCK, mpos) / 15.0f;
						float lightFactor = Math.max(0.18f, Math.max(skyLight, blkLight));
						float fog = (float) Math.min(0.65, t / MAX_DIST);
						int fogR = Math.round(120 * sunFactor + 10);
						int fogG = Math.round(150 * sunFactor + 14);
						int fogB = Math.round(185 * sunFactor + 26);
						int r = Math.min(255, Math.round(((rgb >>> 16) & 0xFF) * shade * lightFactor * (1 - fog) + fogR * fog));
						int g = Math.min(255, Math.round(((rgb >>> 8) & 0xFF) * shade * lightFactor * (1 - fog) + fogG * fog));
						int b = Math.min(255, Math.round((rgb & 0xFF) * shade * lightFactor * (1 - fog) + fogB * fog));
						state.pixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
						state.depthBuf[idx] = (float) t;
						return;
					}
				}
			}
			if (tMaxX < tMaxY && tMaxX < tMaxZ) {
				t = tMaxX; tMaxX += tDeltaX; bx += stepX; hitAxis = 0;
			} else if (tMaxY < tMaxZ) {
				t = tMaxY; tMaxY += tDeltaY; by += stepY; hitAxis = 1;
			} else {
				t = tMaxZ; tMaxZ += tDeltaZ; bz += stepZ; hitAxis = 2;
			}
		}
		float skyBlend = (float) Math.max(0.0, Math.min(1.0, (ny + 1.0) * 0.5));
		int r = Math.round((135 - 55 * skyBlend) * sunFactor + 10);
		int g = Math.round((175 - 45 * skyBlend) * sunFactor + 14);
		int b = Math.round((215 + 30 * skyBlend) * sunFactor + 28);
		state.pixels[idx] = 0xFF000000 | (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
		state.depthBuf[idx] = MAX_DIST;
	}

	public static void clear() {
		capturing = false;
		REAL_CAPTURE_IN_FLIGHT.set(false);
		IrisCompat.releaseBackupTextures();
		Minecraft mc = Minecraft.getInstance();
		for (FeedState s : FEEDS.values()) {
			mc.getTextureManager().release(s.textureId);
		}
		FEEDS.clear();
	}
}
