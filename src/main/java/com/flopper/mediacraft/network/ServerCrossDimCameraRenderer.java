package com.flopper.mediacraft.network;

import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.PanoramaProjector;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side renderer & relay helper for cross-dimensional Monitor <-> Security Camera streams.
 * Uses Minecraft's server world when no client is near the remote Security Camera (e.g. Singleplayer).
 */
public final class ServerCrossDimCameraRenderer {
	public static final int W = 256;
	public static final int H = 144;
	private static final int MAX_DIST = 48;

	private static final Map<String, Long> LAST_RENDER_MS = new ConcurrentHashMap<>();
	private static final Map<String, Long> LAST_CLIENT_RELAY_MS = new ConcurrentHashMap<>();
	private static int tickCounter = 0;

	private ServerCrossDimCameraRenderer() {
	}

	public static void noteClientRelay(BlockPos monitorPos, String monitorDim) {
		LAST_CLIENT_RELAY_MS.put(MediaNetworkState.blockKey(monitorPos, monitorDim), System.currentTimeMillis());
	}

	public static void clear() {
		LAST_RENDER_MS.clear();
		LAST_CLIENT_RELAY_MS.clear();
		tickCounter = 0;
	}

	public static void tick(MinecraftServer server) {
		if (server == null || (++tickCounter % 6) != 0) {
			return;
		}
		long now = System.currentTimeMillis();
		MediaNetworkState net = MediaNetworkState.getServerState();
		for (MediaNetworkState.MonitorEntry mon : net.getAllMonitors()) {
			if (!mon.hasLinkedCam || mon.camDimId == null || mon.camDimId.equals(mon.dimId)) {
				continue;
			}
			String key = MediaNetworkState.blockKey(mon.pos(), mon.dimId);
			Long relayTs = LAST_CLIENT_RELAY_MS.get(key);
			if (relayTs != null && (now - relayTs) < 1200L) {
				continue;
			}
			Long prevTs = LAST_RENDER_MS.get(key);
			if (prevTs != null && (now - prevTs) < 350L) {
				continue;
			}

			ServerLevel monLevel = resolveLevel(server, mon.dimId);
			ServerLevel camLevel = resolveLevel(server, mon.camDimId);
			if (monLevel == null || camLevel == null) {
				continue;
			}
			List<ServerPlayer> viewers = monLevel.players().stream()
					.filter(p -> p.position().distanceToSqr(Vec3.atCenterOf(mon.pos())) <= 48.0 * 48.0)
					.toList();
			if (viewers.isEmpty()) {
				continue;
			}
			var reach = net.canMonitorReachTarget(
					mon.pos(), mon.dimId,
					Optional.ofNullable(mon.localTier()),
					Optional.ofNullable(mon.linkedServerUuid()),
					mon.deviceUuid(),
					mon.camPos(), mon.camDimId
			);
			if (!reach.connected() || reach.effectiveTier() == null || !reach.effectiveTier().supportsCrossDimension()) {
				continue;
			}
			BlockPos camPos = mon.camPos();
			if (camPos == null || !camLevel.isLoaded(camPos)) {
				continue;
			}
			if (!(camLevel.getBlockEntity(camPos) instanceof SecurityCameraBlockEntity cam) || !cam.isActive()) {
				continue;
			}

			LAST_RENDER_MS.put(key, now);
			boolean pano = cam.isPanoramic();
			int outW = pano ? PanoramaProjector.PANO_W : W;
			int outH = pano ? PanoramaProjector.PANO_H : H;
			int[] pixels = pano ? renderPanoramaFromServerLevel(camLevel, cam, outW, outH) : renderFromServerLevel(camLevel, cam);
			byte[] jpeg = encodeJpeg(pixels, outW, outH, 0.65f);
			if (jpeg != null && jpeg.length > 0) {
				Identifier monDimId = Identifier.parse(mon.dimId);
				ModNetworking.sendLiveFrameToPlayers(viewers, mon.pos(), monDimId, outW, outH, jpeg);
			}
		}
	}

	private static ServerLevel resolveLevel(MinecraftServer server, String dimStr) {
		try {
			Identifier id = Identifier.parse(dimStr);
			ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
			return server.getLevel(key);
		} catch (Exception ignored) {
			return null;
		}
	}

	private static int[] renderFromServerLevel(ServerLevel level, SecurityCameraBlockEntity cam) {
		int[] pixels = new int[W * H];
		float[] depthBuf = new float[W * H];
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
		Vec3 right = forward.cross(new Vec3(0, 1, 0));
		right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
		Vec3 up = right.cross(forward).normalize();

		AttachFace face = cam.getAttachFace();
		double yBias = face == AttachFace.CEILING ? -0.15 : (face == AttachFace.FLOOR ? 0.15 : 0.0);
		Vec3 origin = Vec3.atCenterOf(cam.getBlockPos()).add(forward.scale(0.55)).add(0.0, yBias, 0.0);

		double zoom = Math.max(1.0, Math.min(4.0, cam.getZoom()));
		double fovScaleX = 0.85 / zoom;
		double fovScaleY = fovScaleX * ((double) H / W);

		String dim = level.dimension().identifier().toString();
		boolean nether = dim.contains("nether");
		boolean end = dim.contains("the_end");
		long dayTime = level.getDefaultClockTime() % 24000L;
		float sunFactor = nether ? 0.55f : (end ? 0.35f
				: (dayTime < 12000L ? 1.0f : (dayTime < 13500L ? 0.45f : (dayTime > 22500L ? 0.55f : 0.16f))));

		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		int camX = cam.getBlockPos().getX();
		int camY = cam.getBlockPos().getY();
		int camZ = cam.getBlockPos().getZ();

		for (int py = 0; py < H; py++) {
			double ny = 1.0 - 2.0 * (py + 0.5) / H;
			for (int px = 0; px < W; px++) {
				double nx = 2.0 * (px + 0.5) / W - 1.0;
				double rx = forward.x + right.x * (nx * fovScaleX) + up.x * (ny * fovScaleY);
				double ry = forward.y + right.y * (nx * fovScaleX) + up.y * (ny * fovScaleY);
				double rz = forward.z + right.z * (nx * fovScaleX) + up.z * (ny * fovScaleY);
				double invLen = 1.0 / Math.sqrt(rx * rx + ry * ry + rz * rz);
				traceRay(level, origin, rx * invLen, ry * invLen, rz * invLen,
						camX, camY, camZ, mpos, pixels, depthBuf, py * W + px, ny, sunFactor, nether, end);
			}
		}

		AABB box = AABB.ofSize(origin, MAX_DIST * 2.0, MAX_DIST * 2.0, MAX_DIST * 2.0);
		List<Entity> entities = level.getEntities((Entity) null, box, e -> e instanceof LivingEntity);
		for (Entity ent : entities) {
			Vec3 rel = ent.position().add(0, ent.getBbHeight() * 0.5, 0).subtract(origin);
			double depth = rel.dot(forward);
			if (depth <= 0.6 || depth > MAX_DIST) continue;
			double sx = rel.dot(right) / (depth * fovScaleX);
			double sy = rel.dot(up) / (depth * fovScaleY);
			int cx = (int) ((sx + 1.0) * 0.5 * W);
			int cy = (int) ((1.0 - sy) * 0.5 * H);
			int boxHalfW = Math.max(2, (int) (ent.getBbWidth() * 0.45 * W / (depth * fovScaleX * 2.0)));
			int boxHalfH = Math.max(3, (int) (ent.getBbHeight() * 0.48 * H / (depth * fovScaleY * 2.0)));
			int baseColor = ent instanceof Player ? 0xFF4FB8FF : (ent instanceof Monster ? 0xFFE84A4A : 0xFF58D96C);
			int headColor = ent instanceof Player ? 0xFFFFCC99 : (ent instanceof Monster ? 0xFFFF7766 : 0xFF99EE88);
			for (int dy = -boxHalfH; dy <= boxHalfH; dy++) {
				int y = cy + dy;
				if (y < 0 || y >= H) continue;
				boolean isHead = dy < -boxHalfH / 3;
				for (int dx = -boxHalfW; dx <= boxHalfW; dx++) {
					int x = cx + dx;
					if (x < 0 || x >= W) continue;
					int idx = y * W + x;
					if ((float) depth < depthBuf[idx]) {
						depthBuf[idx] = (float) depth;
						pixels[idx] = isHead ? headColor : baseColor;
					}
				}
			}
		}
		return McavContainer.scaleArgbBilinear(pixels, W, H, W, H);
	}

	private static int[] renderPanoramaFromServerLevel(ServerLevel level, SecurityCameraBlockEntity cam, int outW, int outH) {
		int[] pixels = new int[outW * outH];
		float[] depthBuf = new float[outW * outH];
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

		String dim = level.dimension().identifier().toString();
		boolean nether = dim.contains("nether");
		boolean end = dim.contains("the_end");
		long dayTime = level.getDefaultClockTime() % 24000L;
		float sunFactor = nether ? 0.55f : (end ? 0.35f
				: (dayTime < 12000L ? 1.0f : (dayTime < 13500L ? 0.45f : (dayTime > 22500L ? 0.55f : 0.16f))));

		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		int camX = cam.getBlockPos().getX();
		int camY = cam.getBlockPos().getY();
		int camZ = cam.getBlockPos().getZ();

		for (int py = 0; py < outH; py++) {
			double ny = 1.0 - 2.0 * (py + 0.5) / outH;
			double phi = ny * (vSpanRad * 0.5) - pitchBiasRad;
			double cosPhi = Math.cos(phi);
			double dy = Math.sin(phi);
			for (int px = 0; px < outW; px++) {
				double theta = ((px + 0.5) / outW - 0.5) * (Math.PI * 2.0) + centerYawRad;
				double dx = -Math.sin(theta) * cosPhi;
				double dz = Math.cos(theta) * cosPhi;
				traceRay(level, origin, dx, dy, dz,
						camX, camY, camZ, mpos, pixels, depthBuf, py * outW + px, ny, sunFactor, nether, end);
			}
		}

		AABB box = AABB.ofSize(origin, MAX_DIST * 2.0, MAX_DIST * 2.0, MAX_DIST * 2.0);
		List<Entity> entities = level.getEntities((Entity) null, box, e -> e instanceof LivingEntity);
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
			int cx = (int) ((az / (Math.PI * 2.0) + 0.5) * outW);
			int cy = (int) ((0.5 - elev / vSpanRad) * outH);
			int boxHalfW = Math.max(2, (int) (ent.getBbWidth() * 0.4 * outW / (dist * Math.PI * 2.0)));
			int boxHalfH = Math.max(3, (int) (ent.getBbHeight() * 0.45 * outH / (dist * vSpanRad)));
			int baseColor = ent instanceof Player ? 0xFF4FB8FF : (ent instanceof Monster ? 0xFFE84A4A : 0xFF58D96C);
			int headColor = ent instanceof Player ? 0xFFFFCC99 : (ent instanceof Monster ? 0xFFFF7766 : 0xFF99EE88);
			for (int dy = -boxHalfH; dy <= boxHalfH; dy++) {
				int y = cy + dy;
				if (y < 0 || y >= outH) continue;
				boolean isHead = dy < -boxHalfH / 3;
				for (int dx = -boxHalfW; dx <= boxHalfW; dx++) {
					int x = Math.floorMod(cx + dx, outW);
					int idx = y * outW + x;
					if ((float) dist < depthBuf[idx]) {
						depthBuf[idx] = (float) dist;
						pixels[idx] = isHead ? headColor : baseColor;
					}
				}
			}
		}
		PanoramaProjector.stampPanoramaCompass(pixels, outW, outH, cam.isRecording());
		return pixels;
	}

	private static void traceRay(
			ServerLevel level, Vec3 origin, double dx, double dy, double dz,
			int camX, int camY, int camZ, BlockPos.MutableBlockPos mpos,
			int[] pixels, float[] depthBuf, int idx, double ny, float sunFactor, boolean nether, boolean end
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
				if (level.isLoaded(mpos)) {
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
							float skyLight = (level.getBrightness(LightLayer.SKY, mpos) / 15.0f) * sunFactor;
							float blkLight = level.getBrightness(LightLayer.BLOCK, mpos) / 15.0f;
							float lightFactor = Math.max(nether ? 0.35f : 0.20f, Math.max(skyLight, blkLight));
							float fog = (float) Math.min(0.65, t / MAX_DIST);
							int fogR = nether ? 75 : (end ? 18 : Math.round(120 * sunFactor + 10));
							int fogG = nether ? 18 : (end ? 12 : Math.round(150 * sunFactor + 14));
							int fogB = nether ? 16 : (end ? 28 : Math.round(185 * sunFactor + 26));
							int r = Math.min(255, Math.round(((rgb >>> 16) & 0xFF) * shade * lightFactor * (1 - fog) + fogR * fog));
							int g = Math.min(255, Math.round(((rgb >>> 8) & 0xFF) * shade * lightFactor * (1 - fog) + fogG * fog));
							int b = Math.min(255, Math.round((rgb & 0xFF) * shade * lightFactor * (1 - fog) + fogB * fog));
							pixels[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
							depthBuf[idx] = (float) t;
							return;
						}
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
		if (nether) {
			pixels[idx] = 0xFF3A0D0B;
		} else if (end) {
			pixels[idx] = 0xFF100A1A;
		} else {
			float skyBlend = (float) Math.max(0.0, Math.min(1.0, (ny + 1.0) * 0.5));
			int r = Math.round((135 - 55 * skyBlend) * sunFactor + 10);
			int g = Math.round((175 - 45 * skyBlend) * sunFactor + 14);
			int b = Math.round((215 + 30 * skyBlend) * sunFactor + 28);
			pixels[idx] = 0xFF000000 | (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
		}
		depthBuf[idx] = MAX_DIST;
	}

	public static byte[] encodeJpeg(int[] argb, int w, int h, float quality) {
		try {
			BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
			bi.setRGB(0, 0, w, h, argb, 0, w);
			ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
			Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
			if (!writers.hasNext()) {
				ImageIO.write(bi, "jpg", baos);
				return baos.toByteArray();
			}
			ImageWriter writer = writers.next();
			try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(baos)) {
				ImageWriteParam param = writer.getDefaultWriteParam();
				param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
				param.setCompressionQuality(Math.max(0.2f, Math.min(0.95f, quality)));
				writer.setOutput(out);
				writer.write(null, new IIOImage(bi, null, null), param);
			} finally {
				writer.dispose();
			}
			return baos.toByteArray();
		} catch (Exception ignored) {
			return null;
		}
	}
}
