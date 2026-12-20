package com.flopper.mediacraft.client.capture;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.compat.IrisCompat;
import com.flopper.mediacraft.client.live.GameRendererCaptureHelper;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.BodycamHelper;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.McavContainer;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.network.ModNetworking;
import com.flopper.mediacraft.network.ServerCrossDimCameraRenderer;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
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
	private volatile long lastLiveStreamNanos = 0L;
	private volatile boolean lastFrameDark = false;
	private volatile boolean lastFrameBodycam = false;
	private volatile boolean firstPersonCapturing = false;
	private volatile Optional<UUID> targetServerId = Optional.empty();

	public boolean isFirstPersonCapturing() {
		return firstPersonCapturing;
	}

	/**
	 * When the player switches to Third-Person perspective (F5) while recording or live-streaming,
	 * renders an isolated First-Person Mode (FPM) pass so video output stays locked in first person!
	 */
	public void maybeCaptureFirstPersonPass(GameRenderer gr, DeltaTracker dt, boolean renderLevel) {
		if (!renderLevel || firstPersonCapturing || LiveSecurityCameraRenderer.isCapturing()
				|| readbackInFlight.get() || IrisCompat.isRenderingShadowPass()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null || mc.options.getCameraType().isFirstPerson()) {
			return;
		}

		long now = System.nanoTime();
		boolean holdingCam = (mc.player.getMainHandItem().getItem() instanceof VideoCameraItem)
				|| (mc.player.getOffhandItem().getItem() instanceof VideoCameraItem);
		boolean bodycamActive = BodycamHelper.hasBodycamEquipped(mc.player);
		if (!holdingCam && !bodycamActive) {
			return; // dark-lens handled cleanly by onPostLevelRender
		}

		LiveStreamTarget liveTarget = null;
		boolean liveDue = false;
		if ((now - lastLiveStreamNanos) >= 150_000_000L) {
			liveTarget = findActiveLiveStreamTarget(mc);
			if (liveTarget != null) {
				liveDue = true;
			}
		}

		boolean recDue = false;
		long recElapsedMs = 0L;
		if (videoRecording && videoWriter != null) {
			recElapsedMs = System.currentTimeMillis() - videoStartMs;
			if (recElapsedMs < this.maxVideoDurationMs) {
				int effectiveFps = (optMaxFps > 0 && optMaxFps < videoTier.getFps()) ? optMaxFps : videoTier.getFps();
				long interval = 1_000_000_000L / Math.max(1, effectiveFps);
				if ((now - lastVideoFrameNanos) >= interval) {
					recDue = true;
				}
			}
		}

		if (!recDue && !liveDue) {
			return;
		}
		if (!readbackInFlight.compareAndSet(false, true)) {
			return;
		}

		if (recDue) {
			lastVideoFrameNanos = now;
			this.lastFrameBodycam = !holdingCam && bodycamActive;
			this.lastFrameDark = false;
		}
		if (liveDue) {
			lastLiveStreamNanos = now;
		}
		final boolean doRec = recDue;
		final long finalRecElapsed = recElapsedMs;
		final McavAsyncWriter targetWriter = videoWriter;
		final LiveStreamTarget finalLiveTarget = liveDue ? liveTarget : null;

		CameraType savedType = mc.options.getCameraType();
		AutoCloseable irisIsolation = IrisCompat.beginIsolatedCapture();
		firstPersonCapturing = true;
		mc.options.setCameraType(CameraType.FIRST_PERSON);
		boolean screenshotTaken = false;
		try {
			gr.setRenderBlockOutline(false);
			// 1.21.11 has no gr.update
			// 1.21.11 has no gr.extract
			if (gr instanceof GameRendererCaptureHelper helper) {
				helper.mediacraft$prepareOffscreenLevelRender(dt);
			}
			gr.renderLevel(dt);
			screenshotTaken = true;
			Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
				try {
					int srcW = img.getWidth();
					int srcH = img.getHeight();
					int[] argb = img.getPixels();
					if (doRec && targetWriter != null && videoRecording) {
						targetWriter.submitFrame(argb, srcW, srcH, finalRecElapsed);
					}
					if (finalLiveTarget != null) {
						dispatchLiveStreamFrame(finalLiveTarget, argb, srcW, srcH);
					}
				} finally {
					img.close();
					readbackInFlight.set(false);
				}
			});
			if (gr instanceof GameRendererCaptureHelper helper) {
				helper.mediacraft$clearMainTarget();
			}
		} catch (Throwable t) {
			if (!screenshotTaken) {
				readbackInFlight.set(false);
			}
			MediaCraftMod.LOGGER.error("FPM video capture pass failed", t);
		} finally {
			if (irisIsolation != null) {
				try {
					irisIsolation.close();
				} catch (Throwable ignored) {
				}
			}
			mc.options.setCameraType(savedType);
			firstPersonCapturing = false;
			gr.setRenderBlockOutline(true);
			// 1.21.11 has no gr.update
		}
	}

	private record LiveStreamTarget(UUID cameraId, BlockPos monPos, Identifier monDim) {
	}

	private ShaderFramebufferCapture() {
	}

	private static LiveStreamTarget findActiveLiveStreamTarget(Minecraft mc) {
		if (mc.player == null) return null;
		Inventory inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (!(s.getItem() instanceof VideoCameraItem)) continue;
			DeviceLinkData link = DeviceSlotHelper.readLinkData(s);
			if (!link.liveStreaming() || link.streamMonitorPos().isEmpty() || link.streamMonitorDim().isEmpty()) {
				continue;
			}
			BlockPos monPos = link.streamMonitorPos().get();
			Identifier monDim = link.streamMonitorDim().get();
			if (ClientNetworkDirectory.canStreamToMonitor(s, monPos, monDim.toString())) {
				return new LiveStreamTarget(link.deviceId(), monPos, monDim);
			}
		}
		return null;
	}

	private static void dispatchLiveStreamFrame(LiveStreamTarget target, int[] argb, int srcW, int srcH) {
		int[] scaled = McavContainer.scaleArgbBilinear(argb, srcW, srcH,
				ServerCrossDimCameraRenderer.W, ServerCrossDimCameraRenderer.H);
		Thread t = new Thread(() -> {
			byte[] jpeg = ServerCrossDimCameraRenderer.encodeJpeg(
					scaled, ServerCrossDimCameraRenderer.W, ServerCrossDimCameraRenderer.H, 0.62f
			);
			if (jpeg != null && jpeg.length > 0) {
				Minecraft mc = Minecraft.getInstance();
				mc.execute(() -> {
					if (mc.getConnection() != null) {
						ClientPlayNetworking.send(new ModNetworking.StreamLiveFrameC2SPayload(
								target.monPos(), target.monDim(), target.cameraId(), false,
								ServerCrossDimCameraRenderer.W, ServerCrossDimCameraRenderer.H, jpeg
						));
					}
				});
			}
		}, "MediaCraft-LiveStream");
		t.setDaemon(true);
		t.start();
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
		startVideoRecording(hand, vTier, aTier, optMaxHeight, optMaxFps, optAudioKbps, remainingDriveMs, Optional.empty());
	}

	public synchronized void startVideoRecording(
			InteractionHand hand,
			VideoQualityTier vTier,
			@Nullable AudioQualityTier aTier,
			int optMaxHeight,
			int optMaxFps,
			int optAudioKbps,
			long remainingDriveMs,
			Optional<UUID> targetServerId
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
			this.targetServerId = targetServerId != null ? targetServerId : Optional.empty();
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
				mc.player.displayClientMessage(
						Component.literal("REC STARTED (20:00 max): " + writer.getTargetWidth() + "x"
								+ writer.getTargetHeight() + " | Audio: " + audioInfo)
								.withStyle(ChatFormatting.RED)
				, true);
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
		Optional<UUID> serverTarget = this.targetServerId != null ? this.targetServerId : Optional.empty();
		this.videoWriter = null;
		this.targetServerId = Optional.empty();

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
						Optional.ofNullable(aTier),
						serverTarget
				);
				Minecraft mc = Minecraft.getInstance();
				mc.execute(() -> {
					ClientPlayNetworking.send(finalizePkt);
					if (mc.player != null) {
						String dest = serverTarget.isPresent() ? "Server Storage" : "Flash Drive";
						mc.player.displayClientMessage(
								Component.literal("Saved Video (" + vTier.formatSpec() + ", "
										+ String.format("%.1f", durationMs / 1000.0) + "s) to " + dest + "!")
										.withStyle(ChatFormatting.GREEN)
						, true);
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
				Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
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

		long now = System.nanoTime();
		boolean holdingCam = (mc.player.getMainHandItem().getItem() instanceof VideoCameraItem)
				|| (mc.player.getOffhandItem().getItem() instanceof VideoCameraItem);
		boolean bodycamActive = BodycamHelper.hasBodycamEquipped(mc.player);

		LiveStreamTarget liveTarget = null;
		boolean liveDue = false;
		if ((now - lastLiveStreamNanos) >= 150_000_000L) {
			liveTarget = findActiveLiveStreamTarget(mc);
			if (liveTarget != null) {
				liveDue = true;
			}
		}

		boolean recDue = false;
		long recElapsedMs = 0L;
		if (videoRecording && videoWriter != null) {
			recElapsedMs = System.currentTimeMillis() - videoStartMs;
			if (recElapsedMs >= this.maxVideoDurationMs) {
				stopVideoRecording();
			} else {
				int effectiveFps = (optMaxFps > 0 && optMaxFps < videoTier.getFps()) ? optMaxFps : videoTier.getFps();
				long interval = 1_000_000_000L / Math.max(1, effectiveFps);
				if ((now - lastVideoFrameNanos) >= interval) {
					recDue = true;
				}
			}
		}

		if (!recDue && !liveDue) {
			return;
		}

		boolean darkLens = !holdingCam && !bodycamActive;
		if (recDue) {
			this.lastFrameBodycam = !holdingCam && bodycamActive;
			this.lastFrameDark = darkLens;
		}
		if (darkLens) {
			if (recDue && videoWriter != null) {
				lastVideoFrameNanos = now;
				videoWriter.submitDarkFrame(recElapsedMs);
			}
			if (liveDue && liveTarget != null) {
				lastLiveStreamNanos = now;
				int[] black = new int[ServerCrossDimCameraRenderer.W * ServerCrossDimCameraRenderer.H];
				java.util.Arrays.fill(black, 0xFF050507);
				dispatchLiveStreamFrame(liveTarget, black, ServerCrossDimCameraRenderer.W, ServerCrossDimCameraRenderer.H);
			}
			return;
		}
		if (!mc.options.getCameraType().isFirstPerson()) {
			return;
		}

		if (readbackInFlight.compareAndSet(false, true)) {
			if (recDue) lastVideoFrameNanos = now;
			if (liveDue) lastLiveStreamNanos = now;
			final boolean doRec = recDue;
			final long finalRecElapsed = recElapsedMs;
			final McavAsyncWriter targetWriter = videoWriter;
			final LiveStreamTarget finalLiveTarget = liveDue ? liveTarget : null;
			try {
				Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
					try {
						int srcW = img.getWidth();
						int srcH = img.getHeight();
						int[] argb = img.getPixels();
						if (doRec && targetWriter != null && videoRecording) {
							targetWriter.submitFrame(argb, srcW, srcH, finalRecElapsed);
						}
						if (finalLiveTarget != null) {
							dispatchLiveStreamFrame(finalLiveTarget, argb, srcW, srcH);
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
						mc.player.displayClientMessage(
								Component.literal("Printed " + req.label() + " Photo!").withStyle(ChatFormatting.GREEN)
						, true);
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
