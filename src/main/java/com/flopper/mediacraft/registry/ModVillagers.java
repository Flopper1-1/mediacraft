package com.flopper.mediacraft.registry;

import com.flopper.mediacraft.MediaCraftMod;
import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.fabricmc.fabric.api.object.builder.v1.world.poi.PoiHelper;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.level.block.Blocks;

/**
 * Registers MediaCraft villager professions and workstation POIs for Advanced Villages.
 */
public final class ModVillagers {
    public static final ResourceKey<PoiType> TECHNICIAN_POI_KEY =
            ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE, MediaCraftMod.id("technician"));
    public static final ResourceKey<PoiType> MAYOR_POI_KEY =
            ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE, MediaCraftMod.id("mayor"));

    public static final PoiType TECHNICIAN_POI = PoiHelper.register(
            MediaCraftMod.id("technician"), 1, 1, ModBlocks.SERVER);
    public static final PoiType MAYOR_POI = PoiHelper.register(
            MediaCraftMod.id("mayor"), 1, 1, Blocks.LAPIS_BLOCK);

    public static final ResourceKey<VillagerProfession> TECHNICIAN_KEY =
            ResourceKey.create(Registries.VILLAGER_PROFESSION, MediaCraftMod.id("technician"));
    public static final ResourceKey<VillagerProfession> MAYOR_KEY =
            ResourceKey.create(Registries.VILLAGER_PROFESSION, MediaCraftMod.id("mayor"));

    public static final VillagerProfession TECHNICIAN = Registry.register(
            BuiltInRegistries.VILLAGER_PROFESSION,
            TECHNICIAN_KEY,
            new VillagerProfession(
                    Component.translatable("entity.minecraft.villager.mediacraft.technician"),
                    holder -> holder.is(TECHNICIAN_POI_KEY),
                    holder -> holder.is(TECHNICIAN_POI_KEY),
                    ImmutableSet.of(),
                    ImmutableSet.of(),
                    SoundEvents.ANVIL_USE,
                    Int2ObjectMaps.emptyMap()
            )
    );

    public static final VillagerProfession MAYOR = Registry.register(
            BuiltInRegistries.VILLAGER_PROFESSION,
            MAYOR_KEY,
            new VillagerProfession(
                    Component.translatable("entity.minecraft.villager.mediacraft.mayor"),
                    holder -> holder.is(MAYOR_POI_KEY),
                    holder -> holder.is(MAYOR_POI_KEY),
                    ImmutableSet.of(),
                    ImmutableSet.of(),
                    SoundEvents.NOTE_BLOCK_BELL.value(),
                    Int2ObjectMaps.emptyMap()
            )
    );

    private ModVillagers() {
    }

    public static Holder<VillagerProfession> getTechnicianHolder() {
        return BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(TECHNICIAN);
    }

    public static Holder<VillagerProfession> getMayorHolder() {
        return BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(MAYOR);
    }

    public static void init() {
        // Static registration
    }
}
