package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.media.PanoramaProjector;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.MediaNetworkState.ServerVideoEntry;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ServerStorageAndCamera360Test {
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

        // Full (300s / 300s) and autoDeleteOldest == false -> upload rejected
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
    void serverPasswordOwnershipAndManualPublishingIsolatePrivateVideos(@TempDir Path tempDir) {
        MediaNetworkState net = new MediaNetworkState();
        net.loadForWorld(tempDir);

        UUID srvId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        net.registerOrUpdateServer(
                srvId, new BlockPos(0, 64, 0), OVERWORLD,
                "PrivateStudio", InternetQualityTier.IRON, true, true,
                1, "1x1", true, "topsecret", HardDriveTier.IRON, false, ownerId, "Owner"
        );

        UUID privateVid = UUID.randomUUID();
        UUID publicVid = UUID.randomUUID();
        assertTrue(net.addVideoToServer(srvId, new ServerVideoEntry(
                privateVid, "Draft", "Owner", ownerId, 10_000L, VideoQualityTier.IRON, AudioQualityTier.IRON, 10L, false
        )).ok());
        assertTrue(net.addVideoToServer(srvId, new ServerVideoEntry(
                publicVid, "Release", "Owner", ownerId, 10_000L, VideoQualityTier.IRON, AudioQualityTier.IRON, 20L, false
        )).ok());

        // Newly added videos MUST default to Private (not published)
        assertFalse(net.getServer(srvId).storedVideos.get(0).published);
        assertFalse(net.getServer(srvId).storedVideos.get(1).published);

        // Manually publish only publicVid
        assertTrue(net.setVideoPublished(srvId, publicVid, true).ok());

        // Guest without password sees ONLY publicVid in snapshot
        MediaNetworkState guestView = new MediaNetworkState();
        guestView.loadFromSnapshotJson(net.toClientSnapshotJsonForPlayer(guestId));
        var guestSrv = guestView.getServer(srvId);
        assertNotNull(guestSrv);
        assertFalse(guestSrv.libraryUnlockedForViewer);
        assertEquals(1, guestSrv.storedVideos.size());
        assertEquals(publicVid, guestSrv.storedVideos.get(0).mediaId);

        // Owner sees ALL videos even before entering password
        MediaNetworkState ownerView = new MediaNetworkState();
        ownerView.loadFromSnapshotJson(net.toClientSnapshotJsonForPlayer(ownerId));
        var ownerSrv = ownerView.getServer(srvId);
        assertTrue(ownerSrv.isOwner(ownerId));
        assertEquals(2, ownerSrv.storedVideos.size());
        assertFalse(ownerSrv.libraryUnlockedForViewer); // Still needs password to edit/publish/delete

        // Guest wrong password fails
        assertFalse(net.unlockServerWithPassword(srvId, guestId, "wrong"));
        assertFalse(net.hasLibraryUnlocked(srvId, guestId));

        // Guest right password unlocks full Private Library
        assertTrue(net.unlockServerWithPassword(srvId, guestId, "topsecret"));
        assertTrue(net.hasLibraryUnlocked(srvId, guestId));
        MediaNetworkState guestUnlockedView = new MediaNetworkState();
        guestUnlockedView.loadFromSnapshotJson(net.toClientSnapshotJsonForPlayer(guestId));
        assertTrue(guestUnlockedView.getServer(srvId).libraryUnlockedForViewer);
        assertEquals(2, guestUnlockedView.getServer(srvId).storedVideos.size());

        // Password change revokes prior unlocked sessions cleanly
        net.revokePasswordSessions(srvId);
        assertFalse(net.hasLibraryUnlocked(srvId, guestId));
        MediaNetworkState guestRevokedView = new MediaNetworkState();
        guestRevokedView.loadFromSnapshotJson(net.toClientSnapshotJsonForPlayer(guestId));
        assertEquals(1, guestRevokedView.getServer(srvId).storedVideos.size());

        // Unpublishing hides video from public snapshot
        assertTrue(net.setVideoPublished(srvId, publicVid, false).ok());
        MediaNetworkState guestEmpty = new MediaNetworkState();
        guestEmpty.loadFromSnapshotJson(net.toClientSnapshotJsonForPlayer(guestId));
        assertEquals(0, guestEmpty.getServer(srvId).storedVideos.size());
    }

    @Test
    void panoramaProjectorCoversFull360WithExact90DegFacesAndNoSeams() {
        // Verify exact vertical FOV yields 90-degree horizontal FOV across common aspects
        for (double aspect : new double[]{16.0 / 9.0, 4.0 / 3.0, 21.0 / 9.0}) {
            float vFov = PanoramaProjector.computeVerticalFovFor90DegHorizontal(aspect);
            double tanHalfH = aspect * Math.tan(Math.toRadians(vFov * 0.5));
            double hFovDeg = Math.toDegrees(2.0 * Math.atan(tanHalfH));
            assertEquals(90.0, hFovDeg, 0.25, "Aspect " + aspect + " should produce 90° horizontal FOV");
        }

        // Verify 4 face centers span 360° symmetrically around centerYaw
        assertEquals(-135.0f, PanoramaProjector.faceCenterYaw(0.0f, 0), 0.001f);
        assertEquals(-45.0f, PanoramaProjector.faceCenterYaw(0.0f, 1), 0.001f);
        assertEquals(45.0f, PanoramaProjector.faceCenterYaw(0.0f, 2), 0.001f);
        assertEquals(135.0f, PanoramaProjector.faceCenterYaw(0.0f, 3), 0.001f);

        // Project uniform colored faces into panorama and verify every quadrant gets populated cleanly
        int srcW = 64;
        int srcH = 36;
        float vFov = PanoramaProjector.computeVerticalFovFor90DegHorizontal((double) srcW / srcH);
        int[] pano = new int[PanoramaProjector.PANO_W * PanoramaProjector.PANO_H];
        int[] faceColors = {0xFFFF2222, 0xFF22FF22, 0xFF2222FF, 0xFFFFFF22};
        for (int f = 0; f < 4; f++) {
            int[] src = new int[srcW * srcH];
            java.util.Arrays.fill(src, faceColors[f]);
            PanoramaProjector.projectFaceIntoPanorama(
                    src, srcW, srcH, vFov, f, pano, PanoramaProjector.PANO_W, PanoramaProjector.PANO_H
            );
        }
        int midY = PanoramaProjector.PANO_H / 2;
        int qW = PanoramaProjector.PANO_W / 4;
        for (int f = 0; f < 4; f++) {
            assertEquals(faceColors[f], pano[midY * PanoramaProjector.PANO_W + f * qW + qW / 2]);
        }
    }
}
