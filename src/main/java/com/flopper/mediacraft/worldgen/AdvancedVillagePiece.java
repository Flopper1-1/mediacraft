package com.flopper.mediacraft.worldgen;

import com.flopper.mediacraft.MediaCraftMod;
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
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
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
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.storage.loot.LootTable;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Generates a cohesive modern concrete-and-glass Advanced Village campus (~52x52 footprint):
 * - 4-block-wide asphalt cross-roads with flush sidewalks directly touching every building
 * - Sealed multi-layer roofs with parapets, skylights, HVAC units, and solar panels
 * - Rich interior furnishings, staircases, cubicles, lounges, kitchenettes, and MC 26.3 loot tables
 */
public class AdvancedVillagePiece extends StructurePiece {
    private static final int HALF_RADIUS = 26;

    private static final ResourceKey<LootTable> LOOT_APARTMENT = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_apartment"));
    private static final ResourceKey<LootTable> LOOT_OFFICE = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_office"));
    private static final ResourceKey<LootTable> LOOT_DATACENTER = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_datacenter"));
    private static final ResourceKey<LootTable> LOOT_FARM = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_farm"));
    private static final ResourceKey<LootTable> LOOT_FISHING = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_fishing"));

    private final BlockPos origin;

    public AdvancedVillagePiece(BlockPos origin) {
        super(ModStructures.ADVANCED_VILLAGE_PIECE, 0, new BoundingBox(
                origin.getX() - HALF_RADIUS,
                origin.getY() - 14,
                origin.getZ() - HALF_RADIUS,
                origin.getX() + HALF_RADIUS,
                origin.getY() + 30,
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
        gradeCampusAndBuildRoads(level, chunkBox);
        buildDatacenter(level, chunkBox, random);
        buildApartmentTower(level, chunkBox, random);
        buildOfficeTower(level, chunkBox, random);
        buildGreenhouseFarm(level, chunkBox, random);
        buildFishingPier(level, chunkBox, random);
        buildSecurityPostsAndPatrols(level, chunkBox);

        if (chunkBox.isInside(origin)) {
            registerVillageMetadata(level);
        }
    }

    private void gradeCampusAndBuildRoads(WorldGenLevel level, BoundingBox chunkBox) {
        // Pre-grade the entire 46x46 campus footprint so every sidewalk and building meets seamlessly with zero gaps.
        for (int lx = -23; lx <= 22; lx++) {
            for (int lz = -23; lz <= 22; lz++) {
                fillFoundation(level, chunkBox, lx, -1, lz, Blocks.STONE.defaultBlockState(), 12);
                for (int ly = 1; ly <= 28; ly++) {
                    setBlock(level, chunkBox, lx, ly, lz, Blocks.AIR.defaultBlockState());
                }

                boolean nsRoad = (lx >= -2 && lx <= 1);
                boolean ewRoad = (lz >= -2 && lz <= 1);
                boolean sidewalk = !nsRoad && !ewRoad && (lx == -3 || lx == 2 || lz == -3 || lz == 2 || Math.abs(lx) >= 21 || Math.abs(lz) >= 21);

                BlockState ground;
                if (nsRoad && ewRoad) {
                    boolean crosswalk = (lx == -2 || lx == 1 || lz == -2 || lz == 1) && ((lx + lz) & 1) == 0;
                    ground = crosswalk ? Blocks.CONCRETE.white().defaultBlockState() : Blocks.CONCRETE.black().defaultBlockState();
                } else if (nsRoad) {
                    boolean centerStrip = (lx == -1 || lx == 0) && Math.floorMod(lz, 4) < 2;
                    ground = centerStrip ? Blocks.CONCRETE.white().defaultBlockState()
                            : ((lx == -1 || lx == 0) ? Blocks.CONCRETE.black().defaultBlockState() : Blocks.CONCRETE.gray().defaultBlockState());
                } else if (ewRoad) {
                    boolean centerStrip = (lz == -1 || lz == 0) && Math.floorMod(lx, 4) < 2;
                    ground = centerStrip ? Blocks.CONCRETE.white().defaultBlockState()
                            : ((lz == -1 || lz == 0) ? Blocks.CONCRETE.black().defaultBlockState() : Blocks.CONCRETE.gray().defaultBlockState());
                } else if (sidewalk) {
                    ground = Blocks.SMOOTH_STONE.defaultBlockState();
                } else {
                    ground = Blocks.CONCRETE.lightGray().defaultBlockState();
                }
                setBlock(level, chunkBox, lx, 0, lz, ground);
            }
        }

        // Flush concrete benches & flower planters along plaza sidewalk corners
        setBlock(level, chunkBox, -3, 1, -5, Blocks.POTTED_OAK_SAPLING.defaultBlockState());
        setBlock(level, chunkBox, 2, 1, -5, Blocks.POTTED_FERN.defaultBlockState());
        setBlock(level, chunkBox, -3, 1, 4, Blocks.POTTED_BLUE_ORCHID.defaultBlockState());
        setBlock(level, chunkBox, 2, 1, 4, Blocks.POTTED_DANDELION.defaultBlockState());
    }

    private void buildDatacenter(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // NE Quadrant: lx 3..20, lz -21..-4 (flush against lx=2 & lz=-3 sidewalks), sealed roof at ly=15 + spire to ly=20
        int minX = 3, maxX = 20, minZ = -21, maxZ = -4;

        // Solid floor slabs (ly=0, 5, 10) and SEALED Roof Deck (ly=15)
        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
        for (int fy : new int[]{5, 10, 15}) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.CONCRETE.black().defaultBlockState());
        }

        // Exterior Concrete Columns & Light Blue Glass Curtain Walls (ly=1..14)
        for (int ly = 1; ly <= 14; ly++) {
            if (ly == 5 || ly == 10) continue;
            for (int lx = minX; lx <= maxX; lx++) {
                boolean frame = (lx == minX || lx == maxX || lx == minX + 5 || lx == maxX - 5);
                BlockState wall = frame ? Blocks.CONCRETE.black().defaultBlockState() : Blocks.STAINED_GLASS.lightBlue().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, wall);
                setBlock(level, chunkBox, lx, ly, maxZ, wall);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean frame = (lz == minZ || lz == maxZ || lz == minZ + 5 || lz == maxZ - 5);
                BlockState wall = frame ? Blocks.CONCRETE.black().defaultBlockState() : Blocks.STAINED_GLASS.lightBlue().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, wall);
                setBlock(level, chunkBox, maxX, ly, lz, wall);
            }
        }

        // Sealed Roof Skylight (center of ly=15), Parapet Rim, HVAC Units & Comm Spire (ly=16..20)
        fillBox(level, chunkBox, 10, 15, -14, 13, 15, -11, Blocks.STAINED_GLASS.lightBlue().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 16, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());
        for (int ry = 16; ry <= 19; ry++) {
            setBlock(level, chunkBox, 16, ry, -17, Blocks.IRON_BARS.defaultBlockState());
        }
        setBlock(level, chunkBox, 16, 20, -17, Blocks.SEA_LANTERN.defaultBlockState());

        // Clear all 3 interior floors & install ceiling lighting strips
        for (int baseY : new int[]{1, 6, 11}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, 7, baseY + 3, -13, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, 11, baseY + 3, -13, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, 16, baseY + 3, -13, Blocks.SEA_LANTERN.defaultBlockState());
        }

        // Smooth Quartz Staircase ascending floors 0 -> 1 -> 2 at (lx 4..5, lz -19..-16)
        buildStairwell(level, chunkBox, 5, -19, Direction.SOUTH, 1, 2);

        // Flush West Entrance Door onto lx=2 sidewalk
        placeDoor(level, chunkBox, minX, 1, -13, Direction.EAST);
        setBlock(level, chunkBox, minX, 3, -14, Blocks.CONCRETE.lightGray().defaultBlockState());
        setBlock(level, chunkBox, minX, 3, -12, Blocks.CONCRETE.lightGray().defaultBlockState());

        // Carpet aisle inside Datacenter ground floor
        for (int lx = 4; lx <= 16; lx++) {
            setBlock(level, chunkBox, lx, 1, -13, Blocks.CARPET.lightBlue().defaultBlockState());
        }

        // Primary 3x2 Copper Server Rack at (18, 1..2, -14..-12) facing WEST
        BlockState primarySrv = ModBlocks.SERVER.defaultBlockState()
                .setValue(ServerBlock.FACING, Direction.WEST)
                .setValue(ServerBlock.POWERED, true);
        for (int dz = -14; dz <= -12; dz++) {
            setBlock(level, chunkBox, 18, 1, dz, primarySrv);
            setBlock(level, chunkBox, 18, 2, dz, primarySrv);
        }

        // Secondary 2x2 Copper Server Wing at (11..12, 1..2, -19) facing SOUTH linked by aerial midair Wires
        BlockState secondarySrv = ModBlocks.SERVER.defaultBlockState()
                .setValue(ServerBlock.FACING, Direction.SOUTH)
                .setValue(ServerBlock.POWERED, true);
        setBlock(level, chunkBox, 11, 1, -19, secondarySrv);
        setBlock(level, chunkBox, 12, 1, -19, secondarySrv);
        setBlock(level, chunkBox, 11, 2, -19, secondarySrv);
        setBlock(level, chunkBox, 12, 2, -19, secondarySrv);

        // Overhead floating gravity-free Wires bridging (18, 3, -14) -> (12, 3, -19)
        placeWireSegment(level, chunkBox, 18, 3, -14, true, false, false, false, false, true);
        placeWireLineZ(level, chunkBox, 18, 3, -18, -15);
        placeWireSegment(level, chunkBox, 18, 3, -19, false, true, false, true, false, false);
        placeWireLineX(level, chunkBox, 13, 17, 3, -19);
        placeWireSegment(level, chunkBox, 12, 3, -19, false, false, true, false, false, true);

        // Wireless Access Point on Server console pillar
        setBlock(level, chunkBox, 15, 1, -13, ModBlocks.WIRELESS_ACCESS_POINT.defaultBlockState()
                .setValue(WirelessAccessPointBlock.FACING, Direction.WEST));

        // 6 Divided Operator Monitor Stations (lx = 9, 11, 13 on lz = -7 facing NORTH and lz = -16 facing SOUTH)
        BlockState monNorth = ModBlocks.MONITOR.defaultBlockState().setValue(MonitorBlock.FACING, Direction.NORTH);
        BlockState monSouth = ModBlocks.MONITOR.defaultBlockState().setValue(MonitorBlock.FACING, Direction.SOUTH);
        for (int lx : new int[]{9, 11, 13}) {
            setBlock(level, chunkBox, lx, 1, -7, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, lx, 2, -7, monNorth);
            setBlock(level, chunkBox, lx, 1, -8, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
            setBlock(level, chunkBox, lx + 1, 2, -7, Blocks.CONCRETE.black().defaultBlockState());

            setBlock(level, chunkBox, lx, 1, -16, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, lx, 2, -16, monSouth);
            setBlock(level, chunkBox, lx, 1, -15, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
            setBlock(level, chunkBox, lx + 1, 2, -16, Blocks.CONCRETE.black().defaultBlockState());
        }

        // Ground-floor Loot & Tech Workbench
        setBlock(level, chunkBox, 7, 1, -6, Blocks.CRAFTING_TABLE.defaultBlockState());
        setBlock(level, chunkBox, 8, 1, -6, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, 8, 2, -6, Blocks.POTTED_FERN.defaultBlockState());
        placeLootChest(level, chunkBox, random, 16, 1, -19, Direction.SOUTH, LOOT_DATACENTER);
        placeLootBarrel(level, chunkBox, random, 16, 1, -6, Direction.NORTH, LOOT_DATACENTER);

        // Upper Floors 1 & 2 (Cooling Server Aisles, Redstone Lamps, Desks, Loot)
        for (int baseY : new int[]{6, 11}) {
            for (int lx = 9; lx <= 17; lx += 4) {
                for (int lz : new int[]{-17, -9}) {
                    setBlock(level, chunkBox, lx, baseY, lz, Blocks.CONCRETE.black().defaultBlockState());
                    setBlock(level, chunkBox, lx, baseY + 1, lz, Blocks.IRON_BARS.defaultBlockState());
                    setBlock(level, chunkBox, lx, baseY + 2, lz, Blocks.BLUE_ICE.defaultBlockState());
                    setBlock(level, chunkBox, lx, baseY + 3, lz, Blocks.REDSTONE_LAMP.defaultBlockState());
                }
            }
            setBlock(level, chunkBox, 10, baseY, -13, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, 10, baseY + 1, -13, Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
            setBlock(level, chunkBox, 9, baseY, -13, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
            setBlock(level, chunkBox, 17, baseY, -6, Blocks.CRAFTING_TABLE.defaultBlockState());
            setBlock(level, chunkBox, 17, baseY + 1, -6, Blocks.POTTED_FERN.defaultBlockState());
        }
        placeLootChest(level, chunkBox, random, 17, 6, -13, Direction.WEST, LOOT_DATACENTER);
        placeLootBarrel(level, chunkBox, random, 17, 11, -13, Direction.WEST, LOOT_DATACENTER);

        // 2 Gold Golems & 2 Media Technicians
        spawnGoldGolem(level, chunkBox, 10, 1, -11);
        spawnGoldGolem(level, chunkBox, 14, 1, -10);
        spawnVillager(level, chunkBox, 16, 1, -12, ModVillagers.getTechnicianHolder());
        spawnVillager(level, chunkBox, 13, 1, -17, ModVillagers.getTechnicianHolder());
    }

    private void buildApartmentTower(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // NW Quadrant: lx -21..-4, lz -21..-4 (flush with lx=-3 & lz=-3 sidewalks), sealed roof at ly=25, parapet at 26 (26 tall!)
        int minX = -21, maxX = -4, minZ = -21, maxZ = -4;

        // Ground slab, 4 intermediate floors, and SEALED ROOF DECK at ly=25
        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.POLISHED_ANDESITE.defaultBlockState());
        for (int fy = 5; fy <= 25; fy += 5) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.CONCRETE.white().defaultBlockState());
        }

        // Exterior Concrete & Cyan Glass walls (ly=1..24)
        for (int ly = 1; ly <= 24; ly++) {
            if (ly % 5 == 0) continue;
            boolean windowBand = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean pillar = (lx == minX || lx == maxX || lx == -15 || lx == -10);
                BlockState wall = (!pillar && windowBand) ? Blocks.STAINED_GLASS.cyan().defaultBlockState()
                        : Blocks.CONCRETE.white().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, wall);
                setBlock(level, chunkBox, lx, ly, maxZ, wall);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean pillar = (lz == minZ || lz == maxZ || lz == -13);
                BlockState wall = (!pillar && windowBand) ? Blocks.STAINED_GLASS.cyan().defaultBlockState()
                        : Blocks.CONCRETE.white().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, wall);
                setBlock(level, chunkBox, maxX, ly, lz, wall);
            }
        }

        // Sealed Roof Skylight & Rooftop HVAC/Solar at ly=25..26
        fillBox(level, chunkBox, -14, 25, -14, -11, 25, -11, Blocks.STAINED_GLASS.cyan().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 26, Blocks.QUARTZ_SLAB.defaultBlockState());

        // Ground Floor Lobby (PUBLIC - richly furnished waiting lounge + reception desk)
        fillBox(level, chunkBox, minX + 1, 1, minZ + 1, maxX - 1, 4, maxZ - 1, Blocks.AIR.defaultBlockState());
        placeDoor(level, chunkBox, -13, 1, maxZ, Direction.NORTH);
        placeDoor(level, chunkBox, maxX, 1, -13, Direction.WEST);
        for (int lz = -19; lz <= -5; lz++) {
            setBlock(level, chunkBox, -12, 1, lz, Blocks.CARPET.cyan().defaultBlockState());
        }
        // Lobby Reception Desk & Lounge
        setBlock(level, chunkBox, -19, 1, -17, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -18, 1, -17, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -19, 2, -17, Blocks.LANTERN.defaultBlockState());
        setBlock(level, chunkBox, -18, 2, -17, Blocks.POTTED_BLUE_ORCHID.defaultBlockState());
        setBlock(level, chunkBox, -19, 1, -19, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -8, 1, -8, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
        setBlock(level, chunkBox, -7, 1, -8, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
        setBlock(level, chunkBox, -8, 1, -6, bottomSlab(Blocks.OAK_SLAB));
        setBlock(level, chunkBox, -6, 1, -6, Blocks.POTTED_OAK_SAPLING.defaultBlockState());
        setBlock(level, chunkBox, -6, 1, -19, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
        setBlock(level, chunkBox, -13, 4, -8, Blocks.SEA_LANTERN.defaultBlockState());

        // 4 Residential Floors (baseY = 6, 11, 16, 21) -> Central Hallway (lx=-14..-11) PUBLIC, 4 Corner Rooms RESTRICTED
        Block[] bedPalette = {Blocks.BED.white(), Blocks.BED.cyan(), Blocks.BED.blue(), Blocks.BED.red()};
        Block[] carpetPalette = {Blocks.CARPET.lightBlue(), Blocks.CARPET.cyan(), Blocks.CARPET.blue(), Blocks.CARPET.lightGray()};
        int[] baseYs = {6, 11, 16, 21};
        for (int f = 0; f < baseYs.length; f++) {
            int baseY = baseYs[f];
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());

            // Hallway divider walls at lx=-15 & lx=-10, plus cross divider at lz=-13
            for (int ly = baseY; ly <= baseY + 3; ly++) {
                for (int lz = minZ + 1; lz <= maxZ - 1; lz++) {
                    setBlock(level, chunkBox, -15, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
                    setBlock(level, chunkBox, -10, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
                for (int lx = minX + 1; lx <= -16; lx++) {
                    setBlock(level, chunkBox, lx, ly, -13, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
                for (int lx = -9; lx <= maxX - 1; lx++) {
                    setBlock(level, chunkBox, lx, ly, -13, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
            }

            // Public Hallway Lighting & Carpet Runner
            setBlock(level, chunkBox, -12, baseY + 3, -7, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, -13, baseY + 3, -18, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, -12, baseY, -7, Blocks.CARPET.cyan().defaultBlockState());
            setBlock(level, chunkBox, -12, baseY, -6, Blocks.CARPET.cyan().defaultBlockState());

            // Room Doors
            placeDoor(level, chunkBox, -15, baseY, -17, Direction.WEST);
            placeDoor(level, chunkBox, -15, baseY, -8, Direction.WEST);
            placeDoor(level, chunkBox, -10, baseY, -17, Direction.EAST);
            placeDoor(level, chunkBox, -10, baseY, -8, Direction.EAST);

            Block bed = bedPalette[f];
            Block rug = carpetPalette[f];
            furnishApartmentRoom(level, chunkBox, random, bed, rug, -20, baseY, -20, true);
            furnishApartmentRoom(level, chunkBox, random, bed, rug, -20, baseY, -11, true);
            furnishApartmentRoom(level, chunkBox, random, bed, rug, -9, baseY, -20, false);
            furnishApartmentRoom(level, chunkBox, random, bed, rug, -9, baseY, -11, false);
        }

        // Smooth Quartz Staircase ascending all 5 levels cleanly inside the public hallway core
        buildStairwell(level, chunkBox, -13, -16, Direction.SOUTH, 1, 4);

        // Resident Villagers across Lobby & Apartments
        spawnVillager(level, chunkBox, -11, 1, -9, null);
        spawnVillager(level, chunkBox, -18, 6, -17, null);
        spawnVillager(level, chunkBox, -7, 11, -8, null);
        spawnVillager(level, chunkBox, -18, 16, -8, null);
        spawnVillager(level, chunkBox, -7, 21, -17, null);
    }

    private void furnishApartmentRoom(
            WorldGenLevel level,
            BoundingBox chunkBox,
            RandomSource random,
            Block bedBlock,
            Block carpetBlock,
            int rx, int y, int rz,
            boolean westSide
    ) {
        // Room spans x: rx..rx+4 (5 wide), z: rz..rz+6 (6..7 deep)
        int bedFootX = westSide ? rx + 1 : rx + 2;
        setBlock(level, chunkBox, bedFootX, y, rz + 1, bedBlock.defaultBlockState()
                .setValue(BedBlock.PART, BedPart.FOOT).setValue(BedBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, bedFootX, y, rz, bedBlock.defaultBlockState()
                .setValue(BedBlock.PART, BedPart.HEAD).setValue(BedBlock.FACING, Direction.NORTH));

        // Nightstand + Lantern
        int standX = westSide ? rx : rx + 4;
        setBlock(level, chunkBox, standX, y, rz, bottomSlab(Blocks.OAK_SLAB));
        setBlock(level, chunkBox, standX, y + 1, rz, Blocks.LANTERN.defaultBlockState());

        // Rug & Bookshelf + Crafting Desk + Chair + Flower
        setBlock(level, chunkBox, rx + 2, y, rz + 3, carpetBlock.defaultBlockState());
        setBlock(level, chunkBox, rx + 2, y, rz + 4, carpetBlock.defaultBlockState());

        setBlock(level, chunkBox, standX, y, rz + 5, Blocks.CRAFTING_TABLE.defaultBlockState());
        setBlock(level, chunkBox, westSide ? rx + 1 : rx + 3, y, rz + 5,
                Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, westSide ? Direction.WEST : Direction.EAST));
        setBlock(level, chunkBox, standX, y, rz + 3, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, standX, y + 1, rz + 3, Blocks.POTTED_POPPY.defaultBlockState());

        // Kitchenette + Apartment Loot Chest
        setBlock(level, chunkBox, westSide ? rx + 3 : rx + 1, y, rz, Blocks.SMOKER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.SmokerBlock.FACING, Direction.SOUTH));
        setBlock(level, chunkBox, westSide ? rx + 3 : rx + 1, y, rz + 5, Blocks.CAULDRON.defaultBlockState());
        placeLootChest(level, chunkBox, random, westSide ? rx : rx + 4, y, rz + 4,
                westSide ? Direction.EAST : Direction.WEST, LOOT_APARTMENT);
        setBlock(level, chunkBox, rx + 2, y + 3, rz + 2, Blocks.LANTERN.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
    }

    private void buildOfficeTower(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // SW Quadrant: lx -21..-4, lz 3..20 (flush with lx=-3 & lz=2 sidewalks), sealed roof at ly=20, parapet & solar at ly=21 (21 tall!)
        int minX = -21, maxX = -4, minZ = 3, maxZ = 20;

        // Ground slab, 3 office/executive floors, and SEALED ROOF DECK at ly=20 (never overwritten!)
        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.SMOOTH_QUARTZ.defaultBlockState());
        for (int fy : new int[]{5, 10, 15, 20}) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.SMOOTH_QUARTZ.defaultBlockState());
        }

        // Exterior Concrete & Blue Stained Glass walls (ly=1..19)
        for (int ly = 1; ly <= 19; ly++) {
            if (ly == 5 || ly == 10 || ly == 15) continue;
            boolean windowBand = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean pillar = (lx == minX || lx == maxX || lx == -15 || lx == -10);
                BlockState wall = (!pillar && windowBand) ? Blocks.STAINED_GLASS.blue().defaultBlockState()
                        : Blocks.CONCRETE.lightGray().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, wall);
                setBlock(level, chunkBox, lx, ly, maxZ, wall);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean pillar = (lz == minZ || lz == maxZ || lz == 11);
                BlockState wall = (!pillar && windowBand) ? Blocks.STAINED_GLASS.blue().defaultBlockState()
                        : Blocks.CONCRETE.lightGray().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, wall);
                setBlock(level, chunkBox, maxX, ly, lz, wall);
            }
        }

        // Sealed Roof Skylight & Parapet + Daylight Solar Panels at ly=20..21
        fillBox(level, chunkBox, -14, 20, 10, -11, 20, 13, Blocks.STAINED_GLASS.blue().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 21, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());
        for (int lx = -19; lx <= -16; lx++) {
            setBlock(level, chunkBox, lx, 21, 5, Blocks.DAYLIGHT_DETECTOR.defaultBlockState());
        }

        // Clear all 4 interior floors safely below sealed roof ly=20
        for (int baseY : new int[]{1, 6, 11, 16}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, -12, baseY + 3, 11, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, -7, baseY + 3, 7, Blocks.SEA_LANTERN.defaultBlockState());
        }

        // Flush Doors onto lz=2 & lx=-3 sidewalks
        placeDoor(level, chunkBox, -12, 1, minZ, Direction.SOUTH);
        placeDoor(level, chunkBox, maxX, 1, 11, Direction.WEST);

        // Ground Lobby Decoration (Checkered Carpet, Reception Desk, Lounge, Bookshelves, Pantry Barrel)
        setBlock(level, chunkBox, -12, 1, 8, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -11, 1, 8, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -12, 2, 8, Blocks.LANTERN.defaultBlockState());
        setBlock(level, chunkBox, -11, 2, 8, Blocks.POTTED_BLUE_ORCHID.defaultBlockState());
        setBlock(level, chunkBox, -7, 1, 16, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, -8, 1, 16, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, -7, 1, 14, bottomSlab(Blocks.OAK_SLAB));
        setBlock(level, chunkBox, -6, 1, 5, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -6, 2, 5, Blocks.POTTED_FERN.defaultBlockState());
        placeLootBarrel(level, chunkBox, random, -7, 1, 5, Direction.UP, LOOT_OFFICE);

        // Cubicle Office Floors 1 & 2 (baseY = 6, 11): Glass Partitions, Computer Desks, Water Cooler, Conference Table, Loot
        for (int baseY : new int[]{6, 11}) {
            for (int lz : new int[]{6, 13}) {
                // Computer Desks
                setBlock(level, chunkBox, -10, baseY, lz, topSlab(Blocks.DARK_OAK_SLAB));
                setBlock(level, chunkBox, -10, baseY + 1, lz, Blocks.CONCRETE.black().defaultBlockState()); // fake office monitor prop? NO wait - use Blocks.CONCRETE.black()!
                setBlock(level, chunkBox, -9, baseY, lz, topSlab(Blocks.DARK_OAK_SLAB));
                setBlock(level, chunkBox, -9, baseY + 1, lz, Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
                setBlock(level, chunkBox, -9, baseY, lz + 1, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
                // Partition glass
                setBlock(level, chunkBox, -8, baseY, lz, Blocks.STAINED_GLASS_PANE.lightBlue().defaultBlockState());
                setBlock(level, chunkBox, -8, baseY + 1, lz, Blocks.STAINED_GLASS_PANE.lightBlue().defaultBlockState());
            }
            // Water Cooler
            setBlock(level, chunkBox, -6, baseY, 18, Blocks.IRON_BLOCK.defaultBlockState());
            setBlock(level, chunkBox, -6, baseY + 1, 18, Blocks.STAINED_GLASS.lightBlue().defaultBlockState());
            // Meeting Table & Chairs
            setBlock(level, chunkBox, -13, baseY, 11, Blocks.DARK_OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
            setBlock(level, chunkBox, -13, baseY, 10, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
            setBlock(level, chunkBox, -13, baseY, 12, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
            // Filing & Loot
            setBlock(level, chunkBox, -6, baseY, 5, Blocks.BOOKSHELF.defaultBlockState());
            setBlock(level, chunkBox, -6, baseY + 1, 5, Blocks.POTTED_OAK_SAPLING.defaultBlockState());
            placeLootChest(level, chunkBox, random, -7, baseY, 5, Direction.SOUTH, LOOT_OFFICE);
            placeLootBarrel(level, chunkBox, random, -8, baseY, 18, Direction.NORTH, LOOT_OFFICE);
        }

        // Top Executive Floor (ly = 16..19): Mayor's Suite under sealed roof ly=20
        for (int lz = 6; lz <= 16; lz++) {
            setBlock(level, chunkBox, -12, 16, lz, Blocks.CARPET.red().defaultBlockState());
        }
        setBlock(level, chunkBox, -12, 16, 17, Blocks.LAPIS_BLOCK.defaultBlockState());
        setBlock(level, chunkBox, -13, 16, 17, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -11, 16, 17, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -13, 17, 17, Blocks.LANTERN.defaultBlockState());
        setBlock(level, chunkBox, -11, 17, 17, Blocks.POTTED_DANDELION.defaultBlockState());
        setBlock(level, chunkBox, -14, 16, 18, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -10, 16, 18, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -12, 16, 18, Blocks.BOOKSHELF.defaultBlockState());
        placeLootChest(level, chunkBox, random, -7, 16, 17, Direction.WEST, LOOT_OFFICE);

        // Stairwell ascending all 4 floors cleanly inside (lx -19..-18, lz 14..18)
        buildStairwell(level, chunkBox, -19, 14, Direction.SOUTH, 1, 3);

        spawnVillager(level, chunkBox, -12, 16, 15, ModVillagers.getMayorHolder());
        spawnVillager(level, chunkBox, -10, 6, 9, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.LIBRARIAN)));
        spawnVillager(level, chunkBox, -10, 11, 11, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.CLERIC)));
    }

    private void buildGreenhouseFarm(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // SE West half: lx 3..11, lz 3..20 (flush against lx=2 & lz=2 sidewalks) with enclosed glass roof at ly=5!
        int minX = 3, maxX = 11, minZ = 3, maxZ = 20;
        for (int lx = minX; lx <= maxX; lx++) {
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean border = (lx == minX || lx == maxX || lz == minZ || lz == maxZ);
                if (border) {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.CONCRETE.white().defaultBlockState());
                    for (int ly = 1; ly <= 4; ly++) {
                        boolean corner = ((lx == minX || lx == maxX) && (lz == minZ || lz == maxZ));
                        setBlock(level, chunkBox, lx, ly, lz,
                                corner ? Blocks.CONCRETE.white().defaultBlockState() : Blocks.GLASS.defaultBlockState());
                    }
                } else if (lx == 7 && lz > minZ + 1 && lz < maxZ - 1) {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.WATER.defaultBlockState());
                } else if (lz == minZ + 1 || lz == maxZ - 1) {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.SMOOTH_STONE.defaultBlockState());
                } else {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.FARMLAND.defaultBlockState());
                    BlockState crop = (lz % 2 == 0)
                            ? Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7)
                            : Blocks.CARROTS.defaultBlockState().setValue(CropBlock.AGE, 7);
                    setBlock(level, chunkBox, lx, 1, lz, crop);
                }
                // Sealed Greenhouse Glass Roof with Concrete Frame at ly=5
                boolean roofRim = (lx == minX || lx == maxX || lz == minZ || lz == maxZ);
                setBlock(level, chunkBox, lx, 5, lz,
                        roofRim ? Blocks.CONCRETE.white().defaultBlockState() : Blocks.GLASS.defaultBlockState());
            }
        }
        placeDoor(level, chunkBox, minX, 1, 11, Direction.EAST);
        setBlock(level, chunkBox, 5, 1, 4, Blocks.COMPOSTER.defaultBlockState());
        setBlock(level, chunkBox, 9, 1, 4, Blocks.CRAFTING_TABLE.defaultBlockState());
        placeLootChest(level, chunkBox, random, 5, 1, 19, Direction.NORTH, LOOT_FARM);
        setBlock(level, chunkBox, 7, 4, 8, Blocks.LANTERN.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
        setBlock(level, chunkBox, 7, 4, 15, Blocks.LANTERN.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
        spawnVillager(level, chunkBox, 6, 1, 11, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.FARMER)));
    }

    private void buildFishingPier(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // SE East half: lx 12..20, lz 3..20 (flush against lx=11 Greenhouse & lz=2 sidewalk)
        int minX = 12, maxX = 20, minZ = 3, maxZ = 20;
        for (int lx = minX; lx <= maxX; lx++) {
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean rim = (lx == minX || lx == maxX || lz == minZ || lz == maxZ);
                if (rim) {
                    setBlock(level, chunkBox, lx, 0, lz, Blocks.SMOOTH_STONE.defaultBlockState());
                } else {
                    setBlock(level, chunkBox, lx, -3, lz, Blocks.STONE.defaultBlockState());
                    setBlock(level, chunkBox, lx, -2, lz, Blocks.WATER.defaultBlockState());
                    setBlock(level, chunkBox, lx, -1, lz, Blocks.WATER.defaultBlockState());
                    boolean pierDeck = (lx >= 15 && lx <= 17 && lz <= 16);
                    setBlock(level, chunkBox, lx, 0, lz,
                            pierDeck ? Blocks.SMOOTH_STONE_SLAB.defaultBlockState() : Blocks.WATER.defaultBlockState());
                }
            }
        }
        // Covered Gazebo Roof over the Pier Deck (lx 14..18, lz 10..16, roof at ly=5)
        for (int px : new int[]{14, 18}) {
            for (int pz : new int[]{10, 16}) {
                for (int ly = 1; ly <= 4; ly++) {
                    setBlock(level, chunkBox, px, ly, pz, Blocks.OAK_FENCE.defaultBlockState());
                }
            }
        }
        for (int lx = 14; lx <= 18; lx++) {
            for (int lz = 10; lz <= 16; lz++) {
                boolean e = (lx == 14 || lx == 18 || lz == 10 || lz == 16);
                setBlock(level, chunkBox, lx, 5, lz,
                        e ? Blocks.CONCRETE.lightGray().defaultBlockState() : Blocks.STAINED_GLASS.lightBlue().defaultBlockState());
            }
        }
        setBlock(level, chunkBox, 16, 4, 13, Blocks.LANTERN.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
        setBlock(level, chunkBox, 15, 1, 11, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
        placeLootBarrel(level, chunkBox, random, 17, 1, 11, Direction.WEST, LOOT_FISHING);
        spawnVillager(level, chunkBox, 16, 1, 14, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.FISHERMAN)));
    }

    private void buildSecurityPostsAndPatrols(WorldGenLevel level, BoundingBox chunkBox) {
        // 5 Camera lampposts mounted flush on sidewalk intersections + 1 Datacenter interior camera
        buildCameraPost(level, chunkBox, 2, -3, Direction.WEST);    // Plaza / Datacenter Entrance
        buildCameraPost(level, chunkBox, -3, -3, Direction.NORTH);  // Apartments Corner
        buildCameraPost(level, chunkBox, -3, 2, Direction.SOUTH);   // Offices Corner
        buildCameraPost(level, chunkBox, 2, 11, Direction.EAST);    // Greenhouse Farm
        buildCameraPost(level, chunkBox, 13, 3, Direction.SOUTH);   // Fishing Pier

        // Datacenter interior camera mounted on interior East wall (18, 4, -7)
        setBlock(level, chunkBox, 19, 4, -7, Blocks.CONCRETE.black().defaultBlockState());
        setBlock(level, chunkBox, 18, 4, -7, ModBlocks.SECURITY_CAMERA.defaultBlockState()
                .setValue(SecurityCameraBlock.FACE, AttachFace.WALL)
                .setValue(SecurityCameraBlock.FACING, Direction.WEST));

        // 3 Iron Golems patrolling the cross-roads
        spawnIronGolem(level, chunkBox, 0, 1, 0);
        spawnIronGolem(level, chunkBox, -1, 1, -8);
        spawnIronGolem(level, chunkBox, 1, 1, 8);
    }

    private void buildCameraPost(WorldGenLevel level, BoundingBox chunkBox, int lx, int lz, Direction cameraFacing) {
        for (int ly = 1; ly <= 3; ly++) {
            setBlock(level, chunkBox, lx, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
        }
        setBlock(level, chunkBox, lx, 4, lz, ModBlocks.SECURITY_CAMERA.defaultBlockState()
                .setValue(SecurityCameraBlock.FACE, AttachFace.FLOOR)
                .setValue(SecurityCameraBlock.FACING, cameraFacing));
    }

    private void buildRoofParapetAndHvac(
            WorldGenLevel level, BoundingBox chunkBox,
            int minX, int maxX, int minZ, int maxZ, int parapetY, BlockState trimSlab
    ) {
        for (int lx = minX; lx <= maxX; lx++) {
            setBlock(level, chunkBox, lx, parapetY, minZ, trimSlab);
            setBlock(level, chunkBox, lx, parapetY, maxZ, trimSlab);
        }
        for (int lz = minZ; lz <= maxZ; lz++) {
            setBlock(level, chunkBox, minX, parapetY, lz, trimSlab);
            setBlock(level, chunkBox, maxX, parapetY, lz, trimSlab);
        }
        // Rooftop HVAC Fan Units
        setBlock(level, chunkBox, minX + 3, parapetY, minZ + 3, Blocks.IRON_BLOCK.defaultBlockState());
        setBlock(level, chunkBox, minX + 4, parapetY, minZ + 3, Blocks.IRON_BARS.defaultBlockState());
        setBlock(level, chunkBox, minX + 3, parapetY + 1, minZ + 3, Blocks.IRON_TRAPDOOR.defaultBlockState());
    }

    private void buildStairwell(WorldGenLevel level, BoundingBox chunkBox, int sx, int sz, Direction dir, int startFloorBaseY, int numFlights) {
        for (int f = 0; f < numFlights; f++) {
            int baseY = startFloorBaseY + f * 5;
            for (int step = 0; step < 5; step++) {
                int y = baseY + step;
                int x = sx;
                int z = sz + step;
                // Carve stairwell shaft cleanly through upper slab without breaking exterior or room ceilings
                setBlock(level, chunkBox, x, y, z, Blocks.AIR.defaultBlockState());
                setBlock(level, chunkBox, x, y + 1, z, Blocks.AIR.defaultBlockState());
                setBlock(level, chunkBox, x, y + 2, z, Blocks.AIR.defaultBlockState());
                if (y <= baseY + 4) {
                    setBlock(level, chunkBox, x, y, z, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState()
                            .setValue(StairBlock.FACING, dir));
                }
            }
        }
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
                origin.getY() - 10,
                origin.getZ() - HALF_RADIUS,
                origin.getX() + HALF_RADIUS,
                origin.getY() + 30,
                origin.getZ() + HALF_RADIUS,
                origin.offset(18, 1, -13),
                origin.offset(15, 1, -13)
        );

        // Restricted zone 1: entire Datacenter interior
        rec.restrictedZones.add(new ZoneBox(
                "datacenter",
                origin.getX() + 4, origin.getY() + 1, origin.getZ() - 20,
                origin.getX() + 19, origin.getY() + 14, origin.getZ() - 5
        ));
        // Restricted zones 2..17: ONLY Apartment Rooms (ground lobby & central hallway lx=-14..-11 are public)
        for (int baseY : new int[]{6, 11, 16, 21}) {
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 20, origin.getY() + baseY, origin.getZ() - 20,
                    origin.getX() - 16, origin.getY() + baseY + 3, origin.getZ() - 14));
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 20, origin.getY() + baseY, origin.getZ() - 12,
                    origin.getX() - 16, origin.getY() + baseY + 3, origin.getZ() - 5));
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 9, origin.getY() + baseY, origin.getZ() - 20,
                    origin.getX() - 5, origin.getY() + baseY + 3, origin.getZ() - 14));
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() - 9, origin.getY() + baseY, origin.getZ() - 12,
                    origin.getX() - 5, origin.getY() + baseY + 3, origin.getZ() - 5));
        }

        BlockPos camPlaza = origin.offset(2, 4, -3);
        BlockPos camDatacenter = origin.offset(18, 4, -7);
        BlockPos camApartments = origin.offset(-3, 4, -3);
        BlockPos camOffices = origin.offset(-3, 4, 2);
        BlockPos camFarm = origin.offset(2, 4, 11);
        BlockPos camFishing = origin.offset(13, 4, 3);

        rec.cameras.add(new CameraSetup(camPlaza, "Plaza Cam", 20.0F));
        rec.cameras.add(new CameraSetup(camDatacenter, "Datacenter Cam", 25.0F));
        rec.cameras.add(new CameraSetup(camApartments, "Apartments Cam", 20.0F));
        rec.cameras.add(new CameraSetup(camOffices, "Offices Cam", 20.0F));
        rec.cameras.add(new CameraSetup(camFarm, "Farm Cam", 22.0F));
        rec.cameras.add(new CameraSetup(camFishing, "Fishing Pier Cam", 22.0F));

        rec.monitors.add(new MonitorSetup(origin.offset(9, 2, -7), camPlaza, "Plaza Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(11, 2, -7), camDatacenter, "Datacenter Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(13, 2, -7), camApartments, "Apartments Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(9, 2, -16), camOffices, "Offices Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(11, 2, -16), camFarm, "Farm Feed"));
        rec.monitors.add(new MonitorSetup(origin.offset(13, 2, -16), camFishing, "Fishing Feed"));

        for (int dz = -14; dz <= -12; dz++) {
            rec.addProtectedMediaBlock(origin.offset(18, 1, dz));
            rec.addProtectedMediaBlock(origin.offset(18, 2, dz));
        }
        for (int lx = 11; lx <= 12; lx++) {
            rec.addProtectedMediaBlock(origin.offset(lx, 1, -19));
            rec.addProtectedMediaBlock(origin.offset(lx, 2, -19));
        }
        rec.addProtectedMediaBlock(origin.offset(15, 1, -13));
        for (CameraSetup c : rec.cameras) {
            rec.addProtectedMediaBlock(c.pos);
        }
        for (MonitorSetup m : rec.monitors) {
            rec.addProtectedMediaBlock(m.monitorPos);
        }
        for (int lz = -19; lz <= -14; lz++) {
            rec.addProtectedMediaBlock(origin.offset(18, 3, lz));
        }
        for (int lx = 12; lx <= 17; lx++) {
            rec.addProtectedMediaBlock(origin.offset(lx, 3, -19));
        }

        AdvancedVillageState.get().registerVillage(rec);
    }

    private void placeLootChest(
            WorldGenLevel level, BoundingBox chunkBox, RandomSource random,
            int lx, int ly, int lz, Direction facing, ResourceKey<LootTable> lootTable
    ) {
        BlockPos pos = origin.offset(lx, ly, lz);
        if (!chunkBox.isInside(pos)) {
            return;
        }
        level.setBlock(pos, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing), Block.UPDATE_CLIENTS);
        if (level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity rcbe) {
            rcbe.setLootTable(lootTable);
            rcbe.setLootTableSeed(random.nextLong());
        }
    }

    private void placeLootBarrel(
            WorldGenLevel level, BoundingBox chunkBox, RandomSource random,
            int lx, int ly, int lz, Direction facing, ResourceKey<LootTable> lootTable
    ) {
        BlockPos pos = origin.offset(lx, ly, lz);
        if (!chunkBox.isInside(pos)) {
            return;
        }
        level.setBlock(pos, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, facing), Block.UPDATE_CLIENTS);
        if (level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity rcbe) {
            rcbe.setLootTable(lootTable);
            rcbe.setLootTableSeed(random.nextLong());
        }
    }

    private static BlockState topSlab(Block slabBlock) {
        return slabBlock.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
    }

    private static BlockState bottomSlab(Block slabBlock) {
        return slabBlock.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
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
            placeWireSegment(level, chunkBox, lx, ly, lz, true, true, false, false, false, false);
        }
    }

    private void placeWireLineX(WorldGenLevel level, BoundingBox chunkBox, int x1, int x2, int ly, int lz) {
        int min = Math.min(x1, x2);
        int max = Math.max(x1, x2);
        for (int lx = min; lx <= max; lx++) {
            placeWireSegment(level, chunkBox, lx, ly, lz, false, false, true, true, false, false);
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
            @Nullable Holder<VillagerProfession> profession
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
