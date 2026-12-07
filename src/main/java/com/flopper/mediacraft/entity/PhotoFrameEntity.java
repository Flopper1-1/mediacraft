package com.flopper.mediacraft.entity;

import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import com.flopper.mediacraft.registry.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * Physical wall-mounted photograph entity that displays a PrintedPhotoItem on horizontal wall faces.
 */
public class PhotoFrameEntity extends HangingEntity {
	private static final EntityDataAccessor<ItemStack> DATA_PHOTO_ITEM =
			SynchedEntityData.defineId(PhotoFrameEntity.class, EntityDataSerializers.ITEM_STACK);

	public PhotoFrameEntity(EntityType<? extends PhotoFrameEntity> type, Level level) {
		super(type, level);
	}

	public PhotoFrameEntity(Level level, BlockPos pos, Direction direction, ItemStack photoStack) {
		super(ModEntities.PHOTO_FRAME, level, pos);
		setDirection(direction);
		setPhotoItem(photoStack);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(DATA_PHOTO_ITEM, ItemStack.EMPTY);
	}

	public ItemStack getPhotoItem() {
		return this.entityData.get(DATA_PHOTO_ITEM);
	}

	public void setPhotoItem(ItemStack stack) {
		this.entityData.set(DATA_PHOTO_ITEM, stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1));
	}

	public Optional<PrintedPhotoData> getPhotoData() {
		ItemStack stack = getPhotoItem();
		if (stack.isEmpty()) {
			return Optional.empty();
		}
		return Optional.ofNullable(stack.get(ModDataComponents.PRINTED_PHOTO_DATA));
	}

	@Override
	protected AABB calculateBoundingBox(BlockPos blockPos, Direction direction) {
		double thickness = 0.0625;
		double width = 0.875;
		double height = 0.5625; // 16:9-ish landscape frame inside 1 block
		Vec3 center = Vec3.atCenterOf(blockPos).relative(direction, -0.5 + thickness * 0.5);
		Direction.Axis axis = direction.getAxis();
		double dx = axis == Direction.Axis.X ? thickness : width;
		double dz = axis == Direction.Axis.Z ? thickness : width;
		return AABB.ofSize(center, dx, height, dz);
	}

	@Override
	public void playPlacementSound() {
		this.playSound(SoundEvents.ITEM_FRAME_PLACE, 1.0F, 1.0F);
	}

	@Override
	public void dropItem(ServerLevel level, Entity entity) {
		this.playSound(SoundEvents.ITEM_FRAME_BREAK, 1.0F, 1.0F);
		if (entity instanceof Player p && p.getAbilities().instabuild) {
			return;
		}
		ItemStack item = getPhotoItem();
		if (!item.isEmpty()) {
			this.spawnAtLocation(level, item.copy(), 0.0F);
		}
	}

	@Override
	public ItemStack getPickResult() {
		ItemStack item = getPhotoItem();
		return item.isEmpty() ? ItemStack.EMPTY : item.copy();
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.store("facing", Direction.CODEC, this.getDirection());
		ItemStack item = getPhotoItem();
		if (!item.isEmpty()) {
			output.store("PhotoItem", ItemStack.CODEC, item);
		}
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		input.read("facing", Direction.CODEC).ifPresent(this::setDirection);
		input.read("PhotoItem", ItemStack.CODEC).ifPresent(this::setPhotoItem);
	}
}
