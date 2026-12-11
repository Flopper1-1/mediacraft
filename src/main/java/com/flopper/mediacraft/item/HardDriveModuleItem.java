package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.HardDriveTier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * Server-only Hard Drive module granting shared cloud-style storage to connected cameras & monitors.
 */
public class HardDriveModuleItem extends Item {
	private final HardDriveTier tier;

	public HardDriveModuleItem(Properties properties, HardDriveTier tier) {
		super(properties);
		this.tier = tier;
	}

	public HardDriveTier getTier() {
		return tier;
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		tooltip.accept(Component.literal("Server-Only Storage (" + tier.getDisplayName() + ")")
				.withStyle(ChatFormatting.GOLD));
		tooltip.accept(Component.literal("Capacity: " + tier.formatSpec())
				.withStyle(ChatFormatting.AQUA));
		tooltip.accept(Component.literal("Lets connected Cameras & Monitors record/play without a Flash Drive")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
