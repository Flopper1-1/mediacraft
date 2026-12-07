package com.flopper.mediacraft.client.capture;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.BodycamHelper;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.network.ModNetworking;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Post-shader, pre-HUD framebuffer capture controller for Still Photos (480p/720p)
 * and Video Camera recordings (144p@10fps .. 4K@200fps, 20-minute max, optional optimization downscaling).
 *
 * Enforces hand-held lens rule: if the player is NOT holding a Video Camera in main/offhand
 * and is NOT wearing an armor piece with a Bodycam trim, video records dark/black frames while
 * audio continues recording normally.
 */
public final class ShaderFramebufferCapture {
	private static final ShaderFramebufferCapture INSTANCE = new ShaderFramebufferCapture();

	private record PhotoCaptureRequest(int width, int height, String label) {
	}

	private volatile PhotoCaptureRequest pendingPhotoReq = null;
	private final AtomicBoolean readbackInFlight = new AtomicBoolean(false);

	private volatile boolean videoRecording = false;
	private volatile InteractionHand videoHand = InteractionHand.MAIN_HAND;
	private volatile VideoQualityTier videoTier = VideoQualityTier.COPPER;
	private volatile @Nullable AudioQualityTier videoAudioTier = null;
	private volatile int optMaxFps = 0;
	private volatile long maxVideoDurationMs = McavAsyncWriter.MAX_VIDEO_DURATION_MS;
	private volatile UUID videoMediaId = null;
	private volatile McavAsyncWriter videoWriter = null;
	private volatile long videoStartMs = 0L;
	private volatile long lastVideoFrameNanos = 0L;
	private volatile boolean lastFrameDark = false;
	private volatile boolean lastFrameBodycam = false;

	private ShaderFramebufferCapture() {
	}

	public static ShaderFramebufferCapture getInstance() {
		return INSTANCE;
	}

	public void requestPhoto(VideoQualityTier tier, int optMaxHeight) {
		int capH = (optMaxHeight > 0 && optMaxHeight < tier.getHeight()) ? optMaxHeight : tier.getHeight();
		int h = Math.max(72, capH);
		int w = (capH == tier.getHeight())
				? tier.getWidth()
				: Math.max(128, Math.round(h * 16.0f / 9.0f) & ~1);
		this.pendingPhotoReq = new PhotoCaptureRequest(w, h, h + "p");
	}

	public boolean isVideoRecording() {
		return videoRecording;
	}

	public boolean isLastFrameDark() {
		return lastFrameDark;
	}

	public boolean isLastFrameBodycam() {
		return lastFrameBodycam;
	}

	public VideoQualityTier getActiveVideoTier() {
		return videoTier;
	}

	public @Nullable AudioQualityTier getActiveVideoAudioTier() {
		return videoAudioTier;
	}

	public long getVideoElapsedMs() {
		return videoRecording ? Math.max(0L, System.currentTimeMillis() - videoStartMs) : 0L;
	}

	public synchronized void startVideoRecording(
			InteractionHand hand,
			VideoQualityTier vTier,
			@Nullable AudioQualityTier aTier
	) {
		startVideoRecording(hand, vTier, aTier, 0, 0, 0);
	}

	public synchronized void startVideoRecording(
			InteractionHand hand,
			VideoQualityTier vTier,
			@Nullable AudioQualityTier aTier,
			int optMaxHeight,
			int optMaxFps,
			int optAudioKbps
	) {
		startVideoRecording(hand, vTier, aTier, optMaxHeight, optMaxFps, optAudioKbps,
				McavAsyncWriter.MAX_VIDEO_DURATION_MS);
	}

	public synchronized void startVideoRecording(
			InteractionHand hand,
			VideoQualityTier vTier,
			@Nullable AudioQualityTier aTier,
			int optMaxHeight,
			int optMaxFps,
			int optAudioKbps,
			long remainingDriveMs
	) {
		if (videoRecording) {
			return;
		}
		long cappedMax = Math.max(200L, Math.min(McavAsyncWriter.MAX_VIDEO_DURATION_MS, remainingDriveMs));
		UUID mediaId = UUID.randomUUID();
		Path outPath = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, mediaId);
		try {
			McavAsyncWriter writer = new McavAsyncWriter(outPath, vTier, aTier, optMaxHeight, optAudioKbps, cappedMax);
			this.videoHand = hand;
			this.videoTier = vTier;
			this.videoAudioTier = aTier;
			this.optMaxFps = optMaxFps;
			this.maxVideoDurationMs = cappedMax;
			this.videoMediaId = mediaId;
			this.videoWriter = writer;
			this.videoStartMs = System.currentTimeMillis();
			this.lastVideoFrameNanos = 0L;
			this.lastFrameDark = false;
			this.lastFrameBodycam = false;
			this.videoRecording = true;

			if (aTier != null) {
				SoftwareAudioMixer.getInstance().startVideoAudioCapture(writer, null);
			}
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null) {
				String audioInfo = aTier != null ? aTier.formatSpec() : "SILENT (No Audio Module)";
				mc.player.sendOverlayMessage(
						Component.literal("REC STARTED (20:00 max): " + writer.getTargetWidth() + "x"
								+ writer.getTargetHeight() + " | Audio: " + audioInfo)
								.withStyle(ChatFormatting.RED)
				);
			}
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed starting video capture", e);
		}
	}

	public synchronized void stopVideoRecording() {
		if (!videoRecording) {
			return;
		}
		this.videoRecording = false;
		this.lastFrameDark = false;
		this.lastFrameBodycam = false;
		SoftwareAudioMixer.getInstance().stopVideoAudioCapture();

		McavAsyncWriter writer = this.videoWriter;
		UUID mediaId = this.videoMediaId;
		VideoQualityTier vTier = this.videoTier;
		AudioQualityTier aTier = this.videoAudioTier;
		InteractionHand hand = this.videoHand;
		this.videoWriter = null;

		if (writer == null || mediaId == null) {
			return;
		}

		Thread finisher = new Thread(() -> {
			try {
				writer.close();
				long durationMs = Math.min(this.maxVideoDurationMs, Math.max(200L, writer.getDurationMs()));
				Path file = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, mediaId);
				ClientMediaCache.uploadFile(MediaStorageManager.TYPE_VIDEO, mediaId, file);

				var finalizePkt = new ModNetworking.FinalizeVideoC2SPayload(
						false,
						BlockPos.ZERO,
						hand == InteractionHand.OFF_HAND ? 1 : 0,
						mediaId,
						"Clip " + vTier.getResolutionLabel(),
						durationMs,
						vTier,
						Optional.ofNullable(aTier)
				);
				Minecraft mc = Minecraft.getInstance();
				mc.execute(() -> {
					ClientPlayNetworking.send(finalizePkt);
					if (mc.player != null) {
						mc.player.sendOverlayMessage(
								Component.literal("Saved Video (" + vTier.formatSpec() + ", "
										+ String.format("%.1f", durationMs / 1000.0) + "s) to Flash Drive!")
										.withStyle(ChatFormatting.GREEN)
						);
					}
				});
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("Failed finalizing video {}", mediaId, e);
			}
		}, "MediaCraft-VideoFinalize");
		finisher.setDaemon(true);
		finisher.start();
	}

	/**
	 * Invoked at TAIL of GameRenderer.renderLevel() (post-Iris shaders, pre-HUD).
	 */
	public void onPostLevelRender() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) {
			if (videoRecording) stopVideoRecording();
			return;
		}

		PhotoCaptureRequest photoReq = this.pendingPhotoReq;
		if (photoReq != null && readbackInFlight.compareAndSet(false, true)) {
			this.pendingPhotoReq = null;
			try {
				Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> {
					try {
						handleCapturedPhoto(img, photoReq);
					} finally {
						img.close();
						readbackInFlight.set(false);
					}
				});
			} catch (Throwable t) {
				readbackInFlight.set(false);
				MediaCraftMod.LOGGER.error("Photo readback failed", t);
			}
			return;
		}

		if (videoRecording && videoWriter != null) {
			long elapsedMs = System.currentTimeMillis() - videoStartMs;
			if (elapsedMs >= this.maxVideoDurationMs) {
				stopVideoRecording();
				return;
			}

			int effectiveFps = (optMaxFps > 0 && optMaxFps < videoTier.getFps()) ? optMaxFps : videoTier.getFps();
			long interval = 1_000_000_000L / Math.max(1, effectiveFps);
			long now = System.nanoTime();
			if (now - lastVideoFrameNanos < interval) {
				return;
			}

			boolean holdingCam = (mc.player.getMainHandItem().getItem() instanceof VideoCameraItem)
					|| (mc.player.getOffhandItem().getItem() instanceof VideoCameraItem);
			boolean bodycamActive = BodycamHelper.hasBodycamEquipped(mc.player);
			this.lastFrameBodycam = !holdingCam && bodycamActive;

			if (!holdingCam && !bodycamActive) {
				lastVideoFrameNanos = now;
				this.lastFrameDark = true;
				videoWriter.submitDarkFrame(elapsedMs);
				return;
			}

			this.lastFrameDark = false;
			if (readbackInFlight.compareAndSet(false, true)) {
				lastVideoFrameNanos = now;
				McavAsyncWriter targetWriter = videoWriter;
				try {
					Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> {
						try {
							if (targetWriter != null && videoRecording) {
								int srcW = img.getWidth();
								int srcH = img.getHeight();
								int[] argb = img.getPixels();
								targetWriter.submitFrame(argb, srcW, srcH, elapsedMs);
							}
						} finally {
							img.close();
							readbackInFlight.set(false);
						}
					});
				} catch (Throwable t) {
					readbackInFlight.set(false);
					MediaCraftMod.LOGGER.error("Video frame readback failed", t);
				}
			}
		}
	}

	private void handleCapturedPhoto(NativeImage rawImage, PhotoCaptureRequest req) {
		Minecraft mc = Minecraft.getInstance();
		int srcW = rawImage.getWidth();
		int srcH = rawImage.getHeight();
		int[] srcArgb = rawImage.getPixels();
		int[] scaled = McavContainer.scaleArgbBilinear(srcArgb, srcW, srcH, req.width(), req.height());

		UUID mediaId = UUID.randomUUID();
		Path outPath = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_PHOTO, mediaId);

		Thread saver = new Thread(() -> {
			try (NativeImage outImg = new NativeImage(req.width(), req.height(), false)) {
				for (int y = 0; y < req.height(); y++) {
					int row = y * req.width();
					for (int x = 0; x < req.width(); x++) {
						outImg.setPixel(x, y, scaled[row + x]);
					}
				}
				Files.createDirectories(outPath.getParent());
				Path tmp = outPath.resolveSibling(outPath.getFileName().toString() + ".tmp");
				outImg.writeToFile(tmp);
				Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING);
				ClientMediaCache.uploadFile(MediaStorageManager.TYPE_PHOTO, mediaId, outPath);

				mc.execute(() -> {
					ClientPlayNetworking.send(new ModNetworking.FinalizePhotoC2SPayload(
							mediaId, req.width(), req.height(), "Photo " + req.label()
					));
					if (mc.player != null) {
						mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.9f, 1.8f);
						mc.player.sendOverlayMessage(
								Component.literal("Printed " + req.label() + " Photo!").withStyle(ChatFormatting.GREEN)
						);
					}
				});
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("Failed saving photo {}", mediaId, e);
			}
		}, "MediaCraft-PhotoSave");
		saver.setDaemon(true);
		saver.start();
	}
}
