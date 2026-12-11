package com.flopper.mediacraft.client.live;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.client.compat.IrisCompat;
import com.flopper.mediacraft.media.McavContainer;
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
	private static final long ACTIVE_REQUEST_TTL_MS = 350L;

	private static final class FeedState {
		final DynamicTexture texture;
		final Identifier textureId;
		final int[] pixels = new int[FEED_W * FEED_H];
		final float[] depthBuf = new float[FEED_W * FEED_H];
		long lastUpdateMs = 0L;
		long lastRequestedMs = 0L;
		boolean hasRealFrame = false;

		FeedState(BlockPos pos) {
			NativeImage img = new NativeImage(FEED_W, FEED_H, false);
			this.textureId = MediaCraftMod.id("dynamic/cam_" + pos.getX() + "_" + pos.getY() + "_" + pos.getZ());
			this.texture = new DynamicTexture(() -> "mediacraft_cam_" + pos.toShortString(), img);
			Minecraft.getInstance().getTextureManager().register(this.textureId, this.texture);
		}
	}

	private static final Map<BlockPos, FeedState> FEEDS = new ConcurrentHashMap<>();
	private static final AtomicBoolean REAL_CAPTURE_IN_FLIGHT = new AtomicBoolean(false);
	private static int roundRobinCursor = 0;
	private static volatile long lastRealCaptureMs = 0L;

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

	public static Identifier getFeedTexture(BlockPos camPos) {
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null) return null;
		if (!(level.getBlockEntity(camPos) instanceof SecurityCameraBlockEntity cam) || !cam.isActive()) {
			return null;
		}
		FeedState state = FEEDS.computeIfAbsent(camPos.immutable(), FeedState::new);
		long now = System.currentTimeMillis();
		state.lastRequestedMs = now;
		if (!state.hasRealFrame && now - state.lastUpdateMs >= FRAME_INTERVAL_MS) {
			state.lastUpdateMs = now;
			renderSoftwareWorldFeed(level, cam, state);
		}
		return state.textureId;
	}

	/**
	 * Returns the latest captured 256x144 ARGB frame for 144p CCTV recording.
	 */
	public static int[] captureFeedPixels(BlockPos camPos) {
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null) return null;
		if (!(level.getBlockEntity(camPos) instanceof SecurityCameraBlockEntity cam) || !cam.isActive()) {
			return null;
		}
		FeedState state = FEEDS.computeIfAbsent(camPos.immutable(), FeedState::new);
		long now = System.currentTimeMillis();
		state.lastRequestedMs = now;
		if (!state.hasRealFrame && now - state.lastUpdateMs >= FRAME_INTERVAL_MS) {
			state.lastUpdateMs = now;
			renderSoftwareWorldFeed(level, cam, state);
		}
		return state.pixels.clone();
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
		if (IrisCompat.isShaderPackInUse() && (now - lastRealCaptureMs) < 40L) {
			return;
		}
		List<SecurityCameraBlockEntity> due = new ArrayList<>();
		for (SecurityCameraBlockEntity cam : SecurityCameraBlockEntity.getLoadedCameras()) {
			if (cam.getLevel() != level || !cam.isActive()) continue;
			FeedState state = FEEDS.get(cam.getBlockPos());
			boolean wanted = cam.isRecording()
					|| (state != null && (now - state.lastRequestedMs) <= ACTIVE_REQUEST_TTL_MS);
			if (!wanted) continue;
			if (state == null || (now - state.lastUpdateMs) >= FRAME_INTERVAL_MS) {
				due.add(cam);
			}
		}
		if (due.isEmpty()) {
			return;
		}

		SecurityCameraBlockEntity target = due.get(Math.floorMod(roundRobinCursor++, due.size()));
		FeedState state = FEEDS.computeIfAbsent(target.getBlockPos().immutable(), FeedState::new);
		state.lastUpdateMs = now;

		Direction facing = target.getFacing();
		float baseYaw = switch (facing) {
			case SOUTH -> 0.0f;
			case WEST -> 90.0f;
			case NORTH -> 180.0f;
			case EAST -> -90.0f;
			default -> 0.0f;
		};
		float yaw = baseYaw + target.getEffectiveYawOffset();
		float pitch = target.getPitch();
		float yawRad = (float) Math.toRadians(yaw);
		float pitchRad = (float) Math.toRadians(pitch);
		double cosP = Math.cos(pitchRad);
		Vec3 forward = new Vec3(-Math.sin(yawRad) * cosP, -Math.sin(pitchRad), Math.cos(yawRad) * cosP).normalize();

		AttachFace face = target.getAttachFace();
		double yBias = face == AttachFace.CEILING ? -0.35 : (face == AttachFace.FLOOR ? 0.25 : -0.05);
		double zoom = Math.max(1.0, Math.min(4.0, target.getZoom()));

		captureOrigin = Vec3.atCenterOf(target.getBlockPos()).add(forward.scale(0.42)).add(0.0, yBias, 0.0);
		captureYaw = yaw;
		capturePitch = pitch;
		captureFov = (float) (70.0 / zoom);

		if (!REAL_CAPTURE_IN_FLIGHT.compareAndSet(false, true)) {
			return;
		}
		lastRealCaptureMs = now;
		AutoCloseable irisIsolation = IrisCompat.beginIsolatedCapture();
		capturing = true;
		try {
			gr.setRenderBlockOutline(false);
			gr.update(dt);
			gr.extract(dt, true);
			if (gr instanceof GameRendererCaptureHelper helper) {
				helper.mediacraft$prepareOffscreenLevelRender();
			}
			gr.renderLevel();
			Screenshot.takeScreenshot(gr.mainRenderTarget(), img -> {
				try {
					int srcW = img.getWidth();
					int srcH = img.getHeight();
					int[] raw = img.getPixels();
					int[] scaled = McavContainer.scaleArgbBilinear(raw, srcW, srcH, FEED_W, FEED_H);
					System.arraycopy(scaled, 0, state.pixels, 0, FEED_W * FEED_H);
					stampLiveIndicator(state.pixels, target.isRecording());
					NativeImage texImg = state.texture.getPixels();
					if (texImg != null) {
						for (int y = 0; y < FEED_H; y++) {
							int row = y * FEED_W;
							for (int x = 0; x < FEED_W; x++) {
								texImg.setPixel(x, y, state.pixels[row + x]);
							}
						}
						state.texture.upload();
					}
					state.hasRealFrame = true;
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
			gr.update(dt);
		}
	}

	private static void stampLiveIndicator(int[] pixels, boolean recording) {
		// Crisp CCTV viewfinder corner brackets & live status pill
		int bracket = 0xCCFFFFFF;
		int len = 10;
		for (int i = 0; i < len; i++) {
			setPx(pixels, 4 + i, 4, bracket);
			setPx(pixels, 4, 4 + i, bracket);
			setPx(pixels, FEED_W - 5 - i, 4, bracket);
			setPx(pixels, FEED_W - 5, 4 + i, bracket);
			setPx(pixels, 4 + i, FEED_H - 5, bracket);
			setPx(pixels, 4, FEED_H - 5 - i, bracket);
			setPx(pixels, FEED_W - 5 - i, FEED_H - 5, bracket);
			setPx(pixels, FEED_W - 5, FEED_H - 5 - i, bracket);
		}
		// Dark backing pill around live dot
		for (int y = 6; y < 14; y++) {
			for (int x = 7; x < 17; x++) {
				pixels[y * FEED_W + x] = 0xAA101318;
			}
		}
		boolean blink = ((System.currentTimeMillis() / 500L) % 2) == 0;
		if (blink) {
			int dotColor = recording ? 0xFFFF3333 : 0xFF33FF77;
			for (int y = 8; y < 12; y++) {
				for (int x = 9; x < 15; x++) {
					pixels[y * FEED_W + x] = dotColor;
				}
			}
		}
	}

	private static void setPx(int[] pixels, int x, int y, int argb) {
		if (x >= 0 && x < FEED_W && y >= 0 && y < FEED_H) {
			pixels[y * FEED_W + x] = argb;
		}
	}

	private static void renderSoftwareWorldFeed(ClientLevel level, SecurityCameraBlockEntity cam, FeedState state) {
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

		long dayTime = level.getDefaultClockTime() % 24000L;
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
		NativeImage img = state.texture.getPixels();
		if (img != null) {
			for (int y = 0; y < FEED_H; y++) {
				int row = y * FEED_W;
				for (int x = 0; x < FEED_W; x++) {
					img.setPixel(x, y, state.pixels[row + x]);
				}
			}
			state.texture.upload();
		}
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
