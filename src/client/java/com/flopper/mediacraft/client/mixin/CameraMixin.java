package com.flopper.mediacraft.client.mixin;

import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class CameraMixin {
	@Shadow
	private boolean detached;

	@Shadow
	protected abstract void setRotation(float yRot, float xRot);

	@Shadow
	protected abstract void setPosition(Vec3 pos);

	@Inject(method = "alignWithEntity", at = @At("HEAD"), cancellable = true)
	private void mediacraft$overrideSecurityCameraTransform(float partialTick, CallbackInfo ci) {
		if (LiveSecurityCameraRenderer.isCapturing()) {
			this.detached = true;
			this.setRotation(LiveSecurityCameraRenderer.getCaptureYaw(), LiveSecurityCameraRenderer.getCapturePitch());
			this.setPosition(LiveSecurityCameraRenderer.getCaptureOrigin());
			ci.cancel();
		}
	}

	@Inject(method = "calculateFov", at = @At("HEAD"), cancellable = true)
	private void mediacraft$overrideSecurityCameraFov(float partialTick, CallbackInfoReturnable<Float> cir) {
		if (LiveSecurityCameraRenderer.isCapturing()) {
			cir.setReturnValue(LiveSecurityCameraRenderer.getCaptureFov());
		}
	}
}
