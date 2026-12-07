package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.core.VideoFilter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

public class FlashDriveItem extends Item {
	public FlashDriveItem(Properties properties) {
		super(properties);
	}

	public static FlashDriveData getData(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.FLASH_DRIVE_DATA, FlashDriveData.BLANK);
	}

	@Override
	public Component getName(ItemStack stack) {
		FlashDriveData data = getData(stack);
		if (data.driveName() != null && !data.driveName().isBlank()) {
			return Component.literal("Flash Drive: " + data.driveName());
		}
		if (!data.isBlank() && data.title() != null && !data.title().isBlank()) {
			return Component.literal("Flash Drive: " + data.title());
		}
		return super.getName(stack);
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		FlashDriveData data = getData(stack);
		String usedStr = MediaCraftClientHooks.get().formatDuration(data.totalDurationMs()) + " / 20:00";
		if (data.isBlank()) {
			tooltip.accept(Component.literal("Empty Flash Drive (Total Capacity 20:00)").withStyle(ChatFormatting.GRAY));
			tooltip.accept(Component.literal("Insert into a Video Camera, Security Camera, or Monitor.")
					.withStyle(ChatFormatting.DARK_GRAY));
			return;
		}
		tooltip.accept(Component.literal("Clips: " + data.clipCount()
				+ " (Active #" + (data.safeIndex() + 1) + ") | Used: " + usedStr).withStyle(ChatFormatting.YELLOW));
		tooltip.accept(Component.literal("Active Clip: " + data.title()).withStyle(ChatFormatting.GOLD));
		if (!data.author().isBlank()) {
			tooltip.accept(Component.literal("Author: " + data.author()).withStyle(ChatFormatting.GRAY));
		}
		tooltip.accept(Component.literal("Clip Duration: " + MediaCraftClientHooks.get().formatDuration(data.durationMs()))
				.withStyle(ChatFormatting.AQUA));
		tooltip.accept(Component.literal("Video: " + data.videoTier().getDisplayName()
				+ " (" + data.videoTier().formatSpec() + ")").withStyle(ChatFormatting.GREEN));
		if (data.audioTier().isPresent()) {
			var at = data.audioTier().get();
			tooltip.accept(Component.literal("Audio: " + at.getDisplayName() + " (" + at.formatSpec() + ")")
					.withStyle(ChatFormatting.AQUA));
		} else {
			tooltip.accept(Component.literal("Audio: Silent (No Audio Module during capture)")
					.withStyle(ChatFormatting.DARK_GRAY));
		}
		if (data.videoFilter() != VideoFilter.NONE) {
			tooltip.accept(Component.literal("Video Filter: " + data.videoFilter().getDisplayName())
					.withStyle(ChatFormatting.LIGHT_PURPLE));
		}
		if (data.audioFilter() != AudioFilter.NONE) {
			tooltip.accept(Component.literal("Audio Filter: " + data.audioFilter().getDisplayName())
					.withStyle(ChatFormatting.LIGHT_PURPLE));
		}
	}
}
