package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlock;
import com.flopper.mediacraft.block.SecurityCameraBlock;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Function;

public final class ModBlocks {
	public static final Block SECURITY_CAMERA = register("security_camera",
			p -> new SecurityCameraBlock(p.strength(1.5F).sound(SoundType.METAL).noOcclusion()));

	public static final Block MONITOR = register("monitor",
			p -> new MonitorBlock(p.strength(2.0F).sound(SoundType.METAL)));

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
