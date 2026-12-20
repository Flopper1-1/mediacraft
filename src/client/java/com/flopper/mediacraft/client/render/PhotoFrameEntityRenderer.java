package com.flopper.mediacraft.client.render;

import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import com.flopper.mediacraft.entity.PhotoFrameEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;

import java.util.Optional;
import java.util.UUID;

/**
 * Renders wall-mounted PhotoFrameEntity with wooden border and dynamic photograph texture.
 */
public class PhotoFrameEntityRenderer extends EntityRenderer<PhotoFrameEntity, PhotoFrameEntityRenderer.PhotoFrameRenderState> {
	private static final Identifier FRAME_WOOD_TEX = Identifier.withDefaultNamespace("textures/block/oak_planks.png");

	public static class PhotoFrameRenderState extends EntityRenderState {
		public Direction direction = Direction.NORTH;
		public UUID mediaId = null;
		public int lightCoords = 0x00F000F0;
	}

	public PhotoFrameEntityRenderer(EntityRendererProvider.Context context) {
		super(context);
	}

	@Override
	public PhotoFrameRenderState createRenderState() {
		return new PhotoFrameRenderState();
	}

	@Override
	public void extractRenderState(PhotoFrameEntity entity, PhotoFrameRenderState state, float partialTick) {
		super.extractRenderState(entity, state, partialTick);
		state.direction = entity.getDirection();
		state.lightCoords = this.getPackedLightCoords(entity, partialTick);
		Optional<PrintedPhotoData> data = entity.getPhotoData();
		state.mediaId = data.map(PrintedPhotoData::mediaId).orElse(null);
	}

	@Override
	public void submit(
			PhotoFrameRenderState state,
			PoseStack poseStack,
			SubmitNodeCollector collector,
			CameraRenderState cameraState
	) {
		super.submit(state, poseStack, collector, cameraState);

		poseStack.pushPose();
		poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - state.direction.toYRot()));

		float halfW = 0.44F;
		float halfH = 0.27F;
		float border = 0.035F;
		int light = state.lightCoords;

		// Back wooden border quad
		collector.submitCustomGeometry(poseStack, RenderTypes.entitySolid(FRAME_WOOD_TEX), (pose, vc) -> {
			emitQuad(pose, vc, -halfW, -halfH, 0.015F, halfW, halfH, 0.015F, light, 0xFF8B5A2B);
		});

		// Photo face quad
		Identifier photoTex = state.mediaId != null ? ClientMediaCache.getOrRequestPhotoTexture(state.mediaId) : null;
		if (photoTex != null) {
			collector.submitCustomGeometry(poseStack, RenderTypes.entityCutout(photoTex), (pose, vc) -> {
				emitQuad(
						pose, vc,
						-(halfW - border), -(halfH - border), 0.020F,
						(halfW - border), (halfH - border), 0.020F,
						light, 0xFFFFFFFF
				);
			});
		}

		poseStack.popPose();
	}

	private static void emitQuad(
			PoseStack.Pose pose,
			VertexConsumer vc,
			float x0, float y0, float z,
			float x1, float y1, float z2,
			int light,
			int argb
	) {
		vc.addVertex(pose, x0, y1, z).setColor(argb).setUv(0.0F, 0.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
		vc.addVertex(pose, x0, y0, z).setColor(argb).setUv(0.0F, 1.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
		vc.addVertex(pose, x1, y0, z2).setColor(argb).setUv(1.0F, 1.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
		vc.addVertex(pose, x1, y1, z2).setColor(argb).setUv(1.0F, 0.0F)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
	}
}
