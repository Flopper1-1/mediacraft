package com.flopper.mediacraft.client.mixin;

import com.flopper.mediacraft.client.audio.SoundBufferPcmCache;
import com.mojang.blaze3d.audio.SoundBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.util.OptionalInt;

@Mixin(SoundBuffer.class)
public class SoundBufferMixin {
	@Shadow
	private ByteBuffer data;
	@Shadow
	@Final
	private AudioFormat format;

	@Inject(method = "getAlBuffer", at = @At("HEAD"))
	private void mediacraft$cachePcmBeforeUpload(CallbackInfoReturnable<OptionalInt> cir) {
		if (this.data != null) {
			SoundBufferPcmCache.captureIfNeeded((SoundBuffer) (Object) this, this.data, this.format);
		}
	}
}
