package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.live.LiveStreamClientCache;
import com.flopper.mediacraft.client.live.MonitorVideoPlaybackManager;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState.CameraEntry;
import com.flopper.mediacraft.network.ModNetworking.UpdateMonitorC2SPayload;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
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
 * - Swap wireless Internet Modules (no default Copper module), extend via WAPs, or connect via Server.
 * - Stream same-dimension or multi-dimensional (Diamond+) Security Cameras & handheld Video Cameras live.
 * - Preserves Flash Drives & Internet Modules across size expansions/shrinks.
 */
public class MonitorScreen extends Screen {
	private final BlockPos controllerPos;
	private boolean fullscreenLive = false;
	private int camPage = 0;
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
		}).bounds(cx - 190, top + 98, 66, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Unlink"), b -> {
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_UNLINK_CAMERA, Optional.empty(), Optional.empty(), -1, false, true
			));
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_UNLINK_VIDEO_CAM, Optional.empty(), Optional.empty(), -1, false, true
			));
			statusMessage = "Stream unlinked.";
		}).bounds(cx - 120, top + 98, 50, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Swap Drive"), b -> swapFlashDrive())
				.bounds(cx - 66, top + 98, 68, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Swap Net Mod"), b -> swapInternetModule())
				.bounds(cx + 6, top + 98, 76, 18).build());

		boolean playing = mbe != null && mbe.isVideoPlaying();
		this.addRenderableWidget(Button.builder(
				Component.literal(playing ? "Stop" : "Play"),
				b -> {
					MonitorBlockEntity cur = getMonitor();
					boolean next = cur == null || !cur.isVideoPlaying();
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							controllerPos, UpdateMonitorC2SPayload.ACTION_SET_PLAYBACK,
							Optional.empty(), Optional.empty(), -1, next, true
					));
					b.setMessage(Component.literal(next ? "Stop" : "Play"));
				}
		).bounds(cx + 86, top + 98, 38, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("<"), b -> cycleDriveClip(-1))
				.bounds(cx + 128, top + 98, 28, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal(">"), b -> cycleDriveClip(1))
				.bounds(cx + 160, top + 98, 30, 18).build());

		// Row 2: Alternate mode & quick clips OR Server link
		boolean alt = mbe != null && mbe.isAlternateClips();
		this.addRenderableWidget(Button.builder(
				Component.literal("Alternate: " + (alt ? "ON" : "OFF")),
				b -> {
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							controllerPos, UpdateMonitorC2SPayload.ACTION_TOGGLE_ALTERNATE, Optional.empty(), Optional.empty(), 0, false, true
					));
					boolean curAlt = getMonitor() != null && getMonitor().isAlternateClips();
					b.setMessage(Component.literal("Alternate: " + (!curAlt ? "ON" : "OFF")));
					statusMessage = !curAlt ? "Monitor alternates across all saved clips." : "Monitor loops selected clip.";
				}
		).bounds(cx - 190, top + 119, 96, 18).build());

		String srvLabel = mbe != null
				? ServerLinkUiHelper.describeServer(mbe.getLinkedServerId(), mbe.getDeviceId())
				: "Server: None";
		this.addRenderableWidget(Button.builder(Component.literal(srvLabel), b -> {
			MonitorBlockEntity curMbe = getMonitor();
			if (curMbe != null) {
				statusMessage = ServerLinkUiHelper.cycleOrToggleBlock(
						controllerPos, curMbe.getLinkedServerId(), ServerLinkUiHelper.currentDimId()
				);
			}
		}).bounds(cx - 90, top + 119, 174, 18).build());

		if (mbe != null && !mbe.getInsertedFlashDrive().isEmpty()) {
			FlashDriveData fd = FlashDriveItem.getData(mbe.getInsertedFlashDrive());
			if (fd.clipCount() > 0) {
				int nextIdx = (fd.safeIndex() + 1) % fd.clipCount();
				this.addRenderableWidget(Button.builder(
						Component.literal("Clip " + (fd.safeIndex() + 1) + "/" + fd.clipCount()),
						b -> selectDriveClip(nextIdx)
				).bounds(cx + 88, top + 119, 102, 18).build());
			}
		}

		// Cameras across all dimensions
		String localDim = ServerLinkUiHelper.currentDimId();
		List<CameraEntry> cams = new ArrayList<>(ClientNetworkDirectory.getAllCameras());
		cams.sort(Comparator.comparingInt((CameraEntry c) -> localDim.equals(c.dimId) ? 0 : 1)
				.thenComparingDouble(c -> c.pos().distSqr(controllerPos)));

		int perPage = 4;
		int maxPage = Math.max(0, (cams.size() - 1) / perPage);
		camPage = Math.max(0, Math.min(maxPage, camPage));
		int rowY = top + 162;
		for (int i = 0; i < perPage; i++) {
			int idx = camPage * perPage + i;
			if (idx >= cams.size()) break;
			CameraEntry cam = cams.get(idx);
			Identifier camDimId = Identifier.parse(cam.dimId);
			boolean sameDim = localDim.equals(cam.dimId);
			String dimShort = sameDim ? "" : ("[" + camDimId.getPath().replace("the_", "") + "] ");
			int dist = (int) Math.round(Math.sqrt(cam.pos().distSqr(controllerPos)));
			boolean canConn = mbe == null || (minecraft != null && minecraft.level != null
					&& mbe.canConnectToCamera(minecraft.level, cam.pos(), camDimId));
			WirelessNetworkGraph.EffectiveConnection cov = mbe != null && minecraft != null && minecraft.level != null
					? mbe.inspectInternetCoverage(minecraft.level) : WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;

			String suffix;
			if (canConn) {
				suffix = sameDim ? " (" + dist + "m)" : " [X-DIM]";
			} else if (!sameDim) {
				suffix = " [Need Diamond+]";
			} else if (cov.effectiveTier() != null) {
				suffix = " [Out of Range]";
			} else {
				suffix = " [Need Net/Wire]";
			}
			String label = "Cam: " + dimShort + cam.name + suffix;
			int bx = (i % 2 == 0) ? (cx - 190) : (cx + 5);
			int by = rowY + (i / 2) * 20;
			BlockPos camPos = cam.pos();
			this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
				MonitorBlockEntity curMbe = getMonitor();
				if (curMbe != null && minecraft != null && minecraft.level != null
						&& !curMbe.canConnectToCamera(minecraft.level, camPos, camDimId)) {
					var c = curMbe.inspectInternetCoverage(minecraft.level);
					if (!sameDim) {
						statusMessage = "Cross-dim streaming requires Diamond or Netherite Internet Module!";
					} else if (c.effectiveTier() != null) {
						statusMessage = "Out of " + c.effectiveTier().getDisplayName() + " range (" + c.effectiveRange() + "m)!";
					} else {
						statusMessage = "Insert/Stream an Internet Module or wire with Redstone!";
					}
					return;
				}
				ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_LINK_CAMERA,
						Optional.of(camPos), Optional.of(camDimId), -1, false, true
				));
				statusMessage = "Linked to " + dimShort + cam.name;
			}).bounds(bx, by, 185, 18).build());
		}

		this.addRenderableWidget(Button.builder(Component.literal("< Cam"), b -> {
			camPage = Math.max(0, camPage - 1);
			init();
		}).bounds(cx - 190, top + 206, 68, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx - 45, top + 206, 90, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Cam >"), b -> {
			camPage = Math.min(maxPage, camPage + 1);
			init();
		}).bounds(cx + 122, top + 206, 68, 18).build());
	}

	private void selectDriveClip(int idx) {
		ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
				controllerPos, UpdateMonitorC2SPayload.ACTION_SELECT_CLIP, Optional.empty(), Optional.empty(), idx, true, true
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
		selectDriveClip(Math.floorMod(fd.safeIndex() + delta, fd.clipCount()));
	}

	private void swapFlashDrive() {
		if (minecraft == null || minecraft.player == null) return;
		MonitorBlockEntity mbe = getMonitor();
		if (mbe != null && !mbe.getInsertedFlashDrive().isEmpty()) {
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_DRIVE, Optional.empty(), Optional.empty(), -1, false, true
			));
			statusMessage = "Ejected Flash Drive (Audio Muted).";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof FlashDriveItem) {
				ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_DRIVE, Optional.empty(), Optional.empty(), i, false, true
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
				controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_INTERNET_MODULE, Optional.empty(), Optional.empty(), slot, false, true
		));
		statusMessage = slot >= 0 ? "Updated Monitor Internet Module!" : "Ejected Internet Module (None).";
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		MonitorBlockEntity mbe = getMonitor();
		Identifier feedTex = null;
		String noSignalMsg = "NO SIGNAL — Link Camera or Play Drive";
		if (mbe != null && minecraft != null && minecraft.level != null) {
			Identifier localDim = minecraft.level.dimension().identifier();
			if (mbe.getLinkedVideoCameraId().isPresent()) {
				feedTex = LiveStreamClientCache.getTexture(mbe.getControllerPos(), localDim);
				if (feedTex == null) {
					noSignalMsg = "WAITING FOR VIDEO CAM STREAM (" + mbe.getLinkedVideoCameraLabel() + ")";
				}
			} else if (mbe.getLinkedCameraPos().isPresent()) {
				BlockPos camPos = mbe.getLinkedCameraPos().get();
				Identifier camDim = mbe.getLinkedCameraDim().orElse(localDim);
				if (mbe.canConnectToCamera(minecraft.level, camPos, camDim)) {
					if (camDim.equals(localDim)) {
						feedTex = LiveSecurityCameraRenderer.getFeedTexture(camPos);
					} else {
						feedTex = LiveStreamClientCache.getTexture(mbe.getControllerPos(), localDim);
						if (feedTex == null) {
							noSignalMsg = "LOADING CROSS-DIM FEED (Chunk Must Be Loaded)...";
						}
					}
				} else {
					var cov = mbe.inspectInternetCoverage(minecraft.level);
					if (!camDim.equals(localDim)) {
						noSignalMsg = "NO SIGNAL — Cross-Dim Requires Diamond+ Net Module";
					} else if (cov.effectiveTier() != null) {
						noSignalMsg = "NO SIGNAL — Out of Range (" + cov.effectiveRange() + "m)";
					} else {
						noSignalMsg = "NO SIGNAL — Need Internet Module or Redstone Wire";
					}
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
		gui.fill(cx - 202, top - 10, cx + 202, top + 240, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		String sizeLabel = mbe != null
				? "Monitor (" + mbe.getScreenWidth() + "x" + mbe.getScreenHeight() + ")"
				+ (mbe.getLinkedVideoCameraId().isPresent() ? " [LIVE VIDEO CAM]" : "")
				: "Monitor";
		gui.centeredText(this.font, sizeLabel, cx, top - 3, 0xFFFFFFFF);

		int vw = 160;
		int vh = 82;
		int vx = cx - vw / 2;
		int vy = top + 10;
		gui.fill(vx - 1, vy - 1, vx + vw + 1, vy + vh + 1, 0xFF000000);
		if (feedTex != null) {
			gui.blit(RenderPipelines.GUI_TEXTURED, feedTex, vx, vy, 0.0F, 0.0F, vw, vh, vw, vh);
		} else {
			gui.centeredText(this.font, noSignalMsg, cx, vy + vh / 2 - 4, 0xFFAAAAAA);
		}

		var cov = (mbe != null && minecraft != null && minecraft.level != null)
				? mbe.inspectInternetCoverage(minecraft.level)
				: WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		String netStr = cov.effectiveTier() != null
				? "Net: " + cov.effectiveTier().getDisplayName() + " (" + cov.effectiveRange() + "m"
				+ (cov.effectiveTier().supportsCrossDimension() ? " + X-Dim" : "")
				+ (cov.hops() > 0 ? " via WAP" : "") + ")"
				: "Net: NONE (Redstone Link Only)";

		boolean hasDrive = mbe != null && !mbe.getInsertedFlashDrive().isEmpty();
		String statusTop = hasDrive ? "Audio ON | " + netStr : "Audio Muted (No Drive) | " + netStr;
		gui.centeredText(this.font, statusTop, cx, top + 143, cov.effectiveTier() != null ? 0xFF66EEFF : 0xFFFFCC66);

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 229, 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
