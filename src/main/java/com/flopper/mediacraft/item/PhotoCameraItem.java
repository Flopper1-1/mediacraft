package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.PhotoCameraData;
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
 * Still photo camera: captures post-shader frames and prints physical PrintedPhoto items.
 * Starts with NO Video Upgrade Module installed — must insert a Video Upgrade Module to set quality.
 */
public class PhotoCameraItem extends Item {
	public static final int SLOT_COUNT = 1;
	public static final int SLOT_VIDEO_MODULE = 0;

	public PhotoCameraItem(Properties properties) {
		super(properties);
	}

	public static PhotoCameraData getData(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.PHOTO_CAMERA_DATA, PhotoCameraData.DEFAULT);
	}

	public static ItemStack getVideoModuleStack(ItemStack cameraStack) {
		return DeviceSlotHelper.getSlot(cameraStack, SLOT_COUNT, SLOT_VIDEO_MODULE);
	}

	public static Optional<VideoQualityTier> getVideoTier(ItemStack cameraStack) {
		ItemStack modStack = getVideoModuleStack(cameraStack);
		if (modStack.getItem() instanceof VideoUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).videoModuleTier();
	}

	public static void syncDataFromSlots(ItemStack cameraStack) {
		ItemStack modStack = getVideoModuleStack(cameraStack);
		Optional<VideoQualityTier> tier = modStack.getItem() instanceof VideoUpgradeModuleItem m
				? Optional.of(m.getTier())
				: Optional.empty();
		PhotoCameraData cur = getData(cameraStack);
		cameraStack.set(ModDataComponents.PHOTO_CAMERA_DATA, new PhotoCameraData(tier, cur.optMaxHeight()));
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		if (player.isShiftKeyDown()) {
			if (level.isClientSide()) {
				MediaCraftClientHooks.get().openPhotoCameraScreen(hand);
			}
			return InteractionResult.SUCCESS;
		}

		Optional<VideoQualityTier> tier = getVideoTier(stack);
		if (tier.isEmpty()) {
			if (!level.isClientSide()) {
				player.sendOverlayMessage(
						Component.literal("Insert a Video Upgrade Module first! (Shift+Right-Click)")
								.withStyle(ChatFormatting.RED)
				);
			}
			return InteractionResult.SUCCESS;
		}

		if (level.isClientSide()) {
			PhotoCameraData data = getData(stack);
			MediaCraftClientHooks.get().triggerPhotoCapture(hand, tier.get(), data.optMaxHeight());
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
		Optional<VideoQualityTier> tier = getVideoTier(stack);
		if (tier.isPresent()) {
			var vt = tier.get();
			tooltip.accept(Component.literal("Video Module: " + vt.getDisplayName()
					+ " (" + vt.getWidth() + "x" + vt.getHeight() + ")").withStyle(ChatFormatting.GREEN));
		} else {
			tooltip.accept(Component.literal("Video Module: NONE (Insert Video Upgrade Module)")
					.withStyle(ChatFormatting.RED));
		}
		PhotoCameraData data = getData(stack);
		if (data.optMaxHeight() > 0) {
			tooltip.accept(Component.literal("Optimization Cap: max " + data.optMaxHeight() + "p")
					.withStyle(ChatFormatting.YELLOW));
		}
		tooltip.accept(Component.literal("Right-click: Take Photo | Shift+Right-click: Modules & Optimization")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
