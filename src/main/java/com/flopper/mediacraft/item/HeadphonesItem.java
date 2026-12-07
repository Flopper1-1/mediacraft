package com.flopper.mediacraft.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * Equippable on the Head armor slot. Blocks out all outside world noise except UI and music/MediaCraft audio.
 */
public class HeadphonesItem extends Item {
	public HeadphonesItem(Properties properties) {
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
		tooltip.accept(Component.literal("Wear on Head slot to block all outside world noise")
				.withStyle(ChatFormatting.AQUA));
		tooltip.accept(Component.literal("Allows UI sounds, Music Discs, Portable Player & MediaCraft audio")
				.withStyle(ChatFormatting.GRAY));
	}
}
