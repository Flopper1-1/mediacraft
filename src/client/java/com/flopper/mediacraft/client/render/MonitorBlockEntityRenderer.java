package com.flopper.mediacraft.client.render;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.MonitorMultiblockHelper;
import com.flopper.mediacraft.client.compat.IrisCompat;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.live.LiveStreamClientCache;
import com.flopper.mediacraft.client.live.MonitorVideoPlaybackManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;

/**
 * Renders one seamless live screen spanning width x height blocks across a multi-block Monitor wall.
 */
public class MonitorBlockEntityRenderer implements BlockEntityRenderer<MonitorBlockEntity, MonitorBlockEntityRenderer.MonitorRenderState> {
	private static final Identifier STANDBY_TEX = Identifier.withDefaultNamespace("textures/block/black_concrete.png");

	public static class MonitorRenderState extends BlockEntityRenderState {
		public boolean isController = false;
		public int width = 1;
		public int height = 1;
		public Direction facing = Direction.NORTH;
		public Identifier screenTexture = null;
	}

	public MonitorBlockEntityRenderer(BlockEntityRendererProvider.Context ctx) {
	}

	@Override
	public MonitorRenderState createRenderState() {
		return new MonitorRenderState();
	}

	@Override
	public boolean shouldRenderOffScreen() {
		return true;
	}

	@Override
	public int getViewDistance() {
		return 64;
	}

	@Override
	public void extractRenderState(
			MonitorBlockEntity mbe,
			MonitorRenderState state,
			float partialTick,
			Vec3 cameraPos,
			@Nullable ModelFeatureRenderer.CrumblingOverlay crumblingOverlay
	) {
		BlockEntityRenderState.extractBase(mbe, state, crumblingOverlay);
		state.isController = mbe.isController();
		state.width = mbe.getScreenWidth();
		state.height = mbe.getScreenHeight();
		state.facing = mbe.getFacing();

		if (!state.isController) {
			state.screenTexture = null;
			return;
		}
		if (IrisCompat.isRenderingShadowPass() || !isMonitorInView(mbe, cameraPos)) {
			state.screenTexture = STANDBY_TEX;
			return;
		}
		Identifier tex = null;
		Identifier localDim = mbe.getLevel() != null ? mbe.getLevel().dimension().identifier() : null;
		if (mbe.getLinkedVideoCameraId().isPresent() && localDim != null) {
			tex = LiveStreamClientCache.getTexture(mbe.getControllerPos(), localDim);
		} else if (mbe.getLinkedCameraPos().isPresent()) {
			BlockPos camPos = mbe.getLinkedCameraPos().get();
			Identifier camDim = mbe.getLinkedCameraDim().orElse(localDim);
			if (mbe.canConnectToCamera(mbe.getLevel(), camPos, camDim)) {
				boolean sameDim = camDim == null || camDim.equals(localDim);
				tex = sameDim
						? LiveSecurityCameraRenderer.getFeedTexture(camPos)
						: LiveStreamClientCache.getTexture(mbe.getControllerPos(), localDim);
			}
		} else if (mbe.isVideoPlaying()) {
			tex = MonitorVideoPlaybackManager.getCurrentTexture(mbe);
		}
		state.screenTexture = tex != null ? tex : STANDBY_TEX;
	}

	private static boolean isMonitorInView(MonitorBlockEntity mbe, Vec3 cameraPos) {
		if (LiveSecurityCameraRenderer.isCapturing()) {
			return false;
		}
		BlockPos start = mbe.getBlockPos();
		Direction facing = mbe.getFacing();
		Direction right = MonitorMultiblockHelper.screenRight(facing);
		BlockPos end = start.relative(right, Math.max(1, mbe.getScreenWidth()) - 1)
				.above(Math.max(1, mbe.getScreenHeight()) - 1);

		AABB box = new AABB(
				Math.min(start.getX(), end.getX()),
				start.getY(),
				Math.min(start.getZ(), end.getZ()),
				Math.max(start.getX(), end.getX()) + 1.0,
				end.getY() + 1.0,
				Math.max(start.getZ(), end.getZ()) + 1.0
		);
		Vec3 center = box.getCenter();
		double distSq = center.distanceToSqr(cameraPos);
		if (distSq > 48.0 * 48.0) {
			return false;
		}
		Vec3 toCam = cameraPos.subtract(center);
		double frontDot = toCam.x * facing.getStepX() + toCam.z * facing.getStepZ();
		if (frontDot < -0.05) {
			return false;
		}
		Camera cam = Minecraft.getInstance().gameRenderer.getMainCamera();
		Frustum frustum = cam.getCullFrustum();
		if (frustum != null && !frustum.isVisible(box)) {
			return false;
		}
		if (distSq > 16.0) {
			Vector3fc fwd = cam.forwardVector();
			Vec3 dir = center.subtract(cameraPos).normalize();
			double lookDot = fwd.x() * dir.x + fwd.y() * dir.y + fwd.z() * dir.z;
			if (lookDot < 0.05) {
				return false;
			}
		}
		Level level = mbe.getLevel();
		if (level == null) {
			return false;
		}
		int minBX = Math.min(start.getX(), end.getX());
		int minBY = start.getY();
		int minBZ = Math.min(start.getZ(), end.getZ());
		int maxBX = Math.max(start.getX(), end.getX());
		int maxBY = end.getY();
		int maxBZ = Math.max(start.getZ(), end.getZ());

		double spanW = Math.max(1, mbe.getScreenWidth());
		double spanH = Math.max(1, mbe.getScreenHeight());
		Vec3 screenOrigin = new Vec3(
				start.getX() + 0.5 - 0.5 * right.getStepX() + 0.52 * facing.getStepX(),
				start.getY(),
				start.getZ() + 0.5 - 0.5 * right.getStepZ() + 0.52 * facing.getStepZ()
		);
		double[][] sampleUV = {
				{0.5, 0.5},
				{0.15, 0.15},
				{0.15, 0.85},
				{0.85, 0.15},
				{0.85, 0.85}
		};
		for (double[] uv : sampleUV) {
			Vec3 target = screenOrigin.add(
					right.getStepX() * (uv[0] * spanW),
					uv[1] * spanH,
					right.getStepZ() * (uv[0] * spanW)
			);
			if (hasLineOfSight(level, cameraPos, target, minBX, minBY, minBZ, maxBX, maxBY, maxBZ)) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasLineOfSight(
			Level level, Vec3 from, Vec3 to,
			int minBX, int minBY, int minBZ, int maxBX, int maxBY, int maxBZ
	) {
		Boolean blocked = BlockGetter.traverseBlocks(from, to, null, (ctx, pos) -> {
			if (pos.getX() >= minBX && pos.getX() <= maxBX
					&& pos.getY() >= minBY && pos.getY() <= maxBY
					&& pos.getZ() >= minBZ && pos.getZ() <= maxBZ) {
				return null;
			}
			BlockState bs = level.getBlockState(pos);
			if (!bs.canOcclude()) {
				return null;
			}
			var shape = bs.getVisualShape(level, pos, CollisionContext.empty());
			if (shape.isEmpty()) {
				return null;
			}
			return shape.clip(from, to, pos) != null ? Boolean.TRUE : null;
		}, ctx -> Boolean.FALSE);
		return !Boolean.TRUE.equals(blocked);
	}

	@Override
	public void submit(
			MonitorRenderState state,
			PoseStack poseStack,
			SubmitNodeCollector collector,
			CameraRenderState cameraState
	) {
		if (!state.isController || state.screenTexture == null || IrisCompat.isRenderingShadowPass()) {
			return;
		}
		Direction facing = state.facing;
		Direction right = MonitorMultiblockHelper.screenRight(facing);
		float fx = facing.getStepX();
		float fz = facing.getStepZ();
		float rx = right.getStepX();
		float rz = right.getStepZ();

		// Local coordinates relative to controller block [0..1]^3 (extra Z-offset prevents shader depth glitching)
		float baseX = 0.5F - 0.5F * rx + 0.509F * fx;
		float baseZ = 0.5F - 0.5F * rz + 0.509F * fz;
		float margin = 0.05F;
		float spanW = Math.max(0.2F, state.width - margin * 2.0F);
		float spanH = Math.max(0.2F, state.height - margin * 2.0F);

		float x0 = baseX + rx * margin;
		float z0 = baseZ + rz * margin;
		float x1 = x0 + rx * spanW;
		float z1 = z0 + rz * spanW;
		float y0 = margin;
		float y1 = margin + spanH;

		int light = 0x00F000F0; // Self-lit screen
		int tint = state.screenTexture == STANDBY_TEX ? 0xFF151820 : 0xFFFFFFFF;

		collector.submitCustomGeometry(poseStack, RenderTypes.entitySolidZOffsetForward(state.screenTexture), (pose, vc) -> {
			emitScreenQuad(pose, vc, x0, y0, z0, x1, y1, z1, fx, fz, light, tint);
		});
	}

	private static void emitScreenQuad(
			PoseStack.Pose pose,
			VertexConsumer vc,
			float x0, float y0, float z0,
			float x1, float y1, float z1,
			float nx, float nz,
			int light,
			int argb
	) {
		vc.addVertex(pose, x0, y1, z0).setColor(argb).setUv(0.0F, 0.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, 0, nz);
		vc.addVertex(pose, x0, y0, z0).setColor(argb).setUv(0.0F, 1.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, 0, nz);
		vc.addVertex(pose, x1, y0, z1).setColor(argb).setUv(1.0F, 1.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, 0, nz);
		vc.addVertex(pose, x1, y1, z1).setColor(argb).setUv(1.0F, 0.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, 0, nz);
	}
}
