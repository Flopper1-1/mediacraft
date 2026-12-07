package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class MonitorBlockEntity extends BlockEntity {
	private static final Set<MonitorBlockEntity> LOADED_MONITORS =
			Collections.newSetFromMap(new ConcurrentHashMap<>());

	private BlockPos controllerPos;
	private int screenWidth = 1;
	private int screenHeight = 1;
	private boolean isController = true;

	private Optional<BlockPos> linkedCameraPos = Optional.empty();
	private ItemStack insertedFlashDrive = ItemStack.EMPTY;
	private ItemStack insertedInternetModule = ItemStack.EMPTY;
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
	public void setRemoved() {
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

	public Optional<BlockPos> getLinkedCameraPos() {
		return linkedCameraPos;
	}

	public ItemStack getInsertedFlashDrive() {
		return insertedFlashDrive;
	}

	public ItemStack getInsertedInternetModule() {
		return insertedInternetModule;
	}

	public Optional<InternetQualityTier> getInternetTier() {
		if (insertedInternetModule.getItem() instanceof InternetUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
	}

	public boolean canConnectToCamera(Level lvl, BlockPos camPos) {
		if (camPos == null) return false;
		Optional<InternetQualityTier> tier = getInternetTier();
		if (tier.isPresent()) {
			double maxRange = tier.get().getMaxRangeBlocks();
			return getControllerPos().distSqr(camPos) <= maxRange * maxRange;
		}
		if (lvl == null) return false;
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

	public void setLinkedCameraPos(Optional<BlockPos> cameraPos) {
		this.linkedCameraPos = cameraPos;
		if (cameraPos.isPresent()) {
			this.videoPlaying = false;
		}
		syncToClients();
	}

	public void setInsertedFlashDrive(ItemStack drive) {
		this.insertedFlashDrive = drive.isEmpty() ? ItemStack.EMPTY : drive.copyWithCount(1);
		if (this.insertedFlashDrive.isEmpty()) {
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
		this.videoPlaying = playing && !this.insertedFlashDrive.isEmpty();
		this.videoLooping = looping;
		if (this.videoPlaying) {
			this.linkedCameraPos = Optional.empty();
		}
		syncToClients();
	}

	public void setAlternateClips(boolean alternate) {
		this.alternateClips = alternate;
		syncToClients();
	}

	public boolean hasPersistentMediaState() {
		return !insertedFlashDrive.isEmpty() || !insertedInternetModule.isEmpty() || linkedCameraPos.isPresent();
	}

	public void transferMediaStateFrom(MonitorBlockEntity source) {
		if (source == null || source == this) {
			return;
		}
		this.linkedCameraPos = source.linkedCameraPos;
		this.insertedFlashDrive = source.insertedFlashDrive.isEmpty()
				? ItemStack.EMPTY
				: source.insertedFlashDrive.copy();
		this.insertedInternetModule = source.insertedInternetModule.isEmpty()
				? ItemStack.EMPTY
				: source.insertedInternetModule.copy();
		this.videoPlaying = source.videoPlaying && !this.insertedFlashDrive.isEmpty();
		this.videoLooping = source.videoLooping;
		this.alternateClips = source.alternateClips;
		this.cachedRedstoneCam = null;
		syncToClients();
	}

	public void clearMediaStateWithoutSync() {
		this.linkedCameraPos = Optional.empty();
		this.insertedFlashDrive = ItemStack.EMPTY;
		this.insertedInternetModule = ItemStack.EMPTY;
		this.videoPlaying = false;
	}

	private void syncToClients() {
		setChanged();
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
		linkedCameraPos.ifPresent(p -> output.store("LinkedCam", BlockPos.CODEC, p));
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
		this.linkedCameraPos = input.read("LinkedCam", BlockPos.CODEC);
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
