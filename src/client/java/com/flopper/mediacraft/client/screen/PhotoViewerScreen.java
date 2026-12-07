package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import com.flopper.mediacraft.network.ModNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;

/**
 * Full-screen viewer & renamer for physical PrintedPhoto items.
 */
public class PhotoViewerScreen extends Screen {
	private final PrintedPhotoData data;
	private EditBox titleBox;

	public PhotoViewerScreen(PrintedPhotoData data) {
		super(Component.literal("Printed Photograph"));
		this.data = data;
	}

	@Override
	protected void init() {
		int boxW = 200;
		this.titleBox = new EditBox(this.font, this.width / 2 - boxW / 2 - 42, this.height - 32, boxW, 20,
				Component.literal("Title"));
		this.titleBox.setMaxLength(48);
		this.titleBox.setValue(data.title());
		this.addRenderableWidget(this.titleBox);

		this.addRenderableWidget(Button.builder(Component.literal("Rename"), btn -> {
			int handOrd = minecraft != null && minecraft.player != null
					&& minecraft.player.getOffhandItem().getItem() instanceof com.flopper.mediacraft.item.PrintedPhotoItem
					&& !(minecraft.player.getMainHandItem().getItem() instanceof com.flopper.mediacraft.item.PrintedPhotoItem)
					? InteractionHand.OFF_HAND.ordinal()
					: InteractionHand.MAIN_HAND.ordinal();
			ClientPlayNetworking.send(new ModNetworking.RenamePhotoC2SPayload(handOrd, titleBox.getValue()));
			onClose();
		}).bounds(this.width / 2 + boxW / 2 - 36, this.height - 32, 70, 20).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), btn -> onClose())
				.bounds(this.width - 70, 10, 60, 20).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		gui.fill(0, 0, this.width, this.height, 0xCC0D0E12);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		String header = data.title() + " (" + data.width() + "x" + data.height() + ") — by " + data.author();
		gui.centeredText(this.font, header, this.width / 2, 14, 0xFFFFFFFF);

		int maxW = Math.max(120, this.width - 60);
		int maxH = Math.max(80, this.height - 86);
		double aspect = (double) data.width() / Math.max(1, data.height());
		int drawW = maxW;
		int drawH = (int) Math.round(drawW / aspect);
		if (drawH > maxH) {
			drawH = maxH;
			drawW = (int) Math.round(drawH * aspect);
		}
		int x = (this.width - drawW) / 2;
		int y = 34 + (maxH - drawH) / 2;

		gui.fill(x - 4, y - 4, x + drawW + 4, y + drawH + 4, 0xFFEEE8D5);
		Identifier tex = ClientMediaCache.getOrRequestPhotoTexture(data.mediaId());
		if (tex != null) {
			gui.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, 0.0F, 0.0F, drawW, drawH, drawW, drawH);
		} else {
			gui.fill(x, y, x + drawW, y + drawH, 0xFF1A1D24);
			gui.centeredText(this.font, "Downloading photo...", this.width / 2, y + drawH / 2 - 4, 0xFFAAAAAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
