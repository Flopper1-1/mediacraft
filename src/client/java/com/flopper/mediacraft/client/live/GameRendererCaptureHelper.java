package com.flopper.mediacraft.client.live;

import net.minecraft.client.DeltaTracker;

/**
 * Mixin duck interface on {@link net.minecraft.client.renderer.GameRenderer} for clearing
 * and initializing offscreen Security Camera level renders identically to MC 26.2's render loop.
 */
public interface GameRendererCaptureHelper {
	void mediacraft$prepareOffscreenLevelRender(DeltaTracker deltaTracker);

	void mediacraft$clearMainTarget();
}
