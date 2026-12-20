package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.live.LiveStreamClientCache;
import com.flopper.mediacraft.client.live.MonitorVideoPlaybackManager;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.network.MediaNetworkState.CameraEntry;
import com.flopper.mediacraft.network.ModNetworking.UpdateMonitorC2SPayload;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Multi-block Monitor control screen:
 * - Rename Monitor and inspect 12-char manufacturer ID
 * - Pick Internet Modules via Module Picker & connect Servers via Server Picker with live updates
 * - Stream same-dimension or multi-dimensional (Diamond+) Security Cameras & handheld Video Cameras live
 */
public class MonitorScreen extends Screen implements LiveRefreshableScreen {
	private final BlockPos controllerPos;
	private boolean fullscreenLive = false;
	private int camPage = 0;
	private EditBox nameBox;
	private String savedName = null;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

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
		if (this.nameBox != null) {
			this.savedName = this.nameBox.getValue();
		}
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();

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

		// Row 1 (top + 86): Rename box + Rename + Fullscreen + Unlink + Play/Stop
		this.nameBox = new EditBox(this.font, cx - 190, top + 86, 128, 18, Component.literal("Monitor Name"));
		this.nameBox.setMaxLength(32);
		this.nameBox.setValue(savedName != null ? savedName : (mbe != null ? mbe.getMonitorName() : "Monitor-01"));
		this.addRenderableWidget(this.nameBox);

		this.addRenderableWidget(Button.builder(Component.literal("Rename"), b -> {
			savedName = nameBox.getValue();
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_RENAME,
					Optional.empty(), Optional.empty(), -1, false, true, savedName
			));
		}).bounds(cx - 58, top + 86, 52, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Full"), b -> {
			fullscreenLive = true;
			init();
		}).bounds(cx - 2, top + 86, 46, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Unlink"), b -> {
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_UNLINK_CAMERA, Optional.empty(), Optional.empty(), -1, false, true
			));
			ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
					controllerPos, UpdateMonitorC2SPayload.ACTION_UNLINK_VIDEO_CAM, Optional.empty(), Optional.empty(), -1, false, true
			));
			statusMessage = "Stream unlinked.";
			statusError = false;
		}).bounds(cx + 48, top + 86, 56, 18).build());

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
		).bounds(cx + 108, top + 86, 82, 18).build());

		// Row 2 (top + 107): Drive / Clips / Alt / Net Module Picker
		this.addRenderableWidget(Button.builder(Component.literal("Swap Drive"), b -> swapFlashDrive())
				.bounds(cx - 190, top + 107, 74, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("<"), b -> cycleDriveClip(-1))
				.bounds(cx - 112, top + 107, 20, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal(">"), b -> cycleDriveClip(1))
				.bounds(cx - 90, top + 107, 20, 18).build());

		boolean alt = mbe != null && mbe.isAlternateClips();
		this.addRenderableWidget(Button.builder(
				Component.literal("Alt: " + (alt ? "ON" : "OFF")),
				b -> {
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							controllerPos, UpdateMonitorC2SPayload.ACTION_TOGGLE_ALTERNATE, Optional.empty(), Optional.empty(), 0, false, true
					));
					boolean curAlt = getMonitor() != null && getMonitor().isAlternateClips();
					b.setMessage(Component.literal("Alt: " + (!curAlt ? "ON" : "OFF")));
				}
		).bounds(cx - 66, top + 107, 72, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Net Module Picker"), b -> openNetModulePicker())
				.bounds(cx + 10, top + 107, 114, 18).build());

		String clipLabel = "No Drive";
		if (mbe != null && !mbe.getInsertedFlashDrive().isEmpty()) {
			FlashDriveData fd = FlashDriveItem.getData(mbe.getInsertedFlashDrive());
			clipLabel = fd.clipCount() > 0 ? ("Clip " + (fd.safeIndex() + 1) + "/" + fd.clipCount()) : "Empty";
		}
		this.addRenderableWidget(Button.builder(Component.literal(clipLabel), b -> cycleDriveClip(1))
				.bounds(cx + 128, top + 107, 62, 18).build());

		// Row 3 (top + 128): Server Picker + Surf Server Storage
		String srvBtnLabel = mbe != null
				? ServerLinkUiHelper.describeServer(mbe.getLinkedServerId(), mbe.getDeviceId(), controllerPos, ServerLinkUiHelper.currentDimId())
				: "Server: None (Pick)";
		this.addRenderableWidget(Button.builder(Component.literal(srvBtnLabel + " [Picker]"), b -> openServerPicker())
				.bounds(cx - 190, top + 128, 286, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Surf Server"), b -> {
			MonitorBlockEntity cur = getMonitor();
			if (cur == null || cur.getLinkedServerId().isEmpty()) {
				statusMessage = "Connect a Server via Picker first!";
				statusError = true;
				return;
			}
			if (minecraft != null) {
				minecraft.gui.setScreen(ServerVideoBrowserScreen.forMonitor(
						this, controllerPos, cur.getLinkedServerId().get(), cur.getDeviceId(), !cur.getInsertedFlashDrive().isEmpty()
				));
			}
		}).bounds(cx + 100, top + 128, 90, 18).build());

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
			String label = (cam.panoramic ? "360°: " : "Cam: ") + dimShort + cam.name + suffix;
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
					statusError = true;
					return;
				}
				ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_LINK_CAMERA,
						Optional.of(camPos), Optional.of(camDimId), -1, false, true
				));
				statusMessage = "Linked to " + dimShort + cam.name;
				statusError = false;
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

	private void openNetModulePicker() {
		if (minecraft == null) return;
		MonitorBlockEntity mbe = getMonitor();
		minecraft.gui.setScreen(new ModulePickerScreen(
				this,
				mbe != null ? mbe.getMonitorName() : "Monitor",
				ModulePickerScreen.ModuleKind.INTERNET,
				() -> {
					MonitorBlockEntity cur = getMonitor();
					return cur != null ? cur.getInsertedInternetModule() : ItemStack.EMPTY;
				},
				() -> {
					MonitorBlockEntity cur = getMonitor();
					if (cur == null || minecraft == null || minecraft.level == null) return "Net: None";
					var cov = cur.inspectInternetCoverage(minecraft.level);
					return cov.effectiveTier() != null
							? "Effective: " + cov.effectiveTier().getDisplayName() + " (" + cov.effectiveRange() + "m)"
							: "Effective: NONE (Redstone link only)";
				},
				null,
				() -> {
					MonitorBlockEntity cur = getMonitor();
					return cur != null ? cur.getModuleSourceMode() : 0;
				},
				mode -> ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_SET_MODULE_SOURCE,
						Optional.empty(), Optional.empty(), mode, false, true
				)),
				slot -> ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_INTERNET_MODULE,
						Optional.empty(), Optional.empty(), slot, false, true
				))
		));
	}

	private void openServerPicker() {
		if (minecraft == null) return;
		MonitorBlockEntity mbe = getMonitor();
		minecraft.gui.setScreen(new ServerPickerScreen(
				this,
				mbe != null ? mbe.getMonitorName() : "Monitor",
				0,
				Optional.of(controllerPos),
				() -> {
					MonitorBlockEntity cur = getMonitor();
					return cur != null ? cur.getLinkedServerId() : Optional.empty();
				},
				() -> {
					MonitorBlockEntity cur = getMonitor();
					return cur != null ? cur.getDeviceId() : UUID.randomUUID();
				},
				() -> controllerPos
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

	private void selectDriveClip(int idx) {
		ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
				controllerPos, UpdateMonitorC2SPayload.ACTION_SELECT_CLIP, Optional.empty(), Optional.empty(), idx, true, true
		));
		statusMessage = "Selected clip #" + (idx + 1);
		statusError = false;
	}

	private void cycleDriveClip(int delta) {
		MonitorBlockEntity mbe = getMonitor();
		if (mbe == null || mbe.getInsertedFlashDrive().isEmpty()) {
			statusMessage = "Insert a Flash Drive first!";
			statusError = true;
			return;
		}
		FlashDriveData fd = FlashDriveItem.getData(mbe.getInsertedFlashDrive());
		if (fd.clipCount() <= 1) {
			statusMessage = fd.clipCount() == 0 ? "Flash Drive is empty." : "Only 1 clip on Drive.";
			statusError = false;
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
			statusError = false;
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof FlashDriveItem) {
				ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
						controllerPos, UpdateMonitorC2SPayload.ACTION_SWAP_DRIVE, Optional.empty(), Optional.empty(), i, false, true
				));
				statusMessage = "Inserted Flash Drive into Monitor.";
				statusError = false;
				return;
			}
		}
		statusMessage = "No Flash Drive in inventory!";
		statusError = true;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		MonitorBlockEntity mbe = getMonitor();
		Identifier feedTex = null;
		String noSignalMsg = "NO SIGNAL - Link Camera or Play Drive";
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
						noSignalMsg = "NO SIGNAL - Cross-Dim Requires Diamond+ Net Module";
					} else if (cov.effectiveTier() != null) {
						noSignalMsg = "NO SIGNAL - Out of Range (" + cov.effectiveRange() + "m)";
					} else {
						noSignalMsg = "NO SIGNAL - Need Internet Module or Redstone Wire";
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
		gui.fill(cx - 202, top - 10, cx + 202, top + 242, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		String sizeLabel = mbe != null
				? mbe.getMonitorName() + " (" + mbe.getScreenWidth() + "x" + mbe.getScreenHeight() + ") [MFR:" + mbe.getManufacturerId() + "]"
				: "Monitor";
		gui.centeredText(this.font, sizeLabel, cx, top - 3, 0xFFFFFFFF);

		int vw = 152;
		int vh = 72;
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
		String cloudTitle = mbe != null && mbe.getServerVideoMediaId().isPresent()
				? ("Cloud: " + mbe.getServerVideoTitle() + " | ")
				: (hasDrive ? "Audio ON | " : "Audio Muted (No Drive) | ");
		String statusTop = cloudTitle + netStr;
		gui.centeredText(this.font, statusTop, cx, top + 150, cov.effectiveTier() != null ? 0xFF66EEFF : 0xFFFFCC66);

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 229, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
