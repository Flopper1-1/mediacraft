package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlock;
import com.flopper.mediacraft.block.SecurityCameraBlock;
import com.flopper.mediacraft.block.ServerBlock;
import com.flopper.mediacraft.block.WireBlock;
import com.flopper.mediacraft.block.WirelessAccessPointBlock;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Function;

public final class ModBlocks {
	public static final Block SECURITY_CAMERA = register("security_camera",
			p -> new SecurityCameraBlock(p.strength(1.5F).sound(BlockSoundSets.METAL).noOcclusion()));

	public static final Block CAMERA_360 = register("camera_360",
			p -> new SecurityCameraBlock(p.strength(1.5F).sound(BlockSoundSets.METAL).noOcclusion(), true));

	public static final Block MONITOR = register("monitor",
			p -> new MonitorBlock(p.strength(2.0F).sound(BlockSoundSets.METAL)));

	public static final Block SERVER = register("server",
			p -> new ServerBlock(p.strength(3.0F).sound(BlockSoundSets.METAL)));

	public static final Block WIRELESS_ACCESS_POINT = register("wireless_access_point",
			p -> new WirelessAccessPointBlock(p.strength(1.5F).sound(BlockSoundSets.METAL).noOcclusion()));

	public static final Block WIRE = register("wire",
			p -> new WireBlock(p.strength(0.8F).sound(BlockSoundSets.COPPER).noOcclusion()));

	private ModBlocks() {
	}

	private static Block register(String name, Function<BlockBehaviour.Properties, Block> factory) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, MediaCraftMod.id(name));
		Block block = factory.apply(BlockBehaviour.Properties.of().setId(key));
		return Registry.register(BuiltInRegistries.BLOCK, key, block);
	}

	public static void initialize() {
		// Triggers static initialization
	}
}
