package com.flopper.mediacraft.client.compat;

import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.core.BodycamHelper;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Simple Voice Chat integration plugin.
 * Captures every player's voice into SoftwareAudioMixer while recording, and mutes incoming
 * voice audio when the local player is wearing Headphones (blocking outside noise).
 */
public class VoiceChatCapturePlugin implements VoicechatPlugin {
	private static final short[] SILENT_AUDIO = new short[960];

	@Override
	public String getPluginId() {
		return "mediacraft";
	}

	@Override
	public void initialize(VoicechatApi api) {
		SoftwareAudioMixer.getInstance().setVoiceChatActive(true);
	}

	@Override
	public void registerEvents(EventRegistration registration) {
		SoftwareAudioMixer.getInstance().setVoiceChatActive(true);

		registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class, event -> {
			SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
			short[] raw = event.getRawAudio();
			if (mixer.isRecording() && raw != null && raw.length > 0) {
				Vec3 pos = null;
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && event.getEntityId() != null) {
					Entity speaker = mc.level.getEntity(event.getEntityId());
					if (speaker != null) {
						pos = speaker.getEyePosition();
					}
				}
				mixer.mixVoicePcm(raw, pos, Math.max(8.0f, event.getDistance()));
			}
			muteIfHeadphones(event);
		});

		registration.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, event -> {
			SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
			short[] raw = event.getRawAudio();
			if (mixer.isRecording() && raw != null && raw.length > 0) {
				var p = event.getPosition();
				Vec3 pos = p != null ? new Vec3(p.getX(), p.getY(), p.getZ()) : null;
				mixer.mixVoicePcm(raw, pos, Math.max(8.0f, event.getDistance()));
			}
			muteIfHeadphones(event);
		});

		registration.registerEvent(ClientReceiveSoundEvent.StaticSound.class, event -> {
			SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
			short[] raw = event.getRawAudio();
			if (mixer.isRecording() && raw != null && raw.length > 0) {
				mixer.mixVoicePcm(raw, null, 64.0f);
			}
			muteIfHeadphones(event);
		});

		registration.registerEvent(ClientSoundEvent.class, event -> {
			SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
			if (!mixer.isRecording()) return;
			short[] raw = event.getRawAudio();
			if (raw != null && raw.length > 0) {
				mixer.mixVoicePcm(raw, null, 64.0f);
			}
		});
	}

	private static void muteIfHeadphones(ClientReceiveSoundEvent event) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null && BodycamHelper.hasHeadphonesEquipped(mc.player)) {
			event.setRawAudio(SILENT_AUDIO);
		}
	}
}
