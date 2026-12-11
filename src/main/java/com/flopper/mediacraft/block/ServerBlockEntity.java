package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.AudioUpgradeModuleItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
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
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Network Server BlockEntity:
 * - Holds an Internet Upgrade Module defining range, max connected devices (3/6/9/16/50),
 *   and cross-dimensional capability (Diamond/Netherite).
 * - Holds Video and Audio Upgrade Modules that MUST match the Server Network Module tier,
 *   streaming those modules' capabilities to any connected device.
 */
public class ServerBlockEntity extends BlockEntity {
	private UUID serverId = UUID.randomUUID();
	private String serverName = "Server-01";
	private ItemStack networkModule = ItemStack.EMPTY;
	private ItemStack videoModule = ItemStack.EMPTY;
	private ItemStack audioModule = ItemStack.EMPTY;

	public ServerBlockEntity(BlockPos pos, BlockState state) {
		super(ModBlockEntities.SERVER, pos, state);
	}

	public UUID getServerId() {
		return serverId;
	}

	public String getServerName() {
		return serverName;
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

	public Optional<InternetQualityTier> getNetworkTier() {
		if (networkModule.getItem() instanceof InternetUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return Optional.empty();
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

	public void pushToServerRegistry() {
		if (level instanceof ServerLevel sl) {
			MediaNetworkState.getServerState().registerOrUpdateServer(
					serverId,
					worldPosition,
					sl.dimension().identifier().toString(),
					serverName,
					getNetworkTier().orElse(null),
					getVideoTier().isPresent(),
					getAudioTier().isPresent()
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
		if (level instanceof ServerLevel) {
			MediaNetworkState.getServerState().removeServer(serverId);
		}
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
		output.store("ServerId", UUIDUtil.CODEC, serverId);
		output.putString("ServerName", serverName);
		if (!networkModule.isEmpty()) {
			output.store("NetModule", ItemStack.CODEC, networkModule);
		}
		if (!videoModule.isEmpty()) {
			output.store("VideoModule", ItemStack.CODEC, videoModule);
		}
		if (!audioModule.isEmpty()) {
			output.store("AudioModule", ItemStack.CODEC, audioModule);
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		this.serverId = input.read("ServerId", UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
		this.serverName = input.getStringOr("ServerName", "Server-01");
		this.networkModule = input.read("NetModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.videoModule = input.read("VideoModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
		this.audioModule = input.read("AudioModule", ItemStack.CODEC).orElse(ItemStack.EMPTY);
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
