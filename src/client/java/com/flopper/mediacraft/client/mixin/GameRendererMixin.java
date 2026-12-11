package com.flopper.mediacraft.client.mixin;

import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.client.live.GameRendererCaptureHelper;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.WindowRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin implements GameRendererCaptureHelper {
	@Shadow
	@Final
	private GameRenderState gameRenderState;

	@Shadow
	@Final
	private RenderTarget mainRenderTarget;

	@Shadow
	@Final
	private Lightmap lightmap;

	@Shadow
	@Final
	private GlobalSettingsUniform globalSettingsUniform;

	@Override
	public void mediacraft$clearMainTarget() {
		if (this.mainRenderTarget != null
				&& this.mainRenderTarget.getColorTexture() != null
				&& this.mainRenderTarget.getDepthTexture() != null) {
			RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
					this.mainRenderTarget.getColorTexture(),
					new Vector4f(0.0F, 0.0F, 0.0F, 0.0F),
					this.mainRenderTarget.getDepthTexture(),
					0.0
			);
		}
	}

	@Override
	public void mediacraft$prepareOffscreenLevelRender() {
		mediacraft$clearMainTarget();
		WindowRenderState win = this.gameRenderState.windowRenderState;
		OptionsRenderState opts = this.gameRenderState.optionsRenderState;
		LevelRenderState lrs = this.gameRenderState.levelRenderState;
		boolean shouldRender = this.gameRenderState.shouldRenderLevel;
		this.globalSettingsUniform.update(
				win.width,
				win.height,
				opts.glintStrength,
				shouldRender ? lrs.gameTime : 0L,
				shouldRender ? lrs.worldPartialTicks : 0.0F,
				opts.menuBackgroundBlurriness,
				lrs.cameraRenderState.pos,
				opts.textureFiltering == TextureFilteringMethod.RGSS
		);
		this.lightmap.render(this.gameRenderState.lightmapRenderState);
	}

	@Inject(method = "extract", at = @At("HEAD"))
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
