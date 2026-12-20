package com.flopper.mediacraft.client.mixin;

import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.client.live.GameRendererCaptureHelper;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin implements GameRendererCaptureHelper {
	@Override
	public void mediacraft$clearMainTarget() {
		RenderTarget mainTarget = Minecraft.getInstance().getMainRenderTarget();
		if (mainTarget != null
				&& mainTarget.getColorTexture() != null
				&& mainTarget.getDepthTexture() != null) {
			RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
					mainTarget.getColorTexture(),
					0,
					mainTarget.getDepthTexture(),
					1.0
			);
		}
	}

	@Override
	public void mediacraft$prepareOffscreenLevelRender(DeltaTracker deltaTracker) {
		mediacraft$clearMainTarget();
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void mediacraft$captureActiveSecurityCamera(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
		LiveSecurityCameraRenderer.maybeRenderNextCamera((GameRenderer) (Object) this, deltaTracker, renderLevel);
		ShaderFramebufferCapture.getInstance().maybeCaptureFirstPersonPass((GameRenderer) (Object) this, deltaTracker, renderLevel);
	}

	@Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
	private void mediacraft$hideHandDuringSecurityCameraCapture(CallbackInfo ci) {
		if (LiveSecurityCameraRenderer.isCapturing()) {
			ci.cancel();
		}
	}

	@Inject(method = "renderLevel", at = @At("TAIL"))
	private void mediacraft$capturePostShaderFrame(CallbackInfo ci) {
		if (!LiveSecurityCameraRenderer.isCapturing() && !ShaderFramebufferCapture.getInstance().isFirstPersonCapturing()) {
			ShaderFramebufferCapture.getInstance().onPostLevelRender();
		}
	}
}
