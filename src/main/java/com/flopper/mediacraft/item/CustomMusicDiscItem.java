package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

public class CustomMusicDiscItem extends Item {
	public CustomMusicDiscItem(Properties properties) {
		super(properties);
	}

	public static AudioDiscData getData(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.AUDIO_DISC_DATA, AudioDiscData.BLANK);
	}

	@Override
	public Component getName(ItemStack stack) {
		AudioDiscData data = getData(stack);
		if (data.diskName() != null && !data.diskName().isBlank()) {
			return Component.literal("Custom Disk: " + data.diskName());
		}
		if (!data.isBlank() && data.title() != null && !data.title().isBlank()) {
			return Component.literal("Custom Disk: " + data.title());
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
		AudioDiscData data = getData(stack);
		String usedStr = MediaCraftClientHooks.get().formatDuration(data.totalDurationMs()) + " / 20:00";
		if (data.isBlank()) {
			tooltip.accept(Component.literal("Empty Disk (Total Capacity 20:00)").withStyle(ChatFormatting.GRAY));
			tooltip.accept(Component.literal("Insert into Portable Music Player to write/record audio,")
					.withStyle(ChatFormatting.DARK_GRAY));
			tooltip.accept(Component.literal("or Right-Click a Jukebox to insert & record.")
					.withStyle(ChatFormatting.DARK_GRAY));
			return;
		}
		tooltip.accept(Component.literal("Tracks: " + data.trackCount()
				+ " (Active #" + (data.safeIndex() + 1) + ") | Used: " + usedStr).withStyle(ChatFormatting.YELLOW));
		tooltip.accept(Component.literal("Active Track: " + data.title()).withStyle(ChatFormatting.GOLD));
		if (!data.author().isBlank()) {
			tooltip.accept(Component.literal("Recorded by: " + data.author()).withStyle(ChatFormatting.GRAY));
		}
		tooltip.accept(Component.literal("Track Duration: " + MediaCraftClientHooks.get().formatDuration(data.durationMs()))
				.withStyle(ChatFormatting.AQUA));
		tooltip.accept(Component.literal("Written Quality: " + data.writtenTier().getDisplayName()
				+ " (" + data.writtenTier().formatSpec() + ")").withStyle(ChatFormatting.GREEN));
		if (data.audioFilter() != AudioFilter.NONE) {
			tooltip.accept(Component.literal("Audio Filter: " + data.audioFilter().getDisplayName())
					.withStyle(ChatFormatting.LIGHT_PURPLE));
		}
	}
}
