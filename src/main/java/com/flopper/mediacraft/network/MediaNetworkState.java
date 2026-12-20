package com.flopper.mediacraft.network;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authoritative world-scoped MediaCraft network registry tracking Servers, Wireless Access Points,
 * cross-dimensional Security Cameras, Monitors, connected/banned devices, and module streaming.
 */
public final class MediaNetworkState {
	private static final Gson GSON = new GsonBuilder().create();
	private static final Gson COMPACT_GSON = new Gson();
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

	public static final class ServerVideoEntry {
		public UUID mediaId;
		public String title;
		public String ownerName;
		public String ownerUuid = "";
		public long durationMs;
		public String videoTierId;
		public String audioTierId;
		public long createdAt;
		public boolean published = false;

		public ServerVideoEntry() {
		}

		public ServerVideoEntry(UUID mediaId, String title, String ownerName, long durationMs,
				VideoQualityTier videoTier, AudioQualityTier audioTier, long createdAt) {
			this(mediaId, title, ownerName, null, durationMs, videoTier, audioTier, createdAt, false);
		}

		public ServerVideoEntry(UUID mediaId, String title, String ownerName, UUID ownerUuid, long durationMs,
				VideoQualityTier videoTier, AudioQualityTier audioTier, long createdAt, boolean published) {
			this.mediaId = mediaId;
			this.title = title;
			this.ownerName = ownerName;
			this.ownerUuid = ownerUuid != null ? ownerUuid.toString() : "";
			this.durationMs = Math.max(200L, durationMs);
			this.videoTierId = videoTier != null ? videoTier.getId() : VideoQualityTier.COPPER.getId();
			this.audioTierId = audioTier != null ? audioTier.getId() : null;
			this.createdAt = createdAt;
			this.published = published;
		}

		public VideoQualityTier videoTier() {
			return VideoQualityTier.fromId(videoTierId);
		}

		public Optional<AudioQualityTier> audioTier() {
			return (audioTierId == null || audioTierId.isBlank()) ? Optional.empty() : Optional.of(AudioQualityTier.fromId(audioTierId));
		}
	}

	public record StorageResult(boolean ok, String message) {
	}

	public static final class ServerEntry {
		public UUID serverId;
		public int x, y, z;
		public String dimId;
		public String name;
		public String networkTierId; // nullable if empty
		public String hardDriveTierId; // nullable if empty
		public boolean autoDeleteOldest = false;
		public boolean hasVideoModule;
		public boolean hasAudioModule;
		public int linkedServerCount = 1;
		public String clusterSizeLabel = "1x1";
		public boolean powered = true;
		public String password = "";
		public boolean hasPassword = false;
		public String ownerUuid = "";
		public String ownerName = "";
		public boolean libraryUnlockedForViewer = false;
		public Map<String, ConnectedDevice> connectedDevices = new LinkedHashMap<>();
		public Map<String, String> bannedDevices = new LinkedHashMap<>();
		public List<ServerVideoEntry> storedVideos = new ArrayList<>();

		public ServerEntry() {
		}

		public ServerEntry(UUID serverId, BlockPos pos, String dimId, String name,
				InternetQualityTier netTier, boolean hasVideoModule, boolean hasAudioModule) {
			this(serverId, pos, dimId, name, netTier, hasVideoModule, hasAudioModule, 1, "1x1", true, "", null, false);
		}

		public ServerEntry(UUID serverId, BlockPos pos, String dimId, String name,
				InternetQualityTier netTier, boolean hasVideoModule, boolean hasAudioModule,
				int linkedServerCount, String clusterSizeLabel, boolean powered, String password) {
			this(serverId, pos, dimId, name, netTier, hasVideoModule, hasAudioModule, linkedServerCount,
					clusterSizeLabel, powered, password, null, false);
		}

		public ServerEntry(UUID serverId, BlockPos pos, String dimId, String name,
				InternetQualityTier netTier, boolean hasVideoModule, boolean hasAudioModule,
				int linkedServerCount, String clusterSizeLabel, boolean powered, String password,
				HardDriveTier hardDriveTier, boolean autoDeleteOldest) {
			this.serverId = serverId;
			this.x = pos.getX();
			this.y = pos.getY();
			this.z = pos.getZ();
			this.dimId = dimId;
			this.name = name;
			this.networkTierId = netTier != null ? netTier.getId() : null;
			this.hasVideoModule = hasVideoModule && netTier != null;
			this.hasAudioModule = hasAudioModule && netTier != null;
			this.linkedServerCount = Math.max(1, linkedServerCount);
			this.clusterSizeLabel = (clusterSizeLabel == null || clusterSizeLabel.isBlank()) ? "1x1" : clusterSizeLabel;
			this.powered = powered;
			this.password = password != null ? password : "";
			this.hasPassword = !this.password.isEmpty();
			this.hardDriveTierId = hardDriveTier != null ? hardDriveTier.getId() : null;
			this.autoDeleteOldest = autoDeleteOldest;
		}

		public BlockPos pos() {
			return new BlockPos(x, y, z);
		}

		public InternetQualityTier networkTier() {
			return (networkTierId == null || networkTierId.isBlank()) ? null : InternetQualityTier.fromId(networkTierId);
		}

		public HardDriveTier hardDriveTier() {
			return (hardDriveTierId == null || hardDriveTierId.isBlank()) ? null : HardDriveTier.fromId(hardDriveTierId);
		}

		public long maxStorageDurationMs() {
			HardDriveTier hd = hardDriveTier();
			return hd != null ? hd.getMaxDurationMs(effectiveServerCount()) : 0L;
		}

		public long usedStorageDurationMs() {
			if (storedVideos == null) return 0L;
			long sum = 0L;
			for (ServerVideoEntry v : storedVideos) {
				sum += Math.max(0L, v.durationMs);
			}
			return sum;
		}

		public long remainingStorageDurationMs() {
			return Math.max(0L, maxStorageDurationMs() - usedStorageDurationMs());
		}

		public int effectiveServerCount() {
			return Math.max(1, linkedServerCount);
		}

		public int maxDevices() {
			InternetQualityTier t = networkTier();
			return t == null ? 0 : t.getMaxServerDevices(effectiveServerCount());
		}

		public boolean isOwner(UUID playerUuid) {
			return playerUuid != null && ownerUuid != null && !ownerUuid.isBlank()
					&& ownerUuid.equals(playerUuid.toString());
		}

		public boolean verifyPassword(String supplied) {
			if (!hasPassword && (password == null || password.isEmpty())) {
				return true;
			}
			String expected = password != null ? password : "";
			return expected.equals(supplied != null ? supplied : "");
		}

		public ServerEntry copyForClient() {
			return copyForClient(false, false);
		}

		public ServerEntry copyForClient(boolean viewerIsOwner, boolean viewerUnlocked) {
			ServerEntry copy = new ServerEntry(
					serverId, pos(), dimId, name, networkTier(), hasVideoModule, hasAudioModule,
					effectiveServerCount(), clusterSizeLabel, powered, "", hardDriveTier(), autoDeleteOldest
			);
			copy.hasPassword = this.hasPassword || (this.password != null && !this.password.isEmpty());
			copy.ownerUuid = this.ownerUuid != null ? this.ownerUuid : "";
			copy.ownerName = this.ownerName != null ? this.ownerName : "";
			copy.libraryUnlockedForViewer = !copy.hasPassword || viewerUnlocked;
			copy.connectedDevices = new LinkedHashMap<>(this.connectedDevices);
			copy.bannedDevices = new LinkedHashMap<>(this.bannedDevices);
			copy.storedVideos = new ArrayList<>();
			if (this.storedVideos != null) {
				boolean canSeePrivate = viewerIsOwner || copy.libraryUnlockedForViewer;
				for (ServerVideoEntry v : this.storedVideos) {
					if (canSeePrivate || v.published) {
						copy.storedVideos.add(v);
					}
				}
			}
			return copy;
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
		public String manufacturerId = "";
		public boolean panoramic = false;

		public CameraEntry() {
		}

		public CameraEntry(BlockPos pos, String dimId, String name, boolean active,
				float yawOffset, float pitch, float zoom, UUID serverId) {
			this(pos, dimId, name, active, yawOffset, pitch, zoom, serverId, "", false);
		}

		public CameraEntry(BlockPos pos, String dimId, String name, boolean active,
				float yawOffset, float pitch, float zoom, UUID serverId, String manufacturerId) {
			this(pos, dimId, name, active, yawOffset, pitch, zoom, serverId, manufacturerId, false);
		}

		public CameraEntry(BlockPos pos, String dimId, String name, boolean active,
				float yawOffset, float pitch, float zoom, UUID serverId, String manufacturerId, boolean panoramic) {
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
			this.manufacturerId = manufacturerId != null ? manufacturerId : "";
			this.panoramic = panoramic;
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
		public String name = "Monitor-01";
		public String manufacturerId = "";

		public MonitorEntry() {
		}

		public MonitorEntry(BlockPos pos, String dimId, InternetQualityTier localTier, UUID linkedServerId,
				UUID deviceId, BlockPos camPos, String camDimId, UUID linkedVideoCamId) {
			this(pos, dimId, localTier, linkedServerId, deviceId, camPos, camDimId, linkedVideoCamId, "Monitor-01", "");
		}

		public MonitorEntry(BlockPos pos, String dimId, InternetQualityTier localTier, UUID linkedServerId,
				UUID deviceId, BlockPos camPos, String camDimId, UUID linkedVideoCamId, String name, String manufacturerId) {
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
			this.name = (name == null || name.isBlank()) ? "Monitor-01" : name;
			this.manufacturerId = manufacturerId != null ? manufacturerId : "";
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
	private final Map<String, Set<UUID>> unlockedLibraryPlayers = new ConcurrentHashMap<>();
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
		this.unlockedLibraryPlayers.clear();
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
		this.unlockedLibraryPlayers.clear();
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

	public synchronized String toClientSnapshotJson() {
		return toClientSnapshotJsonForPlayer(null);
	}

	public synchronized String toClientSnapshotJsonForPlayer(UUID viewerUuid) {
		SnapshotData safe = new SnapshotData();
		for (Map.Entry<String, ServerEntry> e : data.servers.entrySet()) {
			ServerEntry srv = e.getValue();
			boolean isOwner = viewerUuid != null && srv.isOwner(viewerUuid);
			boolean unlocked = viewerUuid != null && hasLibraryUnlocked(srv.serverId, viewerUuid);
			safe.servers.put(e.getKey(), srv.copyForClient(isOwner, unlocked));
		}
		safe.waps = data.waps;
		safe.cameras = data.cameras;
		safe.monitors = data.monitors;
		return COMPACT_GSON.toJson(safe);
	}

	public synchronized boolean unlockServerWithPassword(UUID serverId, UUID playerUuid, String suppliedPassword) {
		if (serverId == null || playerUuid == null) return false;
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null) return false;
		if (!srv.verifyPassword(suppliedPassword)) return false;
		unlockedLibraryPlayers.computeIfAbsent(serverId.toString(), k -> ConcurrentHashMap.newKeySet()).add(playerUuid);
		return true;
	}

	public synchronized boolean hasLibraryUnlocked(UUID serverId, UUID playerUuid) {
		if (serverId == null) return false;
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null) return false;
		if (!srv.hasPassword && (srv.password == null || srv.password.isEmpty())) return true;
		if (playerUuid == null) return false;
		Set<UUID> set = unlockedLibraryPlayers.get(serverId.toString());
		return set != null && set.contains(playerUuid);
	}

	public synchronized void revokePasswordSessions(UUID serverId) {
		if (serverId != null) {
			unlockedLibraryPlayers.remove(serverId.toString());
		}
	}

	public synchronized boolean hasDeviceAccess(UUID serverId, UUID deviceId) {
		if (serverId == null || deviceId == null) return false;
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null || !srv.powered) return false;
		String key = deviceId.toString();
		return srv.connectedDevices.containsKey(key) && !srv.bannedDevices.containsKey(key);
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
		registerOrUpdateServer(serverId, pos, dimId, name, netTier, hasVideo, hasAudio, 1, "1x1", true, "");
	}

	public synchronized void registerOrUpdateServer(
			UUID serverId, BlockPos pos, String dimId, String name,
			InternetQualityTier netTier, boolean hasVideo, boolean hasAudio,
			int linkedServerCount, String clusterSizeLabel, boolean powered, String password
	) {
		registerOrUpdateServer(serverId, pos, dimId, name, netTier, hasVideo, hasAudio,
				linkedServerCount, clusterSizeLabel, powered, password, null, false);
	}

	public synchronized void registerOrUpdateServer(
			UUID serverId, BlockPos pos, String dimId, String name,
			InternetQualityTier netTier, boolean hasVideo, boolean hasAudio,
			int linkedServerCount, String clusterSizeLabel, boolean powered, String password,
			HardDriveTier hardDriveTier, boolean autoDeleteOldest
	) {
		registerOrUpdateServer(serverId, pos, dimId, name, netTier, hasVideo, hasAudio,
				linkedServerCount, clusterSizeLabel, powered, password, hardDriveTier, autoDeleteOldest, null, "");
	}

	public synchronized void registerOrUpdateServer(
			UUID serverId, BlockPos pos, String dimId, String name,
			InternetQualityTier netTier, boolean hasVideo, boolean hasAudio,
			int linkedServerCount, String clusterSizeLabel, boolean powered, String password,
			HardDriveTier hardDriveTier, boolean autoDeleteOldest, UUID ownerUuid, String ownerName
	) {
		if (serverId == null || pos == null || dimId == null) return;
		ServerEntry existing = data.servers.get(serverId.toString());
		String safePass = password != null ? password : "";
		if (existing == null) {
			existing = new ServerEntry(serverId, pos, dimId, name, netTier, hasVideo, hasAudio,
					linkedServerCount, clusterSizeLabel, powered, safePass, hardDriveTier, autoDeleteOldest);
			if (ownerUuid != null) {
				existing.ownerUuid = ownerUuid.toString();
				existing.ownerName = ownerName != null ? ownerName : "";
			}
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
			existing.linkedServerCount = Math.max(1, linkedServerCount);
			existing.clusterSizeLabel = (clusterSizeLabel == null || clusterSizeLabel.isBlank()) ? "1x1" : clusterSizeLabel;
			existing.powered = powered;
			existing.password = safePass;
			existing.hasPassword = !safePass.isEmpty();
			existing.hardDriveTierId = hardDriveTier != null ? hardDriveTier.getId() : null;
			existing.autoDeleteOldest = autoDeleteOldest;
			if (ownerUuid != null) {
				existing.ownerUuid = ownerUuid.toString();
				existing.ownerName = ownerName != null ? ownerName : "";
			}
			if (existing.storedVideos == null) existing.storedVideos = new ArrayList<>();
			trimConnectedOverCap(existing, netTier);
		}
		saveToDisk();
	}

	public synchronized StorageResult addVideoToServer(UUID serverId, ServerVideoEntry entry) {
		if (serverId == null || entry == null || entry.mediaId == null) {
			return new StorageResult(false, "Invalid server or video.");
		}
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null) {
			return new StorageResult(false, "Server not found.");
		}
		if (!srv.powered) {
			return new StorageResult(false, srv.name + " is turned OFF.");
		}
		if (srv.hardDriveTier() == null) {
			return new StorageResult(false, srv.name + " has no Hard Drive Module!");
		}
		long maxMs = srv.maxStorageDurationMs();
		if (entry.durationMs > maxMs) {
			return new StorageResult(false, "Clip exceeds " + srv.name + " Hard Drive capacity (" + (maxMs / 60_000L) + "m)!");
		}
		if (srv.storedVideos == null) {
			srv.storedVideos = new ArrayList<>();
		}
		// Prevent duplicate upload of identical mediaId
		for (ServerVideoEntry ex : srv.storedVideos) {
			if (entry.mediaId.equals(ex.mediaId)) {
				return new StorageResult(true, "Already uploaded to " + srv.name + ".");
			}
		}
		while (srv.usedStorageDurationMs() + entry.durationMs > maxMs) {
			if (srv.autoDeleteOldest && !srv.storedVideos.isEmpty()) {
				srv.storedVideos.remove(0);
			} else {
				return new StorageResult(false, srv.name + " Hard Drive is full! (Auto-Delete OFF)");
			}
		}
		srv.storedVideos.add(entry);
		saveToDisk();
		return new StorageResult(true, "Saved \"" + entry.title + "\" to " + srv.name
				+ (entry.published ? " (Public)!" : " (Private — Publish manually for Public Mode)."));
	}

	public synchronized StorageResult setVideoPublished(UUID serverId, UUID mediaId, boolean published) {
		if (serverId == null || mediaId == null) {
			return new StorageResult(false, "Invalid server or video.");
		}
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null || srv.storedVideos == null) {
			return new StorageResult(false, "Server not found.");
		}
		for (ServerVideoEntry v : srv.storedVideos) {
			if (mediaId.equals(v.mediaId)) {
				v.published = published;
				saveToDisk();
				return new StorageResult(true, published
						? "Published \"" + v.title + "\" to Public Mode!"
						: "Unpublished \"" + v.title + "\" (Private Library only).");
			}
		}
		return new StorageResult(false, "Video not found on " + srv.name + ".");
	}

	public synchronized StorageResult deleteServerVideo(UUID serverId, UUID mediaId) {
		if (serverId == null || mediaId == null) {
			return new StorageResult(false, "Invalid server or video.");
		}
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null || srv.storedVideos == null) {
			return new StorageResult(false, "Server not found.");
		}
		boolean removed = srv.storedVideos.removeIf(v -> mediaId.equals(v.mediaId));
		if (!removed) {
			return new StorageResult(false, "Video not found on " + srv.name + ".");
		}
		saveToDisk();
		return new StorageResult(true, "Deleted video from " + srv.name + ".");
	}

	private static void trimConnectedOverCap(ServerEntry entry, InternetQualityTier tier) {
		if (tier == null) {
			entry.connectedDevices.clear();
			return;
		}
		int cap = tier.getMaxServerDevices(entry.effectiveServerCount());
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
		return connectDevice(serverId, deviceId, label, deviceType, ownerName, devicePos, deviceDim, "");
	}

	public synchronized ConnectResult connectDevice(
			UUID serverId, UUID deviceId, String label, String deviceType, String ownerName,
			BlockPos devicePos, String deviceDim, String providedPassword
	) {
		if (serverId == null || deviceId == null) {
			return new ConnectResult(false, "Invalid server or device ID.");
		}
		ServerEntry srv = data.servers.get(serverId.toString());
		if (srv == null) {
			return new ConnectResult(false, "Server not found or unloaded.");
		}
		if (!srv.powered) {
			return new ConnectResult(false, srv.name + " is turned OFF!");
		}
		InternetQualityTier tier = srv.networkTier();
		if (tier == null) {
			return new ConnectResult(false, srv.name + " has no Network Module installed.");
		}
		String devKey = deviceId.toString();
		if (srv.bannedDevices.containsKey(devKey)) {
			return new ConnectResult(false, "Device is BANNED on " + srv.name + "!");
		}
		if (srv.hasPassword) {
			String supplied = providedPassword != null ? providedPassword : "";
			String expected = srv.password != null ? srv.password : "";
			if (!expected.equals(supplied)) {
				return new ConnectResult(false, "Incorrect password for " + srv.name + "!");
			}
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
		int maxCap = srv.maxDevices();
		if (!srv.connectedDevices.containsKey(devKey) && srv.connectedDevices.size() >= maxCap) {
			return new ConnectResult(false, srv.name + " is full (" + maxCap + "/" + maxCap + " devices)!");
		}
		srv.connectedDevices.put(devKey, new ConnectedDevice(deviceId, label, deviceType, ownerName));
		saveToDisk();
		return new ConnectResult(true, "Connected to " + srv.name + " (" + srv.connectedDevices.size()
				+ "/" + maxCap + ")");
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
		if (!srv.powered) {
			return StreamedModules.none(srv.name + " is OFF");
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
		registerOrUpdateCamera(pos, dimId, name, active, yawOffset, pitch, zoom, serverId, "");
	}

	public synchronized void registerOrUpdateCamera(
			BlockPos pos, String dimId, String name, boolean active,
			float yawOffset, float pitch, float zoom, UUID serverId, String manufacturerId
	) {
		registerOrUpdateCamera(pos, dimId, name, active, yawOffset, pitch, zoom, serverId, manufacturerId, false);
	}

	public synchronized void registerOrUpdateCamera(
			BlockPos pos, String dimId, String name, boolean active,
			float yawOffset, float pitch, float zoom, UUID serverId, String manufacturerId, boolean panoramic
	) {
		if (pos == null || dimId == null) return;
		data.cameras.put(blockKey(pos, dimId),
				new CameraEntry(pos, dimId, name, active, yawOffset, pitch, zoom, serverId, manufacturerId, panoramic));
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
		registerOrUpdateMonitor(pos, dimId, localTier, linkedServerId, deviceId, camPos, camDimId, linkedVideoCamId, "Monitor-01", "");
	}

	public synchronized void registerOrUpdateMonitor(
			BlockPos pos, String dimId, InternetQualityTier localTier, UUID linkedServerId,
			UUID deviceId, BlockPos camPos, String camDimId, UUID linkedVideoCamId,
			String name, String manufacturerId
	) {
		if (pos == null || dimId == null) return;
		data.monitors.put(blockKey(pos, dimId),
				new MonitorEntry(pos, dimId, localTier, linkedServerId, deviceId, camPos, camDimId, linkedVideoCamId, name, manufacturerId));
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
