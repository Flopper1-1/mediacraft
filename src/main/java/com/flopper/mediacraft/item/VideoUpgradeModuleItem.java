package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.VideoQualityTier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

public class VideoUpgradeModuleItem extends Item {
	private final VideoQualityTier tier;

	public VideoUpgradeModuleItem(Properties properties, VideoQualityTier tier) {
		super(properties);
		this.tier = tier;
	}

	public VideoQualityTier getTier() {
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
		tooltip.accept(Component.literal("Video Tier: " + tier.getDisplayName() + " (" + tier.formatSpec() + ")")
				.withStyle(ChatFormatting.GREEN));
		tooltip.accept(Component.literal("Insert into Video Camera to upgrade recording resolution & FPS")
				.withStyle(ChatFormatting.GRAY));
	}
}
