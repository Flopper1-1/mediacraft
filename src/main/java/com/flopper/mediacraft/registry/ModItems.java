package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlayerData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlaylistData;
import com.flopper.mediacraft.core.ModDataComponents.PhotoCameraData;
import com.flopper.mediacraft.core.ModDataComponents.VideoCameraData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.AudioUpgradeModuleItem;
import com.flopper.mediacraft.item.BodycamItem;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.HardDriveModuleItem;
import com.flopper.mediacraft.item.HeadphonesItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.item.PermitItem;
import com.flopper.mediacraft.item.PermitItem.PermitType;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.PrintedPhotoItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.block.Block;

import java.util.function.Function;

public final class ModItems {
	public static final Item PORTABLE_MUSIC_PLAYER = register("portable_music_player",
			p -> new PortableMusicPlayerItem(p.stacksTo(1)
					.component(ModDataComponents.MUSIC_PLAYER_DATA, MusicPlayerData.DEFAULT)
					.component(ModDataComponents.MUSIC_PLAYLIST_DATA, MusicPlaylistData.EMPTY)));

	public static final Item CUSTOM_MUSIC_DISC = register("custom_music_disc",
			p -> new CustomMusicDiscItem(p.stacksTo(1)
					.component(ModDataComponents.AUDIO_DISC_DATA, AudioDiscData.BLANK)));

	public static final Item PHOTO_CAMERA = register("photo_camera",
			p -> new PhotoCameraItem(p.stacksTo(1)
					.component(ModDataComponents.PHOTO_CAMERA_DATA, PhotoCameraData.DEFAULT)));

	public static final Item PHOTO_PAPER = register("photo_paper",
			p -> new Item(p.stacksTo(64)));

	public static final Item PRINTED_PHOTO = register("printed_photo",
			p -> new PrintedPhotoItem(p.stacksTo(1)));

	public static final Item VIDEO_CAMERA = register("video_camera",
			p -> new VideoCameraItem(p.stacksTo(1)
					.component(ModDataComponents.VIDEO_CAMERA_DATA, VideoCameraData.DEFAULT)));

	public static final Item FLASH_DRIVE = register("flash_drive",
			p -> new FlashDriveItem(p.stacksTo(1)
					.component(ModDataComponents.FLASH_DRIVE_DATA, FlashDriveData.BLANK)));

	public static final Item BODYCAM = register("bodycam",
			p -> new BodycamItem(p.stacksTo(1)));

	public static final Item HEADPHONES = register("headphones",
			p -> new HeadphonesItem(p.stacksTo(1)
					.component(DataComponents.EQUIPPABLE, Equippable.builder(EquipmentSlot.HEAD).build())));

	public static final Item SECURITY_CAMERA = registerBlockItem("security_camera", ModBlocks.SECURITY_CAMERA);
	public static final Item MONITOR = registerBlockItem("monitor", ModBlocks.MONITOR);
	public static final Item SERVER = registerBlockItem("server", ModBlocks.SERVER);
	public static final Item WIRELESS_ACCESS_POINT = registerBlockItem("wireless_access_point", ModBlocks.WIRELESS_ACCESS_POINT);
	public static final Item WIRE = registerBlockItem("wire", ModBlocks.WIRE);

	public static final Item PREMISES_PERMIT = register("premises_permit",
			p -> new PermitItem(p.stacksTo(1), PermitType.PREMISES));
	public static final Item CONSTRUCTION_PERMIT = register("construction_permit",
			p -> new PermitItem(p.stacksTo(1), PermitType.CONSTRUCTION));

	// Audio Upgrade Modules
	public static final Item AUDIO_MODULE_COPPER = registerAudioModule("audio_module_copper", AudioQualityTier.COPPER);
	public static final Item AUDIO_MODULE_IRON = registerAudioModule("audio_module_iron", AudioQualityTier.IRON);
	public static final Item AUDIO_MODULE_GOLD = registerAudioModule("audio_module_gold", AudioQualityTier.GOLD);
	public static final Item AUDIO_MODULE_DIAMOND = registerAudioModule("audio_module_diamond", AudioQualityTier.DIAMOND);
	public static final Item AUDIO_MODULE_NETHERITE = registerAudioModule("audio_module_netherite", AudioQualityTier.NETHERITE);

	// Video Upgrade Modules
	public static final Item VIDEO_MODULE_COPPER = registerVideoModule("video_module_copper", VideoQualityTier.COPPER);
	public static final Item VIDEO_MODULE_IRON = registerVideoModule("video_module_iron", VideoQualityTier.IRON);
	public static final Item VIDEO_MODULE_GOLD = registerVideoModule("video_module_gold", VideoQualityTier.GOLD);
	public static final Item VIDEO_MODULE_DIAMOND = registerVideoModule("video_module_diamond", VideoQualityTier.DIAMOND);
	public static final Item VIDEO_MODULE_NETHERITE = registerVideoModule("video_module_netherite", VideoQualityTier.NETHERITE);

	// Internet Upgrade Modules (Monitor Camera Link Range)
	public static final Item INTERNET_MODULE_COPPER = registerInternetModule("internet_module_copper", InternetQualityTier.COPPER);
	public static final Item INTERNET_MODULE_IRON = registerInternetModule("internet_module_iron", InternetQualityTier.IRON);
	public static final Item INTERNET_MODULE_GOLD = registerInternetModule("internet_module_gold", InternetQualityTier.GOLD);
	public static final Item INTERNET_MODULE_DIAMOND = registerInternetModule("internet_module_diamond", InternetQualityTier.DIAMOND);
	public static final Item INTERNET_MODULE_NETHERITE = registerInternetModule("internet_module_netherite", InternetQualityTier.NETHERITE);

	// Server Hard Drive Modules (Shared Server Video Storage)
	public static final Item HARD_DRIVE_COPPER = registerHardDriveModule("hard_drive_copper", HardDriveTier.COPPER);
	public static final Item HARD_DRIVE_IRON = registerHardDriveModule("hard_drive_iron", HardDriveTier.IRON);
	public static final Item HARD_DRIVE_GOLD = registerHardDriveModule("hard_drive_gold", HardDriveTier.GOLD);
	public static final Item HARD_DRIVE_DIAMOND = registerHardDriveModule("hard_drive_diamond", HardDriveTier.DIAMOND);
	public static final Item HARD_DRIVE_NETHERITE = registerHardDriveModule("hard_drive_netherite", HardDriveTier.NETHERITE);

	public static final ResourceKey<CreativeModeTab> MEDIACRAFT_TAB_KEY =
			ResourceKey.create(Registries.CREATIVE_MODE_TAB, MediaCraftMod.id("mediacraft_tab"));

	public static final CreativeModeTab MEDIACRAFT_TAB = Registry.register(
			BuiltInRegistries.CREATIVE_MODE_TAB,
			MEDIACRAFT_TAB_KEY,
			FabricCreativeModeTab.builder()
					.title(Component.translatable("itemGroup.mediacraft"))
					.icon(() -> new ItemStack(VIDEO_CAMERA))
					.displayItems((params, output) -> {
						output.accept(PORTABLE_MUSIC_PLAYER);
						output.accept(CUSTOM_MUSIC_DISC);
						output.accept(PHOTO_CAMERA);
						output.accept(PHOTO_PAPER);
						output.accept(VIDEO_CAMERA);
						output.accept(FLASH_DRIVE);
						output.accept(BODYCAM);
						output.accept(HEADPHONES);
						output.accept(SECURITY_CAMERA);
						output.accept(MONITOR);
						output.accept(SERVER);
						output.accept(WIRELESS_ACCESS_POINT);
						output.accept(WIRE);
						output.accept(PREMISES_PERMIT);
						output.accept(CONSTRUCTION_PERMIT);
						output.accept(AUDIO_MODULE_COPPER);
						output.accept(AUDIO_MODULE_IRON);
						output.accept(AUDIO_MODULE_GOLD);
						output.accept(AUDIO_MODULE_DIAMOND);
						output.accept(AUDIO_MODULE_NETHERITE);
						output.accept(VIDEO_MODULE_COPPER);
						output.accept(VIDEO_MODULE_IRON);
						output.accept(VIDEO_MODULE_GOLD);
						output.accept(VIDEO_MODULE_DIAMOND);
						output.accept(VIDEO_MODULE_NETHERITE);
						output.accept(INTERNET_MODULE_COPPER);
						output.accept(INTERNET_MODULE_IRON);
						output.accept(INTERNET_MODULE_GOLD);
						output.accept(INTERNET_MODULE_DIAMOND);
						output.accept(INTERNET_MODULE_NETHERITE);
						output.accept(HARD_DRIVE_COPPER);
						output.accept(HARD_DRIVE_IRON);
						output.accept(HARD_DRIVE_GOLD);
						output.accept(HARD_DRIVE_DIAMOND);
						output.accept(HARD_DRIVE_NETHERITE);
					})
					.build()
	);

	private ModItems() {
	}

	private static Item registerAudioModule(String name, AudioQualityTier tier) {
		return register(name, p -> new AudioUpgradeModuleItem(p.stacksTo(1), tier));
	}

	private static Item registerVideoModule(String name, VideoQualityTier tier) {
		return register(name, p -> new VideoUpgradeModuleItem(p.stacksTo(1), tier));
	}

	private static Item registerInternetModule(String name, InternetQualityTier tier) {
		return register(name, p -> new InternetUpgradeModuleItem(p.stacksTo(1), tier));
	}

	private static Item registerHardDriveModule(String name, HardDriveTier tier) {
		return register(name, p -> new HardDriveModuleItem(p.stacksTo(1), tier));
	}

	private static Item registerBlockItem(String name, Block block) {
		return register(name, p -> new BlockItem(block, p.useBlockDescriptionPrefix()));
	}

	private static Item register(String name, Function<Item.Properties, Item> factory) {
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, MediaCraftMod.id(name));
		Item item = factory.apply(new Item.Properties().setId(key));
		return Registry.register(BuiltInRegistries.ITEM, key, item);
	}

	public static void initialize() {
		// Triggers static initialization
	}
}
