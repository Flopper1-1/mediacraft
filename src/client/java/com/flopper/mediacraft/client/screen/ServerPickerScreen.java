package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.network.MediaNetworkState.ServerEntry;
import com.flopper.mediacraft.network.ModNetworking.LinkDeviceServerC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Interactive Server Picker modal with live connection status, server specs/cluster sizes,
 * password entry for locked servers, and automatic live updates without closing.
 */
public class ServerPickerScreen extends Screen implements LiveRefreshableScreen {
	private final Screen parent;
	private final String deviceTitle;
	private final int handOrdinal;
	private final Optional<BlockPos> blockDevicePos;
	private final Supplier<Optional<UUID>> currentServerSupplier;
	private final Supplier<UUID> deviceIdSupplier;
	private final Supplier<BlockPos> originPosSupplier;

	private EditBox passwordBox;
	private String savedPassword = "";
	private @Nullable UUID selectedServerId = null;
	private int page = 0;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	public ServerPickerScreen(
			Screen parent,
			String deviceTitle,
			int handOrdinal,
			Optional<BlockPos> blockDevicePos,
			Supplier<Optional<UUID>> currentServerSupplier,
			Supplier<UUID> deviceIdSupplier,
			Supplier<BlockPos> originPosSupplier
	) {
		super(Component.literal("Server Picker"));
		this.parent = parent;
		this.deviceTitle = deviceTitle;
		this.handOrdinal = handOrdinal;
		this.blockDevicePos = blockDevicePos;
		this.currentServerSupplier = currentServerSupplier;
		this.deviceIdSupplier = deviceIdSupplier;
		this.originPosSupplier = originPosSupplier;
	}

	@Override
	protected void init() {
		if (this.passwordBox != null) {
			this.savedPassword = this.passwordBox.getValue();
		}
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();

		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);

		Optional<UUID> linkedId = currentServerSupplier.get();
		if (selectedServerId == null && linkedId.isPresent()) {
			selectedServerId = linkedId.get();
		}

		BlockPos originPos = originPosSupplier.get();
		String dimId = ServerLinkUiHelper.currentDimId();

		List<ServerEntry> servers = new ArrayList<>(ClientNetworkDirectory.getServers());
		servers.sort(Comparator
				.comparingInt((ServerEntry s) -> linkedId.isPresent() && s.serverId.equals(linkedId.get()) ? 0 : 1)
				.thenComparingInt(s -> s.powered && ClientNetworkDirectory.resolveServerReach(originPos, dimId, s).connected() ? 0 : 1)
				.thenComparingInt(s -> dimId.equals(s.dimId) ? 0 : 1)
				.thenComparingDouble(s -> s.pos().distSqr(originPos)));

		int perPage = 4;
		int maxPage = Math.max(0, (servers.size() - 1) / perPage);
		page = Math.max(0, Math.min(maxPage, page));

		for (int row = 0; row < perPage; row++) {
			int idx = page * perPage + row;
			if (idx >= servers.size()) break;
			ServerEntry srv = servers.get(idx);
			int ry = top + 50 + row * 24;

			var reach = ClientNetworkDirectory.resolveServerReach(originPos, dimId, srv);
			boolean sameDim = dimId.equals(srv.dimId);
			boolean isLinked = linkedId.isPresent() && srv.serverId.equals(linkedId.get());
			boolean isSelected = srv.serverId.equals(selectedServerId);

			String clusterTag = srv.effectiveServerCount() > 1 ? (" [" + srv.clusterSizeLabel + "]") : "";
			String lockTag = srv.hasPassword ? " [PASS]" : "";
			String stateTag = !srv.powered ? " [OFF]" : (reach.connected() ? (sameDim ? "" : " [X-DIM]") : " [OUT OF RANGE]");
			String tierTag = srv.networkTier() != null ? srv.networkTier().getDisplayName() : "NoNet";
			String capTag = srv.connectedDevices.size() + "/" + srv.maxDevices();
			String modBadges = (srv.hasVideoModule ? "V" : "-") + "/" + (srv.hasAudioModule ? "A" : "-");
			String prefix = isLinked ? "* " : (isSelected ? "> " : "");

			String btnText = prefix + srv.name + clusterTag + lockTag + stateTag
					+ " | " + tierTag + " (" + capTag + ") " + modBadges;
			if (btnText.length() > 48) btnText = btnText.substring(0, 45) + "...";

			UUID srvUuid = srv.serverId;
			this.addRenderableWidget(Button.builder(Component.literal(btnText), b -> {
				this.selectedServerId = srvUuid;
				if (!srv.powered) {
					statusMessage = srv.name + " is turned OFF!";
					statusError = true;
					return;
				}
				if (srv.hasPassword && passwordBox.getValue().isEmpty()) {
					statusMessage = "Enter password below for " + srv.name + ", then click Connect!";
					statusError = false;
					init();
					return;
				}
				connectToServer(srvUuid);
			}).bounds(cx - 190, ry, 380, 20).build());
		}

		this.passwordBox = new EditBox(this.font, cx - 190, top + 154, 180, 18, Component.literal("Server Password"));
		this.passwordBox.setMaxLength(32);
		this.passwordBox.setValue(savedPassword);
		this.passwordBox.setHint(Component.literal("Password (if locked)..."));
		this.addRenderableWidget(this.passwordBox);

		this.addRenderableWidget(Button.builder(Component.literal("Connect Selected"), b -> {
			if (selectedServerId == null) {
				statusMessage = "Select a Server from the list first!";
				statusError = true;
				return;
			}
			connectToServer(selectedServerId);
		}).bounds(cx - 4, top + 154, 114, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Disconnect"), b -> {
			ClientPlayNetworking.send(new LinkDeviceServerC2SPayload(
					handOrdinal, blockDevicePos, Optional.empty(), false, ""
			));
			statusMessage = "Disconnecting...";
			statusError = false;
		}).bounds(cx + 114, top + 154, 76, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("< Prev"), b -> {
			page = Math.max(0, page - 1);
			init();
		}).bounds(cx - 190, top + 180, 80, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> returnToParent())
				.bounds(cx - 50, top + 180, 100, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Next >"), b -> {
			page = Math.min(maxPage, page + 1);
			init();
		}).bounds(cx + 110, top + 180, 80, 18).build());
	}

	private void connectToServer(UUID srvUuid) {
		ClientPlayNetworking.send(new LinkDeviceServerC2SPayload(
				handOrdinal, blockDevicePos, Optional.of(srvUuid), true, passwordBox != null ? passwordBox.getValue() : ""
		));
		statusMessage = "Connecting...";
		statusError = false;
	}

	private void returnToParent() {
		if (minecraft != null) {
			minecraft.gui.setScreen(parent);
			if (parent instanceof LiveRefreshableScreen refreshable) {
				refreshable.onLiveNetworkUpdate(null, null);
			}
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (ClientNetworkDirectory.getSnapshotVersion() != lastSnapshotVersion) {
			onLiveNetworkUpdate(null, null);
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

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(8, this.height / 2 - 128);
		gui.fill(cx - 202, top - 8, cx + 202, top + 224, 0xEE12151C);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		gui.centeredText(this.font, "Server Picker - " + deviceTitle, cx, top + 2, 0xFFFFFFFF);

		Optional<UUID> linked = currentServerSupplier.get();
		UUID devId = deviceIdSupplier.get();
		BlockPos originPos = originPosSupplier.get();
		String dimId = ServerLinkUiHelper.currentDimId();
		String live = ServerLinkUiHelper.describeLiveStatus(linked, devId, originPos, dimId);
		int liveColor = live.startsWith("Connected") ? 0xFF66FF88 : (linked.isPresent() ? 0xFFFF7766 : 0xFFCCCCCC);
		gui.centeredText(this.font, live, cx, top + 18, liveColor);

		gui.text(this.font, "Available Servers (" + ClientNetworkDirectory.getServers().size() + "):", cx - 190, top + 36, 0xFFFFDD88);

		if (ClientNetworkDirectory.getServers().isEmpty()) {
			gui.centeredText(this.font, "No MediaCraft Servers registered in this world.", cx, top + 90, 0xFFAAAAAA);
		}

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 206, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public void onClose() {
		returnToParent();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
