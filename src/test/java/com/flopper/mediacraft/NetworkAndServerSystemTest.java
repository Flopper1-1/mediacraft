package com.flopper.mediacraft;

import com.flopper.mediacraft.block.ServerMultiblockHelper;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.ManufacturerIdHelper;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.ModNetworking.NetworkDirectoryS2CPayload;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
import com.flopper.mediacraft.network.WirelessNetworkGraph.WapNode;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

	@Test
	void linkedServerClustersIncreaseMaxDevicesByTierAndEnforceShapeRules() {
		assertEquals(5, InternetQualityTier.COPPER.getMaxServerDevices(2));   // 3 + 2
		assertEquals(9, InternetQualityTier.COPPER.getMaxServerDevices(4));   // 3 + 3*2
		assertEquals(18, InternetQualityTier.IRON.getMaxServerDevices(4));    // 6 + 3*4
		assertEquals(27, InternetQualityTier.GOLD.getMaxServerDevices(4));    // 9 + 3*6
		assertEquals(43, InternetQualityTier.DIAMOND.getMaxServerDevices(4)); // 16 + 3*9
		assertEquals(89, InternetQualityTier.NETHERITE.getMaxServerDevices(4)); // 50 + 3*13

		// Valid 2x2 vertical wall facing NORTH (+U = WEST, +V = UP)
		Set<BlockPos> wall2x2 = Set.of(
				new BlockPos(0, 64, 0), new BlockPos(-1, 64, 0),
				new BlockPos(0, 65, 0), new BlockPos(-1, 65, 0)
		);
		var wallSolved = ServerMultiblockHelper.solveClusters(new BlockPos(0, 64, 0), Direction.NORTH, wall2x2::contains);
		assertEquals(4, wallSolved.size());
		var wallCluster = wallSolved.get(new BlockPos(0, 64, 0));
		assertEquals(4, wallCluster.serverCount());
		assertEquals("2x2", wallCluster.sizeLabel());
		assertEquals(1, wallSolved.values().stream().map(ServerMultiblockHelper.ServerCluster::controllerPos).distinct().count());

		// Valid 2x2 flat horizontal floor cluster facing NORTH
		Set<BlockPos> floor2x2 = Set.of(
				new BlockPos(0, 64, 0), new BlockPos(-1, 64, 0),
				new BlockPos(0, 64, -1), new BlockPos(-1, 64, -1)
		);
		var floorSolved = ServerMultiblockHelper.solveClusters(new BlockPos(0, 64, 0), Direction.NORTH, floor2x2::contains);
		assertEquals(4, floorSolved.size());
		assertEquals(4, floorSolved.get(new BlockPos(0, 64, 0)).serverCount());

		// L-shaped 3-block attachment must NOT merge into 1 3-block irregular cluster (splits into 2x1 + 1x1)
		Set<BlockPos> lShape = Set.of(
				new BlockPos(0, 64, 0), new BlockPos(-1, 64, 0), new BlockPos(0, 65, 0)
		);
		var lSolved = ServerMultiblockHelper.solveClusters(new BlockPos(0, 64, 0), Direction.NORTH, lShape::contains);
		assertEquals(2, lSolved.values().stream().map(ServerMultiblockHelper.ServerCluster::controllerPos).distinct().count());
	}

	@Test
	void serverPowerPasswordRedactionAndCrossDimPersistence(@TempDir Path tempDir) {
		MediaNetworkState net = new MediaNetworkState();
		net.loadForWorld(tempDir);

		UUID srvId = UUID.randomUUID();
		net.registerOrUpdateServer(
				srvId, new BlockPos(0, 64, 0), OVERWORLD, "VaultSrv",
				InternetQualityTier.DIAMOND, true, true, 4, "2x2", true, "secret123"
		);
		assertEquals(43, net.getServer(srvId).maxDevices());

		UUID devId = UUID.randomUUID();
		assertFalse(net.connectDevice(srvId, devId, "Cam", "Video Camera", "p1", BlockPos.ZERO, NETHER, "wrong").ok());
		assertTrue(net.connectDevice(srvId, devId, "Cam", "Video Camera", "p1", BlockPos.ZERO, NETHER, "secret123").ok());

		// Client snapshot must NEVER expose plaintext password, while keeping hasPassword=true
		MediaNetworkState clientMirror = new MediaNetworkState();
		String clientJson = net.toClientSnapshotJson();
		assertFalse(clientJson.contains("secret123"));
		clientMirror.loadFromSnapshotJson(clientJson);
		assertTrue(clientMirror.getServer(srvId).hasPassword);
		assertEquals("", clientMirror.getServer(srvId).password);

		// Turning Server OFF blocks streaming & new connections, while keeping connected device entries until powered back ON
		net.registerOrUpdateServer(
				srvId, new BlockPos(0, 64, 0), OVERWORLD, "VaultSrv",
				InternetQualityTier.DIAMOND, true, true, 4, "2x2", false, "secret123"
		);
		assertFalse(net.resolveStreamedModules(srvId, devId, new BlockPos(500, 70, 500), NETHER).connected());
		assertFalse(net.connectDevice(srvId, UUID.randomUUID(), "Cam2", "Photo Camera", "p1", BlockPos.ZERO, OVERWORLD, "secret123").ok());

		net.registerOrUpdateServer(
				srvId, new BlockPos(0, 64, 0), OVERWORLD, "VaultSrv",
				InternetQualityTier.DIAMOND, true, true, 4, "2x2", true, "secret123"
		);
		var resumed = net.resolveStreamedModules(srvId, devId, new BlockPos(500, 70, 500), NETHER);
		assertTrue(resumed.connected());
		assertEquals(Optional.of(VideoQualityTier.DIAMOND), resumed.videoTier());
	}

	@Test
	void manufacturerIdsAre12UppercaseAlphanumericCharacters() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 64; i++) {
			String id = ManufacturerIdHelper.generate();
			assertTrue(ManufacturerIdHelper.isValid(id), "Invalid MFR ID: " + id);
			assertEquals(12, id.length());
			assertTrue(id.matches("^[A-Z0-9]{12}$"));
			seen.add(id);
		}
		assertEquals(64, seen.size());
		assertFalse(ManufacturerIdHelper.isValid("abc123456789"));
		assertFalse(ManufacturerIdHelper.isValid("SHORT"));
		assertFalse(ManufacturerIdHelper.isValid("TOOLONG123456"));
	}

	@Test
	void wireNetworksMergeSeparatedServersWithoutRequiringAdjacency() {
		// Two separate 1x1 servers connected across space via aerial wires
		BlockPos srvA = new BlockPos(0, 64, 0);
		BlockPos srvB = new BlockPos(5, 68, 0);
		Set<BlockPos> wires = Set.of(
				new BlockPos(1, 64, 0), new BlockPos(2, 64, 0),
				new BlockPos(2, 65, 0), new BlockPos(2, 66, 0),
				new BlockPos(2, 67, 0), new BlockPos(2, 68, 0),
				new BlockPos(3, 68, 0), new BlockPos(4, 68, 0)
		);
		Set<BlockPos> servers = Set.of(srvA, srvB);
		var solved = ServerMultiblockHelper.solveWireNetwork(
				srvA,
				servers::contains,
				wires::contains,
				pos -> pos.equals(srvA) ? Direction.NORTH : Direction.WEST
		);
		assertEquals(2, solved.size());
		assertEquals(2, solved.get(srvA).serverCount());
		assertTrue(solved.get(srvA).wired());
		assertEquals(solved.get(srvA).controllerPos(), solved.get(srvB).controllerPos());
		assertEquals(5, InternetQualityTier.COPPER.getMaxServerDevices(solved.get(srvA).serverCount()));
		assertTrue(servers.containsAll(solved.keySet()));
	}

	@Test
	void networkDirectoryPayloadCompressesAndRoundTripsSnapshotsExceeding32Kb(@TempDir Path tempDir) {
		MediaNetworkState net = new MediaNetworkState();
		net.loadForWorld(tempDir);

		for (int v = 0; v < 6; v++) {
			UUID srvId = UUID.randomUUID();
			BlockPos srvPos = new BlockPos(v * 200, 65, 0);
			net.registerOrUpdateServer(srvId, srvPos, OVERWORLD, "Village-" + v,
					InternetQualityTier.COPPER, true, true, 24, "6x2", true, "", null, false);
			for (int c = 0; c < 33; c++) {
				BlockPos camPos = new BlockPos(v * 200 + (c % 20), 66 + (c / 10), 2);
				UUID camDevId = UUID.randomUUID();
				net.registerOrUpdateCamera(camPos, OVERWORLD, "Cam-" + v + "-" + c, true, 0F, 20F, 1F, srvId);
				net.connectDevice(srvId, camDevId, "Cam-" + v + "-" + c, "Security Camera", "Village", camPos, OVERWORLD, "");
			}
			for (int m = 0; m < 8; m++) {
				BlockPos monPos = new BlockPos(v * 200 + m, 66, 3);
				UUID monDevId = UUID.randomUUID();
				net.registerOrUpdateMonitor(monPos, OVERWORLD, InternetQualityTier.COPPER, srvId, monDevId, monPos, OVERWORLD, null);
				net.connectDevice(srvId, monDevId, "Mon-" + v + "-" + m, "Monitor", "Village", monPos, OVERWORLD, "");
			}
		}

		String bigJson = net.toClientSnapshotJson();
		assertTrue(bigJson.length() > 32_767, "Expected >32KB snapshot JSON, got " + bigJson.length());

		RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
		try {
			NetworkDirectoryS2CPayload original = new NetworkDirectoryS2CPayload(bigJson);
			NetworkDirectoryS2CPayload.CODEC.encode(buf, original);
			assertTrue(buf.readableBytes() < 64_000, "Compressed payload should be compact, got " + buf.readableBytes());
			NetworkDirectoryS2CPayload decoded = NetworkDirectoryS2CPayload.CODEC.decode(buf);
			assertEquals(bigJson, decoded.jsonSnapshot());
		} finally {
			buf.release();
		}
	}
}
