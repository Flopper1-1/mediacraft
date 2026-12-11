package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.ModDataComponents.VideoCameraData;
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
 * Video Camera: starts with NO modules inside.
 * Supports Video, Audio, and Internet Upgrade Modules (or streamed modules from a connected Server),
 * plus live streaming directly to a Monitor.
 */
public class VideoCameraItem extends Item {
	public static final int SLOT_COUNT = 4;
	public static final int SLOT_FLASH_DRIVE = 0;
	public static final int SLOT_VIDEO_MODULE = 1;
	public static final int SLOT_AUDIO_MODULE = 2;
	public static final int SLOT_INTERNET_MODULE = 3;

	public VideoCameraItem(Properties properties) {
		super(properties);
	}

	public static VideoCameraData getData(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.VIDEO_CAMERA_DATA, VideoCameraData.DEFAULT);
	}

	public static DeviceLinkData readLinkData(ItemStack stack) {
		return DeviceSlotHelper.readLinkData(stack);
	}

	public static DeviceLinkData ensureDeviceId(ItemStack stack) {
		return DeviceSlotHelper.ensureDeviceId(stack);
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

	public static ItemStack getInternetModuleStack(ItemStack cameraStack) {
		return DeviceSlotHelper.getSlot(cameraStack, SLOT_COUNT, SLOT_INTERNET_MODULE);
	}

	public static Optional<VideoQualityTier> getLocalVideoTier(ItemStack cameraStack) {
		ItemStack modStack = getVideoModuleStack(cameraStack);
		if (modStack.getItem() instanceof VideoUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).videoModuleTier();
	}

	public static Optional<AudioQualityTier> getLocalAudioTier(ItemStack cameraStack) {
		ItemStack modStack = getAudioModuleStack(cameraStack);
		if (modStack.getItem() instanceof AudioUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).audioModuleTier();
	}

	public static Optional<InternetQualityTier> getLocalInternetTier(ItemStack cameraStack) {
		ItemStack modStack = getInternetModuleStack(cameraStack);
		if (modStack.getItem() instanceof InternetUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(cameraStack).internetModuleTier();
	}

	public static Optional<VideoQualityTier> getVideoTier(ItemStack cameraStack) {
		Optional<VideoQualityTier> local = getLocalVideoTier(cameraStack);
		int mode = readLinkData(cameraStack).moduleSourceMode();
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

	public static Optional<AudioQualityTier> getAudioTier(ItemStack cameraStack) {
		Optional<AudioQualityTier> local = getLocalAudioTier(cameraStack);
		int mode = readLinkData(cameraStack).moduleSourceMode();
		if (mode == DeviceLinkData.SOURCE_LOCAL_ONLY) return local;
		Optional<AudioQualityTier> srv = MediaCraftClientHooks.get().resolveClientServerAudioTier(cameraStack);
		if (mode == DeviceLinkData.SOURCE_PREFER_SERVER) {
			return srv.isPresent() ? srv : local;
		}
		if (local.isPresent() && srv.isPresent()) {
			return local.get().ordinal() >= srv.get().ordinal() ? local : srv;
		}
		return local.isPresent() ? local : srv;
	}

	public static Optional<InternetQualityTier> getInternetTier(ItemStack cameraStack) {
		Optional<InternetQualityTier> local = getLocalInternetTier(cameraStack);
		int mode = readLinkData(cameraStack).moduleSourceMode();
		if (mode == DeviceLinkData.SOURCE_LOCAL_ONLY) return local;
		Optional<InternetQualityTier> srv = MediaCraftClientHooks.get().resolveClientServerInternetTier(cameraStack);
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
		ItemStack vMod = getVideoModuleStack(cameraStack);
		ItemStack aMod = getAudioModuleStack(cameraStack);
		ItemStack iMod = getInternetModuleStack(cameraStack);
		Optional<VideoQualityTier> videoTier = vMod.getItem() instanceof VideoUpgradeModuleItem m
				? Optional.of(m.getTier()) : Optional.empty();
		Optional<AudioQualityTier> audioTier = aMod.getItem() instanceof AudioUpgradeModuleItem m
				? Optional.of(m.getTier()) : Optional.empty();
		Optional<InternetQualityTier> internetTier = iMod.getItem() instanceof InternetUpgradeModuleItem m
				? Optional.of(m.getTier()) : Optional.empty();
		VideoCameraData cur = getData(cameraStack);
		cameraStack.set(ModDataComponents.VIDEO_CAMERA_DATA, new VideoCameraData(
				videoTier, audioTier, internetTier, cur.optMaxHeight(), cur.optMaxFps(), cur.optAudioKbps()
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
		Optional<InternetQualityTier> netTier = getInternetTier(stack);
		ItemStack drive = getFlashDrive(stack);
		DeviceLinkData link = readLinkData(stack);

		String mfr = link.safeManufacturerId();
		if (!mfr.isEmpty()) {
			tooltip.accept(Component.literal("Mfr ID: " + mfr).withStyle(ChatFormatting.DARK_AQUA));
		}

		if (videoTier.isPresent()) {
			var vt = videoTier.get();
			String via = getLocalVideoTier(stack).isEmpty() ? " [Server]" : "";
			tooltip.accept(Component.literal("Video Module: " + vt.getDisplayName() + " (" + vt.formatSpec() + ")" + via)
					.withStyle(ChatFormatting.GREEN));
		} else {
			tooltip.accept(Component.literal("Video Module: NONE (Insert Video Upgrade Module)")
					.withStyle(ChatFormatting.RED));
		}
		if (audioTier.isPresent()) {
			var at = audioTier.get();
			String via = getLocalAudioTier(stack).isEmpty() ? " [Server]" : "";
			tooltip.accept(Component.literal("Audio Module: " + at.getDisplayName() + " (" + at.formatSpec() + ")" + via)
					.withStyle(ChatFormatting.AQUA));
		} else {
			tooltip.accept(Component.literal("Audio Module: NONE (Insert Audio Module to record sound)")
					.withStyle(ChatFormatting.RED));
		}
		if (netTier.isPresent()) {
			var nt = netTier.get();
			String via = getLocalInternetTier(stack).isEmpty() ? " [Server]" : "";
			tooltip.accept(Component.literal("Internet Module: " + nt.getDisplayName() + " (" + nt.formatSpec() + ")" + via)
					.withStyle(ChatFormatting.BLUE));
		} else {
			tooltip.accept(Component.literal("Internet Module: NONE (Insert Internet Module to live stream)")
					.withStyle(ChatFormatting.DARK_GRAY));
		}
		if (link.liveStreaming() && link.streamMonitorPos().isPresent()) {
			var mp = link.streamMonitorPos().get();
			tooltip.accept(Component.literal("Live Stream: ACTIVE -> Monitor (" + mp.toShortString() + ")")
					.withStyle(ChatFormatting.GREEN));
		}
		if (drive.isEmpty()) {
			tooltip.accept(Component.literal("Flash Drive: Empty Slot").withStyle(ChatFormatting.GRAY));
		} else {
			tooltip.accept(Component.literal("Flash Drive: ").withStyle(ChatFormatting.GRAY)
					.append(drive.getHoverName().copy().withStyle(ChatFormatting.GOLD)));
		}
		tooltip.accept(Component.literal("Right-click: Open Console | Shift+RMB Monitor: Stream Live")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
