package com.flopper.mediacraft.client.audio;

import net.minecraft.sounds.SoundSource;

public interface MediaCraftChannelExt {
	void mediacraft$setSoundSource(SoundSource source);

	SoundSource mediacraft$getSoundSource();

	void mediacraft$refreshHeadphonesGain();
}
