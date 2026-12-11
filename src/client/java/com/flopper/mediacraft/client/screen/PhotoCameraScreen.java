package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.ModDataComponents.PhotoCameraData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import com.flopper.mediacraft.network.ModNetworking.PhotoCameraActionC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * Photo Camera configuration screen:
 * - Insert/upgrade Video Upgrade Module (starts with NONE inside).
 * - Optional downscale optimization cap (Native, 144p..1440p).
 */
public class PhotoCameraScreen extends Screen {
	private static final int[] HEIGHT_PRESETS = {0, 144, 240, 360, 480, 720, 1080, 1440};

	private final InteractionHand hand;
	private int optMaxHeight = 0;
	private String statusMessage = "";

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
		PhotoCameraData data = PhotoCameraItem.getData(getCamera());
		this.optMaxHeight = data.optMaxHeight();

		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 80);

		this.addRenderableWidget(Button.builder(
				Component.literal("Insert / Upgrade Video Module"),
				b -> swapVideoModule()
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
				}
		).bounds(cx - 120, top + 68, 240, 20).build());

		DeviceLinkData link = DeviceSlotHelper.readLinkData(getCamera());
		this.addRenderableWidget(Button.builder(
				Component.literal(ServerLinkUiHelper.describeServer(link.linkedServerId(), link.deviceId())),
				b -> {
					if (minecraft != null && minecraft.player != null) {
						statusMessage = ServerLinkUiHelper.cycleOrToggleHandheld(
								hand.ordinal(), link.linkedServerId(),
								minecraft.player.blockPosition(), ServerLinkUiHelper.currentDimId()
						);
						init();
					}
				}
		).bounds(cx - 120, top + 92, 240, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Snap Photo"),
				b -> {
					Optional<VideoQualityTier> vt = PhotoCameraItem.getVideoTier(getCamera());
					if (vt.isEmpty()) {
						statusMessage = "Insert a Video Module or link a Server!";
						return;
					}
					MediaCraftClientHooks.get().triggerPhotoCapture(hand, vt.get(), optMaxHeight);
					onClose();
				}
		).bounds(cx - 120, top + 116, 116, 20).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx + 4, top + 116, 116, 20).build());
	}

	private void swapVideoModule() {
		if (minecraft == null || minecraft.player == null) return;
		ItemStack cur = PhotoCameraItem.getVideoModuleStack(getCamera());
		int curOrd = cur.getItem() instanceof VideoUpgradeModuleItem m ? m.getTier().ordinal() : -1;
		Inventory inv = minecraft.player.getInventory();
		int slot = -1;
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof VideoUpgradeModuleItem m && m.getTier().ordinal() > curOrd) {
				slot = i;
				break;
			}
		}
		if (slot < 0 && cur.isEmpty()) {
			for (int i = 0; i < inv.getContainerSize(); i++) {
				if (inv.getItem(i).getItem() instanceof VideoUpgradeModuleItem) {
					slot = i;
					break;
				}
			}
		}
		if (slot < 0 && cur.isEmpty()) {
			statusMessage = "No Video Upgrade Module found in inventory!";
			return;
		}
		ClientPlayNetworking.send(new PhotoCameraActionC2SPayload(
				hand.ordinal(), PhotoCameraActionC2SPayload.ACTION_SWAP_VIDEO_MODULE, slot, optMaxHeight
		));
		statusMessage = slot >= 0 ? "Updated Video Module!" : "Ejected Video Module.";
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

		gui.centeredText(this.font, "Photo Camera Modules", cx, top - 2, 0xFFFFFFFF);
		ItemStack cam = getCamera();
		Optional<VideoQualityTier> vt = PhotoCameraItem.getVideoTier(cam);
		if (vt.isPresent()) {
			String via = PhotoCameraItem.getLocalVideoTier(cam).isEmpty() ? " [Server]" : "";
			gui.centeredText(this.font,
					"Module: " + vt.get().getDisplayName() + " (" + vt.get().getWidth() + "x" + vt.get().getHeight() + ")" + via,
					cx, top + 20, 0xFF66FF88);
		} else {
			gui.centeredText(this.font, "Module: NONE (Insert Video Mod or Link Server)", cx, top + 20, 0xFFFF6666);
		}
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 146, 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
