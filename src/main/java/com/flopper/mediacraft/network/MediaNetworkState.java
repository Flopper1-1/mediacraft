package com.flopper.mediacraft.network;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.core.BlockPos;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Authoritative world-scoped MediaCraft network registry tracking Servers, Wireless Access Points,
 * cross-dimensional Security Cameras, Monitors, connected/banned devices, and module streaming.
 */
public final class MediaNetworkState {
	private static final Gson GSON = new GsonBuilder().create();
	private static final MediaNetworkState SERVER_INSTANCE = new MediaNetworkState();

	public static final class ConnectedDevice {
		public UUID deviceId;
		public String label;
		public String deviceType;
		public String ownerName;

		public ConnectedDevice() {
		}

		public ConnectedDevice(UUID deviceId, String label, String deviceType, String ownerName) {
			this.deviceId = deviceId;
			this.label = label;
			this.deviceType = deviceType;
			this.ownerName = ownerName;
		}
	}

	public static final class ServerEntry {
		public UUID serverId;
		public int x, y, z;
		public String dimId;
		public String name;
		public String networkTierId; // nullable if empty
		public boolean hasVideoModule;
		public boolean hasAudioModule;
		public Map<String, ConnectedDevice> connectedDevices = new LinkedHashMap<>();
		public Map<String, String> bannedDevices = new LinkedHashMap<>();

		public ServerEntry() {
		}

		public ServerEntry(UUID serverId, BlockPos pos, String dimId, String name,
				InternetQualityTier netTier, boolean hasVideoModule, boolean hasAudioModule) {
			this.serverId = serverId;
			this.x = pos.getX();
			this.y = pos.getY();
			this.z = pos.getZ();
			this.dimId = dimId;
			this.name = name;
			this.networkTierId = netTier != null ? netTier.getId() : null;
			this.hasVideoModule = hasVideoModule && netTier != null;
			this.hasAudioModule = hasAudioModule && netTier != null;
		}

		public BlockPos pos() {
			return new BlockPos(x, y, z);
		}

		public InternetQualityTier networkTier() {
			return (networkTierId == null || networkTierId.isBlank()) ? null : InternetQualityTier.fromId(networkTierId);
		}
	}

	public static final class WapEntry {
		public int x, y, z;
		public String dimId;
		public String tierId;

		public WapEntry() {
		}

		public WapEntry(BlockPos pos, String dimId, InternetQualityTier tier) {
			this.x = pos.getX();
			this.y = pos.getY();
			this.z = pos.getZ();
			this.dimId = dimId;
			this.tierId = tier != null ? tier.getId() : null;
		}

		public BlockPos pos() {
			return new BlockPos(x, y, z);
		}

		public InternetQualityTier tier() {
			return (tierId == null || tierId.isBlank()) ? null : InternetQualityTier.fromId(tierId);
		}
	}

	public static final class CameraEntry {
		public int x, y, z;
		public String dimId;
		public String name;
		public boolean active;
		public float yawOffset;
		public float pitch;
		public float zoom;
		public String serverId;

		public CameraEntry() {
		}

		public CameraEntry(BlockPos pos, String dimId, String name, boolean active,
				float yawOffset, float pitch, float zoom, UUID serverId) {
			this.x = pos.getX();
			this.y = pos.getY();
			this.z = pos.getZ();
			this.dimId = dimId;
			this.name = name;
			this.active = active;
			this.yawOffset = yawOffset;
			this.pitch = pitch;
			this.zoom = zoom;
			this.serverId = serverId != null ? serverId.toString() : null;
		}

		public BlockPos pos() {
			return new BlockPos(x, y, z);
		}
	}

	public static final class MonitorEntry {
		public int x, y, z;
		public String dimId;
		public String localTierId;
		public String linkedServerId;
		public String deviceId;
		public boolean hasLinkedCam;
		public int camX, camY, camZ;
		public String camDimId;
		public String linkedVideoCamId;

		public MonitorEntry() {
		}

		public MonitorEntry(BlockPos pos, String dimId, InternetQualityTier localTier, UUID linkedServerId,
				UUID deviceId, BlockPos camPos, String camDimId, UUID linkedVideoCamId) {
			this.x = pos.getX();
			this.y = pos.getY();
			this.z = pos.getZ();
			this.dimId = dimId;
			this.localTierId = localTier != null ? localTier.getId() : null;
			this.linkedServerId = linkedServerId != null ? linkedServerId.toString() : null;
			this.deviceId = deviceId != null ? deviceId.toString() : null;
			this.hasLinkedCam = camPos != null;
			if (camPos != null) {
				this.camX = camPos.getX();
				this.camY = camPos.getY();
				this.camZ = camPos.getZ();
				this.camDimId = camDimId;
			}
			this.linkedVideoCamId = linkedVideoCamId != null ? linkedVideoCamId.toString() : null;
		}

		public BlockPos pos() {
			return new BlockPos(x, y, z);
		}

		public BlockPos camPos() {
			return hasLinkedCam ? new BlockPos(camX, camY, camZ) : null;
		}

		public InternetQualityTier localTier() {
			return (localTierId == null || localTierId.isBlank()) ? null : InternetQualityTier.fromId(localTierId);
		}

		public UUID linkedServerUuid() {
			return (linkedServerId == null || linkedServerId.isBlank()) ? null : UUID.fromString(linkedServerId);
		}

		public UUID deviceUuid() {
			return (deviceId == null || deviceId.isBlank()) ? null : UUID.fromString(deviceId);
		}
	}

	public record StreamedModules(
			boolean connected,
			String reason,
			Optional<VideoQualityTier> videoTier,
			Optional<AudioQualityTier> audioTier,
			Optional<InternetQualityTier> internetTier,
			String serverName
	) {
		public static StreamedModules none(String reason) {
			return new StreamedModules(false, reason, Optional.empty(), Optional.empty(), Optional.empty(), "");
		}
	}

	public record ConnectResult(boolean ok, String message) {
	}

	private static final class SnapshotData {
		Map<String, ServerEntry> servers = new LinkedHashMap<>();
		Map<String, WapEntry> waps = new LinkedHashMap<>();
		Map<String, CameraEntry> cameras = new LinkedHashMap<>();
		Map<String, MonitorEntry> monitors = new LinkedHashMap<>();
	}

	private SnapshotData data = new SnapshotData();
	private Path backingFile = null;
	private volatile Runnable onChangeCallback = null;

	public MediaNetworkState() {
	}

	public static MediaNetworkState getServerState() {
		return SERVER_INSTANCE;
	}

	public void setOnChangeCallback(Runnable callback) {
		this.onChangeCallback = callback;
	}

	public static String blockKey(BlockPos pos, String dimId) {
		return dimId + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
	}

	public synchronized void loadForWorld(Path worldRoot) {
		this.data = new SnapshotData();
		this.backingFile = worldRoot != null ? worldRoot.resolve("mediacraft").resolve("network_state.json") : null;
		if (backingFile != null && Files.isRegularFile(backingFile)) {
			try {
				String json = Files.readString(backingFile);
				SnapshotData loaded = GSON.fromJson(json, SnapshotData.class);
				if (loaded != null) {
					if (loaded.servers != null) this.data.servers = loaded.servers;
					if (loaded.waps != null) this.data.waps = loaded.waps;
					if (loaded.cameras != null) this.data.cameras = loaded.cameras;
					if (loaded.monitors != null) this.data.monitors = loaded.monitors;
				}
			} catch (Exception ignored) {
			}
		}
	}

	public synchronized void clearMemory() {
		this.data = new SnapshotData();
		this.backingFile = null;
	}

	public synchronized void saveToDisk() {
		if (backingFile != null) {
			try {
				Files.createDirectories(backingFile.getParent());
				Path tmp = backingFile.resolveSibling("network_state.json.tmp");
				Files.writeString(tmp, GSON.toJson(data));
				Files.move(tmp, backingFile, StandardCopyOption.REPLACE_EXISTING);
			} catch (Exception ignored) {
			}
		}
		Runnable cb = this.onChangeCallback;
		if (cb != null) {
			cb.run();
		}
	}

	public synchronized String toSnapshotJson() {
		return GSON.toJson(data);
	}

	public synchronized void loadFromSnapshotJson(String json) {
		if (json == null || json.isBlank()) {
			this.data = new SnapshotData();
			return;
		}
		try {
			SnapshotData loaded = GSON.fromJson(json, SnapshotData.class);
			if (loaded != null) {
				this.data = new SnapshotData();
				if (loaded.servers != null) this.data.servers = loaded.servers;
				if (loaded.waps != null) this.data.waps = loaded.waps;
				if (loaded.cameras != null) this.data.cameras = loaded.cameras;
				if (loaded.monitors != null) this.data.monitors = loaded.monitors;
			}
		} catch (Exception ignored) {
		}
	}

	// --- Servers ---

	public synchronized void registerOrUpdateServer(
			UUID serverId, BlockPos pos, String dimId, String name,
			InternetQualityTier netTier, boolean hasVideo, boolean hasAudio
	) {
		if (serverId == null || pos == null || dimId == null) return;
		ServerEntry existing = data.servers.get(serverId.toString());
		if (existing == null) {
			existing = new ServerEntry(serverId, pos, dimId, name, netTier, hasVideo, hasAudio);
			data.servers.put(serverId.toString(), existing);
		} else {
			existing.x = pos.getX();
			existing.y = pos.getY();
			existing.z = pos.getZ();
			existing.dimId = dimId;
			existing.name = (name == null || name.isBlank()) ? "Server-01" : name;
			existing.networkTierId = netTier != null ? netTier.getId() : null;
			existing.hasVideoModule = hasVideo && netTier != null;
			existing.hasAudioModule = hasAudio && netTier != null;
			trimConnectedOverCap(existing, netTier);
		}
		saveToDisk();
	}

	private static void trimConnectedOverCap(ServerEntry entry, InternetQualityTier tier) {
		if (tier == null) {
			entry.connectedDevices.clear();
			return;
		}
		int cap = tier.getMaxServerDevices();
		while (entry.connectedDevices.size() > cap) {
			var it = entry.connectedDevices.entrySet().iterator();
			if (it.hasNext()) {
				it.next();
				it.remove();
			} else {
				break;
			}
		}
	}

	public synchronized void removeServer(UUID serverId) {
		if (serverId != null && data.servers.remove(serverId.toString()) != null) {
			saveToDisk();
		}
	}

	public synchronized ServerEntry getServer(UUID serverId) {
		return serverId == null ? null : data.servers.get(serverId.toString());
	}

	public synchronized List<ServerEntry> getAllServers() {
		return new ArrayList<>(data.servers.values());
	}

	public synchronized ConnectResult connectDevice(
			UUID serverId, UUID deviceId, String label, String deviceType, String ownerName,
			BlockPos devicePos, String deviceDim
	) {
		if (serverId == null || deviceId == null) {
			return new ConnectResult(false, "Invalid server or device ID.");
		}
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null) {
			return new ConnectResult(false, "Server not found or unloaded.");
		}
		InternetQualityTier tier = srv.networkTier();
		if (tier == null) {
			return new ConnectResult(false, srv.name + " has no Network Module installed.");
		}
		String devKey = deviceId.toString();
		if (srv.bannedDevices.containsKey(devKey)) {
			return new ConnectResult(false, "Device is BANNED on " + srv.name + "!");
		}
		WirelessNetworkGraph.EffectiveConnection conn = WirelessNetworkGraph.resolveConnection(
				srv.pos(), srv.dimId, tier, devicePos, deviceDim, getWapNodes()
		);
		if (!conn.connected()) {
			if (!srv.dimId.equals(deviceDim) && !conn.effectiveTier().supportsCrossDimension()) {
				return new ConnectResult(false, srv.name + " needs Diamond+ Network Module for cross-dimension streaming!");
			}
			return new ConnectResult(false, "Out of range of " + srv.name + " (" + conn.effectiveRange() + "m)!");
		}
		if (!srv.connectedDevices.containsKey(devKey) && srv.connectedDevices.size() >= tier.getMaxServerDevices()) {
			return new ConnectResult(false, srv.name + " is full (" + tier.getMaxServerDevices() + "/" + tier.getMaxServerDevices() + " devices)!");
		}
		srv.connectedDevices.put(devKey, new ConnectedDevice(deviceId, label, deviceType, ownerName));
		saveToDisk();
		return new ConnectResult(true, "Connected to " + srv.name + " (" + srv.connectedDevices.size()
				+ "/" + tier.getMaxServerDevices() + ")");
	}

	public synchronized void disconnectDevice(UUID serverId, UUID deviceId) {
		if (serverId == null || deviceId == null) return;
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv != null && srv.connectedDevices.remove(deviceId.toString()) != null) {
			saveToDisk();
		}
	}

	public synchronized void banDevice(UUID serverId, UUID deviceId, String label) {
		if (serverId == null || deviceId == null) return;
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv != null) {
			ConnectedDevice prev = srv.connectedDevices.remove(deviceId.toString());
			String safeLabel = (label != null && !label.isBlank()) ? label : (prev != null ? prev.label : deviceId.toString().substring(0, 8));
			srv.bannedDevices.put(deviceId.toString(), safeLabel);
			saveToDisk();
		}
	}

	public synchronized void unbanDevice(UUID serverId, UUID deviceId) {
		if (serverId == null || deviceId == null) return;
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv != null && srv.bannedDevices.remove(deviceId.toString()) != null) {
			saveToDisk();
		}
	}

	public synchronized StreamedModules resolveStreamedModules(
			UUID serverId, UUID deviceId, BlockPos devicePos, String deviceDim
	) {
		if (serverId == null || deviceId == null) {
			return StreamedModules.none("Not linked to a Server");
		}
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null) {
			return StreamedModules.none("Server offline");
		}
		InternetQualityTier tier = srv.networkTier();
		if (tier == null) {
			return StreamedModules.none("Server has no Network Module");
		}
		String devKey = deviceId.toString();
		if (srv.bannedDevices.containsKey(devKey)) {
			return StreamedModules.none("Banned from " + srv.name);
		}
		if (!srv.connectedDevices.containsKey(devKey)) {
			return StreamedModules.none("Disconnected from " + srv.name);
		}
		WirelessNetworkGraph.EffectiveConnection conn = WirelessNetworkGraph.resolveConnection(
				srv.pos(), srv.dimId, tier, devicePos, deviceDim, getWapNodes()
		);
		if (!conn.connected()) {
			return StreamedModules.none("Out of Server range (" + conn.effectiveRange() + "m)");
		}
		return new StreamedModules(
				true,
				"Connected to " + srv.name,
				srv.hasVideoModule ? Optional.of(tier.matchingVideoTier()) : Optional.empty(),
				srv.hasAudioModule ? Optional.of(tier.matchingAudioTier()) : Optional.empty(),
				Optional.of(tier),
				srv.name
		);
	}

	// --- Wireless Access Points ---

	public synchronized void registerOrUpdateWap(BlockPos pos, String dimId, InternetQualityTier tier) {
		if (pos == null || dimId == null) return;
		String key = blockKey(pos, dimId);
		if (tier == null) {
			data.waps.put(key, new WapEntry(pos, dimId, null));
		} else {
			data.waps.put(key, new WapEntry(pos, dimId, tier));
		}
		saveToDisk();
	}

	public synchronized void removeWap(BlockPos pos, String dimId) {
		if (pos != null && dimId != null && data.waps.remove(blockKey(pos, dimId)) != null) {
			saveToDisk();
		}
	}

	public synchronized List<WirelessNetworkGraph.WapNode> getWapNodes() {
		List<WirelessNetworkGraph.WapNode> list = new ArrayList<>(data.waps.size());
		for (WapEntry w : data.waps.values()) {
			InternetQualityTier t = w.tier();
			if (t != null) {
				list.add(new WirelessNetworkGraph.WapNode(w.pos(), w.dimId, t));
			}
		}
		return list;
	}

	// --- Security Cameras ---

	public synchronized void registerOrUpdateCamera(
			BlockPos pos, String dimId, String name, boolean active,
			float yawOffset, float pitch, float zoom, UUID serverId
	) {
		if (pos == null || dimId == null) return;
		data.cameras.put(blockKey(pos, dimId), new CameraEntry(pos, dimId, name, active, yawOffset, pitch, zoom, serverId));
		saveToDisk();
	}

	public synchronized void removeCamera(BlockPos pos, String dimId) {
		if (pos != null && dimId != null && data.cameras.remove(blockKey(pos, dimId)) != null) {
			saveToDisk();
		}
	}

	public synchronized List<CameraEntry> getAllCameras() {
		return new ArrayList<>(data.cameras.values());
	}

	// --- Monitors ---

	public synchronized void registerOrUpdateMonitor(
			BlockPos pos, String dimId, InternetQualityTier localTier, UUID linkedServerId,
			UUID deviceId, BlockPos camPos, String camDimId, UUID linkedVideoCamId
	) {
		if (pos == null || dimId == null) return;
		data.monitors.put(blockKey(pos, dimId),
				new MonitorEntry(pos, dimId, localTier, linkedServerId, deviceId, camPos, camDimId, linkedVideoCamId));
		saveToDisk();
	}

	public synchronized void removeMonitor(BlockPos pos, String dimId) {
		if (pos != null && dimId != null && data.monitors.remove(blockKey(pos, dimId)) != null) {
			saveToDisk();
		}
	}

	public synchronized List<MonitorEntry> getAllMonitors() {
		return new ArrayList<>(data.monitors.values());
	}

	public synchronized Optional<MonitorEntry> findMonitor(BlockPos pos, String dimId) {
		if (pos == null || dimId == null) return Optional.empty();
		return Optional.ofNullable(data.monitors.get(blockKey(pos, dimId)));
	}

	/**
	 * Computes effective base Internet tier (local OR Server-streamed), then checks wireless/WAP/cross-dim
	 * reachability from Monitor -> target (Security Camera or streaming Video Camera player).
	 */
	public synchronized WirelessNetworkGraph.EffectiveConnection canMonitorReachTarget(
			BlockPos monPos,
			String monDim,
			Optional<InternetQualityTier> localMonTier,
			Optional<UUID> monServerId,
			UUID monDeviceId,
			BlockPos targetPos,
			String targetDim
	) {
		InternetQualityTier baseTier = localMonTier != null ? localMonTier.orElse(null) : null;
		if (monServerId != null && monServerId.isPresent() && monDeviceId != null) {
			StreamedModules streamed = resolveStreamedModules(monServerId.get(), monDeviceId, monPos, monDim);
			if (streamed.connected() && streamed.internetTier().isPresent()) {
				baseTier = InternetQualityTier.max(baseTier, streamed.internetTier().get());
			}
		}
		if (baseTier == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		return WirelessNetworkGraph.resolveConnection(monPos, monDim, baseTier, targetPos, targetDim, getWapNodes());
	}

	/**
	 * Resolves a handheld or placed device's effective Internet tier (local + Server + WAP boost).
	 */
	public synchronized WirelessNetworkGraph.EffectiveConnection inspectDeviceInternet(
			BlockPos devPos,
			String devDim,
			Optional<InternetQualityTier> localTier,
			Optional<UUID> linkedServerId,
			UUID deviceId
	) {
		InternetQualityTier baseTier = localTier != null ? localTier.orElse(null) : null;
		if (linkedServerId != null && linkedServerId.isPresent() && deviceId != null) {
			StreamedModules streamed = resolveStreamedModules(linkedServerId.get(), deviceId, devPos, devDim);
			if (streamed.connected() && streamed.internetTier().isPresent()) {
				baseTier = InternetQualityTier.max(baseTier, streamed.internetTier().get());
			}
		}
		if (baseTier == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		return WirelessNetworkGraph.inspectCoverage(devPos, devDim, baseTier, getWapNodes());
	}

	public synchronized Collection<WapEntry> getAllWaps() {
		return new ArrayList<>(data.waps.values());
	}
}
