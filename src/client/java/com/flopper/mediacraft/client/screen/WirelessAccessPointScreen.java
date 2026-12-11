package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.network.ModNetworking.UpdateWapC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * Configuration screen for a Wireless Access Point (WAP):
 * insert/upgrade/eject an Internet Upgrade Module so reachable devices adopt its range.
 */
public class WirelessAccessPointScreen extends Screen {
	private final BlockPos pos;
	private String statusMessage = "";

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
		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 75);

		this.addRenderableWidget(Button.builder(
				Component.literal("Insert / Upgrade / Eject Internet Module"),
				b -> swapModule()
		).bounds(cx - 125, top + 56, 250, 20).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx - 50, top + 86, 100, 20).build());
	}

	private void swapModule() {
		if (minecraft == null || minecraft.player == null) return;
		WirelessAccessPointBlockEntity wbe = getWap();
		ItemStack cur = wbe != null ? wbe.getInsertedInternetModule() : ItemStack.EMPTY;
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
		ClientPlayNetworking.send(new UpdateWapC2SPayload(pos, slot));
		statusMessage = slot >= 0 ? "Updated WAP Internet Module!" : "Ejected WAP Internet Module.";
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
			gui.centeredText(this.font, "Module: NONE (Insert an Internet Module)", cx, top + 24, 0xFFFF6666);
		}
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 116, 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
