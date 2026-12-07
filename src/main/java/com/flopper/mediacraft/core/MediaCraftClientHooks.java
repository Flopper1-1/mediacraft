package com.flopper.mediacraft.core;

import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;

/**
 * Bridge invoked from common interaction code on the client side, implemented by MediaCraftClient.
 */
public interface MediaCraftClientHooks {
	MediaCraftClientHooks NO_OP = new MediaCraftClientHooks() {
	};

	final class Holder {
		public static volatile MediaCraftClientHooks INSTANCE = NO_OP;

		private Holder() {
		}
	}

	static MediaCraftClientHooks get() {
		return Holder.INSTANCE;
	}

	static void register(MediaCraftClientHooks impl) {
		Holder.INSTANCE = impl;
	}

	default void openMusicPlayerScreen(InteractionHand hand) {
	}

	default void togglePortablePlayerPlayback(InteractionHand hand) {
	}

	default void triggerPhotoCapture(InteractionHand hand, VideoQualityTier tier, int optMaxHeight) {
	}

	default void openPhotoCameraScreen(InteractionHand hand) {
	}

	default void openPhotoViewerScreen(PrintedPhotoData data) {
	}

	default void openVideoCameraScreen(InteractionHand hand) {
	}

	default void toggleVideoRecording(InteractionHand hand) {
	}

	default void openJukeboxScreen(BlockPos pos) {
	}

	default void toggleJukeboxRecording(BlockPos pos, AudioQualityTier writerTier) {
	}

	default void openSecurityCameraScreen(BlockPos pos) {
	}

	default void openMonitorScreen(BlockPos pos) {
	}

	default String formatDuration(long durationMs) {
		long totalSec = Math.max(0L, durationMs / 1000L);
		long mins = totalSec / 60L;
		long secs = totalSec % 60L;
		return String.format("%02d:%02d", mins, secs);
	}
}
