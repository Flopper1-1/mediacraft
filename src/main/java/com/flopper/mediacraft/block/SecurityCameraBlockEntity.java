package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.ManufacturerIdHelper;
import com.flopper.mediacraft.core.SecurityCameraHelper;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.SecurityCameraChunkManager;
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
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SecurityCameraBlockEntity extends BlockEntity {
	private static final Set<SecurityCameraBlockEntity> LOADED_CAMERAS =
			Collections.newSetFromMap(new ConcurrentHashMap<>());

	private UUID deviceId = UUID.randomUUID();
	private String manufacturerId = ManufacturerIdHelper.generate();
	private Optional<UUID> linkedServerId = Optional.empty();
	private String cameraName = "CAM-01";
	private float yawOffset = 0.0f;
	private float pitch = -15.0f;
	private boolean active = true;

	private boolean autoPan = false;
	private float panSpeed = 1.0f;
	private float panRange = 45.0f;
	private float zoom = 1.0f;

	private ItemStack insertedFlashDrive = ItemStack.EMPTY;
	private boolean recordAudio16kbps = false;
	private boolean recording = false;

	public static String defaultCameraName(boolean panoramic) {
		return SecurityCameraHelper.defaultCameraName(panoramic);
	}

	public SecurityCameraBlockEntity(BlockPos pos, BlockState state) {
		super(ModBlockEntities.SECURITY_CAMERA, pos, state);
		this.cameraName = defaultCameraName(state.getBlock() instanceof SecurityCameraBlock scb && scb.isPanoramic());
		LOADED_CAMERAS.add(this);
	}

	public static Set<SecurityCameraBlockEntity> getLoadedCameras() {
		return LOADED_CAMERAS;
	}

	@Override
	public void setLevel(Level level) {
		super.setLevel(level);
		if (level instanceof ServerLevel sl) {
			pushToServerRegistry();
			SecurityCameraChunkManager.setCameraChunkLoaded(sl, worldPosition, active);
		}
	}

	@Override
	public void setRemoved() {
		// Do NOT remove from MediaNetworkState here — chunk unloads on dimension travel would wipe cross-dim feeds!
		LOADED_CAMERAS.remove(this);
		super.setRemoved();
	}

	public String getManufacturerId() {
		if (!ManufacturerIdHelper.isValid(manufacturerId)) {
			manufacturerId = ManufacturerIdHelper.generate();
		}
		return manufacturerId;
	}

	public UUID getDeviceId() {
		if (deviceId == null) {
			deviceId = UUID.randomUUID();
		}
		return deviceId;
	}

	public Optional<UUID> getLinkedServerId() {
		return linkedServerId;
	}

	public void setLinkedServerId(Optional<UUID> serverId) {
		this.linkedServerId = serverId != null ? serverId : Optional.empty();
		syncToClients();
	}

	public String getCameraName() {
		return cameraName;
	}

	public float getYawOffset() {
		return yawOffset;
	}

	public boolean isPanoramic() {
		return getBlockState().getBlock() instanceof SecurityCameraBlock scb && scb.isPanoramic();
	}

	public float getEffectiveYawOffset() {
		if (!autoPan || isPanoramic()) {
			return yawOffset;
		}
		double t = System.currentTimeMillis() / 1000.0;
		return yawOffset + (float) (Math.sin(t * panSpeed) * panRange);
	}

	public float getPitch() {
		return pitch;
	}

	public boolean isActive() {
		return active;
	}

	public boolean isAutoPan() {
		return autoPan;
	}

	public float getPanSpeed() {
		return panSpeed;
	}

	public float getPanRange() {
		return panRange;
	}

	public float getZoom() {
		return zoom;
	}

	public ItemStack getInsertedFlashDrive() {
		return insertedFlashDrive;
	}

	public boolean isRecordAudio16kbps() {
		return recordAudio16kbps;
	}

	public boolean isRecording() {
		return recording && !insertedFlashDrive.isEmpty();
	}

	public Direction getFacing() {
		BlockState st = getBlockState();
		return st.hasProperty(SecurityCameraBlock.FACING) ? st.getValue(SecurityCameraBlock.FACING) : Direction.NORTH;
	}

	public AttachFace getAttachFace() {
		BlockState st = getBlockState();
		return st.hasProperty(SecurityCameraBlock.FACE) ? st.getValue(SecurityCameraBlock.FACE) : AttachFace.WALL;
	}

	public void updateSettings(
			String name,
			float yawOffset,
			float pitch,
			boolean active,
			boolean autoPan,
			float panSpeed,
			float panRange,
			float zoom,
			boolean recordAudio16kbps,
			boolean recording
	) {
		boolean pano = isPanoramic();
		this.cameraName = (name == null || name.isBlank()) ? defaultCameraName(pano) : name.trim().substring(0, Math.min(24, name.trim().length()));
		this.yawOffset = pano
				? Math.max(-180.0f, Math.min(180.0f, yawOffset))
				: Math.max(-90.0f, Math.min(90.0f, yawOffset));
		this.pitch = pano
				? Math.max(-30.0f, Math.min(30.0f, pitch))
				: Math.max(-60.0f, Math.min(60.0f, pitch));
		this.active = active;
		this.autoPan = !pano && autoPan;
		this.panSpeed = Math.max(0.2f, Math.min(3.0f, panSpeed));
		this.panRange = Math.max(10.0f, Math.min(90.0f, panRange));
		this.zoom = pano ? 1.0f : Math.max(1.0f, Math.min(4.0f, zoom));
		this.recordAudio16kbps = recordAudio16kbps;
		this.recording = recording && !insertedFlashDrive.isEmpty();
		if (level instanceof ServerLevel sl) {
			SecurityCameraChunkManager.setCameraChunkLoaded(sl, worldPosition, active);
		}
		syncToClients();
	}

	public void setInsertedFlashDrive(ItemStack drive) {
		this.insertedFlashDrive = drive.isEmpty() ? ItemStack.EMPTY : drive.copyWithCount(1);
		if (this.insertedFlashDrive.isEmpty()) {
			this.recording = false;
		}
		syncToClients();
	}

	public void pushToServerRegistry() {
		if (level instanceof ServerLevel sl) {
			MediaNetworkState.getServerState().registerOrUpdateCamera(
					worldPosition,
					sl.dimension().identifier().toString(),
					cameraName,
					active,
					yawOffset,
					pitch,
					zoom,
					linkedServerId.orElse(null),
					getManufacturerId(),
					isPanoramic()
			);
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
		output.store("DeviceId", UUIDUtil.CODEC, getDeviceId());
		output.putString("ManufacturerId", getManufacturerId());
		linkedServerId.ifPresent(id -> output.store("LinkedServer", UUIDUtil.CODEC, id));
		output.putString("CameraName", cameraName);
		output.putFloat("YawOffset", yawOffset);
		output.putFloat("Pitch", pitch);
		output.putBoolean("Active", active);
		output.putBoolean("AutoPan", autoPan);
		output.putFloat("PanSpeed", panSpeed);
		output.putFloat("PanRange", panRange);
		output.putFloat("Zoom", zoom);
		output.putBoolean("RecAudio16k", recordAudio16kbps);
		output.putBoolean("Recording", recording);
		if (!insertedFlashDrive.isEmpty()) {
			output.store("FlashDrive", ItemStack.CODEC, insertedFlashDrive);
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		this.deviceId = input.read("DeviceId", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
		this.manufacturerId = ManufacturerIdHelper.ensureValid(input.getStringOr("ManufacturerId", ""));
		this.linkedServerId = input.read("LinkedServer", UUIDUtil.CODEC);
		this.cameraName = input.getStringOr("CameraName", defaultCameraName(isPanoramic()));
		this.yawOffset = input.getFloatOr("YawOffset", 0.0f);
		this.pitch = input.getFloatOr("Pitch", -15.0f);
		this.active = input.getBooleanOr("Active", true);
		this.autoPan = input.getBooleanOr("AutoPan", false);
		this.panSpeed = input.getFloatOr("PanSpeed", 1.0f);
		this.panRange = input.getFloatOr("PanRange", 45.0f);
		this.zoom = input.getFloatOr("Zoom", 1.0f);
		this.recordAudio16kbps = input.getBooleanOr("RecAudio16k", false);
		this.recording = input.getBooleanOr("Recording", false);
		this.insertedFlashDrive = input.read("FlashDrive", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		LOADED_CAMERAS.add(this);
	}

	@Override
	public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
		return saveWithoutMetadata(registries);
	}

	@Override
	public Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}
}
