package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Optional;

/**
 * Wireless Access Point (WAP): carries an Internet Upgrade Module and extends any reachable
 * internet-connected device or Server with its module's range and capabilities.
 */
public class WirelessAccessPointBlockEntity extends BlockEntity {
	private ItemStack insertedInternetModule = ItemStack.EMPTY;

	public WirelessAccessPointBlockEntity(BlockPos pos, BlockState state) {
		super(ModBlockEntities.WIRELESS_ACCESS_POINT, pos, state);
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

	public void setInsertedInternetModule(ItemStack module) {
		this.insertedInternetModule = module.isEmpty() ? ItemStack.EMPTY : module.copyWithCount(1);
		setChanged();
		pushToServerRegistry();
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	public void pushToServerRegistry() {
		if (level instanceof ServerLevel sl) {
			MediaNetworkState.getServerState().registerOrUpdateWap(
					worldPosition,
					sl.dimension().identifier().toString(),
					getInternetTier().orElse(null)
			);
		}
	}

	@Override
	public void setLevel(net.minecraft.world.level.Level level) {
		super.setLevel(level);
		if (!level.isClientSide()) {
			pushToServerRegistry();
		}
	}

	@Override
	public void setRemoved() {
		if (level instanceof ServerLevel sl) {
			MediaNetworkState.getServerState().removeWap(worldPosition, sl.dimension().identifier().toString());
		}
		super.setRemoved();
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (!insertedInternetModule.isEmpty()) {
			output.store("InternetModule", ItemStack.CODEC, insertedInternetModule);
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		this.insertedInternetModule = input.read("InternetModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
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
