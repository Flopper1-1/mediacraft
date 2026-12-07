package com.flopper.mediacraft.client.mixin;

import com.flopper.mediacraft.client.audio.MediaCraftChannelExt;
import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.audio.SoundBufferPcmCache;
import com.flopper.mediacraft.core.BodycamHelper;
import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;

@Mixin(Channel.class)
public class ChannelMixin implements MediaCraftChannelExt {
	@Shadow
	@Final
	private int source;

	@Unique
	private Vec3 mediacraft$pos = Vec3.ZERO;
	@Unique
	private float mediacraft$volume = 1.0f;
	@Unique
	private boolean mediacraft$relative = false;
	@Unique
	private SoundSource mediacraft$soundSource = SoundSource.MASTER;

	@Override
	public void mediacraft$setSoundSource(SoundSource source) {
		this.mediacraft$soundSource = source != null ? source : SoundSource.MASTER;
	}

	@Override
	public SoundSource mediacraft$getSoundSource() {
		return this.mediacraft$soundSource;
	}

	@Unique
	private boolean mediacraft$isBlockedByHeadphones() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || !BodycamHelper.hasHeadphonesEquipped(mc.player)) {
			return false;
		}
		return this.mediacraft$soundSource != SoundSource.UI
				&& this.mediacraft$soundSource != SoundSource.RECORDS
				&& this.mediacraft$soundSource != SoundSource.MUSIC;
	}

	@Override
	public void mediacraft$refreshHeadphonesGain() {
		float gain = mediacraft$isBlockedByHeadphones() ? 0.0f : this.mediacraft$volume;
		AL10.alSourcef(this.source, AL10.AL_GAIN, gain);
	}

	@Inject(method = "setSelfPosition", at = @At("HEAD"))
	private void mediacraft$trackPos(Vec3 pos, CallbackInfo ci) {
		this.mediacraft$pos = pos;
	}

	@Inject(method = "setVolume", at = @At("HEAD"), cancellable = true)
	private void mediacraft$trackVolume(float vol, CallbackInfo ci) {
		// Always store real unmuted volume for recording mix even when Headphones silence speaker output
		this.mediacraft$volume = vol;
		if (mediacraft$isBlockedByHeadphones()) {
			AL10.alSourcef(this.source, AL10.AL_GAIN, 0.0f);
			ci.cancel();
		}
	}

	@Inject(method = "play", at = @At("HEAD"))
	private void mediacraft$muteOnPlayIfHeadphones(CallbackInfo ci) {
		if (mediacraft$isBlockedByHeadphones()) {
			AL10.alSourcef(this.source, AL10.AL_GAIN, 0.0f);
		}
	}

	@Inject(method = "setRelative", at = @At("HEAD"))
	private void mediacraft$trackRelative(boolean relative, CallbackInfo ci) {
		this.mediacraft$relative = relative;
	}

	@Inject(method = "attachStaticBuffer", at = @At("HEAD"))
	private void mediacraft$tapStaticBuffer(SoundBuffer buffer, CallbackInfo ci) {
		if (this.mediacraft$soundSource == SoundSource.UI) {
			return;
		}
		SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
		if (!mixer.isRecording()) {
			return;
		}
		SoundBufferPcmCache.CachedPcm cached = SoundBufferPcmCache.get(buffer);
		if (cached != null) {
			mixer.mixInGameShorts(
					cached.samples(),
					cached.sampleRate(),
					cached.channels(),
					this.mediacraft$pos,
					this.mediacraft$volume,
					this.mediacraft$relative
			);
		}
	}

	@ModifyVariable(method = "attachBufferStream", at = @At("HEAD"), argsOnly = true)
	private AudioStream mediacraft$wrapAudioStream(AudioStream original) {
		if (original == null) {
			return null;
		}
		return new AudioStream() {
			@Override
			public AudioFormat getFormat() {
				return original.getFormat();
			}

			@Override
			public ByteBuffer read(int size) throws IOException {
				ByteBuffer buf = original.read(size);
				if (mediacraft$soundSource != SoundSource.UI) {
					SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
					if (mixer.isRecording() && buf != null && buf.hasRemaining()) {
						mixer.mixInGameBytes(
								buf,
								original.getFormat(),
								mediacraft$pos,
								mediacraft$volume,
								mediacraft$relative
						);
					}
				}
				return buf;
			}

			@Override
			public void close() throws IOException {
				original.close();
			}
		};
	}
}
