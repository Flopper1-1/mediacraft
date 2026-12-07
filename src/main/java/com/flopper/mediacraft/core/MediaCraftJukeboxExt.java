package com.flopper.mediacraft.core;

/**
 * Mixin duck interface exposing loop state on JukeboxBlockEntity.
 */
public interface MediaCraftJukeboxExt {
	boolean mediacraft$isLooping();

	void mediacraft$setLooping(boolean looping);
}
