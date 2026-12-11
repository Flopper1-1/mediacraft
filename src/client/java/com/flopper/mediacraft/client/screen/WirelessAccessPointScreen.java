package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.network.ModNetworking.UpdateWapC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Configuration screen for a Wireless Access Point (WAP):
 * pick/eject an Internet Upgrade Module so reachable devices adopt its range, with live mesh updates.
 */
public class WirelessAccessPointScreen extends Screen implements LiveRefreshableScreen {
	private final BlockPos pos;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	public WirelessAccessPointScreen(BlockPos pos) {
		super(Component.literal("Wireless Access Point"));
		this.pos = pos;
	}

	private WirelessAccessPointBlockEntity getWap() {
		if (minecraft == null || minecraft.level == null) return null;
		return minecraft.level.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity w ? w : null;
	}

	@Override
	protected void init() {
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();
		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 75);

		this.addRenderableWidget(Button.builder(
				Component.literal("Open Internet Module Picker"),
				b -> openModulePicker()
		).bounds(cx - 125, top + 56, 250, 20).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx - 50, top + 86, 100, 20).build());
	}

	private void openModulePicker() {
		if (minecraft == null) return;
		minecraft.gui.setScreen(new ModulePickerScreen(
				this,
				"Wireless Access Point",
				ModulePickerScreen.ModuleKind.INTERNET,
				() -> {
					WirelessAccessPointBlockEntity cur = getWap();
					return cur != null ? cur.getInsertedInternetModule() : ItemStack.EMPTY;
				},
				() -> {
					WirelessAccessPointBlockEntity cur = getWap();
					if (cur == null) return "WAP unavailable";
					return cur.getInternetTier().map(t -> {
						var cov = ClientNetworkDirectory.inspectWapCoverage(pos, ServerLinkUiHelper.currentDimId(), t);
						return "Tier: " + t.getDisplayName() + " (" + t.getMaxRangeBlocks() + "m -> Mesh " + cov.effectiveRange() + "m)";
					}).orElse("Tier: NONE (Insert an Internet Module)");
				},
				null,
				null,
				null,
				slot -> ClientPlayNetworking.send(new UpdateWapC2SPayload(pos, slot))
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

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 75);
		gui.fill(cx - 150, top - 10, cx + 150, top + 136, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		gui.centeredText(this.font, "Wireless Access Point (WAP)", cx, top - 2, 0xFFFFFFFF);
		WirelessAccessPointBlockEntity wbe = getWap();
		Optional<InternetQualityTier> tier = wbe != null ? wbe.getInternetTier() : Optional.empty();
		if (tier.isPresent()) {
			String dimId = ServerLinkUiHelper.currentDimId();
			var cov = ClientNetworkDirectory.inspectWapCoverage(pos, dimId, tier.get());
			String info = "Module: " + tier.get().getDisplayName()
					+ " (" + tier.get().getMaxRangeBlocks() + "m -> Mesh " + cov.effectiveRange() + "m)";
			gui.centeredText(this.font, info, cx, top + 20, 0xFF66EEFF);
			gui.centeredText(this.font, "Reachable internet devices adopt this WAP's range!", cx, top + 34, 0xFFAAFFAA);
		} else {
			gui.centeredText(this.font, "Module: NONE (Open Picker to insert)", cx, top + 24, 0xFFFF6666);
		}
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 116, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
