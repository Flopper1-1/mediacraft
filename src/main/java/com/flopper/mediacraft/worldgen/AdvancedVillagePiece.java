package com.flopper.mediacraft.worldgen;

import com.flopper.mediacraft.block.MonitorBlock;
import com.flopper.mediacraft.block.SecurityCameraBlock;
import com.flopper.mediacraft.block.ServerBlock;
import com.flopper.mediacraft.block.WireBlock;
import com.flopper.mediacraft.block.WirelessAccessPointBlock;
import com.flopper.mediacraft.entity.GoldGolemEntity;
import com.flopper.mediacraft.registry.ModBlocks;
import com.flopper.mediacraft.registry.ModEntities;
import com.flopper.mediacraft.registry.ModVillagers;
import com.flopper.mediacraft.village.AdvancedVillageState;
import com.flopper.mediacraft.village.AdvancedVillageState.CameraSetup;
import com.flopper.mediacraft.village.AdvancedVillageState.MonitorSetup;
import com.flopper.mediacraft.village.AdvancedVillageState.VillageRecord;
import com.flopper.mediacraft.village.AdvancedVillageState.ZoneBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Generates a concrete-and-glass Advanced Village campus (~76x76 footprint) featuring:
 * - Datacenter Tower (~19 blocks tall) housing linked copper servers, aerial wires, 6 monitors, Gold Golems, and Media Technicians
 * - Apartment Skyscraper (~25 blocks tall) with public lobby/hallways and restricted apartment rooms
 * - Office Tower & City Hall (~21 blocks tall) with the Mayor's top-floor office
 * - Modern Farm Zone & Concrete Fishing Pier watched by 6 Security Cameras and Iron Golem patrols
 */
public class AdvancedVillagePiece extends StructurePiece {
    private static final int HALF_RADIUS = 38;
    private final BlockPos origin;

    public AdvancedVillagePiece(BlockPos origin) {
        super(ModStructures.ADVANCED_VILLAGE_PIECE, 0, new BoundingBox(
                origin.getX() - HALF_RADIUS,
                origin.getY() - 8,
                origin.getZ() - HALF_RADIUS,
                origin.getX() + HALF_RADIUS,
                origin.getY() + 32,
                origin.getZ() + HALF_RADIUS
        ));
        this.origin = origin.immutable();
    }

    public AdvancedVillagePiece(StructurePieceSerializationContext ctx, CompoundTag tag) {
        super(ModStructures.ADVANCED_VILLAGE_PIECE, tag);
        this.origin = new BlockPos(
                tag.getIntOr("OX", 0),
                tag.getIntOr("OY", 64),
                tag.getIntOr("OZ", 0)
        );
    }

    @Override
    protected void addAdditionalSaveData(StructurePieceSerializationContext ctx, CompoundTag tag) {
        tag.putInt("OX", origin.getX());
        tag.putInt("OY", origin.getY());
        tag.putInt("OZ", origin.getZ());
    }

    @Override
    public void postProcess(
            WorldGenLevel level,
            StructureManager structureManager,
            ChunkGenerator generator,
            RandomSource random,
            BoundingBox chunkBox,
            ChunkPos chunkPos,
            BlockPos pivot
    ) {
        buildPlazaAndRoads(level, chunkBox);
        buildDatacenter(level, chunkBox);
        buildApartmentTower(level, chunkBox);
        buildOfficeTower(level, chunkBox);
        buildFarmZone(level, chunkBox);
        buildFishingPier(level, chunkBox);
        buildSecurityPostsAndPatrols(level, chunkBox);

        if (chunkBox.isInside(origin)) {
            registerVillageMetadata(level);
        }
    }

    private void buildPlazaAndRoads(WorldGenLevel level, BoundingBox chunkBox) {
        // Clear above streets & grade roads around center
        for (int lx = -35; lx <= 35; lx++) {
            for (int lz = -35; lz <= 35; lz++) {
                boolean ewRoad = Math.abs(lz) <= 3;
                boolean nsRoad = Math.abs(lx) <= 3;
                boolean plaza = Math.abs(lx) <= 6 && Math.abs(lz) <= 6;
                if (!ewRoad && !nsRoad && !plaza) {
                    continue;
                }
                for (int ly = 1; ly <= 10; ly++) {
                    setBlock(level, chunkBox, lx, ly, lz, Blocks.AIR.defaultBlockState());
                }
                fillFoundation(level, chunkBox, lx, -1, lz, Blocks.STONE.defaultBlockState(), 6);
                BlockState roadState;
                if (plaza) {
                    roadState = (Math.abs(lx) <= 2 && Math.abs(lz) <= 2)
                            ? Blocks.QUARTZ_BRICKS.defaultBlockState()
                            : Blocks.SMOOTH_STONE.defaultBlockState();
                } else if (Math.abs(lx) == 3 || Math.abs(lz) == 3) {
                    roadState = Blocks.SMOOTH_STONE.defaultBlockState();
                } else if ((lx == 0 && Math.floorMod(lz, 4) == 0) || (lz == 0 && Math.floorMod(lx, 4) == 0)) {
                    roadState = Blocks.CONCRETE.white().defaultBlockState();
                } else {
                    roadState = Blocks.CONCRETE.gray().defaultBlockState();
                }
                setBlock(level, chunkBox, lx, 0, lz, roadState);
            }
        }
        // Central Plaza Beacon Monument
        setBlock(level, chunkBox, 0, 1, 0, Blocks.QUARTZ_PILLAR.defaultBlockState());
        setBlock(level, chunkBox, 0, 2, 0, Blocks.SEA_LANTERN.defaultBlockState());
        setBlock(level, chunkBox, 0, 3, 0, Blocks.QUARTZ_SLAB.defaultBlockState());
    }

    private void buildDatacenter(WorldGenLevel level, BoundingBox chunkBox) {
        // NE Quadrant: lx 6..24, lz -24..-6, height ly 0..19 (19 blocks tall)
        int minX = 6, maxX = 24, minZ = -24, maxZ = -6;
        clearAndBuildPad(level, chunkBox, minX, maxX, minZ, maxZ, 19);

        // Floor slabs (ly = 0, 5, 10, 15, 19)
        int[] floors = {0, 5, 10, 15, 19};
        for (int fy : floors) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ,
                    fy == 0 ? Blocks.CONCRETE.gray().defaultBlockState() : Blocks.CONCRETE.lightGray().defaultBlockState());
        }

        // Exterior Concrete Columns & Light Blue Glass Curtain Walls
        for (int ly = 1; ly <= 18; ly++) {
            boolean slabFloor = (ly == 5 || ly == 10 || ly == 15);
            if (slabFloor) {
                continue;
            }
            for (int lx = minX; lx <= maxX; lx++) {
                boolean edgeCorner = (lx == minX || lx == maxX || lx == minX + 6 || lx == maxX - 6);
                BlockState wall = edgeCorner ? Blocks.CONCRETE.black().defaultBlockState() : Blocks.STAINED_GLASS.lightBlue().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, wall);
                setBlock(level, chunkBox, lx, ly, maxZ, wall);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean edgeCorner = (lz == minZ || lz == maxZ || lz == minZ + 6 || lz == maxZ - 6);
                BlockState wall = edgeCorner ? Blocks.CONCRETE.black().defaultBlockState() : Blocks.STAINED_GLASS.lightBlue().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, wall);
                setBlock(level, chunkBox, maxX, ly, lz, wall);
            }
        }

        // Clear interior air & light strip
        for (int baseY : new int[]{1, 6, 11, 16}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, 11, baseY + 3, -15, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, 15, baseY + 3, -15, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, 19, baseY + 3, -15, Blocks.SEA_LANTERN.defaultBlockState());
        }

        // Stair/ladder shaft at corner (lx=8, lz=-22)
        for (int ly = 1; ly <= 18; ly++) {
            setBlock(level, chunkBox, 8, ly, -22, Blocks.CONCRETE.black().defaultBlockState());
            setBlock(level, chunkBox, 8, ly, -21,
                    Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.SOUTH));
        }

        // Ground entrance door on West wall (lx = 6, lz = -15)
        placeDoor(level, chunkBox, minX, 1, -15, Direction.EAST);
        setBlock(level, chunkBox, minX - 1, 3, -16, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());
        setBlock(level, chunkBox, minX - 1, 3, -15, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());
        setBlock(level, chunkBox, minX - 1, 3, -14, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());

        // Primary 3x2 Copper Server Rack at (20, 1..2, -16..-14) facing WEST
        BlockState primaryServerState = ModBlocks.SERVER.defaultBlockState()
                .setValue(ServerBlock.FACING, Direction.WEST)
                .setValue(ServerBlock.POWERED, true);
        for (int dz = -16; dz <= -14; dz++) {
            setBlock(level, chunkBox, 20, 1, dz, primaryServerState);
            setBlock(level, chunkBox, 20, 2, dz, primaryServerState);
        }

        // Secondary 2x2 Server Wing at (12..13, 1..2, -21) facing SOUTH connected by overhead aerial Wires
        BlockState secondaryServerState = ModBlocks.SERVER.defaultBlockState()
                .setValue(ServerBlock.FACING, Direction.SOUTH)
                .setValue(ServerBlock.POWERED, true);
        setBlock(level, chunkBox, 12, 1, -21, secondaryServerState);
        setBlock(level, chunkBox, 13, 1, -21, secondaryServerState);
        setBlock(level, chunkBox, 12, 2, -21, secondaryServerState);
        setBlock(level, chunkBox, 13, 2, -21, secondaryServerState);

        // Gravity-free aerial Wires bridging Primary Server (20, 2, -16) -> Secondary Wing (13, 2, -21)
        placeWireSegment(level, chunkBox, 20, 3, -16, false, false, false, false, false, true);
        placeWireLineZ(level, chunkBox, 20, 3, -16, -21);
        placeWireLineX(level, chunkBox, 13, 20, 3, -21);
        placeWireSegment(level, chunkBox, 13, 3, -21, false, false, true, false, false, true);

        // Wireless Access Point on desk pillar
        setBlock(level, chunkBox, 16, 1, -15, ModBlocks.WIRELESS_ACCESS_POINT.defaultBlockState()
                .setValue(WirelessAccessPointBlock.FACING, Direction.WEST));

        // Upper server racks for visual flavor (blue ice & iron bars)
        for (int baseY : new int[]{6, 11}) {
            for (int lz = -20; lz <= -10; lz += 4) {
                setBlock(level, chunkBox, 18, baseY, lz, Blocks.CONCRETE.black().defaultBlockState());
                setBlock(level, chunkBox, 18, baseY + 1, lz, Blocks.IRON_BARS.defaultBlockState());
                setBlock(level, chunkBox, 18, baseY + 2, lz, Blocks.BLUE_ICE.defaultBlockState());
            }
        }

        // 6 Divided Monitors watching all 6 cameras inside Viewing Bay (lz = -9 facing NORTH, lz = -19 facing SOUTH)
        BlockState southRowMon = ModBlocks.MONITOR.defaultBlockState().setValue(MonitorBlock.FACING, Direction.NORTH);
        BlockState northRowMon = ModBlocks.MONITOR.defaultBlockState().setValue(MonitorBlock.FACING, Direction.SOUTH);
        for (int lx : new int[]{11, 13, 15}) {
            setBlock(level, chunkBox, lx, 1, -9, Blocks.CONCRETE.gray().defaultBlockState());
            setBlock(level, chunkBox, lx, 2, -9, southRowMon);
            setBlock(level, chunkBox, lx + 1, 2, -9, Blocks.CONCRETE.black().defaultBlockState());

            setBlock(level, chunkBox, lx, 1, -19, Blocks.CONCRETE.gray().defaultBlockState());
            setBlock(level, chunkBox, lx, 2, -19, northRowMon);
            setBlock(level, chunkBox, lx + 1, 2, -19, Blocks.CONCRETE.black().defaultBlockState());
        }

        // Rooftop antenna mast (ly = 20..22)
        for (int ry = 20; ry <= 22; ry++) {
            setBlock(level, chunkBox, 15, ry, -15, Blocks.IRON_BARS.defaultBlockState());
        }
        setBlock(level, chunkBox, 15, 23, -15, Blocks.SEA_LANTERN.defaultBlockState());

        // Spawn 2 Gold Golems and 2 Media Technician Villagers
        spawnGoldGolem(level, chunkBox, 13, 1, -14);
        spawnGoldGolem(level, chunkBox, 17, 1, -12);
        spawnVillager(level, chunkBox, 18, 1, -15, ModVillagers.getTechnicianHolder());
        spawnVillager(level, chunkBox, 16, 1, -18, ModVillagers.getTechnicianHolder());
    }

    private void buildApartmentTower(WorldGenLevel level, BoundingBox chunkBox) {
        // NW Quadrant: lx -26..-8, lz -26..-10, height ly 0..25 (25 blocks tall!)
        int minX = -26, maxX = -8, minZ = -26, maxZ = -10;
        clearAndBuildPad(level, chunkBox, minX, maxX, minZ, maxZ, 25);

        for (int fy = 0; fy <= 25; fy += 5) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ,
                    fy == 0 ? Blocks.CONCRETE.gray().defaultBlockState() : Blocks.CONCRETE.white().defaultBlockState());
        }

        // Exterior Concrete & Cyan Glass walls
        for (int ly = 1; ly <= 24; ly++) {
            if (ly % 5 == 0) {
                continue;
            }
            boolean windowBand = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean pillar = (lx == minX || lx == maxX || lx == -17);
                BlockState st = (!pillar && windowBand) ? Blocks.STAINED_GLASS.cyan().defaultBlockState()
                        : Blocks.CONCRETE.white().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, st);
                setBlock(level, chunkBox, lx, ly, maxZ, st);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean pillar = (lz == minZ || lz == maxZ || lz == -18);
                BlockState st = (!pillar && windowBand) ? Blocks.STAINED_GLASS.cyan().defaultBlockState()
                        : Blocks.CONCRETE.white().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, st);
                setBlock(level, chunkBox, maxX, ly, lz, st);
            }
        }

        // Ground Lobby (public) + central ladder hallway (public)
        fillBox(level, chunkBox, minX + 1, 1, minZ + 1, maxX - 1, 4, maxZ - 1, Blocks.AIR.defaultBlockState());
        placeDoor(level, chunkBox, -17, 1, maxZ, Direction.NORTH);
        setBlock(level, chunkBox, -17, 4, -18, Blocks.SEA_LANTERN.defaultBlockState());

        // Residential Floors 1..4 (baseY = 6, 11, 16, 21) -> Central hallway lx -19..-15 is PUBLIC; 4 corner rooms per floor!
        for (int baseY : new int[]{6, 11, 16, 21}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            // Hallway dividing walls at lx=-20 and lx=-14 (doors into left & right apartments) and lz=-18
            for (int ly = baseY; ly <= baseY + 3; ly++) {
                for (int lz = minZ + 1; lz <= maxZ - 1; lz++) {
                    setBlock(level, chunkBox, -20, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
                    setBlock(level, chunkBox, -14, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
                for (int lx = minX + 1; lx <= -21; lx++) {
                    setBlock(level, chunkBox, lx, ly, -18, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
                for (int lx = -13; lx <= maxX - 1; lx++) {
                    setBlock(level, chunkBox, lx, ly, -18, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
            }
            // Doors into all 4 apartment rooms on this floor
            placeDoor(level, chunkBox, -20, baseY, -22, Direction.WEST);
            placeDoor(level, chunkBox, -20, baseY, -14, Direction.WEST);
            placeDoor(level, chunkBox, -14, baseY, -22, Direction.EAST);
            placeDoor(level, chunkBox, -14, baseY, -14, Direction.EAST);

            // Furnish each room with a bed, chest, & ceiling lantern
            furnishApartmentRoom(level, chunkBox, -24, baseY, -24, -22, -20);
            furnishApartmentRoom(level, chunkBox, -24, baseY, -12, -22, -16);
            furnishApartmentRoom(level, chunkBox, -10, baseY, -24, -12, -20);
            furnishApartmentRoom(level, chunkBox, -10, baseY, -12, -12, -16);
            setBlock(level, chunkBox, -17, baseY + 3, -18, Blocks.SEA_LANTERN.defaultBlockState());
        }

        // Central Ladder Core in public hallway (-17, 1..24, -19)
        for (int ly = 1; ly <= 24; ly++) {
            setBlock(level, chunkBox, -17, ly, -20, Blocks.CONCRETE.lightGray().defaultBlockState());
            setBlock(level, chunkBox, -17, ly, -19,
                    Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.SOUTH));
        }

        // Resident Villagers (lobby + upper apartments)
        spawnVillager(level, chunkBox, -17, 1, -14, null);
        spawnVillager(level, chunkBox, -23, 6, -22, null);
        spawnVillager(level, chunkBox, -11, 11, -14, null);
        spawnVillager(level, chunkBox, -23, 16, -14, null);
    }

    private void furnishApartmentRoom(WorldGenLevel level, BoundingBox chunkBox, int bedX, int y, int bedZ, int chestX, int chestZ) {
        BlockState foot = Blocks.BED.white().defaultBlockState()
                .setValue(BedBlock.PART, BedPart.FOOT)
                .setValue(BedBlock.FACING, Direction.EAST);
        BlockState head = Blocks.BED.white().defaultBlockState()
                .setValue(BedBlock.PART, BedPart.HEAD)
                .setValue(BedBlock.FACING, Direction.EAST);
        setBlock(level, chunkBox, bedX, y, bedZ, foot);
        setBlock(level, chunkBox, bedX + 1, y, bedZ, head);
        setBlock(level, chunkBox, chestX, y, chestZ, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, chestX, y + 3, chestZ, Blocks.LANTERN.defaultBlockState());
    }

    private void buildOfficeTower(WorldGenLevel level, BoundingBox chunkBox) {
        // SW Quadrant: lx -26..-8, lz 8..24, height ly 0..21 (21 blocks tall!)
        int minX = -26, maxX = -8, minZ = 8, maxZ = 24;
        clearAndBuildPad(level, chunkBox, minX, maxX, minZ, maxZ, 21);

        for (int fy = 0; fy <= 21; fy += 5) {
            if (fy > 20) fy = 21;
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ,
                    fy == 0 ? Blocks.CONCRETE.gray().defaultBlockState() : Blocks.SMOOTH_QUARTZ.defaultBlockState());
        }

        for (int ly = 1; ly <= 20; ly++) {
            if (ly == 5 || ly == 10 || ly == 15) {
                continue;
            }
            boolean windowBand = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean pillar = (lx == minX || lx == maxX || lx == -17);
                BlockState st = (!pillar && windowBand) ? Blocks.STAINED_GLASS.blue().defaultBlockState()
                        : Blocks.CONCRETE.lightGray().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, st);
                setBlock(level, chunkBox, lx, ly, maxZ, st);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean pillar = (lz == minZ || lz == maxZ || lz == 16);
                BlockState st = (!pillar && windowBand) ? Blocks.STAINED_GLASS.blue().defaultBlockState()
                        : Blocks.CONCRETE.lightGray().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, st);
                setBlock(level, chunkBox, maxX, ly, lz, st);
            }
        }

        for (int baseY : new int[]{1, 6, 11, 16}) {
            int ceiling = baseY == 16 ? 20 : baseY + 3;
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, ceiling, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, -17, ceiling, 16, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, -22, baseY, 13, Blocks.OAK_PLANKS.defaultBlockState());
            setBlock(level, chunkBox, -22, baseY + 1, 13, Blocks.LANTERN.defaultBlockState());
            setBlock(level, chunkBox, -12, baseY, 19, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
        }

        // Front door facing plaza road at lz = 8
        placeDoor(level, chunkBox, -17, 1, minZ, Direction.SOUTH);

        // Stair/ladder shaft at (-24, 1..20, 22)
        for (int ly = 1; ly <= 20; ly++) {
            setBlock(level, chunkBox, -24, ly, 23, Blocks.CONCRETE.lightGray().defaultBlockState());
            setBlock(level, chunkBox, -24, ly, 22,
                    Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.NORTH));
        }

        // Mayor's Top-Floor Executive Desk & Lapis Mayor Seal Pedestal (ly = 16)
        setBlock(level, chunkBox, -17, 16, 17, Blocks.LAPIS_BLOCK.defaultBlockState());
        setBlock(level, chunkBox, -16, 16, 17, Blocks.DARK_OAK_PLANKS.defaultBlockState());
        setBlock(level, chunkBox, -18, 16, 17, Blocks.DARK_OAK_PLANKS.defaultBlockState());
        setBlock(level, chunkBox, -17, 16, 15, Blocks.CARPET.red().defaultBlockState());
        spawnVillager(level, chunkBox, -17, 16, 16, ModVillagers.getMayorHolder());
        spawnVillager(level, chunkBox, -15, 1, 14, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.LIBRARIAN)));
    }

    private void buildFarmZone(WorldGenLevel level, BoundingBox chunkBox) {
        // SE West Quadrant: lx 8..22, lz 8..22
        int minX = 8, maxX = 22, minZ = 8, maxZ = 22;
        for (int lx = minX; lx <= maxX; lx++) {
            for (int lz = minZ; lz <= maxZ; lz++) {
                for (int ly = 1; ly <= 6; ly++) {
                    setBlock(level, chunkBox, lx, ly, lz, Blocks.AIR.defaultBlockState());
                }
                fillFoundation(level, chunkBox, lx, -1, lz, Blocks.DIRT.defaultBlockState(), 6);
                boolean border = (lx == minX || lx == maxX || lz == minZ || lz == maxZ);
                if (border) {
                    boolean opening = (lz == minZ && Math.abs(lx - 15) <= 1);
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.CONCRETE.gray().defaultBlockState());
                    if (!opening) {
                        setBlock(level, chunkBox, lx, 1, lz, Blocks.SMOOTH_STONE_SLAB.defaultBlockState());
                    }
                } else if (lz == 12 || lz == 18) {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.WATER.defaultBlockState());
                } else {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.FARMLAND.defaultBlockState());
                    BlockState crop = (lx % 2 == 0)
                            ? Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7)
                            : Blocks.CARROTS.defaultBlockState().setValue(CropBlock.AGE, 7);
                    setBlock(level, chunkBox, lx, 1, lz, crop);
                }
            }
        }
        setBlock(level, chunkBox, 10, 1, 10, Blocks.COMPOSTER.defaultBlockState());
        setBlock(level, chunkBox, 20, 1, 10, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH));
        spawnVillager(level, chunkBox, 15, 1, 15, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.FARMER)));
    }

    private void buildFishingPier(WorldGenLevel level, BoundingBox chunkBox) {
        // SE East Quadrant: lx 24..36, lz 8..22
        int minX = 24, maxX = 36, minZ = 8, maxZ = 22;
        for (int lx = minX; lx <= maxX; lx++) {
            for (int lz = minZ; lz <= maxZ; lz++) {
                for (int ly = 1; ly <= 6; ly++) {
                    setBlock(level, chunkBox, lx, ly, lz, Blocks.AIR.defaultBlockState());
                }
                boolean edge = (lx == minX || lx == maxX || lz == minZ || lz == maxZ);
                if (edge) {
                    fillFoundation(level, chunkBox, lx, 0, lz, Blocks.CONCRETE.gray().defaultBlockState(), 6);
                } else {
                    fillFoundation(level, chunkBox, lx, -3, lz, Blocks.STONE.defaultBlockState(), 5);
                    setBlock(level, chunkBox, lx, -2, lz, Blocks.WATER.defaultBlockState());
                    setBlock(level, chunkBox, lx, -1, lz, Blocks.WATER.defaultBlockState());
                    boolean pier = (lz >= 14 && lz <= 16 && lx <= 33);
                    setBlock(level, chunkBox, lx, 0, lz,
                            pier ? Blocks.SMOOTH_STONE_SLAB.defaultBlockState() : Blocks.WATER.defaultBlockState());
                }
            }
        }
        setBlock(level, chunkBox, 25, 1, 14, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.EAST));
        setBlock(level, chunkBox, 32, 1, 14, Blocks.LANTERN.defaultBlockState());
        spawnVillager(level, chunkBox, 30, 1, 15, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.FISHERMAN)));
    }

    private void buildSecurityPostsAndPatrols(WorldGenLevel level, BoundingBox chunkBox) {
        // 5 outdoor Security Camera lampposts + 1 Datacenter interior wall Security Camera
        buildCameraPost(level, chunkBox, 5, -7, Direction.WEST);   // Plaza / Datacenter Entrance
        buildCameraPost(level, chunkBox, -7, -9, Direction.EAST);  // Apartments Entrance
        buildCameraPost(level, chunkBox, -7, 7, Direction.EAST);   // Offices Entrance
        buildCameraPost(level, chunkBox, 15, 7, Direction.SOUTH);  // Farm Zone
        buildCameraPost(level, chunkBox, 24, 15, Direction.EAST);  // Fishing Pier

        // Datacenter interior camera (21, 4, -15) mounted inside Datacenter ceiling/wall facing West
        setBlock(level, chunkBox, 22, 4, -15, Blocks.CONCRETE.black().defaultBlockState());
        setBlock(level, chunkBox, 21, 4, -15, ModBlocks.SECURITY_CAMERA.defaultBlockState()
                .setValue(SecurityCameraBlock.FACE, AttachFace.WALL)
                .setValue(SecurityCameraBlock.FACING, Direction.WEST));

        // 3 patrolling Iron Golems around the streets
        spawnIronGolem(level, chunkBox, 2, 1, 2);
        spawnIronGolem(level, chunkBox, -6, 1, -5);
        spawnIronGolem(level, chunkBox, 6, 1, 5);
    }

    private void buildCameraPost(WorldGenLevel level, BoundingBox chunkBox, int lx, int lz, Direction cameraFacing) {
        fillFoundation(level, chunkBox, lx, 0, lz, Blocks.CONCRETE.gray().defaultBlockState(), 6);
        for (int ly = 1; ly <= 4; ly++) {
            setBlock(level, chunkBox, lx, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
        }
        setBlock(level, chunkBox, lx, 5, lz, ModBlocks.SECURITY_CAMERA.defaultBlockState()
                .setValue(SecurityCameraBlock.FACE, AttachFace.FLOOR)
                .setValue(SecurityCameraBlock.FACING, cameraFacing));
    }

    private void registerVillageMetadata(WorldGenLevel level) {
        var dimId = level.getLevel().dimension().identifier();
        UUID villageId = UUID.nameUUIDFromBytes(
                ("mediacraft:adv_village:" + dimId + ":" + origin.asLong()).getBytes(StandardCharsets.UTF_8)
        );
        if (AdvancedVillageState.get().getVillage(villageId) != null) {
            return;
        }
        VillageRecord rec = new VillageRecord(
                villageId,
                dimId,
                origin.getX() - HALF_RADIUS,
                origin.getY() - 8,
                origin.getZ() - HALF_RADIUS,
                origin.getX() + HALF_RADIUS,
                origin.getY() + 32,
                origin.getZ() + HALF_RADIUS,
                origin.offset(20, 1, -15),
                origin.offset(16, 1, -15)
        );

        // Restricted zone 1: entire Datacenter interior
        rec.restrictedZones.add(new ZoneBox(
                "datacenter",
                origin.getX() + 7, origin.getY() + 1, origin.getZ() - 23,
                origin.getX() + 23, origin.getY() + 18, origin.getZ() - 7
        ));
        // Restricted zones 2..N: ONLY the 4 apartment rooms per residential floor (hallways & ground lobby are allowed)
        for (int baseY : new int[]{6, 11, 16, 21}) {
            // West Front & Back rooms: lx -25..-21
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 25, origin.getY() + baseY, origin.getZ() - 25,
                    origin.getX() - 21, origin.getY() + baseY + 3, origin.getZ() - 19));
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 25, origin.getY() + baseY, origin.getZ() - 17,
                    origin.getX() - 21, origin.getY() + baseY + 3, origin.getZ() - 11));
            // East Front & Back rooms: lx -13..-9
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 13, origin.getY() + baseY, origin.getZ() - 25,
                    origin.getX() - 9, origin.getY() + baseY + 3, origin.getZ() - 19));
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 13, origin.getY() + baseY, origin.getZ() - 17,
                    origin.getX() - 9, origin.getY() + baseY + 3, origin.getZ() - 11));
        }

        // Cameras
        BlockPos camPlaza = origin.offset(5, 5, -7);
        BlockPos camDatacenter = origin.offset(21, 4, -15);
        BlockPos camApartments = origin.offset(-7, 5, -9);
        BlockPos camOffices = origin.offset(-7, 5, 7);
        BlockPos camFarm = origin.offset(15, 5, 7);
        BlockPos camFishing = origin.offset(24, 5, 15);

        rec.cameras.add(new CameraSetup(camPlaza, "Plaza Cam", 20.0F));
        rec.cameras.add(new CameraSetup(camDatacenter, "Datacenter Cam", 25.0F));
        rec.cameras.add(new CameraSetup(camApartments, "Apartments Cam", 20.0F));
        rec.cameras.add(new CameraSetup(camOffices, "Offices Cam", 20.0F));
        rec.cameras.add(new CameraSetup(camFarm, "Farm Cam", 22.0F));
        rec.cameras.add(new CameraSetup(camFishing, "Fishing Pier Cam", 22.0F));

        // 6 Datacenter Monitors paired to each camera
        rec.monitors.add(new MonitorSetup(origin.offset(11, 2, -9), camPlaza, "Plaza Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(13, 2, -9), camDatacenter, "Datacenter Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(15, 2, -9), camApartments, "Apartments Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(11, 2, -19), camOffices, "Offices Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(13, 2, -19), camFarm, "Farm Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(15, 2, -19), camFishing, "Fishing Feed"));

        // Protected MediaCraft infrastructure (hacking/breaking triggers Illegal Hacking)
        for (int dz = -16; dz <= -14; dz++) {
            rec.addProtectedMediaBlock(origin.offset(20, 1, dz));
            rec.addProtectedMediaBlock(origin.offset(20, 2, dz));
        }
        for (int lx = 12; lx <= 13; lx++) {
            rec.addProtectedMediaBlock(origin.offset(lx, 1, -21));
            rec.addProtectedMediaBlock(origin.offset(lx, 2, -21));
        }
        rec.addProtectedMediaBlock(origin.offset(16, 1, -15));
        for (CameraSetup c : rec.cameras) {
            rec.addProtectedMediaBlock(c.pos);
        }
        for (MonitorSetup m : rec.monitors) {
            rec.addProtectedMediaBlock(m.monitorPos);
        }
        for (int lz = -21; lz <= -16; lz++) {
            rec.addProtectedMediaBlock(origin.offset(20, 3, lz));
        }
        for (int lx = 13; lx <= 19; lx++) {
            rec.addProtectedMediaBlock(origin.offset(lx, 3, -21));
        }

        AdvancedVillageState.get().registerVillage(rec);
    }

    private void clearAndBuildPad(WorldGenLevel level, BoundingBox chunkBox, int minX, int maxX, int minZ, int maxZ, int height) {
        for (int lx = minX; lx <= maxX; lx++) {
            for (int lz = minZ; lz <= maxZ; lz++) {
                fillFoundation(level, chunkBox, lx, -1, lz, Blocks.STONE.defaultBlockState(), 6);
                for (int ly = height + 1; ly <= height + 5; ly++) {
                    setBlock(level, chunkBox, lx, ly, lz, Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private void fillFoundation(WorldGenLevel level, BoundingBox chunkBox, int lx, int topY, int lz, BlockState state, int depth) {
        for (int dy = 0; dy < depth; dy++) {
            setBlock(level, chunkBox, lx, topY - dy, lz, state);
        }
    }

    private void fillBox(WorldGenLevel level, BoundingBox chunkBox, int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
        for (int lx = Math.min(x1, x2); lx <= Math.max(x1, x2); lx++) {
            for (int ly = Math.min(y1, y2); ly <= Math.max(y1, y2); ly++) {
                for (int lz = Math.min(z1, z2); lz <= Math.max(z1, z2); lz++) {
                    setBlock(level, chunkBox, lx, ly, lz, state);
                }
            }
        }
    }

    private void placeDoor(WorldGenLevel level, BoundingBox chunkBox, int lx, int bottomY, int lz, Direction facing) {
        BlockState lower = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
        BlockState upper = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        setBlock(level, chunkBox, lx, bottomY, lz, lower);
        setBlock(level, chunkBox, lx, bottomY + 1, lz, upper);
    }

    private void placeWireLineZ(WorldGenLevel level, BoundingBox chunkBox, int lx, int ly, int z1, int z2) {
        int min = Math.min(z1, z2);
        int max = Math.max(z1, z2);
        for (int lz = min; lz <= max; lz++) {
            placeWireSegment(level, chunkBox, lx, ly, lz, lz > min, lz < max, false, false, false, false);
        }
    }

    private void placeWireLineX(WorldGenLevel level, BoundingBox chunkBox, int x1, int x2, int ly, int lz) {
        int min = Math.min(x1, x2);
        int max = Math.max(x1, x2);
        for (int lx = min; lx <= max; lx++) {
            placeWireSegment(level, chunkBox, lx, ly, lz, false, false, lx < max, lx > min, false, false);
        }
    }

    private void placeWireSegment(
            WorldGenLevel level,
            BoundingBox chunkBox,
            int lx, int ly, int lz,
            boolean n, boolean s, boolean e, boolean w, boolean up, boolean down
    ) {
        BlockState st = ModBlocks.WIRE.defaultBlockState()
                .setValue(WireBlock.NORTH, n)
                .setValue(WireBlock.SOUTH, s)
                .setValue(WireBlock.EAST, e)
                .setValue(WireBlock.WEST, w)
                .setValue(WireBlock.UP, up)
                .setValue(WireBlock.DOWN, down);
        setBlock(level, chunkBox, lx, ly, lz, st);
    }

    private void setBlock(WorldGenLevel level, BoundingBox chunkBox, int lx, int ly, int lz, BlockState state) {
        BlockPos pos = origin.offset(lx, ly, lz);
        if (chunkBox.isInside(pos)) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    private void spawnGoldGolem(WorldGenLevel level, BoundingBox chunkBox, int lx, int ly, int lz) {
        BlockPos pos = origin.offset(lx, ly, lz);
        if (!chunkBox.isInside(pos)) {
            return;
        }
        GoldGolemEntity golem = ModEntities.GOLD_GOLEM.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
        if (golem != null) {
            golem.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            golem.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.STRUCTURE, null);
            golem.setPersistenceRequired();
            level.addFreshEntityWithPassengers(golem);
        }
    }

    private void spawnIronGolem(WorldGenLevel level, BoundingBox chunkBox, int lx, int ly, int lz) {
        BlockPos pos = origin.offset(lx, ly, lz);
        if (!chunkBox.isInside(pos)) {
            return;
        }
        IronGolem golem = EntityTypes.IRON_GOLEM.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
        if (golem != null) {
            golem.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            golem.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.STRUCTURE, null);
            golem.setPersistenceRequired();
            level.addFreshEntityWithPassengers(golem);
        }
    }

    private void spawnVillager(
            WorldGenLevel level,
            BoundingBox chunkBox,
            int lx, int ly, int lz,
            @Nullable net.minecraft.core.Holder<VillagerProfession> profession
    ) {
        BlockPos pos = origin.offset(lx, ly, lz);
        if (!chunkBox.isInside(pos)) {
            return;
        }
        Villager villager = EntityTypes.VILLAGER.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
        if (villager != null) {
            villager.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            villager.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.STRUCTURE, null);
            if (profession != null) {
                villager.setVillagerData(villager.getVillagerData().withProfession(profession));
            }
            villager.setPersistenceRequired();
            level.addFreshEntityWithPassengers(villager);
        }
    }
}
