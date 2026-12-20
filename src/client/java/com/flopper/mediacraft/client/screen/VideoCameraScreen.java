package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.audio.StreamingOpenAlPlayer;
import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.core.ModDataComponents.VideoCameraData;
import com.flopper.mediacraft.core.VideoFilter;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.media.AviVideoExporter;
import com.flopper.mediacraft.media.McavContainer.DecodedFrame;
import com.flopper.mediacraft.media.McavContainer.McavReader;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.media.VideoFilterProcessor;
import com.flopper.mediacraft.network.ModNetworking.VideoCameraActionC2SPayload;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/**
 * Video Camera Deck & Modules / Watch & Edit screen:
 * - Pick Video, Audio, and Internet Modules via Module Picker or adopt from Server Picker.
 * - Live connection status updates, 12-char manufacturer ID, FPM recording, and Flash Drive playback.
 */
public class VideoCameraScreen extends Screen implements LiveRefreshableScreen {
	private static final String PREVIEW_AUDIO_KEY = "video_preview";
	private static final int[] HEIGHT_PRESETS = {0, 144, 240, 360, 480, 720, 1080, 1440};
	private static final int[] FPS_PRESETS = {0, 10, 15, 20, 30, 60, 120};
	private static final int[] AUDIO_KBPS_PRESETS = {0, 16, 32, 64, 96, 128};

	private final InteractionHand hand;
	private boolean watchTab = false;
	private boolean fullscreen = false;
	private boolean draggingSeek = false;

	private EditBox driveNameBox;
	private EditBox clipNameBox;
	private String savedDriveName = null;
	private String savedClipName = null;
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	private int optMaxHeight = 0;
	private int optMaxFps = 0;
	private int optAudioKbps = 0;

	private int previewMaxHeight = 0;
	private int previewMaxFps = 0;
	private int previewMaxAudioKbps = 0;
	private boolean previewForceMono = false;

	private VideoFilter videoFilter = VideoFilter.NONE;
	private AudioFilter audioFilter = AudioFilter.NONE;
	private float brightness = 0.0f;
	private float contrast = 1.0f;
	private float saturation = 1.0f;
	private float volume = 1.0f;
	private boolean looping = false;

	private McavReader reader = null;
	private UUID loadedMediaId = null;
	private boolean playing = false;
	private long playbackPosMs = 0L;
	private long lastTickNanos = System.nanoTime();
	private int currentFrameIdx = -1;
	private DynamicTexture frameTexture = null;
	private Identifier frameTextureId = null;

	private int seekX = 0;
	private int seekY = 0;
	private int seekW = 200;
	private String statusMessage = "";
	private boolean initializedState = false;

	public VideoCameraScreen(InteractionHand hand) {
		super(Component.literal("Video Camera"));
		this.hand = hand;
	}

	private ItemStack getCamera() {
		if (minecraft == null || minecraft.player == null) {
			return ItemStack.EMPTY;
		}
		return minecraft.player.getItemInHand(hand);
	}

	private FlashDriveData getDriveData() {
		ItemStack drive = VideoCameraItem.getFlashDrive(getCamera());
		return drive.isEmpty() ? FlashDriveData.BLANK : FlashDriveItem.getData(drive);
	}

	private void syncLocalFromDrive() {
		FlashDriveData fd = getDriveData();
		this.videoFilter = fd.videoFilter();
		this.audioFilter = fd.audioFilter();
		this.brightness = fd.brightness();
		this.contrast = fd.contrast();
		this.saturation = fd.saturation();
		this.previewMaxHeight = fd.previewMaxHeight();
		this.previewMaxFps = fd.previewMaxFps();
		this.previewMaxAudioKbps = fd.previewMaxAudioKbps();
		this.previewForceMono = fd.previewForceMono();
		if (clipNameBox != null && !fd.isBlank()) {
			clipNameBox.setValue(fd.title());
		}
	}

	@Override
	protected void init() {
		if (this.driveNameBox != null) {
			this.savedDriveName = this.driveNameBox.getValue();
		}
		if (this.clipNameBox != null) {
			this.savedClipName = this.clipNameBox.getValue();
		}
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();
		ItemStack cam = getCamera();
		VideoCameraData camData = VideoCameraItem.getData(cam);
		if (!initializedState) {
			this.optMaxHeight = camData.optMaxHeight();
			this.optMaxFps = camData.optMaxFps();
			this.optAudioKbps = camData.optAudioKbps();
			syncLocalFromDrive();
			if (!getDriveData().isBlank()) {
				this.watchTab = true;
			}
			this.initializedState = true;
		}

		if (fullscreen) {
			initFullscreenControls();
			return;
		}

		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);

		this.addRenderableWidget(Button.builder(
				Component.literal(watchTab ? "Tab: Watch & Edit" : "Tab: Deck & Modules"),
				b -> {
					stopPlayback();
					watchTab = !watchTab;
					init();
				}
		).bounds(cx - 190, top + 2, 130, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Close"),
				b -> onClose()
		).bounds(cx + 128, top + 2, 62, 18).build());

		if (!watchTab) {
			initDeckTab(cx, top);
		} else {
			initWatchTab(cx, top, cam);
		}
	}

	private void initFullscreenControls() {
		int by = this.height - 24;
		this.addRenderableWidget(Button.builder(
				Component.literal(playing ? "Pause" : "Play"),
				b -> {
					togglePlay();
					b.setMessage(Component.literal(playing ? "Pause" : "Play"));
				}
		).bounds(10, by, 60, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(looping ? "Loop: ON" : "Loop: OFF"),
				b -> {
					looping = !looping;
					b.setMessage(Component.literal(looping ? "Loop: ON" : "Loop: OFF"));
					if (playing) restartAudioFromCurrentPos();
				}
		).bounds(75, by, 70, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Exit Fullscreen"),
				b -> {
					fullscreen = false;
					init();
				}
		).bounds(this.width - 115, by, 105, 18).build());
	}

	private void initDeckTab(int cx, int top) {
		this.addRenderableWidget(Button.builder(
				Component.literal("Insert / Eject Drive"),
				b -> swapDrive()
		).bounds(cx - 190, top + 28, 126, 18).build());

		DeviceLinkData topLink = DeviceSlotHelper.readLinkData(getCamera());
		this.addRenderableWidget(Button.builder(
				Component.literal("Storage: " + (topLink.useServerStorage() ? "Server" : "Drive")),
				b -> {
					ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_TOGGLE_STORAGE_MODE, -1));
					boolean cur = DeviceSlotHelper.readLinkData(getCamera()).useServerStorage();
					b.setMessage(Component.literal("Storage: " + (!cur ? "Server" : "Drive")));
				}
		).bounds(cx - 60, top + 28, 122, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Surf Server"),
				b -> {
					DeviceLinkData curLink = DeviceSlotHelper.readLinkData(getCamera());
					if (curLink.linkedServerId().isEmpty()) {
						statusMessage = "Link a Server first to surf Server videos!";
						statusError = true;
						return;
					}
					if (minecraft != null) {
						minecraft.gui.setScreen(ServerVideoBrowserScreen.forVideoCamera(
								this, hand, curLink.linkedServerId().get(), curLink.deviceId(),
								!VideoCameraItem.getFlashDrive(getCamera()).isEmpty()
						));
					}
				}
		).bounds(cx + 66, top + 28, 124, 18).build());

		FlashDriveData fd = getDriveData();
		this.driveNameBox = new EditBox(this.font, cx - 190, top + 50, 250, 18, Component.literal("Flash Drive Name"));
		this.driveNameBox.setMaxLength(48);
		this.driveNameBox.setValue(savedDriveName != null ? savedDriveName : (fd.driveName() != null ? fd.driveName() : ""));
		this.driveNameBox.setHint(Component.literal("Rename Flash Drive..."));
		this.addRenderableWidget(this.driveNameBox);

		this.addRenderableWidget(Button.builder(
				Component.literal("Rename Drive"),
				b -> {
					if (VideoCameraItem.getFlashDrive(getCamera()).isEmpty()) {
						statusMessage = "Insert a Flash Drive first!";
						statusError = true;
						return;
					}
					savedDriveName = driveNameBox.getValue();
					ClientPlayNetworking.send(buildPayloadWithText(
							VideoCameraActionC2SPayload.ACTION_RENAME_DRIVE, 0, savedDriveName
					));
					statusMessage = "Renamed Flash Drive!";
					statusError = false;
				}
		).bounds(cx + 66, top + 50, 124, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Pick Video Mod"),
				b -> openModulePicker(ModulePickerScreen.ModuleKind.VIDEO)
		).bounds(cx - 190, top + 72, 122, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Pick Audio Mod"),
				b -> openModulePicker(ModulePickerScreen.ModuleKind.AUDIO)
		).bounds(cx - 64, top + 72, 122, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Pick Net Mod"),
				b -> openModulePicker(ModulePickerScreen.ModuleKind.INTERNET)
		).bounds(cx + 62, top + 72, 128, 18).build());

		DeviceLinkData linkData = DeviceSlotHelper.readLinkData(getCamera());
		BlockPos origin = (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO;
		this.addRenderableWidget(Button.builder(
				Component.literal(ServerLinkUiHelper.describeServer(linkData.linkedServerId(), linkData.deviceId(), origin, ServerLinkUiHelper.currentDimId()) + " [Pick]"),
				b -> openServerPicker()
		).bounds(cx - 190, top + 100, 180, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Link Monitor"),
				b -> ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_LINK_NEARBY_MONITOR, -1))
		).bounds(cx - 4, top + 100, 90, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Stream: " + (linkData.liveStreaming() ? "ON" : "OFF")),
				b -> {
					ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_TOGGLE_LIVE_STREAM, -1));
					boolean cur = DeviceSlotHelper.readLinkData(getCamera()).liveStreaming();
					b.setMessage(Component.literal("Stream: " + (!cur ? "ON" : "OFF")));
				}
		).bounds(cx + 90, top + 100, 100, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Snap Photo (P)"),
				b -> {
					Optional<VideoQualityTier> vt = VideoCameraItem.getVideoTier(getCamera());
					if (vt.isEmpty()) {
						statusMessage = "Insert a Video Module or link a Server first!";
						return;
					}
					MediaCraftClientHooks.get().triggerPhotoCapture(hand, vt.get(), optMaxHeight);
					onClose();
				}
		).bounds(cx - 190, top + 126, 185, 18).build());

		boolean isRec = ShaderFramebufferCapture.getInstance().isVideoRecording();
		this.addRenderableWidget(Button.builder(
				Component.literal(isRec ? "Stop Rec (V)" : "Rec Video (V)"),
				b -> {
					MediaCraftClientHooks.get().toggleVideoRecording(hand);
					onClose();
				}
		).bounds(cx + 5, top + 126, 185, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Rec Max Res: " + fmtHeight(optMaxHeight)),
				b -> {
					optMaxHeight = nextPreset(HEIGHT_PRESETS, optMaxHeight);
					b.setMessage(Component.literal("Rec Max Res: " + fmtHeight(optMaxHeight)));
					sendRecordOpt();
				}
		).bounds(cx - 190, top + 160, 122, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Rec Max FPS: " + fmtFps(optMaxFps)),
				b -> {
					optMaxFps = nextPreset(FPS_PRESETS, optMaxFps);
					b.setMessage(Component.literal("Rec Max FPS: " + fmtFps(optMaxFps)));
					sendRecordOpt();
				}
		).bounds(cx - 62, top + 160, 122, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Rec Audio: " + fmtKbps(optAudioKbps)),
				b -> {
					optAudioKbps = nextPreset(AUDIO_KBPS_PRESETS, optAudioKbps);
					b.setMessage(Component.literal("Rec Audio: " + fmtKbps(optAudioKbps)));
					sendRecordOpt();
				}
		).bounds(cx + 66, top + 160, 124, 18).build());
	}

	private void initWatchTab(int cx, int top, ItemStack cam) {
		FlashDriveData fd = getDriveData();
		int count = fd.clipCount();
		int active = count > 0 ? (fd.safeIndex() + 1) : 0;

		this.addRenderableWidget(Button.builder(
				Component.literal("<"),
				b -> selectClipOffset(-1)
		).bounds(cx - 56, top + 2, 18, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(">"),
				b -> selectClipOffset(1)
		).bounds(cx - 36, top + 2, 18, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Clip " + active + "/" + count),
				b -> selectClipOffset(1)
		).bounds(cx - 16, top + 2, 70, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Fullscreen"),
				b -> {
					fullscreen = true;
					init();
				}
		).bounds(cx + 58, top + 2, 66, 18).build());

		// Clip Rename & Save to PC row (below scrubber at top + 132)
		int renY = top + 130;
		this.clipNameBox = new EditBox(this.font, cx - 190, renY, 174, 18, Component.literal("Clip Name"));
		this.clipNameBox.setMaxLength(48);
		this.clipNameBox.setValue(savedClipName != null ? savedClipName : (fd.isBlank() ? "" : fd.title()));
		this.clipNameBox.setHint(Component.literal("Rename active clip..."));
		this.addRenderableWidget(this.clipNameBox);

		this.addRenderableWidget(Button.builder(
				Component.literal("Rename Clip"),
				b -> {
					if (getDriveData().isBlank()) {
						statusMessage = "No clip selected!";
						return;
					}
					ClientPlayNetworking.send(buildPayloadWithText(
							VideoCameraActionC2SPayload.ACTION_RENAME_CLIP, 0, clipNameBox.getValue()
					));
					statusMessage = "Renamed clip!";
				}
		).bounds(cx - 12, renY, 96, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Save to PC (.avi)"),
				b -> exportActiveClipToPc()
		).bounds(cx + 88, renY, 102, 18).build());

		// Transport row
		int trY = top + 151;
		this.addRenderableWidget(Button.builder(
				Component.literal(playing ? "Pause" : "Play"),
				b -> {
					togglePlay();
					b.setMessage(Component.literal(playing ? "Pause" : "Play"));
				}
		).bounds(cx - 190, trY, 52, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(looping ? "Loop: ON" : "Loop: OFF"),
				b -> {
					looping = !looping;
					b.setMessage(Component.literal(looping ? "Loop: ON" : "Loop: OFF"));
					if (playing) restartAudioFromCurrentPos();
				}
		).bounds(cx - 134, trY, 64, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Del Clip"),
				b -> deleteActiveClip()
		).bounds(cx - 66, trY, 54, 18).build());

		this.addRenderableWidget(new AbstractSliderButton(
				cx - 8, trY, 96, 18,
				Component.literal("Vol: " + Math.round(volume * 100) + "%"),
				volume / 1.5
		) {
			@Override
			protected void updateMessage() {
				setMessage(Component.literal("Vol: " + Math.round(volume * 100) + "%"));
			}

			@Override
			protected void applyValue() {
				volume = (float) (this.value * 1.5);
				StreamingOpenAlPlayer.getInstance().setVolume(PREVIEW_AUDIO_KEY, volume);
			}
		});

		this.addRenderableWidget(Button.builder(
				Component.literal("Save Edits"),
				b -> saveEditsToDrive()
		).bounds(cx + 92, trY, 98, 18).build());

		// Preview downscaling optimization row
		int optY = top + 172;
		this.addRenderableWidget(Button.builder(
				Component.literal("Res: " + fmtHeight(previewMaxHeight)),
				b -> {
					previewMaxHeight = nextPreset(HEIGHT_PRESETS, previewMaxHeight);
					b.setMessage(Component.literal("Res: " + fmtHeight(previewMaxHeight)));
					currentFrameIdx = -1;
					renderFrameAt(playbackPosMs, true);
				}
		).bounds(cx - 190, optY, 92, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("FPS: " + fmtFps(previewMaxFps)),
				b -> {
					previewMaxFps = nextPreset(FPS_PRESETS, previewMaxFps);
					b.setMessage(Component.literal("FPS: " + fmtFps(previewMaxFps)));
				}
		).bounds(cx - 94, optY, 92, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Aud: " + fmtKbps(previewMaxAudioKbps)),
				b -> {
					previewMaxAudioKbps = nextPreset(AUDIO_KBPS_PRESETS, previewMaxAudioKbps);
					b.setMessage(Component.literal("Aud: " + fmtKbps(previewMaxAudioKbps)));
					if (playing) restartAudioFromCurrentPos();
				}
		).bounds(cx + 2, optY, 92, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(previewForceMono ? "Ch: Mono" : "Ch: Auto"),
				b -> {
					previewForceMono = !previewForceMono;
					b.setMessage(Component.literal(previewForceMono ? "Ch: Mono" : "Ch: Auto"));
					if (playing) restartAudioFromCurrentPos();
				}
		).bounds(cx + 98, optY, 92, 18).build());

		// Filter buttons (Diamond+ Audio Module)
		int filtY = top + 193;
		Optional<AudioQualityTier> camAudio = VideoCameraItem.getAudioTier(cam);
		int unlockedFilterTier = camAudio.map(AudioQualityTier::getFilterTier).orElse(0);

		this.addRenderableWidget(Button.builder(
				Component.literal("V-Filter: " + videoFilter.getDisplayName()),
				b -> {
					if (unlockedFilterTier < 1) {
						statusMessage = "Insert Diamond+ Audio Module to unlock filters!";
						return;
					}
					videoFilter = nextAllowedVideoFilter(videoFilter, unlockedFilterTier);
					b.setMessage(Component.literal("V-Filter: " + videoFilter.getDisplayName()));
					currentFrameIdx = -1;
					renderFrameAt(playbackPosMs, true);
				}
		).bounds(cx - 190, filtY, 188, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("A-Filter: " + audioFilter.getDisplayName()),
				b -> {
					if (unlockedFilterTier < 1) {
						statusMessage = "Insert Diamond+ Audio Module to unlock audio filters!";
						return;
					}
					audioFilter = nextAllowedAudioFilter(audioFilter, unlockedFilterTier);
					b.setMessage(Component.literal("A-Filter: " + audioFilter.getDisplayName()));
					if (playing) restartAudioFromCurrentPos();
				}
		).bounds(cx + 2, filtY, 188, 18).build());

		if (unlockedFilterTier >= 2) {
			int slY = top + 214;
			this.addRenderableWidget(new AbstractSliderButton(
					cx - 190, slY, 124, 18,
					Component.literal(String.format("Bright: %.2f", brightness)),
					(brightness + 1.0) / 2.0
			) {
				@Override
				protected void updateMessage() {
					setMessage(Component.literal(String.format("Bright: %.2f", brightness)));
				}

				@Override
				protected void applyValue() {
					brightness = (float) (this.value * 2.0 - 1.0);
					currentFrameIdx = -1;
					renderFrameAt(playbackPosMs, true);
				}
			});

			this.addRenderableWidget(new AbstractSliderButton(
					cx - 62, slY, 124, 18,
					Component.literal(String.format("Contrast: %.2f", contrast)),
					(contrast - 0.2) / 2.3
			) {
				@Override
				protected void updateMessage() {
					setMessage(Component.literal(String.format("Contrast: %.2f", contrast)));
				}

				@Override
				protected void applyValue() {
					contrast = (float) (0.2 + this.value * 2.3);
					currentFrameIdx = -1;
					renderFrameAt(playbackPosMs, true);
				}
			});

			this.addRenderableWidget(new AbstractSliderButton(
					cx + 66, slY, 124, 18,
					Component.literal(String.format("Sat: %.2f", saturation)),
					saturation / 2.5
			) {
				@Override
				protected void updateMessage() {
					setMessage(Component.literal(String.format("Sat: %.2f", saturation)));
				}

				@Override
				protected void applyValue() {
					saturation = (float) (this.value * 2.5);
					currentFrameIdx = -1;
					renderFrameAt(playbackPosMs, true);
				}
			});
		}

		ensureReaderOpen();
	}

	private void exportActiveClipToPc() {
		FlashDriveData fd = getDriveData();
		if (fd.isBlank() || fd.mediaId().isEmpty()) {
			statusMessage = "No clip loaded to export!";
			return;
		}
		UUID mediaId = fd.mediaId().get();
		Path srcMcav = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, mediaId);
		if (!Files.isRegularFile(srcMcav)) {
			ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_VIDEO, mediaId);
			statusMessage = "Downloading clip before exporting...";
			return;
		}
		String baseName = AviVideoExporter.sanitizeFileName(fd.title());
		Path exportDir = Minecraft.getInstance().gameDirectory.toPath().resolve("mediacraft_exports");
		Path destAvi = exportDir.resolve(baseName + ".avi");
		if (Files.exists(destAvi)) {
			destAvi = exportDir.resolve(baseName + "_" + (System.currentTimeMillis() % 100_000L) + ".avi");
		}
		final Path finalDest = destAvi;
		statusMessage = "Exporting .avi...";
		Thread exporter = new Thread(() -> {
			try {
				AviVideoExporter.exportToAvi(srcMcav, finalDest);
				Minecraft.getInstance().execute(() ->
						statusMessage = "Saved to mediacraft_exports/" + finalDest.getFileName());
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("AVI export failed", e);
				Minecraft.getInstance().execute(() -> statusMessage = "Export failed: " + e.getMessage());
			}
		}, "MediaCraft-AviExport");
		exporter.setDaemon(true);
		exporter.start();
	}

	private static VideoFilter nextAllowedVideoFilter(VideoFilter cur, int tier) {
		VideoFilter[] all = VideoFilter.values();
		for (int step = 1; step <= all.length; step++) {
			VideoFilter cand = all[(cur.ordinal() + step) % all.length];
			if (cand.getRequiredTier() <= tier) {
				return cand;
			}
		}
		return VideoFilter.NONE;
	}

	private static AudioFilter nextAllowedAudioFilter(AudioFilter cur, int tier) {
		AudioFilter[] all = AudioFilter.values();
		for (int step = 1; step <= all.length; step++) {
			AudioFilter cand = all[(cur.ordinal() + step) % all.length];
			if (cand.getRequiredTier() <= tier) {
				return cand;
			}
		}
		return AudioFilter.NONE;
	}

	private static int nextPreset(int[] presets, int current) {
		for (int i = 0; i < presets.length; i++) {
			if (presets[i] == current) {
				return presets[(i + 1) % presets.length];
			}
		}
		return presets[0];
	}

	private static String fmtHeight(int h) {
		return h <= 0 ? "Native" : (h + "p");
	}

	private static String fmtFps(int fps) {
		return fps <= 0 ? "Native" : (fps + "fps");
	}

	private static String fmtKbps(int kbps) {
		return kbps <= 0 ? "Native" : (kbps + "k");
	}

	private void selectClipOffset(int delta) {
		FlashDriveData fd = getDriveData();
		if (fd.clipCount() <= 1) {
			statusMessage = fd.clipCount() == 0 ? "Flash Drive is empty." : "Only 1 clip on Flash Drive.";
			return;
		}
		int nextIdx = Math.floorMod(fd.safeIndex() + delta, fd.clipCount());
		stopPlayback();
		ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_SELECT_CLIP, nextIdx));
		closeReader();
		statusMessage = "Switched to clip " + (nextIdx + 1) + "/" + fd.clipCount();
	}

	private void deleteActiveClip() {
		FlashDriveData fd = getDriveData();
		if (fd.isBlank()) {
			statusMessage = "No clip to delete.";
			return;
		}
		stopPlayback();
		closeReader();
		releaseFrameTexture();
		ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_DELETE_CLIP, 0));
		statusMessage = "Deleted clip.";
	}

	private void sendRecordOpt() {
		ClientPlayNetworking.send(new VideoCameraActionC2SPayload(
				hand.ordinal(),
				VideoCameraActionC2SPayload.ACTION_SET_RECORD_OPT,
				-1,
				videoFilter,
				audioFilter,
				brightness,
				contrast,
				saturation,
				optMaxHeight,
				optMaxFps,
				optAudioKbps,
				false,
				""
		));
		statusMessage = "Updated recording optimization caps.";
	}

	private VideoCameraActionC2SPayload buildPayload(byte action, int invSlot) {
		return buildPayloadWithText(action, invSlot, "");
	}

	private VideoCameraActionC2SPayload buildPayloadWithText(byte action, int invSlot, String text) {
		return new VideoCameraActionC2SPayload(
				hand.ordinal(),
				action,
				invSlot,
				videoFilter,
				audioFilter,
				brightness,
				contrast,
				saturation,
				previewMaxHeight,
				previewMaxFps,
				previewMaxAudioKbps,
				previewForceMono,
				text != null ? text : ""
		);
	}

	private void ensureReaderOpen() {
		FlashDriveData fd = getDriveData();
		if (fd.isBlank() || fd.mediaId().isEmpty()) {
			if (loadedMediaId != null) {
				closeReader();
				releaseFrameTexture();
			}
			return;
		}
		UUID id = fd.mediaId().get();
		if (id.equals(loadedMediaId) && reader != null) {
			return;
		}
		if (!id.equals(loadedMediaId)) {
			syncLocalFromDrive();
		}

		Path path = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_VIDEO, id);
		if (!Files.isRegularFile(path)) {
			ClientMediaCache.requestIfMissing(MediaStorageManager.TYPE_VIDEO, id);
			statusMessage = "Downloading video...";
			return;
		}
		try {
			closeReader();
			this.reader = McavReader.open(path);
			this.loadedMediaId = id;
			this.playbackPosMs = 0L;
			this.currentFrameIdx = -1;
			renderFrameAt(0L, true);
			statusMessage = "";
		} catch (Exception e) {
			closeReader();
			statusMessage = "Waiting for video file to finalize...";
		}
	}

	private void togglePlay() {
		ensureReaderOpen();
		if (reader == null) {
			statusMessage = "Waiting for video file...";
			return;
		}
		playing = !playing;
		if (playing) {
			if (playbackPosMs >= reader.getHeader().durationMs()) {
				playbackPosMs = 0L;
			}
			lastTickNanos = System.nanoTime();
			restartAudioFromCurrentPos();
		} else {
			StreamingOpenAlPlayer.getInstance().stop(PREVIEW_AUDIO_KEY);
		}
	}

	private void restartAudioFromCurrentPos() {
		if (!playing || reader == null) return;
		var hdr = reader.getHeader();
		if (!hdr.hasAudio() || hdr.audioTier() == null) {
			StreamingOpenAlPlayer.getInstance().stop(PREVIEW_AUDIO_KEY);
			return;
		}
		StreamingOpenAlPlayer.getInstance().playMcavAudio(
				PREVIEW_AUDIO_KEY,
				reader.getAudioChunks(),
				hdr.audioTier(),
				audioFilter,
				previewMaxAudioKbps,
				previewForceMono,
				volume,
				looping,
				playbackPosMs,
				null
		);
	}

	private void renderFrameAt(long ms, boolean force) {
		if (reader == null) return;
		int idx = reader.findFrameIndexForTimestamp(ms);
		if (idx < 0 || (!force && idx == currentFrameIdx)) return;

		if (!force && previewMaxFps > 0 && currentFrameIdx >= 0 && currentFrameIdx < reader.getFrameIndex().size()) {
			long minDeltaMs = Math.max(1L, 1000L / previewMaxFps);
			long prevTs = reader.getFrameIndex().get(currentFrameIdx).timestampMs();
			long curTs = reader.getFrameIndex().get(idx).timestampMs();
			if (Math.abs(curTs - prevTs) < minDeltaMs) {
				return;
			}
		}

		try {
			int maxH = previewMaxHeight > 0 ? previewMaxHeight : -1;
			int maxW = maxH > 0 ? Math.max(16, Math.round(maxH * 16.0f / 9.0f)) : -1;
			DecodedFrame frame = reader.readFrame(idx, maxW, maxH);
			if (frame == null) return;
			currentFrameIdx = idx;

			Optional<AudioQualityTier> camAudio = VideoCameraItem.getAudioTier(getCamera());
			boolean allowSliders = camAudio.map(AudioQualityTier::canUseColorSliders).orElse(false);
			int[] filtered = VideoFilterProcessor.apply(
					frame.argbPixels(), frame.width(), frame.height(),
					videoFilter, brightness, contrast, saturation, allowSliders, idx
			);

			if (frameTexture == null || frameTexture.getPixels() == null
					|| frameTexture.getPixels().getWidth() != frame.width()
					|| frameTexture.getPixels().getHeight() != frame.height()) {
				releaseFrameTexture();
				NativeImage img = new NativeImage(frame.width(), frame.height(), false);
				writeArgbToImage(img, filtered, frame.width(), frame.height());
				frameTextureId = MediaCraftMod.id("dynamic/video_preview");
				frameTexture = new DynamicTexture(() -> "mediacraft_video_preview", img);
				Minecraft.getInstance().getTextureManager().register(frameTextureId, frameTexture);
			} else {
				writeArgbToImage(frameTexture.getPixels(), filtered, frame.width(), frame.height());
				frameTexture.upload();
			}
		} catch (Exception e) {
			MediaCraftMod.LOGGER.error("Failed rendering video frame {}", idx, e);
		}
	}

	private static void writeArgbToImage(NativeImage img, int[] argb, int w, int h) {
		for (int y = 0; y < h; y++) {
			int row = y * w;
			for (int x = 0; x < w; x++) {
				img.setPixel(x, y, argb[row + x]);
			}
		}
	}

	private void swapDrive() {
		if (minecraft == null || minecraft.player == null) return;
		ItemStack cur = VideoCameraItem.getFlashDrive(getCamera());
		if (!cur.isEmpty()) {
			stopPlayback();
			closeReader();
			releaseFrameTexture();
			ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_SWAP_DRIVE, -1));
			statusMessage = "Ejected Flash Drive.";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof FlashDriveItem) {
				ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_SWAP_DRIVE, i));
				statusMessage = "Inserted Flash Drive.";
				return;
			}
		}
		statusMessage = "No Flash Drive found in inventory!";
	}

	private void openModulePicker(ModulePickerScreen.ModuleKind kind) {
		if (minecraft == null) return;
		byte action = switch (kind) {
			case VIDEO -> VideoCameraActionC2SPayload.ACTION_SWAP_VIDEO_MODULE;
			case AUDIO -> VideoCameraActionC2SPayload.ACTION_SWAP_AUDIO_MODULE;
			case INTERNET -> VideoCameraActionC2SPayload.ACTION_SWAP_INTERNET_MODULE;
			case HARD_DRIVE -> throw new IllegalArgumentException("Hard Drives only install on Servers");
		};
		minecraft.gui.setScreen(new ModulePickerScreen(
				this,
				"Video Camera",
				kind,
				() -> switch (kind) {
					case VIDEO -> VideoCameraItem.getVideoModuleStack(getCamera());
					case AUDIO -> VideoCameraItem.getAudioModuleStack(getCamera());
					case INTERNET -> VideoCameraItem.getInternetModuleStack(getCamera());
					case HARD_DRIVE -> ItemStack.EMPTY;
				},
				() -> switch (kind) {
					case VIDEO -> VideoCameraItem.getVideoTier(getCamera())
							.map(t -> "Effective: " + t.getDisplayName() + " (" + t.formatSpec() + ")")
							.orElse("Effective Video: NONE");
					case AUDIO -> VideoCameraItem.getAudioTier(getCamera())
							.map(t -> "Effective: " + t.getDisplayName() + " (" + t.formatSpec() + ")")
							.orElse("Effective Audio: NONE");
					case INTERNET -> VideoCameraItem.getInternetTier(getCamera())
							.map(t -> "Effective: " + t.getDisplayName() + " (" + t.formatSpec() + ")")
							.orElse("Effective Internet: NONE");
					case HARD_DRIVE -> "N/A";
				},
				null,
				() -> DeviceSlotHelper.readLinkData(getCamera()).moduleSourceMode(),
				mode -> ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_SET_MODULE_SOURCE, mode)),
				slot -> ClientPlayNetworking.send(buildPayload(action, slot))
		));
	}

	private void openServerPicker() {
		if (minecraft == null) return;
		minecraft.gui.setScreen(new ServerPickerScreen(
				this,
				"Video Camera",
				hand.ordinal(),
				Optional.empty(),
				() -> DeviceSlotHelper.readLinkData(getCamera()).linkedServerId(),
				() -> DeviceSlotHelper.readLinkData(getCamera()).deviceId(),
				() -> (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO
		));
	}

	@Override
	public void onLiveNetworkUpdate(@Nullable Boolean actionOk, @Nullable String feedbackMessage) {
		if (feedbackMessage != null && !feedbackMessage.isBlank()) {
			this.statusMessage = feedbackMessage;
			this.statusError = Boolean.FALSE.equals(actionOk);
		}
		init();
	}

	private void saveEditsToDrive() {
		ClientPlayNetworking.send(buildPayload(VideoCameraActionC2SPayload.ACTION_SAVE_EDITS, -1));
		statusMessage = "Saved filter & optimization settings to Flash Drive!";
	}

	@Override
	public void tick() {
		super.tick();
		if (ClientNetworkDirectory.getSnapshotVersion() != lastSnapshotVersion) {
			init();
		}
		if (watchTab || fullscreen) {
			ensureReaderOpen();
		}
	}

	private boolean isOverSeekBar(double mx, double my) {
		return mx >= seekX && mx <= seekX + seekW && my >= seekY - 6 && my <= seekY + 10;
	}

	private void seekToMouseX(double mx) {
		if (reader == null) return;
		double ratio = Math.max(0.0, Math.min(1.0, (mx - seekX) / Math.max(1, seekW)));
		playbackPosMs = Math.round(ratio * reader.getHeader().durationMs());
		renderFrameAt(playbackPosMs, true);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if ((watchTab || fullscreen) && reader != null && event.button() == 0 && isOverSeekBar(event.x(), event.y())) {
			draggingSeek = true;
			seekToMouseX(event.x());
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (draggingSeek && event.button() == 0 && reader != null) {
			seekToMouseX(event.x());
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (draggingSeek && event.button() == 0) {
			draggingSeek = false;
			if (playing && reader != null) {
				lastTickNanos = System.nanoTime();
				restartAudioFromCurrentPos();
			}
			return true;
		}
		return super.mouseReleased(event);
	}

	private void advancePlaybackClock() {
		if (!playing || reader == null || draggingSeek) {
			lastTickNanos = System.nanoTime();
			return;
		}
		if (minecraft != null && minecraft.isPaused()) {
			lastTickNanos = System.nanoTime();
			return;
		}
		long now = System.nanoTime();
		long dtMs = Math.max(0L, (now - lastTickNanos) / 1_000_000L);
		lastTickNanos = now;
		playbackPosMs += dtMs;
		long dur = Math.max(1L, reader.getHeader().durationMs());
		if (playbackPosMs >= dur) {
			if (looping) {
				playbackPosMs = 0L;
				restartAudioFromCurrentPos();
			} else {
				playbackPosMs = dur;
				playing = false;
				StreamingOpenAlPlayer.getInstance().stop(PREVIEW_AUDIO_KEY);
			}
		}
		renderFrameAt(playbackPosMs, false);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		if (fullscreen) {
			gui.fill(0, 0, this.width, this.height, 0xFF000000);
			advancePlaybackClock();

			int areaW = Math.max(64, this.width - 16);
			int areaH = Math.max(64, this.height - 52);
			int vw = areaW;
			int vh = Math.round(vw * 9.0f / 16.0f);
			if (vh > areaH) {
				vh = areaH;
				vw = Math.round(vh * 16.0f / 9.0f);
			}
			int vx = (this.width - vw) / 2;
			int vy = Math.max(6, (areaH - vh) / 2 + 4);

			if (frameTextureId != null) {
				gui.blit(RenderPipelines.GUI_TEXTURED, frameTextureId, vx, vy, 0.0F, 0.0F, vw, vh, vw, vh);
			} else {
				gui.centeredText(this.font, "No video loaded", this.width / 2, this.height / 2 - 8, 0xFFAAAAAA);
			}

			seekX = 12;
			seekY = this.height - 34;
			seekW = Math.max(60, this.width - 110);
			drawScrubber(gui, seekX + seekW + 6, seekY - 2);
			super.extractRenderState(gui, mouseX, mouseY, partialTick);
			return;
		}

		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);
		gui.fill(cx - 200, top - 8, cx + 200, top + 248, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		if (!watchTab) {
			ItemStack cam = getCamera();
			ItemStack drive = VideoCameraItem.getFlashDrive(cam);
			FlashDriveData fd = getDriveData();
			Optional<VideoQualityTier> vt = VideoCameraItem.getVideoTier(cam);
			Optional<AudioQualityTier> at = VideoCameraItem.getAudioTier(cam);
			Optional<InternetQualityTier> nt = VideoCameraItem.getInternetTier(cam);

			String usedStr = MediaCraftClientHooks.get().formatDuration(fd.totalDurationMs()) + " / 20:00";
			String driveLine = drive.isEmpty() ? "Drive: [Empty]" : "Drive: " + fd.clipCount() + " clip(s) [" + usedStr + "]";
			String mfr = DeviceSlotHelper.readLinkData(cam).safeManufacturerId();
			if (!mfr.isEmpty()) {
				gui.centeredText(this.font, "MFR: " + mfr, cx + 30, top + 7, 0xFF55DDDD);
			}
			String modLine = "V:" + vt.map(VideoQualityTier::getResolutionLabel).orElse("-")
					+ " A:" + at.map(a -> a.getBitrateKbps() + "k").orElse("-")
					+ " N:" + nt.map(InternetQualityTier::getDisplayName).orElse("-");
			gui.text(this.font, modLine, cx - 190, top + 91, 0xFF88FFAA);
			gui.text(this.font, driveLine, cx + 190 - this.font.width(driveLine), top + 91, 0xFFFFDD66);
			gui.text(this.font, "Free Optimization Caps (Recording & Photos):", cx - 190, top + 148, 0xFFBBBBDD);
			if (!statusMessage.isEmpty()) {
				gui.centeredText(this.font, statusMessage, cx, top + 196, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
			}
			return;
		}

		int vx = cx - 90;
		int vy = top + 22;
		int vw = 180;
		int vh = 96;
		gui.fill(vx - 2, vy - 2, vx + vw + 2, vy + vh + 2, 0xFF000000);

		advancePlaybackClock();

		if (frameTextureId != null) {
			gui.blit(RenderPipelines.GUI_TEXTURED, frameTextureId, vx, vy, 0.0F, 0.0F, vw, vh, vw, vh);
		} else {
			FlashDriveData fd = getDriveData();
			String msg = fd.isBlank() ? "Insert a recorded Flash Drive" : "Loading video...";
			gui.centeredText(this.font, msg, cx, vy + vh / 2 - 4, 0xFFAAAAAA);
		}

		seekX = vx;
		seekY = vy + vh + 4;
		seekW = vw;
		drawScrubber(gui, vx + vw + 8, vy + vh - 6);

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 236, 0xFFAAFFAA);
		}
	}

	private void drawScrubber(GuiGraphicsExtractor gui, int timeX, int timeY) {
		gui.fill(seekX, seekY, seekX + seekW, seekY + 5, 0xFF333844);
		if (reader != null && reader.getHeader().durationMs() > 0) {
			double frac = Math.max(0.0, Math.min(1.0, (double) playbackPosMs / reader.getHeader().durationMs()));
			int fillW = (int) Math.round(frac * seekW);
			gui.fill(seekX, seekY, seekX + fillW, seekY + 5, 0xFF44CCFF);
			gui.fill(seekX + fillW - 2, seekY - 2, seekX + fillW + 2, seekY + 7, 0xFFFFFFFF);
			String timeStr = MediaCraftClientHooks.get().formatDuration(playbackPosMs)
					+ " / " + MediaCraftClientHooks.get().formatDuration(reader.getHeader().durationMs());
			gui.text(this.font, timeStr, timeX, timeY, 0xFFCCCCCC);
		}
	}

	private void stopPlayback() {
		playing = false;
		StreamingOpenAlPlayer.getInstance().stop(PREVIEW_AUDIO_KEY);
	}

	private void closeReader() {
		if (reader != null) {
			try {
				reader.close();
			} catch (Exception ignored) {
			}
			reader = null;
		}
		loadedMediaId = null;
	}

	private void releaseFrameTexture() {
		if (frameTextureId != null && minecraft != null) {
			minecraft.getTextureManager().release(frameTextureId);
		}
		frameTexture = null;
		frameTextureId = null;
	}

	@Override
	public void removed() {
		stopPlayback();
		closeReader();
		releaseFrameTexture();
		super.removed();
	}

	@Override
	public void onClose() {
		stopPlayback();
		closeReader();
		releaseFrameTexture();
		super.onClose();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
