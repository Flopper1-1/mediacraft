package com.flopper.mediacraft;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
import com.flopper.mediacraft.network.WirelessNetworkGraph.WapNode;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NetworkAndServerSystemTest {
	private static final String OVERWORLD = "minecraft:overworld";
	private static final String NETHER = "minecraft:the_nether";

	@Test
	void internetTiersEnforceDeviceLimitsCrossDimAndMatchingModules() {
		assertEquals(3, InternetQualityTier.COPPER.getMaxServerDevices());
		assertEquals(6, InternetQualityTier.IRON.getMaxServerDevices());
		assertEquals(9, InternetQualityTier.GOLD.getMaxServerDevices());
		assertEquals(16, InternetQualityTier.DIAMOND.getMaxServerDevices());
		assertEquals(50, InternetQualityTier.NETHERITE.getMaxServerDevices());

		assertFalse(InternetQualityTier.COPPER.supportsCrossDimension());
		assertFalse(InternetQualityTier.IRON.supportsCrossDimension());
		assertFalse(InternetQualityTier.GOLD.supportsCrossDimension());
		assertTrue(InternetQualityTier.DIAMOND.supportsCrossDimension());
		assertTrue(InternetQualityTier.NETHERITE.supportsCrossDimension());

		for (InternetQualityTier tier : InternetQualityTier.values()) {
			assertTrue(tier.matchesVideoTier(tier.matchingVideoTier()));
			assertTrue(tier.matchesAudioTier(tier.matchingAudioTier()));
			for (VideoQualityTier vt : VideoQualityTier.values()) {
				assertEquals(vt.ordinal() == tier.ordinal(), tier.matchesVideoTier(vt));
			}
			for (AudioQualityTier at : AudioQualityTier.values()) {
				assertEquals(at.ordinal() == tier.ordinal(), tier.matchesAudioTier(at));
			}
		}
	}

	@Test
	void serverEnforcesDeviceCapsDisconnectBanUnbanAndModuleStreaming(@TempDir Path tempDir) {
		MediaNetworkState net = new MediaNetworkState();
		net.loadForWorld(tempDir);

		UUID srvId = UUID.randomUUID();
		BlockPos srvPos = new BlockPos(0, 64, 0);
		net.registerOrUpdateServer(srvId, srvPos, OVERWORLD, "CoreServer", InternetQualityTier.COPPER, true, false);

		UUID d1 = UUID.randomUUID();
		UUID d2 = UUID.randomUUID();
		UUID d3 = UUID.randomUUID();
		UUID d4 = UUID.randomUUID();

		assertTrue(net.connectDevice(srvId, d1, "Cam1", "Video Camera", "p1", new BlockPos(10, 64, 0), OVERWORLD).ok());
		assertTrue(net.connectDevice(srvId, d2, "Cam2", "Video Camera", "p1", new BlockPos(15, 64, 0), OVERWORLD).ok());
		assertTrue(net.connectDevice(srvId, d3, "Player1", "Music Player", "p1", new BlockPos(20, 64, 0), OVERWORLD).ok());
		// 4th device rejected under Copper's 3-device limit
		var fourth = net.connectDevice(srvId, d4, "Extra", "Photo Camera", "p1", new BlockPos(5, 64, 0), OVERWORLD);
		assertFalse(fourth.ok());

		// Connected device inherits Copper Video + Copper Internet, no Audio
		var streamed = net.resolveStreamedModules(srvId, d1, new BlockPos(10, 64, 0), OVERWORLD);
		assertTrue(streamed.connected());
		assertEquals(Optional.of(VideoQualityTier.COPPER), streamed.videoTier());
		assertTrue(streamed.audioTier().isEmpty());
		assertEquals(Optional.of(InternetQualityTier.COPPER), streamed.internetTier());

		// Cross-dim streaming blocked for Copper server
		var xDimBlocked = net.resolveStreamedModules(srvId, d1, new BlockPos(10, 64, 0), NETHER);
		assertFalse(xDimBlocked.connected());

		// Ban disconnects and blocks reconnect until unbanned
		net.banDevice(srvId, d2, "Cam2");
		assertFalse(net.resolveStreamedModules(srvId, d2, new BlockPos(15, 64, 0), OVERWORLD).connected());
		assertFalse(net.connectDevice(srvId, d2, "Cam2", "Video Camera", "p1", new BlockPos(15, 64, 0), OVERWORLD).ok());

		net.unbanDevice(srvId, d2);
		assertTrue(net.connectDevice(srvId, d2, "Cam2", "Video Camera", "p1", new BlockPos(15, 64, 0), OVERWORLD).ok());

		// Explicit disconnect drops module streaming
		net.disconnectDevice(srvId, d3);
		assertFalse(net.resolveStreamedModules(srvId, d3, new BlockPos(20, 64, 0), OVERWORLD).connected());

		// Upgrading server to Diamond unlocks 16 devices and cross-dimension module streaming
		net.registerOrUpdateServer(srvId, srvPos, OVERWORLD, "CoreServer", InternetQualityTier.DIAMOND, true, true);
		var xDimOk = net.resolveStreamedModules(srvId, d1, new BlockPos(5000, 64, 5000), NETHER);
		assertTrue(xDimOk.connected());
		assertEquals(Optional.of(VideoQualityTier.DIAMOND), xDimOk.videoTier());
		assertEquals(Optional.of(AudioQualityTier.DIAMOND), xDimOk.audioTier());
		assertTrue(net.connectDevice(srvId, d4, "Extra", "Photo Camera", "p1", new BlockPos(400, 64, 0), NETHER).ok());
	}

	@Test
	void wirelessAccessPointsExtendRangeAndEnableCrossDimAdoption() {
		BlockPos origin = new BlockPos(0, 64, 0);
		BlockPos farTarget = new BlockPos(1500, 64, 0);

		// Copper device (40m) alone cannot reach 1500m
		var directFail = WirelessNetworkGraph.resolveConnection(
				origin, OVERWORLD, InternetQualityTier.COPPER, farTarget, OVERWORLD, List.of()
		);
		assertFalse(directFail.connected());
		assertEquals(40, directFail.effectiveRange());

		// Multi-hop WAP chain: 35m (within Copper 40m) Iron WAP -> 90m (within Iron 100m) Netherite WAP
		List<WapNode> chain = List.of(
				new WapNode(new BlockPos(35, 64, 0), OVERWORLD, InternetQualityTier.IRON),
				new WapNode(new BlockPos(125, 64, 0), OVERWORLD, InternetQualityTier.NETHERITE)
		);
		var extended = WirelessNetworkGraph.resolveConnection(
				origin, OVERWORLD, InternetQualityTier.COPPER, farTarget, OVERWORLD, chain
		);
		assertTrue(extended.connected());
		assertEquals(2000, extended.effectiveRange());
		assertEquals(InternetQualityTier.NETHERITE, extended.effectiveTier());

		// Adopting a Diamond+ WAP also unlocks cross-dimension reach for a Copper Monitor
		var xDimViaWap = WirelessNetworkGraph.resolveConnection(
				origin, OVERWORLD, InternetQualityTier.COPPER, new BlockPos(10, 64, 10), NETHER, chain
		);
		assertTrue(xDimViaWap.connected());
	}

	@Test
	void monitorCrossDimAndServerInternetStreamingRespectMonitorLimits(@TempDir Path tempDir) {
		MediaNetworkState net = new MediaNetworkState();
		net.loadForWorld(tempDir);

		BlockPos monPos = new BlockPos(0, 64, 0);
		UUID monId = UUID.randomUUID();
		BlockPos farCamPos = new BlockPos(180, 64, 0);

		// Monitor with NO local module and NO server has zero wireless connection
		var emptyMon = net.canMonitorReachTarget(monPos, OVERWORLD, Optional.empty(), Optional.empty(), monId, farCamPos, OVERWORLD);
		assertFalse(emptyMon.connected());

		// Monitor with Gold local module cannot stream cross-dimension
		assertFalse(net.canMonitorReachTarget(
				monPos, OVERWORLD, Optional.of(InternetQualityTier.GOLD), Optional.empty(), monId,
				new BlockPos(10, 64, 0), NETHER
		).connected());

		// Monitor with Diamond local module CAN stream cross-dimension
		assertTrue(net.canMonitorReachTarget(
				monPos, OVERWORLD, Optional.of(InternetQualityTier.DIAMOND), Optional.empty(), monId,
				new BlockPos(10, 64, 0), NETHER
		).connected());

		// Monitor with NO local module connected to a Gold Server adopts Gold 250m range for Video Camera live streams
		UUID srvId = UUID.randomUUID();
		net.registerOrUpdateServer(srvId, new BlockPos(10, 64, 0), OVERWORLD, "StreamHub", InternetQualityTier.GOLD, true, true);
		assertTrue(net.connectDevice(srvId, monId, "Monitor", "Monitor", "p1", monPos, OVERWORLD).ok());

		assertTrue(net.canMonitorReachTarget(
				monPos, OVERWORLD, Optional.empty(), Optional.of(srvId), monId, farCamPos, OVERWORLD
		).connected());
		assertFalse(net.canMonitorReachTarget(
				monPos, OVERWORLD, Optional.empty(), Optional.of(srvId), monId, new BlockPos(400, 64, 0), OVERWORLD
		).connected());
	}
}
