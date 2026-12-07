package com.flopper.mediacraft.client.live;

/**
 * Mixin duck interface on {@link net.minecraft.client.renderer.GameRenderer} for clearing
 * and initializing offscreen Security Camera level renders identically to MC 26.3's render loop.
 */
public interface GameRendererCaptureHelper {
	void mediacraft$prepareOffscreenLevelRender();

	void mediacraft$clearMainTarget();
}
