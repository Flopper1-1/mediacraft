package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.AudioUpgradeModuleItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState.ConnectedDevice;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import com.flopper.mediacraft.network.ModNetworking.UpdateServerC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Management console for a placed MediaCraft Server block:
 * - Rename Server
 * - Insert/eject Network Module (sets device limit 3/6/9/16/50, range, and Diamond+ cross-dim streaming)
 * - Plug matching-tier Video & Audio Modules to stream their capabilities to connected devices
 * - Disconnect, Ban, or Unban connected devices
 */
public class ServerScreen extends Screen {
	private final BlockPos pos;
	private EditBox nameBox;
	private boolean bannedTab = false;
	private int page = 0;
	private String statusMessage = "";

	public ServerScreen(BlockPos pos) {
		super(Component.literal("MediaCraft Server"));
		this.pos = pos;
	}

	private ServerBlockEntity getServerBe() {
		if (minecraft == null || minecraft.level == null) return null;
		return minecraft.level.getBlockEntity(pos) instanceof ServerBlockEntity sbe ? sbe : null;
	}

	private ServerEntry getEntry(ServerBlockEntity sbe) {
		return sbe != null ? ClientNetworkDirectory.getServer(sbe.getServerId()) : null;
	}

	@Override
	protected void init() {
		clearWidgets();
		ServerBlockEntity sbe = getServerBe();
		ServerEntry entry = getEntry(sbe);
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);

		this.nameBox = new EditBox(this.font, cx - 190, top + 16, 176, 18, Component.literal("Server Name"));
		this.nameBox.setMaxLength(32);
		this.nameBox.setValue(sbe != null ? sbe.getServerName() : "Server-01");
		this.addRenderableWidget(this.nameBox);

		this.addRenderableWidget(Button.builder(Component.literal("Rename"), b -> {
			ClientPlayNetworking.send(new UpdateServerC2SPayload(
					pos, UpdateServerC2SPayload.ACTION_RENAME, -1, nameBox.getValue(), Optional.empty()
			));
			statusMessage = "Server renamed!";
		}).bounds(cx - 10, top + 16, 56, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(bannedTab ? "View: Banned List" : "View: Connected"),
				b -> {
					bannedTab = !bannedTab;
					page = 0;
					init();
				}
		).bounds(cx + 50, top + 16, 140, 18).build());

		// Module Slots Row
		this.addRenderableWidget(Button.builder(Component.literal("Swap Net Module"), b -> swapNetworkModule())
				.bounds(cx - 190, top + 40, 122, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Swap Video Mod"), b -> swapVideoModule())
				.bounds(cx - 64, top + 40, 124, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Swap Audio Mod"), b -> swapAudioModule())
				.bounds(cx + 64, top + 40, 126, 18).build());

		// Device / Ban List (4 rows per page)
		int listTop = top + 96;
		int perPage = 4;
		if (!bannedTab) {
			List<ConnectedDevice> devs = ServerLinkUiHelper.sortedConnected(entry);
			int maxPage = Math.max(0, (devs.size() - 1) / perPage);
			page = Math.max(0, Math.min(maxPage, page));
			for (int row = 0; row < perPage; row++) {
				int idx = page * perPage + row;
				if (idx >= devs.size()) break;
				ConnectedDevice dev = devs.get(idx);
				int ry = listTop + row * 22;
				String label = dev.label != null ? dev.label : dev.deviceId.toString().substring(0, 8);
				if (label.length() > 26) label = label.substring(0, 23) + "...";
				String rowText = "[" + (dev.deviceType != null ? dev.deviceType : "Dev") + "] " + label;

				this.addRenderableWidget(Button.builder(Component.literal(rowText), b -> {})
						.bounds(cx - 190, ry, 240, 18).build());

				UUID devId = dev.deviceId;
				this.addRenderableWidget(Button.builder(Component.literal("Disc"), b -> {
					ClientPlayNetworking.send(new UpdateServerC2SPayload(
							pos, UpdateServerC2SPayload.ACTION_DISCONNECT_DEVICE, -1, "", Optional.of(devId)
					));
					statusMessage = "Disconnected device.";
					init();
				}).bounds(cx + 54, ry, 64, 18).build());

				this.addRenderableWidget(Button.builder(Component.literal("Ban"), b -> {
					ClientPlayNetworking.send(new UpdateServerC2SPayload(
							pos, UpdateServerC2SPayload.ACTION_BAN_DEVICE, -1,
							dev.label != null ? dev.label : "Device", Optional.of(devId)
					));
					statusMessage = "Banned device!";
					init();
				}).bounds(cx + 122, ry, 68, 18).build());
			}
			initPager(cx, top, maxPage);
		} else {
			List<Map.Entry<String, String>> banned = entry != null && entry.bannedDevices != null
					? new ArrayList<>(entry.bannedDevices.entrySet()) : List.of();
			int maxPage = Math.max(0, (banned.size() - 1) / perPage);
			page = Math.max(0, Math.min(maxPage, page));
			for (int row = 0; row < perPage; row++) {
				int idx = page * perPage + row;
				if (idx >= banned.size()) break;
				var be = banned.get(idx);
				int ry = listTop + row * 22;
				UUID devId = UUID.fromString(be.getKey());
				String label = "BANNED: " + be.getValue();
				if (label.length() > 36) label = label.substring(0, 33) + "...";

				this.addRenderableWidget(Button.builder(Component.literal(label), b -> {})
						.bounds(cx - 190, ry, 290, 18).build());
				this.addRenderableWidget(Button.builder(Component.literal("Unban"), b -> {
					ClientPlayNetworking.send(new UpdateServerC2SPayload(
							pos, UpdateServerC2SPayload.ACTION_UNBAN_DEVICE, -1, "", Optional.of(devId)
					));
					statusMessage = "Unbanned device.";
					init();
				}).bounds(cx + 104, ry, 86, 18).build());
			}
			initPager(cx, top, maxPage);
		}

		this.addRenderableWidget(Button.builder(Component.literal("Refresh"), b -> init())
				.bounds(cx - 60, top + 214, 58, 18).build());
		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx + 2, top + 214, 58, 18).build());
	}

	private void initPager(int cx, int top, int maxPage) {
		this.addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
			page = Math.max(0, page - 1);
			init();
		}).bounds(cx - 190, top + 190, 80, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
			page = Math.min(maxPage, page + 1);
			init();
		}).bounds(cx + 110, top + 190, 80, 18).build());
	}

	private void swapNetworkModule() {
		if (minecraft == null || minecraft.player == null) return;
		ServerBlockEntity sbe = getServerBe();
		ItemStack cur = sbe != null ? sbe.getNetworkModule() : ItemStack.EMPTY;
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
		ClientPlayNetworking.send(new UpdateServerC2SPayload(
				pos, UpdateServerC2SPayload.ACTION_SWAP_NET_MODULE, slot, "", Optional.empty()
		));
		statusMessage = slot >= 0 ? "Updated Server Network Module!" : "Ejected Server Network Module.";
	}

	private void swapVideoModule() {
		if (minecraft == null || minecraft.player == null) return;
		ServerBlockEntity sbe = getServerBe();
		var netTier = sbe != null ? sbe.getNetworkTier() : Optional.<InternetQualityTier>empty();
		if (netTier.isEmpty()) {
			statusMessage = "Insert a Server Network Module first!";
			return;
		}
		ItemStack cur = sbe.getVideoModule();
		if (!cur.isEmpty()) {
			ClientPlayNetworking.send(new UpdateServerC2SPayload(
					pos, UpdateServerC2SPayload.ACTION_SWAP_VIDEO_MODULE, -1, "", Optional.empty()
			));
			statusMessage = "Ejected Server Video Module.";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof VideoUpgradeModuleItem vm
					&& netTier.get().matchesVideoTier(vm.getTier())) {
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_SWAP_VIDEO_MODULE, i, "", Optional.empty()
				));
				statusMessage = "Installed " + vm.getTier().getDisplayName() + " Video Module into Server!";
				return;
			}
		}
		statusMessage = "Need a " + netTier.get().getDisplayName() + " Video Module (must match Server tier)!";
	}

	private void swapAudioModule() {
		if (minecraft == null || minecraft.player == null) return;
		ServerBlockEntity sbe = getServerBe();
		var netTier = sbe != null ? sbe.getNetworkTier() : Optional.<InternetQualityTier>empty();
		if (netTier.isEmpty()) {
			statusMessage = "Insert a Server Network Module first!";
			return;
		}
		ItemStack cur = sbe.getAudioModule();
		if (!cur.isEmpty()) {
			ClientPlayNetworking.send(new UpdateServerC2SPayload(
					pos, UpdateServerC2SPayload.ACTION_SWAP_AUDIO_MODULE, -1, "", Optional.empty()
			));
			statusMessage = "Ejected Server Audio Module.";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).getItem() instanceof AudioUpgradeModuleItem am
					&& netTier.get().matchesAudioTier(am.getTier())) {
				ClientPlayNetworking.send(new UpdateServerC2SPayload(
						pos, UpdateServerC2SPayload.ACTION_SWAP_AUDIO_MODULE, i, "", Optional.empty()
				));
				statusMessage = "Installed " + am.getTier().getDisplayName() + " Audio Module into Server!";
				return;
			}
		}
		statusMessage = "Need a " + netTier.get().getDisplayName() + " Audio Module (must match Server tier)!";
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);
		gui.fill(cx - 202, top - 8, cx + 202, top + 242, 0xEE12151C);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		ServerBlockEntity sbe = getServerBe();
		ServerEntry entry = getEntry(sbe);
		Optional<InternetQualityTier> nt = sbe != null ? sbe.getNetworkTier() : Optional.empty();
		Optional<VideoQualityTier> vt = sbe != null ? sbe.getVideoTier() : Optional.empty();
		Optional<AudioQualityTier> at = sbe != null ? sbe.getAudioTier() : Optional.empty();

		String header = "MediaCraft Server: " + (sbe != null ? sbe.getServerName() : "Server");
		gui.centeredText(this.font, header, cx, top, 0xFFFFFFFF);

		String netStr;
		if (nt.isPresent()) {
			var cov = entry != null ? ClientNetworkDirectory.inspectServerCoverage(entry) : null;
			int range = cov != null && cov.effectiveRange() > 0 ? cov.effectiveRange() : nt.get().getMaxRangeBlocks();
			boolean xDim = (cov != null && cov.effectiveTier() != null)
					? cov.effectiveTier().supportsCrossDimension() : nt.get().supportsCrossDimension();
			int count = ServerLinkUiHelper.countDevices(entry);
			netStr = "Net: " + nt.get().getDisplayName() + " (" + range + "m"
					+ (xDim ? " + Cross-Dim" : "") + ") | Devices: " + count + "/" + nt.get().getMaxServerDevices();
		} else {
			netStr = "Net: NONE (Insert an Internet Module to activate Server)";
		}
		gui.centeredText(this.font, netStr, cx, top + 64, nt.isPresent() ? 0xFF66EEFF : 0xFFFF6666);

		String modStr = "Streamed -> Video: " + vt.map(VideoQualityTier::getDisplayName).orElse("None")
				+ " | Audio: " + at.map(AudioQualityTier::getDisplayName).orElse("None");
		gui.centeredText(this.font, modStr, cx, top + 77, 0xFFAAFFAA);

		String listTitle = bannedTab ? "Banned Devices:" : "Connected Devices:";
		gui.text(this.font, listTitle, cx - 190, top + 86, 0xFFFFDD88);

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 234, 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
