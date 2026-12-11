package com.flopper.mediacraft.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

import java.util.Optional;

/**
 * Generates modern concrete-and-glass Advanced Villages across all regular village biomes.
 */
public class AdvancedVillageStructure extends Structure {
    public static final MapCodec<AdvancedVillageStructure> CODEC = simpleCodec(AdvancedVillageStructure::new);

    public AdvancedVillageStructure(StructureSettings settings) {
        super(settings);
    }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        return onTopOfChunkCenter(context, Heightmap.Types.WORLD_SURFACE_WG, builder -> {
            int cx = context.chunkPos().getMiddleBlockX();
            int cz = context.chunkPos().getMiddleBlockZ();
            int occupied = context.chunkGenerator().getFirstOccupiedHeight(
                    cx, cz, Heightmap.Types.WORLD_SURFACE_WG, context.heightAccessor(), context.randomState()
            );
            int y = Math.max(context.chunkGenerator().getSeaLevel(), occupied + 1);
            builder.addPiece(new AdvancedVillagePiece(new BlockPos(cx, y, cz)));
        });
    }

    @Override
    public StructureType<?> type() {
        return ModStructures.ADVANCED_VILLAGE_TYPE;
    }
}
