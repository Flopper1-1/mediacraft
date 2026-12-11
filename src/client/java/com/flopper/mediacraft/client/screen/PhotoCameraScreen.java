package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.ModDataComponents.PhotoCameraData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.network.ModNetworking.PhotoCameraActionC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Photo Camera configuration screen:
 * - Pick Video Upgrade Module (starts with NONE) or Server Source via Module Picker
 * - Connect via Server Picker with live status & 12-char manufacturer ID display
 */
public class PhotoCameraScreen extends Screen implements LiveRefreshableScreen {
	private static final int[] HEIGHT_PRESETS = {0, 144, 240, 360, 480, 720, 1080, 1440};

	private final InteractionHand hand;
	private int optMaxHeight = 0;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	public PhotoCameraScreen(InteractionHand hand) {
		super(Component.literal("Photo Camera"));
		this.hand = hand;
	}

	private ItemStack getCamera() {
		if (minecraft == null || minecraft.player == null) return ItemStack.EMPTY;
		return minecraft.player.getItemInHand(hand);
	}

	@Override
	protected void init() {
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();
		PhotoCameraData data = PhotoCameraItem.getData(getCamera());
		this.optMaxHeight = data.optMaxHeight();

		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 80);

		this.addRenderableWidget(Button.builder(
				Component.literal("Pick Video Module"),
				b -> openVideoModulePicker()
		).bounds(cx - 120, top + 40, 240, 20).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Max Photo Res: " + (optMaxHeight <= 0 ? "Native Module" : optMaxHeight + "p")),
				b -> {
					optMaxHeight = nextPreset(optMaxHeight);
					b.setMessage(Component.literal("Max Photo Res: " + (optMaxHeight <= 0 ? "Native Module" : optMaxHeight + "p")));
					ClientPlayNetworking.send(new PhotoCameraActionC2SPayload(
							hand.ordinal(), PhotoCameraActionC2SPayload.ACTION_SET_OPT, -1, optMaxHeight
					));
					statusMessage = "Updated optimization resolution cap.";
					statusError = false;
				}
		).bounds(cx - 120, top + 64, 240, 20).build());

		DeviceLinkData link = DeviceSlotHelper.readLinkData(getCamera());
		BlockPos origin = (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO;
		this.addRenderableWidget(Button.builder(
				Component.literal(ServerLinkUiHelper.describeServer(link.linkedServerId(), link.deviceId(), origin, ServerLinkUiHelper.currentDimId()) + " [Pick]"),
				b -> openServerPicker()
		).bounds(cx - 120, top + 88, 240, 20).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Snap Photo"),
				b -> {
					Optional<VideoQualityTier> vt = PhotoCameraItem.getVideoTier(getCamera());
					if (vt.isEmpty()) {
						statusMessage = "Insert a Video Module or connect a Server with Video Module!";
						statusError = true;
						return;
					}
					MediaCraftClientHooks.get().triggerPhotoCapture(hand, vt.get(), optMaxHeight);
					onClose();
				}
		).bounds(cx - 120, top + 114, 116, 20).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx + 4, top + 114, 116, 20).build());
	}

	private void openVideoModulePicker() {
		if (minecraft == null) return;
		minecraft.gui.setScreen(new ModulePickerScreen(
				this,
				"Photo Camera",
				ModulePickerScreen.ModuleKind.VIDEO,
				() -> PhotoCameraItem.getVideoModuleStack(getCamera()),
				() -> PhotoCameraItem.getVideoTier(getCamera())
						.map(vt -> "Effective Video: " + vt.getDisplayName() + " (" + vt.getWidth() + "x" + vt.getHeight() + ")")
						.orElse("Effective Video: NONE"),
				null,
				() -> DeviceSlotHelper.readLinkData(getCamera()).moduleSourceMode(),
				mode -> ClientPlayNetworking.send(new PhotoCameraActionC2SPayload(
						hand.ordinal(), PhotoCameraActionC2SPayload.ACTION_SET_MODULE_SOURCE, mode, optMaxHeight
				)),
				slot -> ClientPlayNetworking.send(new PhotoCameraActionC2SPayload(
						hand.ordinal(), PhotoCameraActionC2SPayload.ACTION_SWAP_VIDEO_MODULE, slot, optMaxHeight
				))
		));
	}

	private void openServerPicker() {
		if (minecraft == null) return;
		minecraft.gui.setScreen(new ServerPickerScreen(
				this,
				"Photo Camera",
				hand.ordinal(),
				Optional.empty(),
				() -> DeviceSlotHelper.readLinkData(getCamera()).linkedServerId(),
				() -> DeviceSlotHelper.readLinkData(getCamera()).deviceId(),
				() -> (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO
		));
	}

	@Override
	public void tick() {
		super.tick();
		if (ClientNetworkDirectory.getSnapshotVersion() != lastSnapshotVersion) {
			init();
		}
	}

	@Override
	public void onLiveNetworkUpdate(@Nullable Boolean actionOk, @Nullable String feedbackMessage) {
		if (feedbackMessage != null && !feedbackMessage.isBlank()) {
			this.statusMessage = feedbackMessage;
			this.statusError = Boolean.FALSE.equals(actionOk);
		}
		init();
	}

	private static int nextPreset(int cur) {
		for (int i = 0; i < HEIGHT_PRESETS.length; i++) {
			if (HEIGHT_PRESETS[i] == cur) {
				return HEIGHT_PRESETS[(i + 1) % HEIGHT_PRESETS.length];
			}
		}
		return 0;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 80);
		gui.fill(cx - 140, top - 10, cx + 140, top + 162, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		String mfr = DeviceSlotHelper.readLinkData(getCamera()).safeManufacturerId();
		String header = "Photo Camera" + (!mfr.isEmpty() ? (" [MFR:" + mfr + "]") : "");
		gui.centeredText(this.font, header, cx, top - 2, 0xFFFFFFFF);
		ItemStack cam = getCamera();
		Optional<VideoQualityTier> vt = PhotoCameraItem.getVideoTier(cam);
		if (vt.isPresent()) {
			String via = PhotoCameraItem.getLocalVideoTier(cam).isEmpty() ? " [Server]" : "";
			gui.centeredText(this.font,
					"Module: " + vt.get().getDisplayName() + " (" + vt.get().getWidth() + "x" + vt.get().getHeight() + ")" + via,
					cx, top + 16, 0xFF66FF88);
		} else {
			gui.centeredText(this.font, "Module: NONE (Pick Video Mod or Link Server)", cx, top + 16, 0xFFFF6666);
		}
		DeviceLinkData link = DeviceSlotHelper.readLinkData(cam);
		BlockPos origin = (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO;
		String srvLive = ServerLinkUiHelper.describeLiveStatus(link.linkedServerId(), link.deviceId(), origin, ServerLinkUiHelper.currentDimId());
		gui.centeredText(this.font, srvLive, cx, top + 27, srvLive.startsWith("Connected") ? 0xFF66EEFF : 0xFFBBBBCC);
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 146, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
