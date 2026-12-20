package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.ModDataComponents.PhotoCameraData;
import com.flopper.mediacraft.core.VideoQualityTier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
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
 * Starts with NO Video Upgrade Module installed — uses inserted Video Module or a connected Server's Video Module.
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

	public static Optional<VideoQualityTier> getLocalVideoTier(ItemStack cameraStack) {
		ItemStack modStack = getVideoModuleStack(cameraStack);
		if (modStack.getItem() instanceof VideoUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).videoModuleTier();
	}

	public static Optional<VideoQualityTier> getVideoTier(ItemStack cameraStack) {
		Optional<VideoQualityTier> local = getLocalVideoTier(cameraStack);
		int mode = DeviceSlotHelper.readLinkData(cameraStack).moduleSourceMode();
		if (mode == DeviceLinkData.SOURCE_LOCAL_ONLY) return local;
		Optional<VideoQualityTier> srv = MediaCraftClientHooks.get().resolveClientServerVideoTier(cameraStack);
		if (mode == DeviceLinkData.SOURCE_PREFER_SERVER) {
			return srv.isPresent() ? srv : local;
		}
		if (local.isPresent() && srv.isPresent()) {
			return local.get().ordinal() >= srv.get().ordinal() ? local : srv;
		}
		return local.isPresent() ? local : srv;
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity entity, EquipmentSlot slot) {
		DeviceSlotHelper.ensureDeviceId(stack);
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

		if (level.isClientSide()) {
			Optional<VideoQualityTier> tier = getVideoTier(stack);
			if (tier.isEmpty()) {
				player.displayClientMessage(
						Component.literal("Insert a Video Module or connect to a Server! (Shift+Right-Click)")
								.withStyle(ChatFormatting.RED)
				, true);
				return InteractionResult.SUCCESS;
			}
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
		String mfr = DeviceSlotHelper.readLinkData(stack).safeManufacturerId();
		if (!mfr.isEmpty()) {
			tooltip.accept(Component.literal("Mfr ID: " + mfr).withStyle(ChatFormatting.DARK_AQUA));
		}
		Optional<VideoQualityTier> tier = getVideoTier(stack);
		if (tier.isPresent()) {
			var vt = tier.get();
			String via = getLocalVideoTier(stack).isEmpty() ? " [Server]" : "";
			tooltip.accept(Component.literal("Video Module: " + vt.getDisplayName()
					+ " (" + vt.getWidth() + "x" + vt.getHeight() + ")" + via).withStyle(ChatFormatting.GREEN));
		} else {
			tooltip.accept(Component.literal("Video Module: NONE (Insert Video Module or Link Server)")
					.withStyle(ChatFormatting.RED));
		}
		PhotoCameraData data = getData(stack);
		if (data.optMaxHeight() > 0) {
			tooltip.accept(Component.literal("Optimization Cap: max " + data.optMaxHeight() + "p")
					.withStyle(ChatFormatting.YELLOW));
		}
		tooltip.accept(Component.literal("Right-click: Take Photo | Shift+Right-click: Modules & Server")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
