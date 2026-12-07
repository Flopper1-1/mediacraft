package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.InternetQualityTier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * Wireless Internet upgrade module for Monitor blocks to link with distant Security Cameras.
 */
public class InternetUpgradeModuleItem extends Item {
	private final InternetQualityTier tier;

	public InternetUpgradeModuleItem(Properties properties, InternetQualityTier tier) {
		super(properties);
		this.tier = tier;
	}

	public InternetQualityTier getTier() {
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
		tooltip.accept(Component.literal("Internet Range: " + tier.getDisplayName() + " (" + tier.formatSpec() + ")")
				.withStyle(ChatFormatting.AQUA));
		tooltip.accept(Component.literal("Insert into a Monitor to connect wirelessly to Security Cameras")
				.withStyle(ChatFormatting.GRAY));
		tooltip.accept(Component.literal("Without an Internet Module, connect Monitor & Camera with Redstone")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
