package com.flopper.mediacraft.block;

import com.flopper.mediacraft.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class SecurityCameraBlockEntity extends BlockEntity {
	private static final Set<SecurityCameraBlockEntity> LOADED_CAMERAS =
			Collections.newSetFromMap(new ConcurrentHashMap<>());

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

	public SecurityCameraBlockEntity(BlockPos pos, BlockState state) {
		super(ModBlockEntities.SECURITY_CAMERA, pos, state);
		LOADED_CAMERAS.add(this);
	}

	public static Set<SecurityCameraBlockEntity> getLoadedCameras() {
		return LOADED_CAMERAS;
	}

	@Override
	public void setRemoved() {
		LOADED_CAMERAS.remove(this);
		super.setRemoved();
	}

	public String getCameraName() {
		return cameraName;
	}

	public float getYawOffset() {
		return yawOffset;
	}

	public float getEffectiveYawOffset() {
		if (!autoPan) {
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
		this.cameraName = (name == null || name.isBlank()) ? "CAM-01" : name.trim().substring(0, Math.min(24, name.trim().length()));
		this.yawOffset = Math.max(-90.0f, Math.min(90.0f, yawOffset));
		this.pitch = Math.max(-60.0f, Math.min(60.0f, pitch));
		this.active = active;
		this.autoPan = autoPan;
		this.panSpeed = Math.max(0.2f, Math.min(3.0f, panSpeed));
		this.panRange = Math.max(10.0f, Math.min(90.0f, panRange));
		this.zoom = Math.max(1.0f, Math.min(4.0f, zoom));
		this.recordAudio16kbps = recordAudio16kbps;
		this.recording = recording && !insertedFlashDrive.isEmpty();
		syncToClients();
	}

	public void setInsertedFlashDrive(ItemStack drive) {
		this.insertedFlashDrive = drive.isEmpty() ? ItemStack.EMPTY : drive.copyWithCount(1);
		if (this.insertedFlashDrive.isEmpty()) {
			this.recording = false;
		}
		syncToClients();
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
		this.cameraName = input.getStringOr("CameraName", "CAM-01");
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
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		return saveWithoutMetadata(registries);
	}

	@Override
	public Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}
}
