package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * Sound event registrations for MediaCraft blocks and hardware.
 */
public final class ModSounds {
	public static final SoundEvent SERVER_FAN = register("block.server.fan");

	private ModSounds() {
	}

	private static SoundEvent register(String path) {
		Identifier id = MediaCraftMod.id(path);
		return Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
	}

	public static void initialize() {
	}
}
