package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.MediaNetworkState.ServerVideoEntry;
import com.flopper.mediacraft.village.AdvancedVillageManager;
import com.flopper.mediacraft.village.AdvancedVillageState.VillageRecord;
import com.flopper.mediacraft.village.AdvancedVillageState.ZoneBox;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AdvancedVillageAndStorageTest {
    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void hardDriveTiersCalculateClusterCapacitiesAccurately() {
        assertEquals(5 * 60_000L, HardDriveTier.COPPER.getMaxDurationMs(1));
        assertEquals(7 * 60_000L, HardDriveTier.COPPER.getMaxDurationMs(3));

        assertEquals(10 * 60_000L, HardDriveTier.IRON.getMaxDurationMs(1));
        assertEquals(14 * 60_000L, HardDriveTier.IRON.getMaxDurationMs(3));

        assertEquals(20 * 60_000L, HardDriveTier.GOLD.getMaxDurationMs(1));
        assertEquals(30 * 60_000L, HardDriveTier.GOLD.getMaxDurationMs(3));

        assertEquals(80 * 60_000L, HardDriveTier.DIAMOND.getMaxDurationMs(1));
        assertEquals(120 * 60_000L, HardDriveTier.DIAMOND.getMaxDurationMs(3));

        assertEquals(160 * 60_000L, HardDriveTier.NETHERITE.getMaxDurationMs(1));
        assertEquals(270 * 60_000L, HardDriveTier.NETHERITE.getMaxDurationMs(3));
    }

    @Test
    void serverHardDriveEnforcesPermanentStorageAutoDeleteAndExplicitDeletion(@TempDir Path tempDir) {
        MediaNetworkState net = new MediaNetworkState();
        net.loadForWorld(tempDir);

        UUID srvId = UUID.randomUUID();
        net.registerOrUpdateServer(
                srvId, new BlockPos(10, 64, 10), OVERWORLD,
                "CloudNode", InternetQualityTier.COPPER, true, true,
                1, "1x1", true, "secret", HardDriveTier.COPPER, false
        );

        UUID v1 = UUID.randomUUID();
        UUID v2 = UUID.randomUUID();
        UUID v3 = UUID.randomUUID();

        // Copper Hard Drive = 5 minutes max (300,000 ms)
        assertTrue(net.addVideoToServer(srvId, new ServerVideoEntry(v1, "First Clip", "Alice", 180_000L, VideoQualityTier.COPPER, AudioQualityTier.COPPER, 100L)).ok());
        assertTrue(net.addVideoToServer(srvId, new ServerVideoEntry(v2, "Second Clip", "Bob", 120_000L, VideoQualityTier.COPPER, AudioQualityTier.COPPER, 200L)).ok());

        // Full (300s / 300s) and autoDeleteOldest == false -> upload rejected!
        var rejected = net.addVideoToServer(srvId, new ServerVideoEntry(v3, "Third Clip", "Alice", 60_000L, VideoQualityTier.COPPER, AudioQualityTier.COPPER, 300L));
        assertFalse(rejected.ok());
        assertEquals(2, net.getServer(srvId).storedVideos.size());

        // Enable autoDeleteOldest -> uploading evicts First Clip cleanly
        net.registerOrUpdateServer(
                srvId, new BlockPos(10, 64, 10), OVERWORLD,
                "CloudNode", InternetQualityTier.COPPER, true, true,
                1, "1x1", true, "secret", HardDriveTier.COPPER, true
        );
        var accepted = net.addVideoToServer(srvId, new ServerVideoEntry(v3, "Third Clip", "Alice", 60_000L, VideoQualityTier.COPPER, AudioQualityTier.COPPER, 300L));
        assertTrue(accepted.ok());
        assertEquals(2, net.getServer(srvId).storedVideos.size());
        assertEquals(v2, net.getServer(srvId).storedVideos.get(0).mediaId);
        assertEquals(v3, net.getServer(srvId).storedVideos.get(1).mediaId);

        // Reload from disk -> server videos stay permanently saved
        MediaNetworkState reloaded = new MediaNetworkState();
        reloaded.loadForWorld(tempDir);
        assertEquals(2, reloaded.getServer(srvId).storedVideos.size());

        // Explicit deletion removes video cleanly
        assertTrue(reloaded.deleteServerVideo(srvId, v2).ok());
        assertEquals(1, reloaded.getServer(srvId).storedVideos.size());
        assertEquals(v3, reloaded.getServer(srvId).storedVideos.get(0).mediaId);
    }

    @Test
    void advancedVillageRestrictedZonesAndVandalismRulesBehaveAsSpecified() {
        VillageRecord rec = new VillageRecord(
                UUID.randomUUID(),
                Identifier.parse(OVERWORLD),
                -40, 56, -40, 40, 96, 40,
                new BlockPos(20, 65, -15),
                new BlockPos(16, 65, -15)
        );
        rec.restrictedZones.add(new ZoneBox("datacenter", 7, 65, -23, 23, 82, -7));
        rec.restrictedZones.add(new ZoneBox("apartment_room", -25, 70, -25, -21, 73, -19));
        BlockPos guardedServerPos = new BlockPos(20, 65, -15);
        rec.addProtectedMediaBlock(guardedServerPos);

        // Streets, plaza, and apartment hallways are public (NOT trespassing)
        assertTrue(rec.contains(new BlockPos(0, 65, 0)));
        assertFalse(rec.isRestrictedZone(new BlockPos(0, 65, 0)));
        assertFalse(rec.isRestrictedZone(new BlockPos(-17, 70, -18))); // Hallway

        // Inside datacenter and inside apartment room ARE trespassing zones
        assertTrue(rec.isRestrictedZone(new BlockPos(15, 66, -15)));
        assertTrue(rec.isRestrictedZone(new BlockPos(-23, 71, -22)));

        // Protected media block tracking
        assertTrue(rec.isProtectedMediaBlock(guardedServerPos));
        assertFalse(rec.isProtectedMediaBlock(new BlockPos(0, 65, 0)));

        // Vandalism thresholds & Construction Permit bypass
        assertFalse(AdvancedVillageManager.evaluateVandalismThreshold(3, 5, false));
        assertTrue(AdvancedVillageManager.evaluateVandalismThreshold(4, 0, false));
        assertTrue(AdvancedVillageManager.evaluateVandalismThreshold(0, 6, false));
        assertFalse(AdvancedVillageManager.evaluateVandalismThreshold(10, 20, true));
    }

    @Test
    void villageCamerasAndMonitorsCountTowardDatacenterCopperClusterLimit(@TempDir Path tempDir) {
        MediaNetworkState net = new MediaNetworkState();
        net.loadForWorld(tempDir);

        UUID srvId = UUID.randomUUID();
        // 24 linked Copper Servers => base 3 + 2 * 23 = 49 device capacity
        net.registerOrUpdateServer(
                srvId, new BlockPos(17, 65, -13), OVERWORLD, "Village Datacenter",
                InternetQualityTier.COPPER, true, true, 24, "6x2", true, "", HardDriveTier.COPPER, false
        );
        assertEquals(49, net.getServer(srvId).maxDevices());

        // 33 Security Cameras + 8 Monitors = 41 village devices counted toward server limit
        for (int i = 0; i < 41; i++) {
            assertTrue(net.connectDevice(
                    srvId, UUID.randomUUID(), "VillageDev-" + i,
                    i < 33 ? "Security Camera" : "Monitor",
                    "Village", new BlockPos(i, 66, 0), OVERWORLD, ""
            ).ok());
        }
        assertEquals(41, net.getServer(srvId).connectedDevices.size());

        // Remaining 8 player slots work within Copper range, and the 50th connection is blocked at capacity
        BlockPos nearServer = new BlockPos(17, 66, -10);
        for (int i = 0; i < 8; i++) {
            assertTrue(net.connectDevice(
                    srvId, UUID.randomUUID(), "PlayerCam-" + i, "Video Camera", "p1", nearServer, OVERWORLD, ""
            ).ok());
        }
        assertFalse(net.connectDevice(
                srvId, UUID.randomUUID(), "OverflowDev", "Video Camera", "p1", nearServer, OVERWORLD, ""
        ).ok());
    }
}
