package com.flopper.mediacraft.client.mixin;

import com.flopper.mediacraft.client.audio.MediaCraftChannelExt;
import com.flopper.mediacraft.core.BodycamHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Tags newly acquired Channels with their SoundSource before setVolume/attach/play runs,
 * and updates live channel gains when equipping/removing Noise-Canceling Headphones.
 * Unlike cancelling SoundEngine.play, world sounds still stream to ChannelMixin for recording!
 */
@Mixin(SoundEngine.class)
public class SoundEngineMixin {
	@Shadow
	@Final
	private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

	@Unique
	private boolean mediacraft$lastHeadphones = false;

	@Redirect(
			method = "play",
			at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;join()Ljava/lang/Object;")
	)
	private Object mediacraft$tagHandleEarly(CompletableFuture<ChannelAccess.ChannelHandle> future, SoundInstance soundInstance) {
		ChannelAccess.ChannelHandle handle = future.join();
		if (handle != null && soundInstance != null) {
			SoundSource src = soundInstance.getSource();
			handle.execute(channel -> {
				if ((Object) channel instanceof MediaCraftChannelExt ext) {
					ext.mediacraft$setSoundSource(src);
				}
			});
		}
		return handle;
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void mediacraft$syncHeadphonesGainOnChange(boolean paused, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		boolean wearing = mc.player != null && BodycamHelper.hasHeadphonesEquipped(mc.player);
		if (wearing != this.mediacraft$lastHeadphones) {
			this.mediacraft$lastHeadphones = wearing;
			for (ChannelAccess.ChannelHandle handle : instanceToChannel.values()) {
				handle.execute(channel -> {
					if ((Object) channel instanceof MediaCraftChannelExt ext) {
						ext.mediacraft$refreshHeadphonesGain();
					}
				});
			}
		}
	}
}
