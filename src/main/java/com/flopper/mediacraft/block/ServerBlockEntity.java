package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.HardDriveTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.AudioUpgradeModuleItem;
import com.flopper.mediacraft.item.HardDriveModuleItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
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
import java.util.function.Consumer;

/**
 * Network Server BlockEntity (supports linked square/rectangle same-facing clusters):
 * - Holds an Internet Upgrade Module defining range, max connected devices (3/6/9/16/50 + cluster bonus),
 *   and cross-dimensional capability (Diamond/Netherite).
 * - Holds Video and Audio Upgrade Modules that MUST match the Server Network Module tier.
 * - Supports turning ON/OFF and optional connection password.
 */
public class ServerBlockEntity extends BlockEntity {
	private static final Set<ServerBlockEntity> LOADED_SERVERS =
			Collections.newSetFromMap(new ConcurrentHashMap<>());

	private BlockPos controllerPos;
	private int clusterWidth = 1;
	private int clusterHeight = 1;
	private int clusterDepth = 1;
	private int totalClusterCount = 1;
	private boolean wiredCluster = false;
	private boolean isController = true;

	private UUID serverId = UUID.randomUUID();
	private String serverName = "Server-01";
	private boolean powered = true;
	private String password = "";
	private boolean hasPasswordClient = false;
	private boolean autoDeleteOldest = false;
	private UUID ownerUuid = null;
	private String ownerName = "";

	private ItemStack networkModule = ItemStack.EMPTY;
	private ItemStack videoModule = ItemStack.EMPTY;
	private ItemStack audioModule = ItemStack.EMPTY;
	private ItemStack hardDriveModule = ItemStack.EMPTY;

	public ServerBlockEntity(BlockPos pos, BlockState state) {
		super(ModBlockEntities.SERVER, pos, state);
		this.controllerPos = pos;
		LOADED_SERVERS.add(this);
	}

	public static Set<ServerBlockEntity> getLoadedServers() {
		return LOADED_SERVERS;
	}

	public BlockPos getControllerPos() {
		return controllerPos != null ? controllerPos : worldPosition;
	}

	public int getClusterWidth() {
		return Math.max(1, clusterWidth);
	}

	public int getClusterHeight() {
		return Math.max(1, clusterHeight);
	}

	public int getClusterDepth() {
		return Math.max(1, clusterDepth);
	}

	public int getClusterServerCount() {
		return Math.max(getClusterWidth() * getClusterHeight() * getClusterDepth(), Math.max(1, totalClusterCount));
	}

	public boolean isWiredCluster() {
		return wiredCluster;
	}

	public String getClusterSizeLabel() {
		if (wiredCluster) {
			return getClusterServerCount() + "u Wire";
		}
		if (getClusterDepth() > 1 && getClusterHeight() == 1) {
			return getClusterWidth() + "x" + getClusterDepth();
		}
		return getClusterWidth() + "x" + getClusterHeight();
	}

	public boolean isController() {
		return isController;
	}

	public UUID getServerId() {
		if (serverId == null) {
			serverId = UUID.randomUUID();
		}
		return serverId;
	}

	public String getServerName() {
		return serverName;
	}

	public boolean isPowered() {
		return powered;
	}

	public String getPassword() {
		return password != null ? password : "";
	}

	public boolean hasPassword() {
		if (level != null && level.isClientSide()) {
			return hasPasswordClient;
		}
		return password != null && !password.isEmpty();
	}

	public ItemStack getNetworkModule() {
		return networkModule;
	}

	public ItemStack getVideoModule() {
		return videoModule;
	}

	public ItemStack getAudioModule() {
		return audioModule;
	}

	public ItemStack getHardDriveModule() {
		return hardDriveModule;
	}

	public boolean isAutoDeleteOldest() {
		return autoDeleteOldest;
	}

	public UUID getOwnerUuid() {
		return ownerUuid;
	}

	public String getOwnerName() {
		return ownerName != null ? ownerName : "";
	}

	public boolean isOwner(UUID playerUuid) {
		return ownerUuid != null && playerUuid != null && ownerUuid.equals(playerUuid);
	}

	public void setOwner(UUID uuid, String name) {
		if (uuid == null) return;
		this.ownerUuid = uuid;
		this.ownerName = (name == null || name.isBlank()) ? "Owner" : name.trim();
		syncToClientsAndRegistry();
	}

	public boolean verifyPassword(String supplied) {
		if (!hasPassword()) {
			return true;
		}
		return getPassword().equals(supplied != null ? supplied : "");
	}

	public void assignFreshServerId() {
		this.serverId = UUID.randomUUID();
		syncToClientsAndRegistry();
	}

	public Optional<HardDriveTier> getHardDriveTier() {
		if (hardDriveModule.getItem() instanceof HardDriveModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
	}

	public long getEffectiveMaxStorageMs() {
		return getHardDriveTier()
				.map(t -> t.getMaxDurationMs(getClusterServerCount()))
				.orElse(0L);
	}

	public Direction getFacing() {
		BlockState st = getBlockState();
		return st.hasProperty(ServerBlock.FACING) ? st.getValue(ServerBlock.FACING) : Direction.NORTH;
	}

	public Optional<InternetQualityTier> getNetworkTier() {
		if (networkModule.getItem() instanceof InternetUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
	}

	public int getEffectiveMaxDevices() {
		return getNetworkTier()
				.map(t -> t.getMaxServerDevices(getClusterServerCount()))
				.orElse(0);
	}

	public Optional<VideoQualityTier> getVideoTier() {
		if (videoModule.getItem() instanceof VideoUpgradeModuleItem mod
				&& getNetworkTier().isPresent()
				&& getNetworkTier().get().matchesVideoTier(mod.getTier())) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
	}

	public Optional<AudioQualityTier> getAudioTier() {
		if (audioModule.getItem() instanceof AudioUpgradeModuleItem mod
				&& getNetworkTier().isPresent()
				&& getNetworkTier().get().matchesAudioTier(mod.getTier())) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
	}

	public void renameServer(String name) {
		String clean = (name == null || name.isBlank()) ? "Server-01" : name.trim();
		if (clean.length() > 32) {
			clean = clean.substring(0, 32);
		}
		this.serverName = clean;
		syncToClientsAndRegistry();
	}

	public void setPowered(boolean powered) {
		if (this.powered == powered) {
			return;
		}
		this.powered = powered;
		syncClusterPoweredBlockStates();
		syncToClientsAndRegistry();
	}

	public void setPassword(String pass) {
		String clean = pass != null ? pass.trim() : "";
		if (clean.length() > 32) {
			clean = clean.substring(0, 32);
		}
		this.password = clean;
		this.hasPasswordClient = !clean.isEmpty();
		syncToClientsAndRegistry();
	}

	public void setNetworkModule(ItemStack nextMod, Consumer<ItemStack> displacedConsumer) {
		this.networkModule = nextMod.isEmpty() ? ItemStack.EMPTY : nextMod.copyWithCount(1);
		Optional<InternetQualityTier> nextTier = getNetworkTier();
		if (nextTier.isEmpty()) {
			if (!videoModule.isEmpty()) {
				if (displacedConsumer != null) displacedConsumer.accept(videoModule.copy());
				videoModule = ItemStack.EMPTY;
			}
			if (!audioModule.isEmpty()) {
				if (displacedConsumer != null) displacedConsumer.accept(audioModule.copy());
				audioModule = ItemStack.EMPTY;
			}
		} else {
			InternetQualityTier nt = nextTier.get();
			if (videoModule.getItem() instanceof VideoUpgradeModuleItem vm && !nt.matchesVideoTier(vm.getTier())) {
				if (displacedConsumer != null) displacedConsumer.accept(videoModule.copy());
				videoModule = ItemStack.EMPTY;
			}
			if (audioModule.getItem() instanceof AudioUpgradeModuleItem am && !nt.matchesAudioTier(am.getTier())) {
				if (displacedConsumer != null) displacedConsumer.accept(audioModule.copy());
				audioModule = ItemStack.EMPTY;
			}
		}
		syncToClientsAndRegistry();
	}

	public boolean setVideoModule(ItemStack nextVideo) {
		if (nextVideo.isEmpty()) {
			this.videoModule = ItemStack.EMPTY;
			syncToClientsAndRegistry();
			return true;
		}
		Optional<InternetQualityTier> netTier = getNetworkTier();
		if (netTier.isEmpty() || !(nextVideo.getItem() instanceof VideoUpgradeModuleItem vm)) {
			return false;
		}
		if (!netTier.get().matchesVideoTier(vm.getTier())) {
			return false;
		}
		this.videoModule = nextVideo.copyWithCount(1);
		syncToClientsAndRegistry();
		return true;
	}

	public boolean setAudioModule(ItemStack nextAudio) {
		if (nextAudio.isEmpty()) {
			this.audioModule = ItemStack.EMPTY;
			syncToClientsAndRegistry();
			return true;
		}
		Optional<InternetQualityTier> netTier = getNetworkTier();
		if (netTier.isEmpty() || !(nextAudio.getItem() instanceof AudioUpgradeModuleItem am)) {
			return false;
		}
		if (!netTier.get().matchesAudioTier(am.getTier())) {
			return false;
		}
		this.audioModule = nextAudio.copyWithCount(1);
		syncToClientsAndRegistry();
		return true;
	}

	public void setHardDriveModule(ItemStack nextHd) {
		this.hardDriveModule = nextHd.isEmpty() ? ItemStack.EMPTY : nextHd.copyWithCount(1);
		syncToClientsAndRegistry();
	}

	public void setAutoDeleteOldest(boolean autoDeleteOldest) {
		this.autoDeleteOldest = autoDeleteOldest;
		syncToClientsAndRegistry();
	}

	public void applyClusterLayout(BlockPos controllerPos, int width, int height, int depth, boolean isController) {
		applyNetworkLayout(controllerPos, width, height, depth, width * height * depth, false, isController);
	}

	public void applyNetworkLayout(
			BlockPos controllerPos,
			int width,
			int height,
			int depth,
			int totalCount,
			boolean wired,
			boolean isController
	) {
		boolean changed = !controllerPos.equals(this.controllerPos)
				|| this.clusterWidth != width
				|| this.clusterHeight != height
				|| this.clusterDepth != depth
				|| this.totalClusterCount != totalCount
				|| this.wiredCluster != wired
				|| this.isController != isController;
		this.controllerPos = controllerPos;
		this.clusterWidth = Math.max(1, width);
		this.clusterHeight = Math.max(1, height);
		this.clusterDepth = Math.max(1, depth);
		this.totalClusterCount = Math.max(1, totalCount);
		this.wiredCluster = wired;
		this.isController = isController;
		if (changed) {
			syncToClientsAndRegistry();
		} else if (isController) {
			pushToServerRegistry();
		}
	}

	public void syncPoweredBlockState(boolean nextPowered) {
		if (level != null && !level.isClientSide()) {
			BlockState st = getBlockState();
			if (st.hasProperty(ServerBlock.POWERED) && st.getValue(ServerBlock.POWERED) != nextPowered) {
				level.setBlock(worldPosition, st.setValue(ServerBlock.POWERED, nextPowered), 3);
			}
		}
	}

	private void syncClusterPoweredBlockStates() {
		if (!(level instanceof ServerLevel sl)) return;
		BlockPos ctrlPos = getControllerPos();
		for (ServerBlockEntity other : LOADED_SERVERS) {
			if (other.getLevel() == sl && ctrlPos.equals(other.getControllerPos())) {
				other.powered = this.powered;
				other.syncPoweredBlockState(this.powered);
			}
		}
	}

	public boolean hasPersistentState() {
		return !networkModule.isEmpty()
				|| !videoModule.isEmpty()
				|| !audioModule.isEmpty()
				|| !hardDriveModule.isEmpty()
				|| autoDeleteOldest
				|| !powered
				|| ownerUuid != null
				|| (password != null && !password.isEmpty())
				|| !"Server-01".equals(serverName);
	}

	public void transferStateFrom(ServerBlockEntity source) {
		if (source == null || source == this) {
			return;
		}
		this.serverId = source.getServerId();
		this.serverName = source.serverName;
		this.powered = source.powered;
		this.password = source.password;
		this.hasPasswordClient = !this.password.isEmpty();
		this.autoDeleteOldest = source.autoDeleteOldest;
		this.ownerUuid = source.ownerUuid;
		this.ownerName = source.ownerName;
		this.networkModule = source.networkModule.isEmpty() ? ItemStack.EMPTY : source.networkModule.copy();
		this.videoModule = source.videoModule.isEmpty() ? ItemStack.EMPTY : source.videoModule.copy();
		this.audioModule = source.audioModule.isEmpty() ? ItemStack.EMPTY : source.audioModule.copy();
		this.hardDriveModule = source.hardDriveModule.isEmpty() ? ItemStack.EMPTY : source.hardDriveModule.copy();
		syncToClientsAndRegistry();
	}

	public void clearStateWithoutSync() {
		this.networkModule = ItemStack.EMPTY;
		this.videoModule = ItemStack.EMPTY;
		this.audioModule = ItemStack.EMPTY;
		this.hardDriveModule = ItemStack.EMPTY;
		this.autoDeleteOldest = false;
		this.password = "";
		this.hasPasswordClient = false;
	}

	public void pushToServerRegistry() {
		if (level instanceof ServerLevel sl) {
			if (isController) {
				MediaNetworkState.getServerState().registerOrUpdateServer(
						getServerId(),
						worldPosition,
						sl.dimension().identifier().toString(),
						serverName,
						getNetworkTier().orElse(null),
						getVideoTier().isPresent(),
						getAudioTier().isPresent(),
						getClusterServerCount(),
						getClusterSizeLabel(),
						powered,
						getPassword(),
						getHardDriveTier().orElse(null),
						autoDeleteOldest,
						ownerUuid,
						ownerName
				);
			} else {
				// Non-controller cluster blocks never register duplicate server entries
				MediaNetworkState.getServerState().removeServer(getServerId());
			}
		}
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
		// NOTE: Do NOT remove from MediaNetworkState here — setRemoved() also fires on chunk unload
		// (e.g. when changing dimensions). Block removal cleanup is handled by ServerBlock.playerWillDestroy/removal.
		LOADED_SERVERS.remove(this);
		super.setRemoved();
	}

	private void syncToClientsAndRegistry() {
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
		output.putInt("ClusterW", clusterWidth);
		output.putInt("ClusterH", clusterHeight);
		output.putInt("ClusterD", clusterDepth);
		output.putInt("TotalClusterCount", totalClusterCount);
		output.putBoolean("WiredCluster", wiredCluster);
		output.putBoolean("IsController", isController);
		output.store("ServerId", UUIDUtil.CODEC, getServerId());
		output.putString("ServerName", serverName);
		output.putBoolean("Powered", powered);
		output.putBoolean("AutoDeleteOldest", autoDeleteOldest);
		if (ownerUuid != null) {
			output.store("OwnerUuid", UUIDUtil.CODEC, ownerUuid);
		}
		if (ownerName != null && !ownerName.isEmpty()) {
			output.putString("OwnerName", ownerName);
		}
		if (password != null && !password.isEmpty()) {
			output.putString("ServerPassword", password);
		}
		if (!networkModule.isEmpty()) {
			output.store("NetModule", ItemStack.CODEC, networkModule);
		}
		if (!videoModule.isEmpty()) {
			output.store("VideoModule", ItemStack.CODEC, videoModule);
		}
		if (!audioModule.isEmpty()) {
			output.store("AudioModule", ItemStack.CODEC, audioModule);
		}
		if (!hardDriveModule.isEmpty()) {
			output.store("HardDriveModule", ItemStack.CODEC, hardDriveModule);
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		this.controllerPos = input.read("ControllerPos", BlockPos.CODEC).orElse(worldPosition);
		this.clusterWidth = Math.max(1, input.getIntOr("ClusterW", 1));
		this.clusterHeight = Math.max(1, input.getIntOr("ClusterH", 1));
		this.clusterDepth = Math.max(1, input.getIntOr("ClusterD", 1));
		this.totalClusterCount = Math.max(1, input.getIntOr("TotalClusterCount", this.clusterWidth * this.clusterHeight * this.clusterDepth));
		this.wiredCluster = input.getBooleanOr("WiredCluster", false);
		this.isController = input.getBooleanOr("IsController", true);
		this.serverId = input.read("ServerId", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
		this.serverName = input.getStringOr("ServerName", "Server-01");
		this.powered = input.getBooleanOr("Powered", true);
		this.autoDeleteOldest = input.getBooleanOr("AutoDeleteOldest", false);
		this.ownerUuid = input.read("OwnerUuid", UUIDUtil.CODEC).orElse(null);
		this.ownerName = input.getStringOr("OwnerName", "");
		if (input.getBooleanOr("IsClientSync", false)) {
			this.password = "";
			this.hasPasswordClient = input.getBooleanOr("HasPassword", false);
		} else {
			this.password = input.getStringOr("ServerPassword", "");
			this.hasPasswordClient = !this.password.isEmpty();
		}
		this.networkModule = input.read("NetModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.videoModule = input.read("VideoModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.audioModule = input.read("AudioModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.hardDriveModule = input.read("HardDriveModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		LOADED_SERVERS.add(this);
	}

	@Override
	public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
		CompoundTag tag = saveWithoutMetadata(registries);
		tag.remove("ServerPassword");
		tag.putBoolean("IsClientSync", true);
		tag.putBoolean("HasPassword", hasPassword());
		return tag;
	}

	@Override
	public Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}
}
