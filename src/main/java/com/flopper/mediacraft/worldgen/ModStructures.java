package com.flopper.mediacraft.worldgen;

import com.flopper.mediacraft.MediaCraftMod;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;

/**
 * Registers custom worldgen structures and structure pieces for Advanced Villages.
 */
public final class ModStructures {
    public static final StructureType<AdvancedVillageStructure> ADVANCED_VILLAGE_TYPE = Registry.register(
            BuiltInRegistries.STRUCTURE_TYPE,
            MediaCraftMod.id("advanced_village"),
            () -> AdvancedVillageStructure.CODEC
    );

    public static final StructurePieceType ADVANCED_VILLAGE_PIECE = Registry.register(
            BuiltInRegistries.STRUCTURE_PIECE,
            MediaCraftMod.id("advanced_village_piece"),
            AdvancedVillagePiece::new
    );

    private ModStructures() {
    }

    public static void initialize() {
        // Static registration
    }
}
