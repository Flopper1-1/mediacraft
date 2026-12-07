package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.AudioQualityTier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

public class AudioUpgradeModuleItem extends Item {
	private final AudioQualityTier tier;

	public AudioUpgradeModuleItem(Properties properties, AudioQualityTier tier) {
		super(properties);
		this.tier = tier;
	}

	public AudioQualityTier getTier() {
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
		tooltip.accept(Component.literal("Audio Tier: " + tier.getDisplayName() + " (" + tier.formatSpec() + ")")
				.withStyle(ChatFormatting.AQUA));
		if (tier == AudioQualityTier.DIAMOND) {
			tooltip.accept(Component.literal("Unlocks Tier 1 Video & Audio Filters").withStyle(ChatFormatting.LIGHT_PURPLE));
		} else if (tier == AudioQualityTier.NETHERITE) {
			tooltip.accept(Component.literal("Unlocks Pro Tier 2 Video & Audio Filters + Color Sliders")
					.withStyle(ChatFormatting.GOLD));
		}
		tooltip.accept(Component.literal("Insert into Portable Music Player (disk writer) or Video Camera (required for video audio)")
				.withStyle(ChatFormatting.GRAY));
	}
}
