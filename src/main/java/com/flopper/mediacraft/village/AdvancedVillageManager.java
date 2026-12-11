package com.flopper.mediacraft.village;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.MonitorMultiblockHelper;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.block.ServerMultiblockHelper;
import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import com.flopper.mediacraft.entity.GoldGolemEntity;
import com.flopper.mediacraft.item.PermitItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.ModNetworking;
import com.flopper.mediacraft.registry.ModItems;
import com.flopper.mediacraft.registry.ModVillagers;
import com.flopper.mediacraft.village.AdvancedVillageState.CameraSetup;
import com.flopper.mediacraft.village.AdvancedVillageState.MonitorSetup;
import com.flopper.mediacraft.village.AdvancedVillageState.VillageRecord;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Coordinates Advanced Village runtime wiring (datacenter copper servers, monitors, and security cameras),
 * Gold Golem surveillance, and legal enforcement (Trespassing, Stealing, Assault, Murder, Vandalism, Illegal Hacking).
 */
public final class AdvancedVillageManager {
    public static final int VANDALISM_BREAK_THRESHOLD = 4;
    public static final int VANDALISM_PLACE_THRESHOLD = 6;
    private static final long VANDALISM_WINDOW_TICKS = 600L;
    private static final double CAMERA_WATCH_RADIUS_SQ = 36.0 * 36.0;
    private static final double GOLEM_SIGHT_RADIUS_SQ = 34.0 * 34.0;

    private static final Map<UUID, VandalismTracker> VANDALISM = new ConcurrentHashMap<>();

    private AdvancedVillageManager() {
    }

    public static void clearRuntimeTrackers() {
        VANDALISM.clear();
    }

    public static void registerEvents() {
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (world instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
                onBlockBroken(sl, sp, pos);
            }
            return true;
        });

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
                BlockPos hitPos = hitResult.getBlockPos();
                BlockState state = sl.getBlockState(hitPos);
                if (!sp.isCreative() && !sp.isSpectator()) {
                    if (state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock) {
                        VillageRecord v = AdvancedVillageState.get().findVillageAt(sl.dimension().identifier(), hitPos);
                        if (v != null) {
                            reportCrimeIfObserved(sl, v, sp, hitPos, "Stealing");
                        }
                    } else if (sp.getItemInHand(hand).getItem() instanceof BlockItem) {
                        BlockPos placePos = hitPos.relative(hitResult.getDirection());
                        onBlockPlacedAttempt(sl, sp, placePos);
                    }
                }
            }
            return InteractionResult.PASS;
        });

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (!(entity.level() instanceof ServerLevel sl) || damageTaken <= 0.0F) {
                return;
            }
            if (!(entity instanceof Villager || entity instanceof IronGolem)) {
                return;
            }
            if (source.getEntity() instanceof ServerPlayer sp && !sp.isCreative() && !sp.isSpectator()) {
                VillageRecord v = AdvancedVillageState.get().findVillageAt(sl.dimension().identifier(), entity.blockPosition());
                if (v != null) {
                    reportCrimeIfObserved(sl, v, sp, entity.blockPosition(), "Assault");
                }
            }
        });

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
            if (!(entity.level() instanceof ServerLevel sl)) {
                return;
            }
            if (!(entity instanceof Villager || entity instanceof IronGolem)) {
                return;
            }
            if (damageSource.getEntity() instanceof ServerPlayer sp && !sp.isCreative() && !sp.isSpectator()) {
                VillageRecord v = AdvancedVillageState.get().findVillageAt(sl.dimension().identifier(), entity.blockPosition());
                if (v != null) {
                    reportCrimeIfObserved(sl, v, sp, entity.blockPosition(), "Murder");
                }
            }
        });
    }

    public static void onPlayerAttemptModifyMediaBlock(ServerPlayer player, BlockPos pos) {
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        VillageRecord village = AdvancedVillageState.get().findVillageAt(level.dimension().identifier(), pos);
        if (village != null && village.isProtectedMediaBlock(pos)) {
            reportCrimeIfObserved(level, village, player, pos, "Illegal Hacking");
        }
    }

    private static void onBlockBroken(ServerLevel level, ServerPlayer player, BlockPos pos) {
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        VillageRecord village = AdvancedVillageState.get().findVillageAt(level.dimension().identifier(), pos);
        if (village == null) {
            return;
        }
        if (village.isProtectedMediaBlock(pos)) {
            reportCrimeIfObserved(level, village, player, pos, "Illegal Hacking");
            return;
        }
        if (PermitItem.hasConstructionPermit(player)) {
            return;
        }
        VandalismTracker tracker = VANDALISM.computeIfAbsent(player.getUUID(), id -> new VandalismTracker());
        long now = level.getGameTime();
        if (tracker.recordBreak(now) >= VANDALISM_BREAK_THRESHOLD) {
            reportCrimeIfObserved(level, village, player, pos, "Vandalism");
        }
    }

    private static void onBlockPlacedAttempt(ServerLevel level, ServerPlayer player, BlockPos pos) {
        VillageRecord village = AdvancedVillageState.get().findVillageAt(level.dimension().identifier(), pos);
        if (village == null || PermitItem.hasConstructionPermit(player)) {
            return;
        }
        VandalismTracker tracker = VANDALISM.computeIfAbsent(player.getUUID(), id -> new VandalismTracker());
        long now = level.getGameTime();
        if (tracker.recordPlace(now) >= VANDALISM_PLACE_THRESHOLD) {
            reportCrimeIfObserved(level, village, player, pos, "Vandalism");
        }
    }

    /**
     * Evaluates Gold Golem direct line of sight & Datacenter monitor surveillance for trespassing.
     */
    public static void tickGoldGolem(ServerLevel level, GoldGolemEntity golem) {
        if ((level.getGameTime() + golem.getId()) % 20L != 0L) {
            return;
        }
        VillageRecord village = resolveVillage(level, golem);
        if (village == null) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (player.isCreative() || player.isSpectator()) {
                continue;
            }
            BlockPos playerPos = player.blockPosition();
            if (!village.contains(playerPos) || PermitItem.hasPremisesPermit(player)) {
                continue;
            }
            if (village.isRestrictedZone(playerPos) && isObservedBySurveillance(level, village, golem, player, playerPos)) {
                golem.alertIronGolems(level, player, "Trespassing");
            }
        }
    }

    /**
     * Completes deferred copper-tier server/monitor/camera/WAP wiring once village chunks are loaded.
     */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) {
            return;
        }
        boolean dirty = false;
        for (VillageRecord village : AdvancedVillageState.get().getVillages()) {
            ResourceKey<Level> dimKey = ResourceKey.create(Registries.DIMENSION, village.dimension);
            ServerLevel level = server.getLevel(dimKey);
            if (level == null) {
                continue;
            }
            if (!village.serverWired && level.isLoaded(village.serverPos)) {
                if (level.getBlockEntity(village.serverPos) instanceof ServerBlockEntity sbe) {
                    ServerMultiblockHelper.recalculateNetworkAround(level, village.serverPos);
                    ServerBlockEntity ctrl = level.getBlockEntity(sbe.getControllerPos()) instanceof ServerBlockEntity c ? c : sbe;
                    ctrl.setNetworkModule(new ItemStack(ModItems.INTERNET_MODULE_COPPER), unused -> {});
                    ctrl.setVideoModule(new ItemStack(ModItems.VIDEO_MODULE_COPPER));
                    ctrl.setAudioModule(new ItemStack(ModItems.AUDIO_MODULE_COPPER));
                    ctrl.setHardDriveModule(new ItemStack(ModItems.HARD_DRIVE_COPPER));
                    ctrl.renameServer("Village Datacenter");
                    ctrl.setPowered(true);
                    ctrl.pushToServerRegistry();
                    village.datacenterServerId = ctrl.getServerId();
                    village.serverWired = true;
                    dirty = true;
                }
            }
            if (!village.wapWired && village.wapPos != null && village.datacenterServerId != null && level.isLoaded(village.wapPos)) {
                if (level.getBlockEntity(village.wapPos) instanceof WirelessAccessPointBlockEntity wap) {
                    wap.setInsertedInternetModule(new ItemStack(ModItems.INTERNET_MODULE_COPPER));
                    wap.pushToServerRegistry();
                    village.wapWired = true;
                    dirty = true;
                }
            }
            if (village.datacenterServerId != null) {
                MediaNetworkState netState = MediaNetworkState.getServerState();
                for (CameraSetup cam : village.cameras) {
                    if (!cam.wired && level.isLoaded(cam.pos)) {
                        if (level.getBlockEntity(cam.pos) instanceof SecurityCameraBlockEntity cbe) {
                            var res = netState.connectDevice(
                                    village.datacenterServerId,
                                    cbe.getDeviceId(),
                                    cam.name,
                                    "Security Camera",
                                    "Village",
                                    cam.pos,
                                    village.dimension.toString(),
                                    ""
                            );
                            if (res.ok() || village.wapWired) {
                                cbe.updateSettings(cam.name, 0.0F, cam.pitch, true, true, 0.7F, 45.0F, 1.0F, false, false);
                                cbe.setLinkedServerId(Optional.of(village.datacenterServerId));
                                cbe.pushToServerRegistry();
                                cam.wired = true;
                                dirty = true;
                            }
                        }
                    }
                }
                for (MonitorSetup mon : village.monitors) {
                    if (!mon.wired && level.isLoaded(mon.monitorPos) && level.isLoaded(mon.cameraPos)) {
                        if (level.getBlockEntity(mon.monitorPos) instanceof MonitorBlockEntity mbe) {
                            MonitorMultiblockHelper.recalculateAround(level, mon.monitorPos, mbe.getFacing());
                            MonitorBlockEntity ctrl = level.getBlockEntity(mbe.getControllerPos()) instanceof MonitorBlockEntity c ? c : mbe;
                            ctrl.setInsertedInternetModule(new ItemStack(ModItems.INTERNET_MODULE_COPPER));
                            ctrl.renameMonitor(mon.label);
                            ctrl.setLinkedServerId(Optional.of(village.datacenterServerId));
                            netState.connectDevice(
                                    village.datacenterServerId,
                                    ctrl.getDeviceId(),
                                    mon.label,
                                    "Monitor",
                                    "Village",
                                    mon.monitorPos,
                                    village.dimension.toString(),
                                    ""
                            );
                            ctrl.setLinkedCamera(Optional.of(mon.cameraPos), Optional.of(village.dimension));
                            ctrl.pushToServerRegistry();
                            mon.wired = true;
                            dirty = true;
                        }
                    }
                }
            }
            if (!village.mayorVerified && village.mayorPos != null && level.isLoaded(village.mayorPos)) {
                ensureProfessionVillagerPresent(level, village.mayorPos, ModVillagers.getMayorHolder());
                village.mayorVerified = true;
                dirty = true;
            }
            if (!village.techniciansVerified && !village.technicianPositions.isEmpty()) {
                boolean allLoaded = true;
                for (BlockPos tp : village.technicianPositions) {
                    if (!level.isLoaded(tp)) {
                        allLoaded = false;
                        break;
                    }
                }
                if (allLoaded) {
                    for (BlockPos tp : village.technicianPositions) {
                        ensureProfessionVillagerPresent(level, tp, ModVillagers.getTechnicianHolder());
                    }
                    village.techniciansVerified = true;
                    dirty = true;
                }
            }
        }
        if (dirty) {
            AdvancedVillageState.get().saveToDisk();
            ModNetworking.scheduleNetworkDirectorySync();
        }
    }

    private static void ensureProfessionVillagerPresent(
            ServerLevel level, BlockPos pos, Holder<VillagerProfession> profession
    ) {
        AABB checkBox = new AABB(pos).inflate(16.0, 6.0, 16.0);
        boolean found = level.getEntitiesOfClass(Villager.class, checkBox).stream()
                .anyMatch(v -> v.getVillagerData().profession().equals(profession));
        if (found) {
            return;
        }
        Villager v = EntityTypes.VILLAGER.create(level, EntitySpawnReason.STRUCTURE);
        if (v != null) {
            v.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            v.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.STRUCTURE, null);
            v.setVillagerData(v.getVillagerData().withProfession(profession).withLevel(1));
            v.setVillagerXp(1);
            v.setVillagerDataFinalized(true);
            v.setPersistenceRequired();
            v.refreshBrain(level);
            level.addFreshEntity(v);
        }
    }

    @Nullable
    private static VillageRecord resolveVillage(ServerLevel level, GoldGolemEntity golem) {
        VillageRecord cached = AdvancedVillageState.get().getVillage(golem.getCachedVillageId());
        if (cached != null) {
            return cached;
        }
        VillageRecord found = AdvancedVillageState.get().findNearestVillage(
                level.dimension().identifier(), golem.blockPosition(), 96 * 96);
        if (found != null) {
            golem.setCachedVillageId(found.villageId);
        }
        return found;
    }

    private static void reportCrimeIfObserved(
            ServerLevel level,
            VillageRecord village,
            ServerPlayer player,
            BlockPos crimePos,
            String crimeName
    ) {
        AABB search = new AABB(
                village.minX - 16, village.minY - 8, village.minZ - 16,
                village.maxX + 16, village.maxY + 8, village.maxZ + 16
        );
        List<GoldGolemEntity> golems = level.getEntitiesOfClass(GoldGolemEntity.class, search);
        for (GoldGolemEntity golem : golems) {
            if (!golem.isAlive()) {
                continue;
            }
            if (isObservedBySurveillance(level, village, golem, player, crimePos)) {
                golem.alertIronGolems(level, player, crimeName);
                return;
            }
        }
    }

    private static boolean isObservedBySurveillance(
            ServerLevel level,
            VillageRecord village,
            GoldGolemEntity golem,
            Player player,
            BlockPos eventPos
    ) {
        if (golem.distanceToSqr(player) <= GOLEM_SIGHT_RADIUS_SQ && golem.hasLineOfSight(player)) {
            return true;
        }
        // If at least one monitor is watching and any active village security camera covers the event location
        boolean hasActiveMonitor = village.monitors.stream()
                .anyMatch(m -> level.isLoaded(m.monitorPos) && level.getBlockEntity(m.monitorPos) instanceof MonitorBlockEntity);
        if (!hasActiveMonitor) {
            return false;
        }
        for (CameraSetup cam : village.cameras) {
            if (cam.pos.distSqr(eventPos) <= CAMERA_WATCH_RADIUS_SQ) {
                return true;
            }
        }
        return false;
    }

    /**
     * Pure-logic threshold evaluation helper reusable by unit tests without requiring a Minecraft world.
     */
    public static boolean evaluateVandalismThreshold(int breaksInWindow, int placesInWindow, boolean hasConstructionPermit) {
        if (hasConstructionPermit) {
            return false;
        }
        return breaksInWindow >= VANDALISM_BREAK_THRESHOLD || placesInWindow >= VANDALISM_PLACE_THRESHOLD;
    }

    private static final class VandalismTracker {
        private long windowStartTick = -1L;
        private int breaks;
        private int places;

        int recordBreak(long tick) {
            resetIfExpired(tick);
            breaks++;
            return breaks;
        }

        int recordPlace(long tick) {
            resetIfExpired(tick);
            places++;
            return places;
        }

        private void resetIfExpired(long tick) {
            if (windowStartTick < 0L || tick - windowStartTick > VANDALISM_WINDOW_TICKS) {
                windowStartTick = tick;
                breaks = 0;
                places = 0;
            }
        }
    }
}
