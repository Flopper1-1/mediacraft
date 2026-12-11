package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.entity.GoldGolemEntity;
import com.flopper.mediacraft.entity.PhotoFrameEntity;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class ModEntities {
	public static final ResourceKey<EntityType<?>> PHOTO_FRAME_KEY =
			ResourceKey.create(Registries.ENTITY_TYPE, MediaCraftMod.id("photo_frame"));
	public static final ResourceKey<EntityType<?>> GOLD_GOLEM_KEY =
			ResourceKey.create(Registries.ENTITY_TYPE, MediaCraftMod.id("gold_golem"));

	public static final EntityType<PhotoFrameEntity> PHOTO_FRAME = Registry.register(
			BuiltInRegistries.ENTITY_TYPE,
			PHOTO_FRAME_KEY,
			EntityType.Builder.<PhotoFrameEntity>of(PhotoFrameEntity::new, MobCategory.MISC)
					.sized(0.875F, 0.5625F)
					.eyeHeight(0.0F)
					.clientTrackingRange(10)
					.updateInterval(Integer.MAX_VALUE)
					.build(PHOTO_FRAME_KEY)
	);

	public static final EntityType<GoldGolemEntity> GOLD_GOLEM = Registry.register(
			BuiltInRegistries.ENTITY_TYPE,
			GOLD_GOLEM_KEY,
			EntityType.Builder.<GoldGolemEntity>of(GoldGolemEntity::new, MobCategory.MISC)
					.sized(1.4F, 2.7F)
					.clientTrackingRange(10)
					.build(GOLD_GOLEM_KEY)
	);

	private ModEntities() {
	}

	public static void initialize() {
		FabricDefaultAttributeRegistry.register(GOLD_GOLEM, GoldGolemEntity.createAttributes());
	}
}
