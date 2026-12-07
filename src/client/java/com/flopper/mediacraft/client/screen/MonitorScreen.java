package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.live.MonitorVideoPlaybackManager;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.network.ModNetworking.UpdateMonitorC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Multi-block Monitor control screen:
 * - Swap wireless Internet Upgrade Modules (Copper 40m..Netherite 2000m) or link via Redstone when empty.
 * - Preserves Flash Drives & Internet Modules across size expansions/shrinks.
 * - Switch or alternate saved Flash Drive clips directly onto the monitor wall.
 */
public class MonitorScreen extends Screen {
	private final BlockPos controllerPos;
	private boolean fullscreenLive = false;
	private String statusMessage = "";

	public MonitorScreen(BlockPos controllerPos) {
		super(Component.literal("Monitor Console"));
		this.controllerPos = controllerPos;
	}

	private MonitorBlockEntity getMonitor() {
		if (minecraft == null || minecraft.level == null) return null;
		if (minecraft.level.getBlockEntity(controllerPos) instanceof MonitorBlockEntity mbe) {
			return mbe;
		}
		return null;
	}

	@Override
	protected void init() {
		clearWidgets();
		MonitorBlockEntity mbe = getMonitor();
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);

		if (fullscreenLive) {
			this.addRenderableWidget(Button.builder(Component.literal("Exit Fullscreen"), b -> {
				fullscreenLive = false;
				init();
			}).bounds(this.width - 115, 10, 105, 20).build());
			return;
		}

		// Row 1: Primary controls
		this.addRenderableWidget(Button.builder(Component.literal("Fullscreen"), b -> {
			fullscreenLive = true;
			init();
		}).bounds(cx - 190, top + 108, 66, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Unlink"), b -> {
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_UNLINK_CAMERA, Optional.empty(), -1, false, true
			));
			statusMessage = "Camera unlinked.";
		}).bounds(cx - 120, top + 108, 50, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Swap Drive"), b -> swapFlashDrive())
				.bounds(cx - 66, top + 108, 68, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Swap Net Mod"), b -> swapInternetModule())
				.bounds(cx + 6, top + 108, 76, 18).build());

		boolean playing = mbe != null && mbe.isVideoPlaying();
		this.addRenderableWidget(Button.builder(
				Component.literal(playing ? "Stop" : "Play"),
				b -> {
					MonitorBlockEntity cur = getMonitor();
					boolean next = cur == null || !cur.isVideoPlaying();
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							controllerPos, UpdateMonitorC2SPayload.ACTION_SET_PLAYBACK,
							Optional.empty(), -1, next, true
					));
					b.setMessage(Component.literal(next ? "Stop" : "Play"));
				}
		).bounds(cx + 86, top + 108, 38, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("<"), b -> cycleDriveClip(-1))
				.bounds(cx + 128, top + 108, 28, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal(">"), b -> cycleDriveClip(1))
				.bounds(cx + 160, top + 108, 30, 18).build());

		// Row 2: Alternate mode & quick clip switch buttons
		boolean alt = mbe != null && mbe.isAlternateClips();
		this.addRenderableWidget(Button.builder(
				Component.literal("Alternate Clips: " + (alt ? "ON" : "OFF")),
				b -> {
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							controllerPos, UpdateMonitorC2SPayload.ACTION_TOGGLE_ALTERNATE, Optional.empty(), 0, false, true
					));
					boolean curAlt = getMonitor() != null && getMonitor().isAlternateClips();
					b.setMessage(Component.literal("Alternate Clips: " + (!curAlt ? "ON" : "OFF")));
					statusMessage = !curAlt ? "Monitor will alternate across all saved clips." : "Monitor loops selected clip.";
				}
		).bounds(cx - 190, top + 129, 138, 18).build());

		if (mbe != null && !mbe.getInsertedFlashDrive().isEmpty()) {
			FlashDriveData fd = FlashDriveItem.getData(mbe.getInsertedFlashDrive());
			int quick = Math.min(3, fd.clipCount());
			for (int i = 0; i < quick; i++) {
				int clipIdx = i;
				String name = fd.clips().get(i).title();
				if (name.length() > 10) name = name.substring(0, 9) + "..";
				this.addRenderableWidget(Button.builder(
						Component.literal("#" + (i + 1) + " " + name),
						b -> selectDriveClip(clipIdx)
				).bounds(cx - 48 + i * 80, top + 129, 76, 18).build());
			}
		}

		// Nearest Security Cameras
		List<SecurityCameraBlockEntity> cams = new ArrayList<>();
		if (minecraft != null && minecraft.level != null) {
			for (SecurityCameraBlockEntity c : SecurityCameraBlockEntity.getLoadedCameras()) {
				if (c.getLevel() == minecraft.level) {
					cams.add(c);
				}
			}
		}
		cams.sort(Comparator.comparingDouble(c -> c.getBlockPos().distSqr(controllerPos)));

		int rowY = top + 172;
		int shown = Math.min(4, cams.size());
		for (int i = 0; i < shown; i++) {
			SecurityCameraBlockEntity cam = cams.get(i);
			int dist = (int) Math.round(Math.sqrt(cam.getBlockPos().distSqr(controllerPos)));
			boolean canConn = mbe == null || (minecraft.level != null && mbe.canConnectToCamera(minecraft.level, cam.getBlockPos()));
			String suffix = canConn
					? " (" + dist + "m)"
					: (mbe.getInternetTier().isPresent() ? " [Out of Range]" : " [Need Wire]");
			String label = "Link: " + cam.getCameraName() + suffix;
			int bx = (i % 2 == 0) ? (cx - 190) : (cx + 5);
			int by = rowY + (i / 2) * 20;
			BlockPos camPos = cam.getBlockPos().immutable();
			this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
				MonitorBlockEntity curMbe = getMonitor();
				if (curMbe != null && minecraft.level != null && !curMbe.canConnectToCamera(minecraft.level, camPos)) {
					Optional<InternetQualityTier> nt = curMbe.getInternetTier();
					statusMessage = nt.isPresent()
							? "Out of " + nt.get().getDisplayName() + " range (" + nt.get().getMaxRangeBlocks() + "m)!"
							: "No Internet Module: wire Monitor & Camera with Redstone!";
					return;
				}
				ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_LINK_CAMERA,
						Optional.of(camPos), -1, false, true
				));
				statusMessage = "Linked to " + cam.getCameraName();
			}).bounds(bx, by, 185, 18).build());
		}

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx - 45, top + 216, 90, 18).build());
	}

	private void selectDriveClip(int idx) {
		ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
				controllerPos, UpdateMonitorC2SPayload.ACTION_SELECT_CLIP, Optional.empty(), idx, true, true
		));
		statusMessage = "Selected clip #" + (idx + 1);
	}

	private void cycleDriveClip(int delta) {
		MonitorBlockEntity mbe = getMonitor();
		if (mbe == null || mbe.getInsertedFlashDrive().isEmpty()) {
			statusMessage = "Insert a Flash Drive first!";
			return;
		}
		FlashDriveData fd = FlashDriveItem.getData(mbe.getInsertedFlashDrive());
		if (fd.clipCount() <= 1) {
			statusMessage = fd.clipCount() == 0 ? "Flash Drive is empty." : "Only 1 clip on Drive.";
			return;
		}
		int nextIdx = Math.floorMod(fd.safeIndex() + delta, fd.clipCount());
		selectDriveClip(nextIdx);
	}

	private void swapFlashDrive() {
		if (minecraft == null || minecraft.player == null) return;
		MonitorBlockEntity mbe = getMonitor();
		if (mbe != null && !mbe.getInsertedFlashDrive().isEmpty()) {
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_DRIVE, Optional.empty(), -1, false, true
			));
			statusMessage = "Ejected Flash Drive (Audio Muted).";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof FlashDriveItem) {
				ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_DRIVE, Optional.empty(), i, false, true
				));
				statusMessage = "Inserted Flash Drive into Monitor.";
				return;
			}
		}
		statusMessage = "No Flash Drive in inventory!";
	}

	private void swapInternetModule() {
		if (minecraft == null || minecraft.player == null) return;
		MonitorBlockEntity mbe = getMonitor();
		ItemStack cur = mbe != null ? mbe.getInsertedInternetModule() : ItemStack.EMPTY;
		int curOrd = cur.getItem() instanceof InternetUpgradeModuleItem m ? m.getTier().ordinal() : -1;
		Inventory inv = minecraft.player.getInventory();
		int slot = -1;
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof InternetUpgradeModuleItem m && m.getTier().ordinal() > curOrd) {
				slot = i;
				break;
			}
		}
		if (slot < 0 && cur.isEmpty()) {
			for (int i = 0; i < inv.getContainerSize(); i++) {
				if (inv.getItem(i).getItem() instanceof InternetUpgradeModuleItem) {
					slot = i;
					break;
				}
			}
		}
		if (slot < 0 && cur.isEmpty()) {
			statusMessage = "No Internet Upgrade Module in inventory!";
			return;
		}
		ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
				controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_INTERNET_MODULE, Optional.empty(), slot, false, true
		));
		statusMessage = slot >= 0 ? "Updated Monitor Internet Module!" : "Ejected Internet Module (Redstone Mode).";
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		MonitorBlockEntity mbe = getMonitor();
		Identifier feedTex = null;
		String noSignalMsg = "NO SIGNAL — Link Camera or Play Drive";
		if (mbe != null) {
			if (mbe.getLinkedCameraPos().isPresent()) {
				BlockPos camPos = mbe.getLinkedCameraPos().get();
				if (minecraft != null && minecraft.level != null && mbe.canConnectToCamera(minecraft.level, camPos)) {
					feedTex = LiveSecurityCameraRenderer.getFeedTexture(camPos);
				} else {
					noSignalMsg = mbe.getInternetTier().isPresent()
							? "NO SIGNAL — Camera Out of Range"
							: "NO SIGNAL — Need Redstone Link or Internet Module";
				}
			} else if (mbe.isVideoPlaying()) {
				feedTex = MonitorVideoPlaybackManager.getCurrentTexture(mbe);
			}
		}

		if (fullscreenLive) {
			gui.fill(0, 0, this.width, this.height, 0xFF000000);
			if (feedTex != null) {
				gui.blit(RenderPipelines.GUI_TEXTURED, feedTex, 10, 10, 0.0F, 0.0F,
						this.width - 20, this.height - 20, this.width - 20, this.height - 20);
			} else {
				gui.centeredText(this.font, noSignalMsg, this.width / 2, this.height / 2, 0xFFFF5555);
			}
			super.extractRenderState(gui, mouseX, mouseY, partialTick);
			return;
		}

		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);
		gui.fill(cx - 202, top - 10, cx + 202, top + 244, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		String sizeLabel = mbe != null
				? "Monitor (" + mbe.getScreenWidth() + "x" + mbe.getScreenHeight() + " blocks)"
				: "Monitor";
		gui.centeredText(this.font, sizeLabel, cx, top - 3, 0xFFFFFFFF);

		int vw = 174;
		int vh = 90;
		int vx = cx - vw / 2;
		int vy = top + 10;
		gui.fill(vx - 1, vy - 1, vx + vw + 1, vy + vh + 1, 0xFF000000);
		if (feedTex != null) {
			gui.blit(RenderPipelines.GUI_TEXTURED, feedTex, vx, vy, 0.0F, 0.0F, vw, vh, vw, vh);
		} else {
			gui.centeredText(this.font, noSignalMsg, cx, vy + vh / 2 - 4, 0xFFAAAAAA);
		}

		Optional<InternetQualityTier> netTier = mbe != null ? mbe.getInternetTier() : Optional.empty();
		String netStr = netTier.isPresent()
				? "Internet: " + netTier.get().getDisplayName() + " (" + netTier.get().getMaxRangeBlocks() + "m)"
				: "Internet: None (Redstone Link Required)";

		boolean hasDrive = mbe != null && !mbe.getInsertedFlashDrive().isEmpty();
		String driveLine;
		if (hasDrive) {
			FlashDriveData fd = FlashDriveItem.getData(mbe.getInsertedFlashDrive());
			driveLine = "Audio ON | Clip " + (fd.safeIndex() + 1) + "/" + fd.clipCount() + ": " + fd.title();
		} else {
			driveLine = "Audio Muted (No Drive) | " + netStr;
		}
		gui.centeredText(this.font, driveLine, cx, top + 150, hasDrive ? 0xFF66FFAA : 0xFFFFCC66);
		if (hasDrive) {
			gui.centeredText(this.font, netStr, cx, top + 160, 0xFF88DDFF);
		}

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 235, 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
