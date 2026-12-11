package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.ManufacturerIdHelper;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.WirelessNetworkGraph;
import com.flopper.mediacraft.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MonitorBlockEntity extends BlockEntity {
	private static final Set<MonitorBlockEntity> LOADED_MONITORS =
			Collections.newSetFromMap(new ConcurrentHashMap<>());

	private BlockPos controllerPos;
	private int screenWidth = 1;
	private int screenHeight = 1;
	private boolean isController = true;

	private UUID deviceId = UUID.randomUUID();
	private String monitorName = "Monitor-01";
	private String manufacturerId = ManufacturerIdHelper.generate();
	private int moduleSourceMode = 0;
	private Optional<BlockPos> linkedCameraPos = Optional.empty();
	private Optional<Identifier> linkedCameraDim = Optional.empty();
	private Optional<UUID> linkedVideoCameraId = Optional.empty();
	private String linkedVideoCameraLabel = "";
	private Optional<UUID> linkedServerId = Optional.empty();

	private ItemStack insertedFlashDrive = ItemStack.EMPTY;
	// Monitors always start with NO Internet Module installed (never Copper by default)
	private ItemStack insertedInternetModule = ItemStack.EMPTY;
	private Optional<UUID> serverVideoMediaId = Optional.empty();
	private String serverVideoTitle = "";
	private boolean videoPlaying = false;
	private boolean videoLooping = true;
	private boolean alternateClips = false;

	private transient BlockPos cachedRedstoneCam = null;
	private transient long cachedRedstoneTimeMs = 0L;
	private transient boolean cachedRedstoneResult = false;

	public MonitorBlockEntity(BlockPos pos, BlockState state) {
		super(ModBlockEntities.MONITOR, pos, state);
		this.controllerPos = pos;
		LOADED_MONITORS.add(this);
	}

	public static Set<MonitorBlockEntity> getLoadedMonitors() {
		return LOADED_MONITORS;
	}

	@Override
	public void setLevel(Level level) {
		super.setLevel(level);
		if (!level.isClientSide() && isController) {
			pushToServerRegistry();
		}
	}

	@Override
	public void setRemoved() {
		// Do NOT remove from MediaNetworkState here — chunk unloads on dimension travel would wipe cross-dim links!
		LOADED_MONITORS.remove(this);
		super.setRemoved();
	}

	public BlockPos getControllerPos() {
		return controllerPos != null ? controllerPos : worldPosition;
	}

	public int getScreenWidth() {
		return Math.max(1, screenWidth);
	}

	public int getScreenHeight() {
		return Math.max(1, screenHeight);
	}

	public boolean isController() {
		return isController;
	}

	public UUID getDeviceId() {
		if (deviceId == null) {
			deviceId = UUID.randomUUID();
		}
		return deviceId;
	}

	public String getMonitorName() {
		return (monitorName == null || monitorName.isBlank()) ? "Monitor-01" : monitorName;
	}

	public String getManufacturerId() {
		if (!ManufacturerIdHelper.isValid(manufacturerId)) {
			manufacturerId = ManufacturerIdHelper.generate();
		}
		return manufacturerId;
	}

	public int getModuleSourceMode() {
		return Math.max(0, Math.min(2, moduleSourceMode));
	}

	public void renameMonitor(String name) {
		String clean = (name == null || name.isBlank()) ? "Monitor-01" : name.trim();
		if (clean.length() > 32) {
			clean = clean.substring(0, 32);
		}
		this.monitorName = clean;
		syncToClients();
	}

	public void setModuleSourceMode(int mode) {
		this.moduleSourceMode = Math.max(0, Math.min(2, mode));
		syncToClients();
	}

	public Optional<BlockPos> getLinkedCameraPos() {
		return linkedCameraPos;
	}

	public Optional<Identifier> getLinkedCameraDim() {
		return linkedCameraDim;
	}

	public Optional<UUID> getLinkedVideoCameraId() {
		return linkedVideoCameraId;
	}

	public String getLinkedVideoCameraLabel() {
		return linkedVideoCameraLabel != null ? linkedVideoCameraLabel : "";
	}

	public Optional<UUID> getLinkedServerId() {
		return linkedServerId;
	}

	public ItemStack getInsertedFlashDrive() {
		return insertedFlashDrive;
	}

	public ItemStack getInsertedInternetModule() {
		return insertedInternetModule;
	}

	public Optional<InternetQualityTier> getLocalInternetTier() {
		if (insertedInternetModule.getItem() instanceof InternetUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
	}

	public Optional<InternetQualityTier> getInternetTier() {
		return getLocalInternetTier();
	}

	public WirelessNetworkGraph.EffectiveConnection inspectInternetCoverage(Level lvl) {
		if (lvl == null) return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		String monDim = lvl.dimension().identifier().toString();
		Optional<UUID> srvId = getModuleSourceMode() == 2 ? Optional.empty() : linkedServerId;
		if (lvl.isClientSide()) {
			return MediaCraftClientHooks.get().inspectClientMonitorCoverage(
					getControllerPos(), monDim, getLocalInternetTier(), srvId, getDeviceId()
			);
		}
		return MediaNetworkState.getServerState().inspectDeviceInternet(
				getControllerPos(), monDim, getLocalInternetTier(), srvId, getDeviceId()
		);
	}

	public WirelessNetworkGraph.EffectiveConnection resolveWirelessConnection(
			Level lvl, BlockPos targetPos, Identifier targetDim
	) {
		if (lvl == null || targetPos == null) {
			return WirelessNetworkGraph.EffectiveConnection.DISCONNECTED;
		}
		String monDim = lvl.dimension().identifier().toString();
		String tDim = targetDim != null ? targetDim.toString() : monDim;
		Optional<UUID> srvId = getModuleSourceMode() == 2 ? Optional.empty() : linkedServerId;
		if (lvl.isClientSide()) {
			return MediaCraftClientHooks.get().resolveClientMonitorConnection(
					getControllerPos(), monDim, getLocalInternetTier(), srvId, getDeviceId(), targetPos, tDim
			);
		}
		return MediaNetworkState.getServerState().canMonitorReachTarget(
				getControllerPos(), monDim, getLocalInternetTier(), srvId, getDeviceId(), targetPos, tDim
		);
	}

	public boolean canConnectToCamera(Level lvl, BlockPos camPos) {
		Identifier dim = lvl != null ? lvl.dimension().identifier() : null;
		return canConnectToCamera(lvl, camPos, dim);
	}

	public boolean canConnectToCamera(Level lvl, BlockPos camPos, Identifier camDim) {
		if (lvl == null || camPos == null) return false;
		String monDim = lvl.dimension().identifier().toString();
		String targetDim = camDim != null ? camDim.toString() : monDim;

		WirelessNetworkGraph.EffectiveConnection netConn = resolveWirelessConnection(lvl, camPos, camDim);
		if (netConn.effectiveTier() != null) {
			return netConn.connected();
		}
		if (!monDim.equals(targetDim)) {
			return false;
		}
		long now = System.currentTimeMillis();
		if (camPos.equals(cachedRedstoneCam) && (now - cachedRedstoneTimeMs) < 1000L) {
			return cachedRedstoneResult;
		}
		boolean linked = RedstoneLinkHelper.isConnectedByRedstone(
				lvl, getControllerPos(), getScreenWidth(), getScreenHeight(), getFacing(), camPos
		);
		cachedRedstoneCam = camPos;
		cachedRedstoneTimeMs = now;
		cachedRedstoneResult = linked;
		return linked;
	}

	public boolean isVideoPlaying() {
		return videoPlaying;
	}

	public boolean isVideoLooping() {
		return videoLooping;
	}

	public boolean isAlternateClips() {
		return alternateClips;
	}

	public Direction getFacing() {
		BlockState st = getBlockState();
		return st.hasProperty(MonitorBlock.FACING) ? st.getValue(MonitorBlock.FACING) : Direction.NORTH;
	}

	public void applyMultiblockLayout(BlockPos controllerPos, int width, int height, boolean isController) {
		boolean changed = !controllerPos.equals(this.controllerPos)
				|| this.screenWidth != width
				|| this.screenHeight != height
				|| this.isController != isController;
		this.controllerPos = controllerPos;
		this.screenWidth = width;
		this.screenHeight = height;
		this.isController = isController;
		if (changed) {
			syncToClients();
		}
	}

	public Optional<UUID> getServerVideoMediaId() {
		return serverVideoMediaId != null ? serverVideoMediaId : Optional.empty();
	}

	public String getServerVideoTitle() {
		return serverVideoTitle != null ? serverVideoTitle : "";
	}

	public void setPlayingServerVideo(Optional<UUID> mediaId, String title) {
		this.serverVideoMediaId = mediaId != null ? mediaId : Optional.empty();
		this.serverVideoTitle = (this.serverVideoMediaId.isPresent() && title != null) ? title : "";
		if (this.serverVideoMediaId.isPresent()) {
			this.linkedCameraPos = Optional.empty();
			this.linkedCameraDim = Optional.empty();
			this.linkedVideoCameraId = Optional.empty();
			this.linkedVideoCameraLabel = "";
			this.videoPlaying = true;
			this.videoLooping = true;
		} else if (this.insertedFlashDrive.isEmpty()) {
			this.videoPlaying = false;
		}
		syncToClients();
	}

	public void setLinkedCameraPos(Optional<BlockPos> cameraPos) {
		setLinkedCamera(cameraPos, Optional.empty());
	}

	public void setLinkedCamera(Optional<BlockPos> cameraPos, Optional<Identifier> cameraDim) {
		this.linkedCameraPos = cameraPos != null ? cameraPos : Optional.empty();
		this.linkedCameraDim = (this.linkedCameraPos.isPresent() && cameraDim != null) ? cameraDim : Optional.empty();
		if (this.linkedCameraPos.isPresent()) {
			this.linkedVideoCameraId = Optional.empty();
			this.linkedVideoCameraLabel = "";
			this.serverVideoMediaId = Optional.empty();
			this.serverVideoTitle = "";
			this.videoPlaying = false;
		}
		syncToClients();
	}

	public void setLinkedVideoCamera(Optional<UUID> videoCamId, String label) {
		this.linkedVideoCameraId = videoCamId != null ? videoCamId : Optional.empty();
		this.linkedVideoCameraLabel = (this.linkedVideoCameraId.isPresent() && label != null) ? label : "";
		if (this.linkedVideoCameraId.isPresent()) {
			this.linkedCameraPos = Optional.empty();
			this.linkedCameraDim = Optional.empty();
			this.serverVideoMediaId = Optional.empty();
			this.serverVideoTitle = "";
			this.videoPlaying = false;
		}
		syncToClients();
	}

	public void setLinkedServerId(Optional<UUID> serverId) {
		this.linkedServerId = serverId != null ? serverId : Optional.empty();
		if (this.linkedServerId.isEmpty() && this.serverVideoMediaId.isPresent()) {
			this.serverVideoMediaId = Optional.empty();
			this.serverVideoTitle = "";
			if (this.insertedFlashDrive.isEmpty()) {
				this.videoPlaying = false;
			}
		}
		this.cachedRedstoneCam = null;
		this.cachedRedstoneTimeMs = 0L;
		syncToClients();
	}

	public void setInsertedFlashDrive(ItemStack drive) {
		this.insertedFlashDrive = drive.isEmpty() ? ItemStack.EMPTY : drive.copyWithCount(1);
		if (this.insertedFlashDrive.isEmpty() && this.serverVideoMediaId.isEmpty()) {
			this.videoPlaying = false;
		}
		syncToClients();
	}

	public void setInsertedInternetModule(ItemStack module) {
		this.insertedInternetModule = module.isEmpty() ? ItemStack.EMPTY : module.copyWithCount(1);
		this.cachedRedstoneCam = null;
		this.cachedRedstoneTimeMs = 0L;
		syncToClients();
	}

	public void setVideoPlayback(boolean playing, boolean looping) {
		this.videoPlaying = playing && (!this.insertedFlashDrive.isEmpty() || this.serverVideoMediaId.isPresent());
		this.videoLooping = looping;
		if (this.videoPlaying) {
			this.linkedCameraPos = Optional.empty();
			this.linkedCameraDim = Optional.empty();
			this.linkedVideoCameraId = Optional.empty();
			this.linkedVideoCameraLabel = "";
		}
		syncToClients();
	}

	public void setAlternateClips(boolean alternate) {
		this.alternateClips = alternate;
		syncToClients();
	}

	public boolean hasPersistentMediaState() {
		return !insertedFlashDrive.isEmpty()
				|| !insertedInternetModule.isEmpty()
				|| linkedCameraPos.isPresent()
				|| linkedVideoCameraId.isPresent()
				|| serverVideoMediaId.isPresent()
				|| linkedServerId.isPresent();
	}

	public void transferMediaStateFrom(MonitorBlockEntity source) {
		if (source == null || source == this) {
			return;
		}
		this.linkedCameraPos = source.linkedCameraPos;
		this.linkedCameraDim = source.linkedCameraDim;
		this.linkedVideoCameraId = source.linkedVideoCameraId;
		this.linkedVideoCameraLabel = source.linkedVideoCameraLabel;
		this.serverVideoMediaId = source.serverVideoMediaId;
		this.serverVideoTitle = source.serverVideoTitle;
		this.linkedServerId = source.linkedServerId;
		this.monitorName = source.getMonitorName();
		this.manufacturerId = source.getManufacturerId();
		this.moduleSourceMode = source.getModuleSourceMode();
		this.insertedFlashDrive = source.insertedFlashDrive.isEmpty()
				? ItemStack.EMPTY
				: source.insertedFlashDrive.copy();
		this.insertedInternetModule = source.insertedInternetModule.isEmpty()
				? ItemStack.EMPTY
				: source.insertedInternetModule.copy();
		this.videoPlaying = source.videoPlaying && (!this.insertedFlashDrive.isEmpty() || this.serverVideoMediaId.isPresent());
		this.videoLooping = source.videoLooping;
		this.alternateClips = source.alternateClips;
		this.cachedRedstoneCam = null;
		syncToClients();
	}

	public void clearMediaStateWithoutSync() {
		this.linkedCameraPos = Optional.empty();
		this.linkedCameraDim = Optional.empty();
		this.linkedVideoCameraId = Optional.empty();
		this.linkedVideoCameraLabel = "";
		this.serverVideoMediaId = Optional.empty();
		this.serverVideoTitle = "";
		this.linkedServerId = Optional.empty();
		this.insertedFlashDrive = ItemStack.EMPTY;
		this.insertedInternetModule = ItemStack.EMPTY;
		this.videoPlaying = false;
	}

	public void pushToServerRegistry() {
		if (level instanceof ServerLevel sl) {
			String monDim = sl.dimension().identifier().toString();
			if (isController) {
				String camDim = linkedCameraDim.map(Identifier::toString).orElse(monDim);
				MediaNetworkState.getServerState().registerOrUpdateMonitor(
						worldPosition, monDim, getLocalInternetTier().orElse(null),
						linkedServerId.orElse(null), getDeviceId(),
						linkedCameraPos.orElse(null), camDim, linkedVideoCameraId.orElse(null),
						getMonitorName(), getManufacturerId()
				);
			} else {
				MediaNetworkState.getServerState().removeMonitor(worldPosition, monDim);
			}
		}
	}

	private void syncToClients() {
		setChanged();
		pushToServerRegistry();
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		output.store("ControllerPos", BlockPos.CODEC, getControllerPos());
		output.putInt("ScreenW", screenWidth);
		output.putInt("ScreenH", screenHeight);
		output.putBoolean("IsController", isController);
		output.store("DeviceId", UUIDUtil.CODEC, getDeviceId());
		output.putString("MonitorName", getMonitorName());
		output.putString("ManufacturerId", getManufacturerId());
		output.putInt("ModuleSourceMode", getModuleSourceMode());
		linkedCameraPos.ifPresent(p -> output.store("LinkedCam", BlockPos.CODEC, p));
		linkedCameraDim.ifPresent(d -> output.store("LinkedCamDim", Identifier.CODEC, d));
		linkedVideoCameraId.ifPresent(id -> output.store("LinkedVideoCam", UUIDUtil.CODEC, id));
		if (linkedVideoCameraLabel != null && !linkedVideoCameraLabel.isEmpty()) {
			output.putString("LinkedVideoCamLabel", linkedVideoCameraLabel);
		}
		linkedServerId.ifPresent(id -> output.store("LinkedServer", UUIDUtil.CODEC, id));
		serverVideoMediaId.ifPresent(id -> output.store("ServerVideoId", UUIDUtil.CODEC, id));
		if (serverVideoTitle != null && !serverVideoTitle.isEmpty()) {
			output.putString("ServerVideoTitle", serverVideoTitle);
		}
		if (!insertedFlashDrive.isEmpty()) {
			output.store("FlashDrive", ItemStack.CODEC, insertedFlashDrive);
		}
		if (!insertedInternetModule.isEmpty()) {
			output.store("InternetModule", ItemStack.CODEC, insertedInternetModule);
		}
		output.putBoolean("VideoPlaying", videoPlaying);
		output.putBoolean("VideoLooping", videoLooping);
		output.putBoolean("AlternateClips", alternateClips);
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		this.controllerPos = input.read("ControllerPos", BlockPos.CODEC).orElse(worldPosition);
		this.screenWidth = Math.max(1, input.getIntOr("ScreenW", 1));
		this.screenHeight = Math.max(1, input.getIntOr("ScreenH", 1));
		this.isController = input.getBooleanOr("IsController", true);
		this.deviceId = input.read("DeviceId", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
		this.monitorName = input.getStringOr("MonitorName", "Monitor-01");
		this.manufacturerId = ManufacturerIdHelper.ensureValid(input.getStringOr("ManufacturerId", ""));
		this.moduleSourceMode = Math.max(0, Math.min(2, input.getIntOr("ModuleSourceMode", 0)));
		this.linkedCameraPos = input.read("LinkedCam", BlockPos.CODEC);
		this.linkedCameraDim = input.read("LinkedCamDim", Identifier.CODEC);
		this.linkedVideoCameraId = input.read("LinkedVideoCam", UUIDUtil.CODEC);
		this.linkedVideoCameraLabel = input.getStringOr("LinkedVideoCamLabel", "");
		this.linkedServerId = input.read("LinkedServer", UUIDUtil.CODEC);
		this.serverVideoMediaId = input.read("ServerVideoId", UUIDUtil.CODEC);
		this.serverVideoTitle = input.getStringOr("ServerVideoTitle", "");
		this.insertedFlashDrive = input.read("FlashDrive", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.insertedInternetModule = input.read("InternetModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.videoPlaying = input.getBooleanOr("VideoPlaying", false);
		this.videoLooping = input.getBooleanOr("VideoLooping", true);
		this.alternateClips = input.getBooleanOr("AlternateClips", false);
		LOADED_MONITORS.add(this);
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		return saveWithoutMetadata(registries);
	}

	@Override
	public Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}
}
