package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.VideoCameraData;
import com.flopper.mediacraft.core.VideoQualityTier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Video Camera: starts with NO modules inside.
 * Both video AND photo modes require an inserted Video Upgrade Module.
 * Audio recording additionally requires an inserted Audio Upgrade Module.
 */
public class VideoCameraItem extends Item {
	public static final int SLOT_COUNT = 3;
	public static final int SLOT_FLASH_DRIVE = 0;
	public static final int SLOT_VIDEO_MODULE = 1;
	public static final int SLOT_AUDIO_MODULE = 2;

	public VideoCameraItem(Properties properties) {
		super(properties);
	}

	public static VideoCameraData getData(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.VIDEO_CAMERA_DATA, VideoCameraData.DEFAULT);
	}

	public static ItemStack getFlashDrive(ItemStack cameraStack) {
		return DeviceSlotHelper.getSlot(cameraStack, SLOT_COUNT, SLOT_FLASH_DRIVE);
	}

	public static ItemStack getVideoModuleStack(ItemStack cameraStack) {
		return DeviceSlotHelper.getSlot(cameraStack, SLOT_COUNT, SLOT_VIDEO_MODULE);
	}

	public static ItemStack getAudioModuleStack(ItemStack cameraStack) {
		return DeviceSlotHelper.getSlot(cameraStack, SLOT_COUNT, SLOT_AUDIO_MODULE);
	}

	public static Optional<VideoQualityTier> getVideoTier(ItemStack cameraStack) {
		ItemStack modStack = getVideoModuleStack(cameraStack);
		if (modStack.getItem() instanceof VideoUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).videoModuleTier();
	}

	public static Optional<AudioQualityTier> getAudioTier(ItemStack cameraStack) {
		ItemStack modStack = getAudioModuleStack(cameraStack);
		if (modStack.getItem() instanceof AudioUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).audioModuleTier();
	}

	public static void syncDataFromSlots(ItemStack cameraStack) {
		ItemStack vMod = getVideoModuleStack(cameraStack);
		ItemStack aMod = getAudioModuleStack(cameraStack);
		Optional<VideoQualityTier> videoTier = vMod.getItem() instanceof VideoUpgradeModuleItem m
				? Optional.of(m.getTier())
				: Optional.empty();
		Optional<AudioQualityTier> audioTier = aMod.getItem() instanceof AudioUpgradeModuleItem m
				? Optional.of(m.getTier())
				: Optional.empty();
		VideoCameraData cur = getData(cameraStack);
		cameraStack.set(ModDataComponents.VIDEO_CAMERA_DATA, new VideoCameraData(
				videoTier, audioTier, cur.optMaxHeight(), cur.optMaxFps(), cur.optAudioKbps()
		));
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (level.isClientSide()) {
			if (player.isShiftKeyDown()) {
				MediaCraftClientHooks.get().toggleVideoRecording(hand);
			} else {
				MediaCraftClientHooks.get().openVideoCameraScreen(hand);
			}
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		Optional<VideoQualityTier> videoTier = getVideoTier(stack);
		Optional<AudioQualityTier> audioTier = getAudioTier(stack);
		ItemStack drive = getFlashDrive(stack);

		if (videoTier.isPresent()) {
			var vt = videoTier.get();
			tooltip.accept(Component.literal("Video Module: " + vt.getDisplayName() + " (" + vt.formatSpec() + ")")
					.withStyle(ChatFormatting.GREEN));
		} else {
			tooltip.accept(Component.literal("Video Module: NONE (Insert Video Upgrade Module)")
					.withStyle(ChatFormatting.RED));
		}
		if (audioTier.isPresent()) {
			var at = audioTier.get();
			tooltip.accept(Component.literal("Audio Module: " + at.getDisplayName() + " (" + at.formatSpec() + ")")
					.withStyle(ChatFormatting.AQUA));
		} else {
			tooltip.accept(Component.literal("Audio Module: NONE (Insert Audio Module to record sound)")
					.withStyle(ChatFormatting.RED));
		}
		if (drive.isEmpty()) {
			tooltip.accept(Component.literal("Flash Drive: Empty Slot").withStyle(ChatFormatting.GRAY));
		} else {
			tooltip.accept(Component.literal("Flash Drive: ").withStyle(ChatFormatting.GRAY)
					.append(drive.getHoverName().copy().withStyle(ChatFormatting.GOLD)));
		}
		tooltip.accept(Component.literal("Right-click: Open Camera & Player | Shift+Right-click: Quick Record")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
