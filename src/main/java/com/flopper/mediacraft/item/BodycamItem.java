package com.flopper.mediacraft.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * Bodycam attachment: combine with any armor piece in a crafting grid to attach a Bodycam Trim,
 * allowing Video Camera recording even when the camera is not held in main/offhand.
 */
public class BodycamItem extends Item {
	public BodycamItem(Properties properties) {
		super(properties);
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		tooltip.accept(Component.literal("Use a Smithing Table: Bodycam + Helmet or Chestplate (No Mineral Needed)")
				.withStyle(ChatFormatting.AQUA));
		tooltip.accept(Component.literal("Keeps Video Camera video recording without holding it in hand")
				.withStyle(ChatFormatting.GRAY));
	}
}
