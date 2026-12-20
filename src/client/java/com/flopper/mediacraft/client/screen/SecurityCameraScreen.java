package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.SecurityCameraHelper;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.network.ModNetworking.UpdateSecurityCameraC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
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

import java.util.Optional;
import java.util.UUID;

/**
 * Configuration & live preview screen for a Security Camera:
 * - Name, Mfr ID, Power, Manual Yaw & Pitch
 * - Auto-Pan toggle, Pan Speed, Pan Range, Optical Zoom (1.0x..4.0x)
 * - Live Server Picker connection & Flash Drive 144p recording
 */
public class SecurityCameraScreen extends Screen implements LiveRefreshableScreen {
	private final BlockPos camPos;
	private EditBox nameBox;
	private String savedName = null;
	private float yawOffset = 0.0f;
	private float pitch = -15.0f;
	private boolean active = true;
	private boolean autoPan = false;
	private float panSpeed = 1.0f;
	private float panRange = 45.0f;
	private float zoom = 1.0f;
	private boolean recordAudio16kbps = false;
	private boolean recording = false;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	public SecurityCameraScreen(BlockPos camPos) {
		super(Component.literal("Security Camera"));
		this.camPos = camPos;
	}

	private SecurityCameraBlockEntity getCamera() {
		if (minecraft != null && minecraft.level != null
				&& minecraft.level.getBlockEntity(camPos) instanceof SecurityCameraBlockEntity cam) {
			return cam;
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
		SecurityCameraBlockEntity cam = getCamera();
		if (cam != null) {
			this.yawOffset = cam.getYawOffset();
			this.pitch = cam.getPitch();
			this.active = cam.isActive();
			this.autoPan = cam.isAutoPan();
			this.panSpeed = cam.getPanSpeed();
			this.panRange = cam.getPanRange();
			this.zoom = cam.getZoom();
			this.recordAudio16kbps = cam.isRecordAudio16kbps();
			this.recording = cam.isRecording();
		}

		int cx = this.width / 2;
		int top = Math.max(10, this.height / 2 - 125);

		boolean is360 = cam != null && cam.isPanoramic();
		this.nameBox = new EditBox(this.font, cx - 180, top + 106, 170, 18, Component.literal("Camera Name"));
		this.nameBox.setMaxLength(24);
		this.nameBox.setValue(savedName != null ? savedName : (cam != null ? cam.getCameraName() : SecurityCameraHelper.defaultCameraName(is360)));
		this.addRenderableWidget(this.nameBox);

		this.addRenderableWidget(Button.builder(
				Component.literal("Power: " + (active ? "ON" : "OFF")),
				b -> {
					active = !active;
					b.setMessage(Component.literal("Power: " + (active ? "ON" : "OFF")));
					sendUpdate();
				}
		).bounds(cx - 2, top + 105, 88, 19).build());

		if (is360) {
			Button modeBadge = Button.builder(Component.literal("360° Pano"), b -> {})
					.bounds(cx + 90, top + 105, 90, 19).build();
			modeBadge.active = false;
			this.addRenderableWidget(modeBadge);
		} else {
			this.addRenderableWidget(Button.builder(
					Component.literal("AutoPan: " + (autoPan ? "ON" : "OFF")),
					b -> {
						autoPan = !autoPan;
						b.setMessage(Component.literal("AutoPan: " + (autoPan ? "ON" : "OFF")));
						sendUpdate();
					}
			).bounds(cx + 90, top + 105, 90, 19).build());
		}

		// Manual Yaw & Pitch sliders
		final float yawMin = is360 ? -180.0f : -90.0f;
		final float yawSpan = is360 ? 360.0f : 180.0f;
		final float pitchMin = is360 ? -30.0f : -60.0f;
		final float pitchSpan = is360 ? 60.0f : 120.0f;
		this.addRenderableWidget(new AbstractSliderButton(
				cx - 180, top + 129, 175, 18,
				Component.literal((is360 ? "Center Yaw: " : "Yaw: ") + Math.round(yawOffset) + " deg"),
				Math.max(0.0, Math.min(1.0, (yawOffset - yawMin) / yawSpan))
		) {
			@Override
			protected void updateMessage() {
				setMessage(Component.literal((is360 ? "Center Yaw: " : "Yaw: ") + Math.round(yawOffset) + " deg"));
			}

			@Override
			protected void applyValue() {
				yawOffset = (float) (yawMin + this.value * yawSpan);
				sendUpdate();
			}
		});

		this.addRenderableWidget(new AbstractSliderButton(
				cx + 5, top + 129, 175, 18,
				Component.literal("Pitch: " + Math.round(pitch) + " deg"),
				Math.max(0.0, Math.min(1.0, (pitch - pitchMin) / pitchSpan))
		) {
			@Override
			protected void updateMessage() {
				setMessage(Component.literal("Pitch: " + Math.round(pitch) + " deg"));
			}

			@Override
			protected void applyValue() {
				pitch = (float) (pitchMin + this.value * pitchSpan);
				sendUpdate();
			}
		});

		// Pan Speed, Pan Range, Zoom (standard cameras only; 360° uses full cylindrical view)
		if (is360) {
			Button panoHint = Button.builder(
					Component.literal("Mode: Full 360° Cylindrical Panorama (4-Face Stitched)"),
					b -> {}
			).bounds(cx - 180, top + 151, 360, 18).build();
			panoHint.active = false;
			this.addRenderableWidget(panoHint);
		} else {
			this.addRenderableWidget(new AbstractSliderButton(
					cx - 180, top + 151, 116, 18,
					Component.literal(String.format("Speed: %.1fx", panSpeed)),
					(panSpeed - 0.2) / 2.8
			) {
				@Override
				protected void updateMessage() {
					setMessage(Component.literal(String.format("Speed: %.1fx", panSpeed)));
				}

				@Override
				protected void applyValue() {
					panSpeed = (float) (0.2 + this.value * 2.8);
					sendUpdate();
				}
			});

			this.addRenderableWidget(new AbstractSliderButton(
					cx - 58, top + 151, 116, 18,
					Component.literal("Sweep: " + Math.round(panRange) + "d"),
					(panRange - 10.0) / 80.0
			) {
				@Override
				protected void updateMessage() {
					setMessage(Component.literal("Sweep: " + Math.round(panRange) + "d"));
				}

				@Override
				protected void applyValue() {
					panRange = (float) (10.0 + this.value * 80.0);
					sendUpdate();
				}
			});

			this.addRenderableWidget(new AbstractSliderButton(
					cx + 64, top + 151, 116, 18,
					Component.literal(String.format("Zoom: %.1fx", zoom)),
					(zoom - 1.0) / 3.0
			) {
				@Override
				protected void updateMessage() {
					setMessage(Component.literal(String.format("Zoom: %.1fx", zoom)));
				}

				@Override
				protected void applyValue() {
					zoom = (float) (1.0 + this.value * 3.0);
					sendUpdate();
				}
			});
		}

		// Drive recording row
		this.addRenderableWidget(Button.builder(
				Component.literal("Swap Flash Drive"),
				b -> swapDrive()
		).bounds(cx - 180, top + 174, 118, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("16k Audio: " + (recordAudio16kbps ? "ON" : "OFF")),
				b -> {
					recordAudio16kbps = !recordAudio16kbps;
					b.setMessage(Component.literal("16k Audio: " + (recordAudio16kbps ? "ON" : "OFF")));
					sendUpdate();
				}
		).bounds(cx - 58, top + 174, 118, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(recording ? "Stop Rec" : "Rec 144p"),
				b -> {
					SecurityCameraBlockEntity curCam = getCamera();
					if (!recording && (curCam == null || curCam.getInsertedFlashDrive().isEmpty())) {
						statusMessage = "Insert a Flash Drive to record!";
						return;
					}
					recording = !recording;
					b.setMessage(Component.literal(recording ? "Stop Rec" : "Rec 144p"));
					sendUpdate();
				}
		).bounds(cx + 64, top + 174, 116, 18).build());

		SecurityCameraBlockEntity curCam = getCamera();
		String srvLabel = curCam != null
				? ServerLinkUiHelper.describeServer(curCam.getLinkedServerId(), curCam.getDeviceId(), camPos, ServerLinkUiHelper.currentDimId())
				: "Server: None";
		this.addRenderableWidget(Button.builder(Component.literal(srvLabel + " [Pick]"), b -> openServerPicker())
				.bounds(cx - 180, top + 196, 220, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Save & Close"), b -> {
			sendUpdate();
			onClose();
		}).bounds(cx + 46, top + 196, 134, 18).build());
	}

	private void openServerPicker() {
		if (minecraft == null) return;
		SecurityCameraBlockEntity cam = getCamera();
		minecraft.gui.setScreen(new ServerPickerScreen(
				this,
				cam != null ? cam.getCameraName() : "Security Camera",
				0,
				Optional.of(camPos),
				() -> {
					SecurityCameraBlockEntity cur = getCamera();
					return cur != null ? cur.getLinkedServerId() : Optional.empty();
				},
				() -> {
					SecurityCameraBlockEntity cur = getCamera();
					return cur != null ? cur.getDeviceId() : UUID.randomUUID();
				},
				() -> camPos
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

	private void swapDrive() {
		if (minecraft == null || minecraft.player == null) return;
		SecurityCameraBlockEntity cam = getCamera();
		if (cam != null && !cam.getInsertedFlashDrive().isEmpty()) {
			recording = false;
			ClientPlayNetworking.send(new UpdateSecurityCameraC2SPayload(
					camPos, UpdateSecurityCameraC2SPayload.ACTION_SWAP_DRIVE, -1,
					nameBox.getValue(), yawOffset, pitch, active, autoPan, panSpeed, panRange, zoom, recordAudio16kbps, false
			));
			statusMessage = "Ejected Flash Drive.";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof FlashDriveItem) {
				ClientPlayNetworking.send(new UpdateSecurityCameraC2SPayload(
						camPos, UpdateSecurityCameraC2SPayload.ACTION_SWAP_DRIVE, i,
						nameBox.getValue(), yawOffset, pitch, active, autoPan, panSpeed, panRange, zoom, recordAudio16kbps, recording
				));
				statusMessage = "Inserted Flash Drive into Security Camera.";
				return;
			}
		}
		statusMessage = "No Flash Drive in inventory!";
	}

	private void sendUpdate() {
		SecurityCameraBlockEntity curCam = getCamera();
		boolean is360 = curCam != null && curCam.isPanoramic();
		ClientPlayNetworking.send(new UpdateSecurityCameraC2SPayload(
				camPos,
				UpdateSecurityCameraC2SPayload.ACTION_UPDATE_SETTINGS,
				-1,
				nameBox != null ? nameBox.getValue() : SecurityCameraHelper.defaultCameraName(is360),
				yawOffset,
				pitch,
				active,
				autoPan,
				panSpeed,
				panRange,
				zoom,
				recordAudio16kbps,
				recording
		));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(10, this.height / 2 - 125);
		gui.fill(cx - 190, top - 8, cx + 190, top + 228, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		SecurityCameraBlockEntity cam = getCamera();
		ItemStack drive = cam != null ? cam.getInsertedFlashDrive() : ItemStack.EMPTY;
		String driveInfo = drive.isEmpty() ? "No Drive" : "Drive Installed";
		String mfr = cam != null ? (" [MFR:" + cam.getManufacturerId() + "]") : "";
		boolean is360 = cam != null && cam.isPanoramic();
		gui.centeredText(this.font,
				(is360 ? "360° Panorama Camera (" : "Security Camera (") + driveInfo + ")" + mfr,
				cx, top - 1, 0xFFFFFFFF);

		int vw = is360 ? 240 : 160;
		int vh = 90;
		int vx = cx - vw / 2;
		int vy = top + 11;
		gui.fill(vx - 1, vy - 1, vx + vw + 1, vy + vh + 1, 0xFF000000);
		Identifier tex = active ? LiveSecurityCameraRenderer.getFeedTexture(camPos) : null;
		if (tex != null) {
			gui.blit(RenderPipelines.GUI_TEXTURED, tex, vx, vy, 0.0F, 0.0F, vw, vh, vw, vh);
		} else {
			gui.centeredText(this.font, "CAMERA OFF", cx, vy + vh / 2 - 4, 0xFFFF5555);
		}
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 218, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
