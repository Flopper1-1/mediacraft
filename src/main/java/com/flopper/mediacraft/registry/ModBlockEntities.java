package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntityType;

public final class ModBlockEntities {
	public static final BlockEntityType<SecurityCameraBlockEntity> SECURITY_CAMERA = Registry.register(
			BuiltInRegistries.BLOCK_ENTITY_TYPE,
			MediaCraftMod.id("security_camera"),
			FabricBlockEntityTypeBuilder.create(SecurityCameraBlockEntity::new, ModBlocks.SECURITY_CAMERA, ModBlocks.CAMERA_360).build()
	);

	public static final BlockEntityType<MonitorBlockEntity> MONITOR = Registry.register(
			BuiltInRegistries.BLOCK_ENTITY_TYPE,
			MediaCraftMod.id("monitor"),
			FabricBlockEntityTypeBuilder.create(MonitorBlockEntity::new, ModBlocks.MONITOR).build()
	);

	public static final BlockEntityType<ServerBlockEntity> SERVER = Registry.register(
			BuiltInRegistries.BLOCK_ENTITY_TYPE,
			MediaCraftMod.id("server"),
			FabricBlockEntityTypeBuilder.create(ServerBlockEntity::new, ModBlocks.SERVER).build()
	);

	public static final BlockEntityType<WirelessAccessPointBlockEntity> WIRELESS_ACCESS_POINT = Registry.register(
			BuiltInRegistries.BLOCK_ENTITY_TYPE,
			MediaCraftMod.id("wireless_access_point"),
			FabricBlockEntityTypeBuilder.create(WirelessAccessPointBlockEntity::new, ModBlocks.WIRELESS_ACCESS_POINT).build()
	);

	private ModBlockEntities() {
	}

	public static void initialize() {
		// Triggers static initialization
	}
}
