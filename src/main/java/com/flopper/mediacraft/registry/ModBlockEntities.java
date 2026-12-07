package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntityType;

public final class ModBlockEntities {
	public static final BlockEntityType<SecurityCameraBlockEntity> SECURITY_CAMERA = Registry.register(
			BuiltInRegistries.BLOCK_ENTITY_TYPE,
			MediaCraftMod.id("security_camera"),
			FabricBlockEntityTypeBuilder.create(SecurityCameraBlockEntity::new, ModBlocks.SECURITY_CAMERA).build()
	);

	public static final BlockEntityType<MonitorBlockEntity> MONITOR = Registry.register(
			BuiltInRegistries.BLOCK_ENTITY_TYPE,
			MediaCraftMod.id("monitor"),
			FabricBlockEntityTypeBuilder.create(MonitorBlockEntity::new, ModBlocks.MONITOR).build()
	);

	private ModBlockEntities() {
	}

	public static void initialize() {
		// Triggers static initialization
	}
}
