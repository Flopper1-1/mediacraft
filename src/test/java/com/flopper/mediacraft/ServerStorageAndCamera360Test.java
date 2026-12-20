package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.JukeboxInteractionHelper;
import com.flopper.mediacraft.core.SecurityCameraHelper;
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

    @Test
    void panoramaProjectorKeepsVerticalPillarsStraightAndSeamsAlignedWhenPitched() {
        int srcW = 320;
        int srcH = 180;
        double aspect = (double) srcW / srcH;

        for (float pitchDeg : new float[]{-15.0f, 0.0f, 20.0f}) {
            float vFov = PanoramaProjector.computeVerticalFovForPanoFace(aspect, pitchDeg);
            double tanHalfV = Math.tan(Math.toRadians(vFov * 0.5));
            double tanHalfH = aspect * tanHalfV;
            double pitchRad = Math.toRadians(pitchDeg);
            double sinP = Math.sin(pitchRad);
            double cosP = Math.cos(pitchRad);

            // Render 4 synthetic perspective faces viewing vertical colored pillars placed right on
            // the ±45° seams (azimuths -90°, 0°, +90°, ±180°) with angular half-width 6°.
            int[] pano = new int[PanoramaProjector.PANO_W * PanoramaProjector.PANO_H];
            int bgColor = 0xFF202028;
            int[] seamPillarColors = {0xFF0000FF, 0xFFFFFF00, 0xFFFF0000, 0xFF00FF00}; // -180, -90, 0, +90
            double[] seamAzDeg = {-180.0, -90.0, 0.0, 90.0};

            for (int f = 0; f < 4; f++) {
                int[] src = new int[srcW * srcH];
                double faceYawRad = Math.toRadians(PanoramaProjector.faceCenterYaw(0.0f, f));
                for (int iy = 0; iy < srcH; iy++) {
                    double sy = (1.0 - 2.0 * iy / (srcH - 1.0)) * tanHalfV;
                    for (int ix = 0; ix < srcW; ix++) {
                        double sx = (2.0 * ix / (srcW - 1.0) - 1.0) * tanHalfH;
                        // Camera-space ray -> face-yaw-aligned world ray (inverse of MC pitch rotation)
                        double rx = sx;
                        double ry = sy * cosP - sinP;
                        double rz = sy * sinP + cosP;
                        double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
                        double horizAz = Math.toDegrees(Math.atan2(rx / len, rz / len) + faceYawRad);
                        while (horizAz > 180.0) horizAz -= 360.0;
                        while (horizAz <= -180.0) horizAz += 360.0;

                        int color = bgColor;
                        for (int p = 0; p < seamAzDeg.length; p++) {
                            double diff = Math.abs(horizAz - seamAzDeg[p]);
                            if (diff > 180.0) diff = 360.0 - diff;
                            if (diff <= 6.0) {
                                color = seamPillarColors[p];
                                break;
                            }
                        }
                        src[iy * srcW + ix] = color;
                    }
                }
                PanoramaProjector.projectFaceIntoPanorama(
                        src, srcW, srcH, vFov, f, pitchDeg, pano, PanoramaProjector.PANO_W, PanoramaProjector.PANO_H
                );
            }

            // At every seam (0, w/4, w/2, 3w/4), the pillar must remain vertical across the full height
            // (zero tapering or corner cutoff) at x = seam - 2 and x = seam + 2.
            int qW = PanoramaProjector.PANO_W / 4;
            for (int p = 0; p < 4; p++) {
                int seamX = p * qW;
                int leftX = Math.floorMod(seamX - 2, PanoramaProjector.PANO_W);
                int rightX = Math.floorMod(seamX + 2, PanoramaProjector.PANO_W);
                int expected = seamPillarColors[p];
                for (int y = 6; y < PanoramaProjector.PANO_H - 6; y++) {
                    int cl = pano[y * PanoramaProjector.PANO_W + leftX];
                    int cr = pano[y * PanoramaProjector.PANO_W + rightX];
                    assertEquals(expected, cl,
                            "pitch=" + pitchDeg + " seam=" + p + " left pixel drifted at y=" + y);
                    assertEquals(expected, cr,
                            "pitch=" + pitchDeg + " seam=" + p + " right pixel drifted at y=" + y);
                }
            }
        }
    }

    @Test
    void jukeboxInteractionHelperHandlesEmptyAndHeldMediaCraftItems() {
        assertTrue(JukeboxInteractionHelper.shouldOpenJukeboxScreen(true, false, false));
        assertTrue(JukeboxInteractionHelper.shouldOpenJukeboxScreen(true, true, false));
        assertTrue(JukeboxInteractionHelper.shouldOpenJukeboxScreen(true, true, true));
        assertFalse(JukeboxInteractionHelper.shouldOpenJukeboxScreen(true, false, true));
        assertFalse(JukeboxInteractionHelper.shouldOpenJukeboxScreen(false, false, false));
        assertFalse(JukeboxInteractionHelper.shouldOpenJukeboxScreen(false, true, false));

        assertFalse(JukeboxInteractionHelper.shouldHandleHand(true, true, false));
        assertTrue(JukeboxInteractionHelper.shouldHandleHand(true, true, true));
        assertTrue(JukeboxInteractionHelper.shouldHandleHand(true, false, false));
        assertTrue(JukeboxInteractionHelper.shouldHandleHand(false, true, false));
    }

    @Test
    void securityCameraDefaultNamesDifferentiateStandardAnd360() {
        assertEquals("CAM-01", SecurityCameraHelper.defaultCameraName(false));
        assertEquals("CAM-360", SecurityCameraHelper.defaultCameraName(true));
    }

    @Test
    void panoramaOverlayStampsHighContrastCompassTicksAndLabeledBadge() {
        int w = PanoramaProjector.PANO_W;
        int h = PanoramaProjector.PANO_H;
        int sky = 0xFF99CCFF;

        int[] liveBuf = new int[w * h];
        java.util.Arrays.fill(liveBuf, sky);
        PanoramaProjector.stampPanoramaCompass(liveBuf, w, h, false);

        // Center compass tick (0xFF55EEFF) is framed by darker backing pixels so it reads against bright sky.
        int centerX = w / 2;
        assertEquals(0xFF55EEFF, liveBuf[0 * w + centerX]);
        assertEquals(0xFF55EEFF, liveBuf[6 * w + centerX]);
        int sideLum = rgbLum(liveBuf[3 * w + centerX - 1]);
        assertTrue(sideLum < 80, "Expected dark backing beside center tick, got lum=" + sideLum);
        int bottomLum = rgbLum(liveBuf[7 * w + centerX]);
        assertTrue(bottomLum < 80, "Expected dark backing below center tick, got lum=" + bottomLum);

        // LIVE pill at (6, 8) renders dark backing + bright glyph pixels (not an unlabeled 6x6 green square).
        assertTrue(rgbLum(liveBuf[8 * w + 10]) < 80, "Expected dark pill border/backing at top of LIVE badge");
        int brightTextPixels = 0;
        for (int y = 10; y < 15; y++) {
            for (int x = 14; x < 29; x++) {
                if (liveBuf[y * w + x] == 0xFFF2F6FA) brightTextPixels++;
            }
        }
        assertTrue(brightTextPixels >= 20, "Expected crisp LIVE glyph pixels, found " + brightTextPixels);

        int[] recBuf = new int[w * h];
        java.util.Arrays.fill(recBuf, sky);
        PanoramaProjector.stampStatusBadge(recBuf, w, h, true, 5, 5);
        int recTextPixels = 0;
        for (int y = 7; y < 12; y++) {
            for (int x = 13; x < 24; x++) {
                if (recBuf[y * w + x] == 0xFFFFDDDD) recTextPixels++;
            }
        }
        assertTrue(recTextPixels >= 15, "Expected crisp REC glyph pixels, found " + recTextPixels);
    }

    private static int rgbLum(int argb) {
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 3 + g * 6 + b) / 10;
    }
}
