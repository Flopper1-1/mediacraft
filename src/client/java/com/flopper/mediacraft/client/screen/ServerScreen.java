package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.network.MediaNetworkState.ConnectedDevice;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import com.flopper.mediacraft.network.ModNetworking.UpdateServerC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Management console for a placed MediaCraft Server (or linked square/rectangle/wired cluster):
 * - Enforces Server Password to unlock and edit ANY Server settings
 * - Opens Public Mode Video Browser or Private Server Library (Owners can always view their own Server)
 * - Pick Network Module & matching-tier Video/Audio/Hard Drive Modules via Module Picker
 * - Live updates on connection counts, power, and connected/banned devices
 */
public class ServerScreen extends Screen implements LiveRefreshableScreen {
	private final BlockPos pos;
	private EditBox nameBox;
	private EditBox unlockPasswordBox;
	private EditBox currentPasswordBox;
	private EditBox passwordBox;
	private String savedName = null;
	private String savedUnlockInput = "";
	private String savedCurrentPass = "";
	private String savedPassInput = "";
	private String unlockedPassword = "";
	private String pendingUnlockAttempt = null;
	private String pendingNewPassword = null;
	private boolean settingsUnlocked = false;
	private boolean bannedTab = false;
	private int page = 0;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	public ServerScreen(BlockPos pos) {
		super(Component.literal("MediaCraft Server"));
		this.pos = pos;
	}

	private ServerBlockEntity getServerBe() {
		if (minecraft == null || minecraft.level == null) return null;
		if (minecraft.level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
			BlockPos ctrl = sbe.getControllerPos();
			if (!ctrl.equals(pos) && minecraft.level.getBlockEntity(ctrl) instanceof ServerBlockEntity ctrlBe) {
				return ctrlBe;
			}
			return sbe;
		}
		return null;
	}

	private ServerEntry getEntry(ServerBlockEntity sbe) {
		return sbe != null ? ClientNetworkDirectory.getServer(sbe.getServerId()) : null;
	}

	private boolean isLocalOwner(ServerBlockEntity sbe, ServerEntry entry) {
		if (minecraft == null || minecraft.player == null) return false;
		UUID me = minecraft.player.getUUID();
		if (sbe != null && sbe.isOwner(me)) return true;
		return entry != null && entry.isOwner(me);
	}

	private UpdateServerC2SPayload buildPayload(byte action, int invSlot, String textValue, Optional<UUID> targetDeviceId) {
		return new UpdateServerC2SPayload(pos, action, invSlot, textValue, targetDeviceId, unlockedPassword);
	}

	@Override
	protected void init() {
		if (this.nameBox != null) {
			this.savedName = this.nameBox.getValue();
		}
		if (this.unlockPasswordBox != null) {
			this.savedUnlockInput = this.unlockPasswordBox.getValue();
		}
		if (this.currentPasswordBox != null) {
			this.savedCurrentPass = this.currentPasswordBox.getValue();
		}
		if (this.passwordBox != null) {
			this.savedPassInput = this.passwordBox.getValue();
		}
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();

		ServerBlockEntity sbe = getServerBe();
		ServerEntry entry = getEntry(sbe);
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);

		boolean lockedNow = sbe != null && sbe.hasPassword();
		if (!lockedNow) {
			this.settingsUnlocked = true;
			this.unlockedPassword = "";
		}

		// Locked settings gate when Server has a password and user has not unlocked Settings yet
		if (lockedNow && !settingsUnlocked) {
			this.nameBox = null;
			this.currentPasswordBox = null;
			this.passwordBox = null;

			this.unlockPasswordBox = new EditBox(this.font, cx - 125, top + 92, 160, 20, Component.literal("Server Password"));
			this.unlockPasswordBox.setMaxLength(32);
			this.unlockPasswordBox.setValue(savedUnlockInput);
			this.unlockPasswordBox.setHint(Component.literal("Enter Server Password..."));
			this.addRenderableWidget(this.unlockPasswordBox);

			this.addRenderableWidget(Button.builder(Component.literal("Unlock"), b -> {
				savedUnlockInput = unlockPasswordBox.getValue();
				pendingUnlockAttempt = savedUnlockInput;
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_VERIFY_PASSWORD, -1, "", Optional.empty(), savedUnlockInput
				));
			}).bounds(cx + 40, top + 92, 85, 20).build());

			this.addRenderableWidget(Button.builder(Component.literal("Public Videos"), b -> {
				if (minecraft != null && sbe != null) {
					minecraft.setScreen(ServerVideoBrowserScreen.forServer(this, pos, sbe.getServerId(), true, ""));
				}
			}).bounds(cx - 125, top + 128, 250, 20).build());

			if (isLocalOwner(sbe, entry)) {
				this.addRenderableWidget(Button.builder(Component.literal("Owner Library (View All)"), b -> {
					if (minecraft != null && sbe != null) {
						minecraft.setScreen(ServerVideoBrowserScreen.forServer(this, pos, sbe.getServerId(), false, ""));
					}
				}).bounds(cx - 125, top + 154, 250, 20).build());
			}

			this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
					.bounds(cx - 45, top + 196, 90, 20).build());
			return;
		}

		this.unlockPasswordBox = null;

		this.nameBox = new EditBox(this.font, cx - 190, top + 14, 102, 18, Component.literal("Server Name"));
		this.nameBox.setMaxLength(32);
		this.nameBox.setValue(savedName != null ? savedName : (sbe != null ? sbe.getServerName() : "Server-01"));
		this.addRenderableWidget(this.nameBox);

		this.addRenderableWidget(Button.builder(Component.literal("Rename"), b -> {
			savedName = nameBox.getValue();
			ClientPlayNetworking.send(buildPayload(
					UpdateServerC2SPayload.ACTION_RENAME, -1, savedName, Optional.empty()
			));
		}).bounds(cx - 84, top + 14, 48, 18).build());

		boolean isOn = sbe == null || sbe.isPowered();
		this.addRenderableWidget(Button.builder(
				Component.literal(isOn ? "Power:ON" : "Power:OFF"),
				b -> ClientPlayNetworking.send(buildPayload(
						UpdateServerC2SPayload.ACTION_TOGGLE_POWER, -1, "", Optional.empty()
				))
		).bounds(cx - 34, top + 14, 62, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(bannedTab ? "Tab:Ban" : "Tab:Devs"),
				b -> {
					bannedTab = !bannedTab;
					page = 0;
					init();
				}
		).bounds(cx + 30, top + 14, 64, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Library"), b -> {
			if (minecraft != null && sbe != null) {
				minecraft.setScreen(ServerVideoBrowserScreen.forServer(this, pos, sbe.getServerId(), false, unlockedPassword));
			}
		}).bounds(cx + 96, top + 14, 94, 18).build());

		// Password row (requires Current Password when Server already has one set)
		if (lockedNow) {
			this.currentPasswordBox = new EditBox(this.font, cx - 190, top + 36, 98, 18, Component.literal("Current Pass"));
			this.currentPasswordBox.setMaxLength(32);
			this.currentPasswordBox.setValue(savedCurrentPass.isEmpty() ? unlockedPassword : savedCurrentPass);
			this.currentPasswordBox.setHint(Component.literal("Current pass..."));
			this.addRenderableWidget(this.currentPasswordBox);

			this.passwordBox = new EditBox(this.font, cx - 88, top + 36, 128, 18, Component.literal("New Password"));
			this.passwordBox.setMaxLength(32);
			this.passwordBox.setValue(savedPassInput);
			this.passwordBox.setHint(Component.literal("New password..."));
			this.addRenderableWidget(this.passwordBox);

			this.addRenderableWidget(Button.builder(Component.literal("Change Pass"), b -> {
				savedCurrentPass = currentPasswordBox.getValue();
				savedPassInput = passwordBox.getValue();
				pendingNewPassword = savedPassInput.trim();
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_SET_PASSWORD, -1, savedPassInput, Optional.empty(), savedCurrentPass
				));
			}).bounds(cx + 44, top + 36, 84, 18).build());

			this.addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
				savedCurrentPass = currentPasswordBox.getValue();
				passwordBox.setValue("");
				savedPassInput = "";
				pendingNewPassword = "";
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_SET_PASSWORD, -1, "", Optional.empty(), savedCurrentPass
				));
			}).bounds(cx + 132, top + 36, 58, 18).build());
		} else {
			this.currentPasswordBox = null;
			this.passwordBox = new EditBox(this.font, cx - 190, top + 36, 174, 18, Component.literal("Password"));
			this.passwordBox.setMaxLength(32);
			this.passwordBox.setValue(savedPassInput);
			this.passwordBox.setHint(Component.literal("New password (optional)..."));
			this.addRenderableWidget(this.passwordBox);

			this.addRenderableWidget(Button.builder(Component.literal("Set Password"), b -> {
				savedPassInput = passwordBox.getValue();
				pendingNewPassword = savedPassInput.trim();
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_SET_PASSWORD, -1, savedPassInput, Optional.empty(), ""
				));
			}).bounds(cx - 12, top + 36, 98, 18).build());

			this.addRenderableWidget(Button.builder(Component.literal("Clear Pass"), b -> {
				passwordBox.setValue("");
				savedPassInput = "";
				pendingNewPassword = "";
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_SET_PASSWORD, -1, "", Optional.empty(), ""
				));
			}).bounds(cx + 90, top + 36, 100, 18).build());
		}

		// Module Pickers Row (Net, Video, Audio, Hard Drive)
		this.addRenderableWidget(Button.builder(Component.literal("Net Mod"), b -> openModulePicker(ModulePickerScreen.ModuleKind.INTERNET))
				.bounds(cx - 190, top + 58, 92, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Video Mod"), b -> openModulePicker(ModulePickerScreen.ModuleKind.VIDEO))
				.bounds(cx - 94, top + 58, 92, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Audio Mod"), b -> openModulePicker(ModulePickerScreen.ModuleKind.AUDIO))
				.bounds(cx + 2, top + 58, 92, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Hard Drive"), b -> openModulePicker(ModulePickerScreen.ModuleKind.HARD_DRIVE))
				.bounds(cx + 98, top + 58, 92, 18).build());

		// Device / Ban List (4 rows per page)
		int listTop = top + 114;
		int perPage = 4;
		if (!bannedTab) {
			List<ConnectedDevice> devs = ServerLinkUiHelper.sortedConnected(entry);
			int maxPage = Math.max(0, (devs.size() - 1) / perPage);
			page = Math.max(0, Math.min(maxPage, page));
			for (int row = 0; row < perPage; row++) {
				int idx = page * perPage + row;
				if (idx >= devs.size()) break;
				ConnectedDevice dev = devs.get(idx);
				int ry = listTop + row * 21;
				String label = dev.label != null ? dev.label : dev.deviceId.toString().substring(0, 8);
				if (label.length() > 26) label = label.substring(0, 23) + "...";
				String rowText = "[" + (dev.deviceType != null ? dev.deviceType : "Dev") + "] " + label;

				this.addRenderableWidget(Button.builder(Component.literal(rowText), b -> {})
						.bounds(cx - 190, ry, 240, 18).build());

				UUID devId = dev.deviceId;
				this.addRenderableWidget(Button.builder(Component.literal("Disc"), b -> {
					ClientPlayNetworking.send(buildPayload(
							UpdateServerC2SPayload.ACTION_DISCONNECT_DEVICE, -1, "", Optional.of(devId)
					));
				}).bounds(cx + 54, ry, 64, 18).build());

				this.addRenderableWidget(Button.builder(Component.literal("Ban"), b -> {
					ClientPlayNetworking.send(buildPayload(
							UpdateServerC2SPayload.ACTION_BAN_DEVICE, -1,
							dev.label != null ? dev.label : "Device", Optional.of(devId)
					));
				}).bounds(cx + 122, ry, 68, 18).build());
			}
			initFooter(cx, top, maxPage);
		} else {
			List<Map.Entry<String, String>> banned = entry != null && entry.bannedDevices != null
					? new ArrayList<>(entry.bannedDevices.entrySet()) : List.of();
			int maxPage = Math.max(0, (banned.size() - 1) / perPage);
			page = Math.max(0, Math.min(maxPage, page));
			for (int row = 0; row < perPage; row++) {
				int idx = page * perPage + row;
				if (idx >= banned.size()) break;
				var be = banned.get(idx);
				int ry = listTop + row * 21;
				UUID devId = UUID.fromString(be.getKey());
				String label = "BANNED: " + be.getValue();
				if (label.length() > 36) label = label.substring(0, 33) + "...";

				this.addRenderableWidget(Button.builder(Component.literal(label), b -> {})
						.bounds(cx - 190, ry, 290, 18).build());
				this.addRenderableWidget(Button.builder(Component.literal("Unban"), b -> {
					ClientPlayNetworking.send(buildPayload(
							UpdateServerC2SPayload.ACTION_UNBAN_DEVICE, -1, "", Optional.of(devId)
					));
				}).bounds(cx + 104, ry, 86, 18).build());
			}
			initFooter(cx, top, maxPage);
		}
	}

	private void initFooter(int cx, int top, int maxPage) {
		this.addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
			page = Math.max(0, page - 1);
			init();
		}).bounds(cx - 190, top + 202, 76, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx - 45, top + 202, 90, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
			page = Math.min(maxPage, page + 1);
			init();
		}).bounds(cx + 114, top + 202, 76, 18).build());
	}

	private void openModulePicker(ModulePickerScreen.ModuleKind kind) {
		if (minecraft == null) return;
		ServerBlockEntity sbe = getServerBe();
		String title = sbe != null ? sbe.getServerName() : "Server";
		byte action = switch (kind) {
			case INTERNET -> UpdateServerC2SPayload.ACTION_SWAP_NET_MODULE;
			case VIDEO -> UpdateServerC2SPayload.ACTION_SWAP_VIDEO_MODULE;
			case AUDIO -> UpdateServerC2SPayload.ACTION_SWAP_AUDIO_MODULE;
			case HARD_DRIVE -> UpdateServerC2SPayload.ACTION_SWAP_HARD_DRIVE;
		};
		minecraft.setScreen(new ModulePickerScreen(
				this,
				title,
				kind,
				() -> {
					ServerBlockEntity cur = getServerBe();
					if (cur == null) return net.minecraft.world.item.ItemStack.EMPTY;
					return switch (kind) {
						case INTERNET -> cur.getNetworkModule();
						case VIDEO -> cur.getVideoModule();
						case AUDIO -> cur.getAudioModule();
						case HARD_DRIVE -> cur.getHardDriveModule();
					};
				},
				() -> {
					ServerBlockEntity cur = getServerBe();
					if (cur == null) return "Server unavailable";
					if (kind == ModulePickerScreen.ModuleKind.INTERNET) {
						return cur.getNetworkTier().map(t -> "Net: " + t.getDisplayName() + " (Max " + cur.getEffectiveMaxDevices() + " devs)")
								.orElse("Net: None (Insert any Internet Module)");
					}
					if (kind == ModulePickerScreen.ModuleKind.HARD_DRIVE) {
						return cur.getHardDriveTier().map(h -> "HDD: " + h.getDisplayName()
										+ " (" + (cur.getEffectiveMaxStorageMs() / 60_000L) + " min max)")
								.orElse("HDD: None (Enables flash-less storage)");
					}
					return cur.getNetworkTier()
							.map(t -> "Must match Server tier: " + t.getDisplayName())
							.orElse("Insert a Server Network Module first!");
				},
				(kind == ModulePickerScreen.ModuleKind.INTERNET || kind == ModulePickerScreen.ModuleKind.HARD_DRIVE) ? null : () -> {
					ServerBlockEntity cur = getServerBe();
					return cur != null ? cur.getNetworkTier().orElse(null) : null;
				},
				null,
				null,
				slot -> ClientPlayNetworking.send(buildPayload(action, slot, "", Optional.empty()))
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
		if (pendingUnlockAttempt != null && Boolean.TRUE.equals(actionOk)) {
			this.unlockedPassword = pendingUnlockAttempt;
			this.savedCurrentPass = pendingUnlockAttempt;
			this.settingsUnlocked = true;
			this.pendingUnlockAttempt = null;
		} else if (pendingUnlockAttempt != null && Boolean.FALSE.equals(actionOk)) {
			this.pendingUnlockAttempt = null;
		}
		if (pendingNewPassword != null && Boolean.TRUE.equals(actionOk)) {
			this.unlockedPassword = pendingNewPassword;
			this.savedCurrentPass = pendingNewPassword;
			this.settingsUnlocked = true;
			this.pendingNewPassword = null;
		} else if (pendingNewPassword != null && Boolean.FALSE.equals(actionOk)) {
			this.pendingNewPassword = null;
		}
		if (feedbackMessage != null && !feedbackMessage.isBlank()) {
			this.statusMessage = feedbackMessage;
			this.statusError = Boolean.FALSE.equals(actionOk);
		}
		init();
	}

	@Override
	public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);
		gui.fill(cx - 202, top - 8, cx + 202, top + 242, 0xEE12151C);
		super.render(gui, mouseX, mouseY, partialTick);

		ServerBlockEntity sbe = getServerBe();
		ServerEntry entry = getEntry(sbe);

		String ownerStr = (sbe != null && !sbe.getOwnerName().isEmpty())
				? sbe.getOwnerName()
				: (entry != null && entry.ownerName != null && !entry.ownerName.isEmpty() ? entry.ownerName : "Unowned");

		if (sbe != null && sbe.hasPassword() && !settingsUnlocked) {
			gui.drawCenteredString(this.font, "MediaCraft Server: " + sbe.getServerName(), cx, top + 12, 0xFFFFFFFF);
			gui.drawCenteredString(this.font, "Owner: " + ownerStr, cx, top + 28, 0xFF88DDFF);
			gui.drawCenteredString(this.font, "Settings Locked", cx, top + 56, 0xFFFFCC66);
			gui.drawCenteredString(this.font, "Enter Server Password to Edit Settings or Publish", cx, top + 70, 0xFFCCCCCC);
			if (isLocalOwner(sbe, entry)) {
				gui.drawCenteredString(this.font, "(You own this Server — view access available below)", cx, top + 178, 0xFF88FFAA);
			}
			if (!statusMessage.isEmpty()) {
				gui.drawCenteredString(this.font, statusMessage, cx, top + 225, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
			}
			return;
		}

		Optional<InternetQualityTier> nt = sbe != null ? sbe.getNetworkTier() : Optional.empty();
		Optional<VideoQualityTier> vt = sbe != null ? sbe.getVideoTier() : Optional.empty();
		Optional<AudioQualityTier> at = sbe != null ? sbe.getAudioTier() : Optional.empty();

		String clusterTag = sbe != null && sbe.getClusterServerCount() > 1
				? " [" + sbe.getClusterSizeLabel() + " | " + sbe.getClusterServerCount() + "u]"
				: "";
		String header = "MediaCraft Server: " + (sbe != null ? sbe.getServerName() : "Server") + clusterTag;
		gui.drawCenteredString(this.font, header, cx, top + 1, 0xFFFFFFFF);

		boolean powered = sbe == null || sbe.isPowered();
		String netStr;
		if (!powered) {
			netStr = "POWER OFF - Fan stopped, Server offline to all devices";
		} else if (nt.isPresent()) {
			var cov = entry != null ? ClientNetworkDirectory.inspectServerCoverage(entry) : null;
			int range = cov != null && cov.effectiveRange() > 0 ? cov.effectiveRange() : nt.get().getMaxRangeBlocks();
			boolean xDim = (cov != null && cov.effectiveTier() != null)
					? cov.effectiveTier().supportsCrossDimension() : nt.get().supportsCrossDimension();
			int count = ServerLinkUiHelper.countDevices(entry);
			int maxDevs = entry != null ? entry.maxDevices() : sbe.getEffectiveMaxDevices();
			String bonusStr = (sbe != null && sbe.getClusterServerCount() > 1)
					? " (+" + nt.get().getExtraDevicesPerLinkedServer() + "/srv)"
					: "";
			netStr = "Net: " + nt.get().getDisplayName() + " (" + range + "m"
					+ (xDim ? " + X-Dim" : "") + ") | Devices: " + count + "/" + maxDevs + bonusStr;
		} else {
			netStr = "Net: NONE (Pick an Internet Module to activate Server)";
		}
		int netColor = !powered ? 0xFFFF8844 : (nt.isPresent() ? 0xFF66EEFF : 0xFFFF6666);
		gui.drawCenteredString(this.font, netStr, cx, top + 80, netColor);

		boolean locked = sbe != null && sbe.hasPassword();
		Optional<HardDriveTier> hdt = sbe != null ? sbe.getHardDriveTier() : Optional.empty();
		String hddStr = hdt.map(h -> h.getDisplayName() + " " + (sbe.getEffectiveMaxStorageMs() / 60_000L) + "m")
				.orElse("None");
		String modStr = "Vid:" + vt.map(VideoQualityTier::getDisplayName).orElse("None")
				+ " | Aud:" + at.map(AudioQualityTier::getDisplayName).orElse("None")
				+ " | HDD:" + hddStr
				+ " | Pass:" + (locked ? "LOCK" : "Open");
		gui.drawCenteredString(this.font, modStr, cx, top + 92, locked ? 0xFFFFCC66 : 0xFFAAFFAA);

		String listTitle = (bannedTab ? "Banned Devices:" : "Connected Devices:") + " (Owner: " + ownerStr + ")";
		gui.drawString(this.font, listTitle, cx - 190, top + 104, 0xFFFFDD88);

		if (!statusMessage.isEmpty()) {
			gui.drawCenteredString(this.font, statusMessage, cx, top + 225, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
