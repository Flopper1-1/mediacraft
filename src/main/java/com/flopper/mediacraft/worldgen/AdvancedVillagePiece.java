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
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SmokerBlock;
import net.minecraft.world.level.block.StairBlock;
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
 * Expanded concrete-and-glass Advanced Village campus (~64x46 footprint):
 * - 4-block-wide asphalt roads with flush sidewalks, clear of flower pots and obstructions
 * - Shallow terrain foundation (max 3 blocks deep only where replaceable)
 * - Sealed roofs on all buildings, unobstructed staircases, and wall-aligned furniture with no carpets near doors
 * - 3 Apartment Towers (18 furnished rooms, each with a Security Camera), 2 organized Office Towers
 *   (City Hall + Guild Offices with real Villager workstations & Mayor), Datacenter Tower (24 linked
 *   Copper Servers supporting all cameras/monitors), and Greenhouse Farm (clear door)
 */
public class AdvancedVillagePiece extends StructurePiece {
    private static final int HALF_RADIUS = 32;

    private static final ResourceKey<LootTable> LOOT_APARTMENT = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_apartment"));
    private static final ResourceKey<LootTable> LOOT_OFFICE = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_office"));
    private static final ResourceKey<LootTable> LOOT_DATACENTER = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_datacenter"));
    private static final ResourceKey<LootTable> LOOT_FARM = ResourceKey.create(
            Registries.LOOT_TABLE, MediaCraftMod.id("chests/advanced_village_farm"));

    private final BlockPos origin;

    public AdvancedVillagePiece(BlockPos origin) {
        super(ModStructures.ADVANCED_VILLAGE_PIECE, 0, new BoundingBox(
                origin.getX() - HALF_RADIUS,
                origin.getY() - 5,
                origin.getZ() - HALF_RADIUS,
                origin.getX() + HALF_RADIUS,
                origin.getY() + 26,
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

        // NE Quadrant: Datacenter Tower + Greenhouse Farm (flush onto sidewalks, clear of posts)
        buildDatacenter(level, chunkBox, random);
        buildGreenhouseFarm(level, chunkBox, random);

        // NW Quadrant: Apartment Towers 1 (Inner) & 2 (Outer)
        buildApartmentTower(level, chunkBox, random, -17, -4, -17, -4, Direction.EAST, Direction.SOUTH, 0);
        buildApartmentTower(level, chunkBox, random, -30, -18, -17, -4, Direction.SOUTH, null, 1);

        // SE Quadrant: Apartment Tower 3 (replaces removed Fishing Zone)
        buildApartmentTower(level, chunkBox, random, 3, 18, 3, 17, Direction.WEST, Direction.NORTH, 2);

        // SW Quadrant: City Hall (Inner) & Corporate Guild Offices (Outer)
        buildCityHallTower(level, chunkBox, random);
        buildCorporateOfficesTower(level, chunkBox, random);

        // Night-activated Daylight-Sensor Street Camera Lampposts & Patrols (no pots on streets!)
        buildSecurityPostsAndPatrols(level, chunkBox);

        if (chunkBox.isInside(origin)) {
            registerVillageMetadata(level);
        }
    }

    private void gradeCampusAndBuildRoads(WorldGenLevel level, BoundingBox chunkBox) {
        for (int lx = -31; lx <= 29; lx++) {
            for (int lz = -20; lz <= 19; lz++) {
                // Shallow foundation: max 3 blocks deep below ly=0, filling only air/water/replaceable terrain
                fillShallowFoundation(level, chunkBox, lx, lz);
                for (int ly = 1; ly <= 25; ly++) {
                    setBlock(level, chunkBox, lx, ly, lz, Blocks.AIR.defaultBlockState());
                }

                boolean nsRoad = (lx >= -2 && lx <= 1);
                boolean ewRoad = (lz >= -2 && lz <= 1);
                boolean sidewalk = !nsRoad && !ewRoad
                        && (lx == -3 || lx == 2 || lz == -3 || lz == 2 || lx <= -31 || lx >= 29 || lz <= -20 || lz >= 19);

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
    }

    private void buildDatacenter(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // NE Inner: lx 3..19, lz -19..-4 (17x16), floors 0, 5, 10, sealed roof at 15 + spire to 20
        int minX = 3, maxX = 19, minZ = -19, maxZ = -4;

        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
        for (int fy : new int[]{5, 10, 15}) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.CONCRETE.black().defaultBlockState());
        }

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

        // Sealed Skylight Roof (ly=15) & Parapet/HVAC (ly=16..20)
        fillBox(level, chunkBox, 9, 15, -13, 13, 15, -10, Blocks.STAINED_GLASS.lightBlue().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 16, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());
        for (int ry = 16; ry <= 19; ry++) {
            setBlock(level, chunkBox, 16, ry, -16, Blocks.IRON_BARS.defaultBlockState());
        }
        setBlock(level, chunkBox, 16, 20, -16, Blocks.SEA_LANTERN.defaultBlockState());

        for (int baseY : new int[]{1, 6, 11}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, 8, baseY + 3, -11, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, 14, baseY + 3, -11, Blocks.SEA_LANTERN.defaultBlockState());
        }

        // Unobstructed Stairwell (lx=4, lz=-17..-13 ascending South cleanly below roof 15)
        buildStairwell(level, chunkBox, 4, -17, Direction.SOUTH, 1, 2, 15);

        // Flush Doors (no carpets adjacent to doors!)
        placeDoor(level, chunkBox, minX, 1, -11, Direction.EAST);
        placeDoor(level, chunkBox, 11, 1, maxZ, Direction.NORTH);

        // Carpet centerpiece away from doors
        for (int lx = 6; lx <= 14; lx++) {
            setBlock(level, chunkBox, lx, 1, -11, Blocks.CARPET.lightBlue().defaultBlockState());
        }

        // Primary 6x2 Copper Server Rack (12 blocks) at lx=17, lz=-16..-11 facing WEST
        BlockState rackA = ModBlocks.SERVER.defaultBlockState()
                .setValue(ServerBlock.FACING, Direction.WEST)
                .setValue(ServerBlock.POWERED, true);
        for (int lz = -16; lz <= -11; lz++) {
            setBlock(level, chunkBox, 17, 1, lz, rackA);
            setBlock(level, chunkBox, 17, 2, lz, rackA);
        }

        // Secondary 6x2 Copper Server Rack (12 blocks -> 24 Servers total, max 49 devices!) at lx=9..14, lz=-17 facing SOUTH
        BlockState rackB = ModBlocks.SERVER.defaultBlockState()
                .setValue(ServerBlock.FACING, Direction.SOUTH)
                .setValue(ServerBlock.POWERED, true);
        for (int lx = 9; lx <= 14; lx++) {
            setBlock(level, chunkBox, lx, 1, -17, rackB);
            setBlock(level, chunkBox, lx, 2, -17, rackB);
        }

        // Overhead aerial Wires linking Rack A (17, 3, -16) -> Rack B (14, 3, -17)
        placeWireSegment(level, chunkBox, 17, 3, -16, true, false, false, false, false, true);
        placeWireSegment(level, chunkBox, 17, 3, -17, false, true, false, true, false, false);
        placeWireSegment(level, chunkBox, 16, 3, -17, false, false, true, true, false, false);
        placeWireSegment(level, chunkBox, 15, 3, -17, false, false, true, true, false, false);
        placeWireSegment(level, chunkBox, 14, 3, -17, false, false, true, false, false, true);

        // Copper Wireless Access Point
        setBlock(level, chunkBox, 15, 1, -11, ModBlocks.WIRELESS_ACCESS_POINT.defaultBlockState()
                .setValue(WirelessAccessPointBlock.FACING, Direction.WEST));

        // 8 Sleek Operator Monitors recessed against deepslate console walls (4 along lz=-14 SOUTH, 4 along lz=-7 NORTH)
        BlockState monSouth = ModBlocks.MONITOR.defaultBlockState().setValue(MonitorBlock.FACING, Direction.SOUTH);
        BlockState monNorth = ModBlocks.MONITOR.defaultBlockState().setValue(MonitorBlock.FACING, Direction.NORTH);
        for (int lx : new int[]{7, 9, 11, 13}) {
            setBlock(level, chunkBox, lx, 1, -14, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, lx, 2, -14, monSouth);
            setBlock(level, chunkBox, lx, 1, -13, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
            setBlock(level, chunkBox, lx + 1, 2, -14, Blocks.POLISHED_DEEPSLATE.defaultBlockState());

            setBlock(level, chunkBox, lx, 1, -7, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, lx, 2, -7, monNorth);
            setBlock(level, chunkBox, lx, 1, -8, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
            setBlock(level, chunkBox, lx + 1, 2, -7, Blocks.POLISHED_DEEPSLATE.defaultBlockState());
        }

        // Furniture against walls & Datacenter Loot
        setBlock(level, chunkBox, 6, 1, -18, Blocks.CRAFTING_TABLE.defaultBlockState());
        setBlock(level, chunkBox, 7, 1, -18, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, 7, 2, -18, Blocks.POTTED_FERN.defaultBlockState());
        placeLootChest(level, chunkBox, random, 16, 1, -18, Direction.SOUTH, LOOT_DATACENTER);
        placeLootBarrel(level, chunkBox, random, 18, 1, -5, Direction.WEST, LOOT_DATACENTER);

        // Upper Datacenter Floors 1 & 2 (Cooling racks + cameras in every floor)
        for (int baseY : new int[]{6, 11}) {
            for (int lx = 9; lx <= 17; lx += 4) {
                setBlock(level, chunkBox, lx, baseY, -17, Blocks.CONCRETE.black().defaultBlockState());
                setBlock(level, chunkBox, lx, baseY + 1, -17, Blocks.IRON_BARS.defaultBlockState());
                setBlock(level, chunkBox, lx, baseY + 2, -17, Blocks.BLUE_ICE.defaultBlockState());
                setBlock(level, chunkBox, lx, baseY + 3, -17, Blocks.REDSTONE_LAMP.defaultBlockState());
            }
            setBlock(level, chunkBox, 18, baseY, -6, Blocks.CRAFTING_TABLE.defaultBlockState());
            setBlock(level, chunkBox, 18, baseY, -8, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, 18, baseY + 1, -8, Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
            setBlock(level, chunkBox, 17, baseY, -8, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
            setBlock(level, chunkBox, 18, baseY + 1, -6, Blocks.POTTED_FERN.defaultBlockState());
        }
        placeLootChest(level, chunkBox, random, 18, 6, -12, Direction.WEST, LOOT_DATACENTER);
        placeLootBarrel(level, chunkBox, random, 18, 11, -12, Direction.WEST, LOOT_DATACENTER);

        // Datacenter Security Cameras (1 per floor = 3 cameras)
        placeRoomCamera(level, chunkBox, 18, 4, -5, Direction.WEST);
        placeRoomCamera(level, chunkBox, 18, 9, -5, Direction.WEST);
        placeRoomCamera(level, chunkBox, 18, 14, -5, Direction.WEST);

        // 2 Gold Golems & 2 Media Technicians
        spawnGoldGolem(level, chunkBox, 8, 1, -10);
        spawnGoldGolem(level, chunkBox, 14, 1, -10);
        spawnVillager(level, chunkBox, 15, 1, -12, ModVillagers.getTechnicianHolder());
        spawnVillager(level, chunkBox, 12, 1, -15, ModVillagers.getTechnicianHolder());
    }

    private void buildGreenhouseFarm(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // NE Outer: lx 20..28, lz -17..-4 (flush with Datacenter & lz=-3 sidewalk; South door clear of street lamp!)
        int minX = 20, maxX = 28, minZ = -17, maxZ = -4;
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
                } else if (lx == 24 && lz > minZ + 1 && lz < maxZ - 1) {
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
                boolean rim = (lx == minX || lx == maxX || lz == minZ || lz == maxZ);
                setBlock(level, chunkBox, lx, 5, lz,
                        rim ? Blocks.CONCRETE.white().defaultBlockState() : Blocks.GLASS.defaultBlockState());
            }
        }
        placeDoor(level, chunkBox, 24, 1, maxZ, Direction.NORTH);
        setBlock(level, chunkBox, 21, 1, -16, Blocks.COMPOSTER.defaultBlockState());
        setBlock(level, chunkBox, 27, 1, -16, Blocks.CRAFTING_TABLE.defaultBlockState());
        placeLootChest(level, chunkBox, random, 27, 1, -5, Direction.NORTH, LOOT_FARM);
        setBlock(level, chunkBox, 24, 4, -12, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
        setBlock(level, chunkBox, 24, 4, -7, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
        placeRoomCamera(level, chunkBox, 27, 4, -16, Direction.WEST);
        spawnVillager(level, chunkBox, 22, 1, -10, BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(VillagerProfession.FARMER)));
    }

    private void buildApartmentTower(
            WorldGenLevel level,
            BoundingBox chunkBox,
            RandomSource random,
            int minX, int maxX, int minZ, int maxZ,
            Direction doorFacingA,
            @Nullable Direction doorFacingB,
            int colorOffset
    ) {
        // 4 levels: Lobby (1..4) + 3 residential floors (6..9, 11..14, 16..19), SEALED ROOF at 20, Parapet 21 (21 tall!)
        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.POLISHED_ANDESITE.defaultBlockState());
        for (int fy : new int[]{5, 10, 15, 20}) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.CONCRETE.white().defaultBlockState());
        }

        int midX = (minX + maxX) / 2;
        int midZ = (minZ + maxZ) / 2;
        for (int ly = 1; ly <= 19; ly++) {
            if (ly == 5 || ly == 10 || ly == 15) continue;
            boolean windowBand = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean pillar = (lx == minX || lx == maxX || lx == midX - 1 || lx == midX + 2);
                BlockState w = (!pillar && windowBand) ? Blocks.STAINED_GLASS.cyan().defaultBlockState()
                        : Blocks.CONCRETE.white().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, w);
                setBlock(level, chunkBox, lx, ly, maxZ, w);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean pillar = (lz == minZ || lz == maxZ || lz == midZ);
                BlockState w = (!pillar && windowBand) ? Blocks.STAINED_GLASS.cyan().defaultBlockState()
                        : Blocks.CONCRETE.white().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, w);
                setBlock(level, chunkBox, maxX, ly, lz, w);
            }
        }

        fillBox(level, chunkBox, midX - 1, 20, midZ - 1, midX + 1, 20, midZ + 1, Blocks.STAINED_GLASS.cyan().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 21, Blocks.QUARTZ_SLAB.defaultBlockState());

        // Ground Floor Lobby (PUBLIC)
        fillBox(level, chunkBox, minX + 1, 1, minZ + 1, maxX - 1, 4, maxZ - 1, Blocks.AIR.defaultBlockState());
        placeTowerEntrance(level, chunkBox, minX, maxX, minZ, maxZ, doorFacingA);
        if (doorFacingB != null) {
            placeTowerEntrance(level, chunkBox, minX, maxX, minZ, maxZ, doorFacingB);
        }
        // Lobby furniture strictly against walls (far from doors)
        setBlock(level, chunkBox, minX + 1, 1, minZ + 1, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, minX + 2, 1, minZ + 1, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, minX + 2, 2, minZ + 1, Blocks.POTTED_BLUE_ORCHID.defaultBlockState());
        setBlock(level, chunkBox, maxX - 1, 1, maxZ - 1, Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
        setBlock(level, chunkBox, maxX - 2, 1, minZ + 1, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, midX, 4, midZ, Blocks.SEA_LANTERN.defaultBlockState());

        // Central Hallway spans [midX-1 .. midX+1] (3 wide!), West Suite = [minX+1 .. midX-3], East Suite = [midX+3 .. maxX-1]
        int westWallX = midX - 2;
        int eastWallX = midX + 2;
        Block[] bedPalette = {Blocks.BED.white(), Blocks.BED.cyan(), Blocks.BED.blue(), Blocks.BED.lightBlue()};
        Block[] rugPalette = {Blocks.CARPET.cyan(), Blocks.CARPET.lightBlue(), Blocks.CARPET.blue(), Blocks.CARPET.lightGray()};
        int[] baseYs = {6, 11, 16};
        for (int f = 0; f < baseYs.length; f++) {
            int baseY = baseYs[f];
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());

            for (int ly = baseY; ly <= baseY + 3; ly++) {
                for (int lz = minZ + 1; lz <= maxZ - 1; lz++) {
                    setBlock(level, chunkBox, westWallX, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
                    setBlock(level, chunkBox, eastWallX, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
                }
            }
            // Doors into West & East apartment suites (around midZ, leaving adjacent tiles carpet-free!)
            placeDoor(level, chunkBox, westWallX, baseY, midZ, Direction.WEST);
            placeDoor(level, chunkBox, eastWallX, baseY, midZ, Direction.EAST);
            setBlock(level, chunkBox, midX, baseY + 3, minZ + 2, Blocks.SEA_LANTERN.defaultBlockState());
            setBlock(level, chunkBox, midX, baseY + 3, maxZ - 2, Blocks.SEA_LANTERN.defaultBlockState());

            Block bed = bedPalette[(f + colorOffset) % bedPalette.length];
            Block rug = rugPalette[(f + colorOffset) % rugPalette.length];
            furnishWallAlignedSuite(level, chunkBox, random, bed, rug, minX + 1, westWallX - 1, minZ + 1, maxZ - 1, baseY, midZ, true);
            furnishWallAlignedSuite(level, chunkBox, random, bed, rug, eastWallX + 1, maxX - 1, minZ + 1, maxZ - 1, baseY, midZ, false);
        }

        // Unobstructed Stairwell in public hallway core ascending floors 0 -> 1 -> 2 -> 3 safely below roof 20
        buildStairwell(level, chunkBox, midX, minZ + 2, Direction.SOUTH, 1, 3, 20);

        spawnVillager(level, chunkBox, midX, 1, midZ, null);
        spawnVillager(level, chunkBox, minX + 2, 6, minZ + 3, null);
        spawnVillager(level, chunkBox, maxX - 2, 11, maxZ - 3, null);
        spawnVillager(level, chunkBox, minX + 2, 16, maxZ - 3, null);
    }

    private void furnishWallAlignedSuite(
            WorldGenLevel level,
            BoundingBox chunkBox,
            RandomSource random,
            Block bedBlock,
            Block carpetBlock,
            int rxMin, int rxMax, int rzMin, int rzMax,
            int y, int doorZ,
            boolean westRoom
    ) {
        int wallX = westRoom ? rxMin : rxMax;
        int innerX = westRoom ? rxMin + 1 : rxMax - 1;
        Direction wallFacingIn = westRoom ? Direction.EAST : Direction.WEST;

        // Bed flush against North wall & outer corner
        setBlock(level, chunkBox, innerX, y, rzMin + 1, bedBlock.defaultBlockState()
                .setValue(BedBlock.PART, BedPart.FOOT).setValue(BedBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, innerX, y, rzMin, bedBlock.defaultBlockState()
                .setValue(BedBlock.PART, BedPart.HEAD).setValue(BedBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, wallX, y, rzMin, bottomSlab(Blocks.OAK_SLAB));
        setBlock(level, chunkBox, wallX, y + 1, rzMin, Blocks.LANTERN.defaultBlockState());

        // Kitchenette, Wardrobe Chest & Study flush against outer side wall & South wall
        setBlock(level, chunkBox, wallX, y, rzMin + 3, Blocks.SMOKER.defaultBlockState()
                .setValue(SmokerBlock.FACING, wallFacingIn));
        setBlock(level, chunkBox, wallX, y, rzMin + 4, Blocks.CAULDRON.defaultBlockState());
        placeLootChest(level, chunkBox, random, wallX, y, rzMax - 3, wallFacingIn, LOOT_APARTMENT);
        setBlock(level, chunkBox, wallX, y, rzMax - 1, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, wallX, y + 1, rzMax - 1, Blocks.POTTED_POPPY.defaultBlockState());
        setBlock(level, chunkBox, wallX, y, rzMax, Blocks.CRAFTING_TABLE.defaultBlockState());
        setBlock(level, chunkBox, innerX, y, rzMax, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, innerX, y, rzMax - 1, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));

        // Rug strictly in center away from doorway (never within 1 block of doorZ!)
        if (Math.abs((rzMin + 3) - doorZ) >= 2) {
            setBlock(level, chunkBox, innerX, y, rzMin + 3, carpetBlock.defaultBlockState());
        }
        setBlock(level, chunkBox, (rxMin + rxMax) / 2, y + 3, (rzMin + rzMax) / 2,
                Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));

        // Security Camera mounted inside EVERY apartment room
        placeRoomCamera(level, chunkBox, wallX, y + 3, rzMax, wallFacingIn);
    }

    private void buildCityHallTower(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // SW Inner: lx -17..-4, lz 3..17 (14x15), floors 0, 5, 10, 15, SEALED ROOF at 20, Parapet 21 (21 tall!)
        int minX = -17, maxX = -4, minZ = 3, maxZ = 17;
        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.SMOOTH_QUARTZ.defaultBlockState());
        for (int fy : new int[]{5, 10, 15, 20}) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.SMOOTH_QUARTZ.defaultBlockState());
        }
        for (int ly = 1; ly <= 19; ly++) {
            if (ly == 5 || ly == 10 || ly == 15) continue;
            boolean win = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean p = (lx == minX || lx == maxX || lx == -11 || lx == -10);
                BlockState st = (!p && win) ? Blocks.STAINED_GLASS.blue().defaultBlockState() : Blocks.CONCRETE.lightGray().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, st);
                setBlock(level, chunkBox, lx, ly, maxZ, st);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean p = (lz == minZ || lz == maxZ || lz == 10);
                BlockState st = (!p && win) ? Blocks.STAINED_GLASS.blue().defaultBlockState() : Blocks.CONCRETE.lightGray().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, st);
                setBlock(level, chunkBox, maxX, ly, lz, st);
            }
        }
        fillBox(level, chunkBox, -12, 20, 8, -9, 20, 12, Blocks.STAINED_GLASS.blue().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 21, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());

        for (int baseY : new int[]{1, 6, 11, 16}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, -10, baseY + 3, 10, Blocks.SEA_LANTERN.defaultBlockState());
        }

        // Flush Doors
        placeDoor(level, chunkBox, -10, 1, minZ, Direction.SOUTH);
        placeDoor(level, chunkBox, maxX, 1, 10, Direction.WEST);

        // Lobby Furniture against South wall + City Hall Copper WAP relay for full-village Copper mesh coverage
        setBlock(level, chunkBox, -13, 1, 16, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -12, 1, 16, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -11, 1, 16, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -12, 2, 16, Blocks.LANTERN.defaultBlockState());
        setBlock(level, chunkBox, -11, 2, 16, Blocks.POTTED_BLUE_ORCHID.defaultBlockState());
        setBlock(level, chunkBox, -5, 1, 4, ModBlocks.WIRELESS_ACCESS_POINT.defaultBlockState()
                .setValue(WirelessAccessPointBlock.FACING, Direction.WEST));
        setBlock(level, chunkBox, -6, 1, 15, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
        setBlock(level, chunkBox, -7, 1, 15, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));

        // Organized Office Floors 1 & 2 (Workstations against walls + Glass dividers + Decor + Villagers working!)
        for (int baseY : new int[]{6, 11}) {
            for (int lz : new int[]{5, 11}) {
                setBlock(level, chunkBox, -5, baseY, lz, topSlab(Blocks.DARK_OAK_SLAB));
                setBlock(level, chunkBox, -5, baseY + 1, lz, Blocks.CONCRETE.black().defaultBlockState());
                setBlock(level, chunkBox, -6, baseY, lz, topSlab(Blocks.DARK_OAK_SLAB));
                setBlock(level, chunkBox, -6, baseY + 1, lz, Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
                setBlock(level, chunkBox, -6, baseY, lz + 1, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
                setBlock(level, chunkBox, -5, baseY, lz + 2, Blocks.STAINED_GLASS_PANE.lightBlue().defaultBlockState());
            }
            // West wall library + Loot & Water Cooler
            setBlock(level, chunkBox, -16, baseY, 4, Blocks.BOOKSHELF.defaultBlockState());
            setBlock(level, chunkBox, -16, baseY + 1, 4, Blocks.POTTED_FERN.defaultBlockState());
            setBlock(level, chunkBox, -5, baseY, 16, Blocks.IRON_BLOCK.defaultBlockState());
            setBlock(level, chunkBox, -5, baseY + 1, 16, Blocks.STAINED_GLASS.lightBlue().defaultBlockState());
            placeLootChest(level, chunkBox, random, -6, baseY, 16, Direction.NORTH, LOOT_OFFICE);
            placeLootBarrel(level, chunkBox, random, -8, baseY, 16, Direction.NORTH, LOOT_OFFICE);
            placeRoomCamera(level, chunkBox, -5, baseY + 3, 16, Direction.WEST);
        }

        // Real Villager Workstations in City Hall Floors 1 & 2
        setBlock(level, chunkBox, -12, 6, 4, Blocks.LECTERN.defaultBlockState());
        setBlock(level, chunkBox, -12, 11, 4, Blocks.CARTOGRAPHY_TABLE.defaultBlockState());
        setBlock(level, chunkBox, -9, 11, 4, Blocks.BREWING_STAND.defaultBlockState());

        // Mayor's Top-Floor Executive Suite (ly=16..19 under sealed roof 20)
        for (int lz = 8; lz <= 14; lz++) {
            setBlock(level, chunkBox, -10, 16, lz, Blocks.CARPET.red().defaultBlockState());
        }
        setBlock(level, chunkBox, -10, 16, 15, Blocks.LAPIS_BLOCK.defaultBlockState());
        setBlock(level, chunkBox, -11, 16, 15, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -9, 16, 15, topSlab(Blocks.DARK_OAK_SLAB));
        setBlock(level, chunkBox, -11, 17, 15, Blocks.LANTERN.defaultBlockState());
        setBlock(level, chunkBox, -9, 17, 15, Blocks.POTTED_DANDELION.defaultBlockState());
        setBlock(level, chunkBox, -12, 16, 16, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -8, 16, 16, Blocks.BOOKSHELF.defaultBlockState());
        setBlock(level, chunkBox, -10, 16, 16, Blocks.BOOKSHELF.defaultBlockState());
        placeLootChest(level, chunkBox, random, -5, 16, 15, Direction.WEST, LOOT_OFFICE);
        placeRoomCamera(level, chunkBox, -5, 19, 16, Direction.WEST);
        placeRoomCamera(level, chunkBox, -5, 4, 16, Direction.WEST);

        // Stairwell ascending all 4 City Hall floors unobstructed
        buildStairwell(level, chunkBox, -16, 10, Direction.SOUTH, 1, 3, 20);

        spawnVillager(level, chunkBox, -10, 16, 14, ModVillagers.getMayorHolder());
        spawnVillager(level, chunkBox, -11, 6, 5, professionHolder(VillagerProfession.LIBRARIAN));
        spawnVillager(level, chunkBox, -11, 11, 5, professionHolder(VillagerProfession.CARTOGRAPHER));
        spawnVillager(level, chunkBox, -9, 11, 6, professionHolder(VillagerProfession.CLERIC));
    }

    private void buildCorporateOfficesTower(WorldGenLevel level, BoundingBox chunkBox, RandomSource random) {
        // SW Outer: lx -30..-18, lz 3..17 (13x15), floors 0, 5, 10, sealed roof at 15, parapet 16 (16 tall!)
        int minX = -30, maxX = -18, minZ = 3, maxZ = 17;
        fillBox(level, chunkBox, minX, 0, minZ, maxX, 0, maxZ, Blocks.POLISHED_ANDESITE.defaultBlockState());
        for (int fy : new int[]{5, 10, 15}) {
            fillBox(level, chunkBox, minX, fy, minZ, maxX, fy, maxZ, Blocks.SMOOTH_QUARTZ.defaultBlockState());
        }
        for (int ly = 1; ly <= 14; ly++) {
            if (ly == 5 || ly == 10) continue;
            boolean win = (ly % 5 == 2 || ly % 5 == 3);
            for (int lx = minX; lx <= maxX; lx++) {
                boolean p = (lx == minX || lx == maxX || lx == -24);
                BlockState st = (!p && win) ? Blocks.STAINED_GLASS.lightBlue().defaultBlockState() : Blocks.CONCRETE.gray().defaultBlockState();
                setBlock(level, chunkBox, lx, ly, minZ, st);
                setBlock(level, chunkBox, lx, ly, maxZ, st);
            }
            for (int lz = minZ; lz <= maxZ; lz++) {
                boolean p = (lz == minZ || lz == maxZ || lz == 10);
                BlockState st = (!p && win) ? Blocks.STAINED_GLASS.lightBlue().defaultBlockState() : Blocks.CONCRETE.gray().defaultBlockState();
                setBlock(level, chunkBox, minX, ly, lz, st);
                setBlock(level, chunkBox, maxX, ly, lz, st);
            }
        }
        fillBox(level, chunkBox, -26, 15, 8, -22, 15, 12, Blocks.STAINED_GLASS.lightBlue().defaultBlockState());
        buildRoofParapetAndHvac(level, chunkBox, minX, maxX, minZ, maxZ, 16, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());

        for (int baseY : new int[]{1, 6, 11}) {
            fillBox(level, chunkBox, minX + 1, baseY, minZ + 1, maxX - 1, baseY + 3, maxZ - 1, Blocks.AIR.defaultBlockState());
            setBlock(level, chunkBox, -24, baseY + 3, 10, Blocks.SEA_LANTERN.defaultBlockState());

            // Organized Wall Desks & Filing
            setBlock(level, chunkBox, -19, baseY, 5, topSlab(Blocks.DARK_OAK_SLAB));
            setBlock(level, chunkBox, -19, baseY + 1, 5, Blocks.CONCRETE.black().defaultBlockState());
            setBlock(level, chunkBox, -20, baseY, 5, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
            setBlock(level, chunkBox, -19, baseY, 15, Blocks.BOOKSHELF.defaultBlockState());
            setBlock(level, chunkBox, -19, baseY + 1, 15, Blocks.POTTED_OAK_SAPLING.defaultBlockState());
            placeLootChest(level, chunkBox, random, -20, baseY, 16, Direction.NORTH, LOOT_OFFICE);
            placeRoomCamera(level, chunkBox, -19, baseY + 3, 16, Direction.WEST);
        }

        // Door on North wall onto lz=2 sidewalk (no carpets nearby!)
        placeDoor(level, chunkBox, -24, 1, minZ, Direction.SOUTH);

        // Real Guild Workstations across floors 0, 1, 2 so villagers actively work inside Offices
        setBlock(level, chunkBox, -25, 1, 16, Blocks.STONECUTTER.defaultBlockState());
        setBlock(level, chunkBox, -23, 1, 16, Blocks.LOOM.defaultBlockState());
        setBlock(level, chunkBox, -25, 6, 16, Blocks.SMITHING_TABLE.defaultBlockState());
        setBlock(level, chunkBox, -23, 6, 16, Blocks.GRINDSTONE.defaultBlockState());
        setBlock(level, chunkBox, -25, 11, 16, Blocks.LECTERN.defaultBlockState());

        buildStairwell(level, chunkBox, -29, 10, Direction.SOUTH, 1, 2, 15);

        spawnVillager(level, chunkBox, -25, 1, 14, professionHolder(VillagerProfession.MASON));
        spawnVillager(level, chunkBox, -23, 1, 14, professionHolder(VillagerProfession.SHEPHERD));
        spawnVillager(level, chunkBox, -25, 6, 14, professionHolder(VillagerProfession.TOOLSMITH));
        spawnVillager(level, chunkBox, -23, 6, 14, professionHolder(VillagerProfession.WEAPONSMITH));
        spawnVillager(level, chunkBox, -25, 11, 14, professionHolder(VillagerProfession.LIBRARIAN));
    }

    private void buildSecurityPostsAndPatrols(WorldGenLevel level, BoundingBox chunkBox) {
        // 4 Night-Activated Daylight-Sensor Camera Lampposts (placed strictly at open sidewalk corners, NEVER blocking doors)
        buildNightCameraLamppost(level, chunkBox, 2, -3, Direction.WEST);    // NE Plaza
        buildNightCameraLamppost(level, chunkBox, -3, -3, Direction.NORTH);  // NW Plaza
        buildNightCameraLamppost(level, chunkBox, -3, 2, Direction.SOUTH);   // SW Plaza
        buildNightCameraLamppost(level, chunkBox, 18, -3, Direction.SOUTH);  // East Boulevard (well clear of Farm door at lx=24!)

        // 3 Iron Golems patrolling the clean 4-block roads (no flower pots!)
        spawnIronGolem(level, chunkBox, 0, 1, 0);
        spawnIronGolem(level, chunkBox, -1, 1, -10);
        spawnIronGolem(level, chunkBox, -1, 1, 10);
    }

    private void buildNightCameraLamppost(WorldGenLevel level, BoundingBox chunkBox, int lx, int lz, Direction camFacing) {
        for (int ly = 1; ly <= 3; ly++) {
            setBlock(level, chunkBox, lx, ly, lz, Blocks.CONCRETE.lightGray().defaultBlockState());
        }
        // Redstone Lamp at ly=4 directly powered at night by inverted Daylight Detector on top at ly=5!
        setBlock(level, chunkBox, lx, 4, lz, Blocks.REDSTONE_LAMP.defaultBlockState());
        setBlock(level, chunkBox, lx, 5, lz, Blocks.DAYLIGHT_DETECTOR.defaultBlockState()
                .setValue(DaylightDetectorBlock.INVERTED, true));
        // Road-facing wall Security Camera mounted cleanly on post side at ly=3
        int cx = lx + camFacing.getStepX();
        int cz = lz + camFacing.getStepZ();
        setBlock(level, chunkBox, cx, 3, cz, ModBlocks.SECURITY_CAMERA.defaultBlockState()
                .setValue(SecurityCameraBlock.FACE, AttachFace.WALL)
                .setValue(SecurityCameraBlock.FACING, camFacing));
    }

    private void placeRoomCamera(WorldGenLevel level, BoundingBox chunkBox, int lx, int ly, int lz, Direction facing) {
        setBlock(level, chunkBox, lx, ly, lz, ModBlocks.SECURITY_CAMERA.defaultBlockState()
                .setValue(SecurityCameraBlock.FACE, AttachFace.WALL)
                .setValue(SecurityCameraBlock.FACING, facing));
    }

    private void placeTowerEntrance(
            WorldGenLevel level, BoundingBox chunkBox,
            int minX, int maxX, int minZ, int maxZ, Direction doorFacing
    ) {
        int midX = (minX + maxX) / 2;
        int midZ = (minZ + maxZ) / 2;
        switch (doorFacing) {
            case EAST -> placeDoor(level, chunkBox, minX, 1, midZ, Direction.EAST);
            case WEST -> placeDoor(level, chunkBox, maxX, 1, midZ, Direction.WEST);
            case SOUTH -> placeDoor(level, chunkBox, midX, 1, minZ, Direction.SOUTH);
            case NORTH -> placeDoor(level, chunkBox, midX, 1, maxZ, Direction.NORTH);
            default -> {}
        }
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
        setBlock(level, chunkBox, minX + 3, parapetY, minZ + 3, Blocks.IRON_BLOCK.defaultBlockState());
        setBlock(level, chunkBox, minX + 4, parapetY, minZ + 3, Blocks.IRON_BARS.defaultBlockState());
        setBlock(level, chunkBox, minX + 3, parapetY + 1, minZ + 3, Blocks.IRON_TRAPDOOR.defaultBlockState());
    }

    private void buildStairwell(
            WorldGenLevel level, BoundingBox chunkBox,
            int sx, int sz, Direction dir, int startBaseY, int numFlights, int sealedRoofY
    ) {
        for (int f = 0; f < numFlights; f++) {
            int baseY = startBaseY + f * 5;
            for (int step = 0; step < 5; step++) {
                int y = baseY + step;
                int z = sz + step;
                // Carve 4 blocks of clear headroom (capped below sealedRoofY) so players & villagers climb freely
                for (int clearY = y; clearY <= Math.min(sealedRoofY - 1, y + 4); clearY++) {
                    setBlock(level, chunkBox, sx, clearY, z, Blocks.AIR.defaultBlockState());
                }
                setBlock(level, chunkBox, sx, y, z, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING, dir));
            }
            // Clear the landing step-off tile immediately past top stair
            int topSlabY = baseY + 4;
            int landZ = sz + 5;
            for (int clearY = topSlabY + 1; clearY <= Math.min(sealedRoofY - 1, topSlabY + 4); clearY++) {
                setBlock(level, chunkBox, sx, clearY, landZ, Blocks.AIR.defaultBlockState());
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
                origin.getY() - 5,
                origin.getZ() - HALF_RADIUS,
                origin.getX() + HALF_RADIUS,
                origin.getY() + 26,
                origin.getZ() + HALF_RADIUS,
                origin.offset(17, 1, -13),
                origin.offset(-5, 1, 4)
        );
        rec.mayorPos = origin.offset(-10, 16, 14);
        rec.technicianPositions.add(origin.offset(15, 1, -12));
        rec.technicianPositions.add(origin.offset(12, 1, -15));

        // Restricted zone: Datacenter interior
        rec.restrictedZones.add(new ZoneBox(
                "datacenter",
                origin.getX() + 4, origin.getY() + 1, origin.getZ() - 18,
                origin.getX() + 18, origin.getY() + 14, origin.getZ() - 5
        ));

        // Restricted apartment suites ONLY across all 3 Apartment Towers (18 rooms total; lobbies & central hallways public!)
        addApartmentTowerZonesAndCameras(rec, -17, -4, -17, -4, "NW-Inner", Direction.EAST, Direction.WEST);
        addApartmentTowerZonesAndCameras(rec, -30, -18, -17, -4, "NW-Outer", Direction.EAST, Direction.WEST);
        addApartmentTowerZonesAndCameras(rec, 3, 18, 3, 17, "SE-Apts", Direction.EAST, Direction.WEST);

        // Datacenter + Farm + City Hall + Offices interior cameras
        BlockPos camPlaza = origin.offset(2 + Direction.WEST.getStepX(), 3, -3 + Direction.WEST.getStepZ());
        rec.cameras.add(new CameraSetup(camPlaza, "Plaza North Cam", 18.0F));
        rec.cameras.add(new CameraSetup(origin.offset(-3, 3, -4), "Apt Plaza Cam", 18.0F));
        rec.cameras.add(new CameraSetup(origin.offset(-3, 3, 3), "City Hall Plaza Cam", 18.0F));
        rec.cameras.add(new CameraSetup(origin.offset(18, 3, -2), "East Blvd Cam", 18.0F));

        BlockPos dcCam0 = origin.offset(18, 4, -5);
        rec.cameras.add(new CameraSetup(dcCam0, "Datacenter Floor 1", 20.0F));
        rec.cameras.add(new CameraSetup(origin.offset(18, 9, -5), "Datacenter Floor 2", 20.0F));
        rec.cameras.add(new CameraSetup(origin.offset(18, 14, -5), "Datacenter Floor 3", 20.0F));
        BlockPos farmCam = origin.offset(27, 4, -16);
        rec.cameras.add(new CameraSetup(farmCam, "Greenhouse Farm Cam", 22.0F));

        BlockPos cityLobbyCam = origin.offset(-5, 4, 16);
        BlockPos cityF1Cam = origin.offset(-5, 9, 16);
        BlockPos cityF2Cam = origin.offset(-5, 14, 16);
        BlockPos mayorCam = origin.offset(-5, 19, 16);
        rec.cameras.add(new CameraSetup(cityLobbyCam, "City Hall Lobby", 18.0F));
        rec.cameras.add(new CameraSetup(cityF1Cam, "City Hall Floor 1", 18.0F));
        rec.cameras.add(new CameraSetup(cityF2Cam, "City Hall Floor 2", 18.0F));
        rec.cameras.add(new CameraSetup(mayorCam, "Mayor Suite Cam", 18.0F));

        rec.cameras.add(new CameraSetup(origin.offset(-19, 4, 16), "Offices Floor 1", 18.0F));
        rec.cameras.add(new CameraSetup(origin.offset(-19, 9, 16), "Offices Floor 2", 18.0F));
        rec.cameras.add(new CameraSetup(origin.offset(-19, 14, 16), "Offices Floor 3", 18.0F));

        // 8 Datacenter Monitors watching primary Security Cameras
        rec.monitors.add(new MonitorSetup(origin.offset(7, 2, -14), camPlaza, "Plaza North"));
        rec.monitors.add(new MonitorSetup(origin.offset(9, 2, -14), dcCam0, "Datacenter Main"));
        rec.monitors.add(new MonitorSetup(origin.offset(11, 2, -14), farmCam, "Greenhouse Farm"));
        rec.monitors.add(new MonitorSetup(origin.offset(13, 2, -14), mayorCam, "Mayor Suite"));
        rec.monitors.add(new MonitorSetup(origin.offset(7, 2, -7), cityLobbyCam, "City Hall Lobby"));
        rec.monitors.add(new MonitorSetup(origin.offset(9, 2, -7), cityF1Cam, "City Hall Offices"));
        rec.monitors.add(new MonitorSetup(origin.offset(11, 2, -7), origin.offset(-16, 9, -5), "Apt Tower 1"));
        rec.monitors.add(new MonitorSetup(origin.offset(13, 2, -7), origin.offset(4, 9, 16), "Apt Tower 3"));

        // Protected MediaCraft infrastructure
        for (int lz = -16; lz <= -11; lz++) {
            rec.addProtectedMediaBlock(origin.offset(17, 1, lz));
            rec.addProtectedMediaBlock(origin.offset(17, 2, lz));
        }
        for (int lx = 9; lx <= 14; lx++) {
            rec.addProtectedMediaBlock(origin.offset(lx, 1, -17));
            rec.addProtectedMediaBlock(origin.offset(lx, 2, -17));
        }
        for (int lx = 14; lx <= 17; lx++) {
            rec.addProtectedMediaBlock(origin.offset(lx, 3, -17));
        }
        rec.addProtectedMediaBlock(origin.offset(17, 3, -16));
        rec.addProtectedMediaBlock(origin.offset(15, 1, -11));
        rec.addProtectedMediaBlock(origin.offset(-5, 1, 4));
        for (CameraSetup c : rec.cameras) {
            rec.addProtectedMediaBlock(c.pos);
        }
        for (MonitorSetup m : rec.monitors) {
            rec.addProtectedMediaBlock(m.monitorPos);
        }

        AdvancedVillageState.get().registerVillage(rec);
    }

    private void addApartmentTowerZonesAndCameras(
            VillageRecord rec, int minX, int maxX, int minZ, int maxZ,
            String tag, Direction westFacing, Direction eastFacing
    ) {
        int midX = (minX + maxX) / 2;
        int westWallX = midX - 2;
        int eastWallX = midX + 2;
        int westMin = minX + 1;
        int westMax = westWallX - 1;
        int eastMin = eastWallX + 1;
        int eastMax = maxX - 1;
        for (int baseY : new int[]{6, 11, 16}) {
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() + westMin, origin.getY() + baseY, origin.getZ() + minZ + 1,
                    origin.getX() + westMax, origin.getY() + baseY + 3, origin.getZ() + maxZ - 1));
            rec.restrictedZones.add(new ZoneBox("apartment_room",
                    origin.getX() + eastMin, origin.getY() + baseY, origin.getZ() + minZ + 1,
                    origin.getX() + eastMax, origin.getY() + baseY + 3, origin.getZ() + maxZ - 1));
            rec.cameras.add(new CameraSetup(origin.offset(westMin, baseY + 3, maxZ - 1), tag + " W-F" + (baseY / 5), 20.0F));
            rec.cameras.add(new CameraSetup(origin.offset(eastMax, baseY + 3, maxZ - 1), tag + " E-F" + (baseY / 5), 20.0F));
        }
    }

    private static Holder<VillagerProfession> professionHolder(ResourceKey<VillagerProfession> key) {
        return BuiltInRegistries.VILLAGER_PROFESSION.wrapAsHolder(
                BuiltInRegistries.VILLAGER_PROFESSION.getValueOrThrow(key));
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

    private void fillShallowFoundation(WorldGenLevel level, BoundingBox chunkBox, int lx, int lz) {
        for (int dy = 1; dy <= 3; dy++) {
            BlockPos pos = origin.offset(lx, -dy, lz);
            if (!chunkBox.isInside(pos)) {
                continue;
            }
            BlockState existing = level.getBlockState(pos);
            if (existing.isAir() || existing.liquid() || existing.canBeReplaced()) {
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            } else {
                break;
            }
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
                villager.setVillagerData(villager.getVillagerData().withProfession(profession).withLevel(1));
                villager.setVillagerXp(1);
                villager.setVillagerDataFinalized(true);
                villager.refreshBrain(level.getLevel());
            }
            villager.setPersistenceRequired();
            level.addFreshEntityWithPassengers(villager);
        }
    }
}
