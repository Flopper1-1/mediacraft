package com.flopper.mediacraft.mixin;

import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.MediaCraftJukeboxExt;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.network.ModNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.JukeboxSongPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

@Mixin(JukeboxBlockEntity.class)
public abstract class JukeboxBlockEntityMixin extends BlockEntity implements MediaCraftJukeboxExt {
	@Shadow
	public abstract ItemStack getTheItem();

	@Shadow
	public abstract JukeboxSongPlayer getSongPlayer();

	@Shadow
	public abstract void tryForcePlaySong();

	@Unique
	private boolean mediacraft$looping = false;

	protected JukeboxBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@Override
	public boolean mediacraft$isLooping() {
		return this.mediacraft$looping;
	}

	@Override
	public void mediacraft$setLooping(boolean looping) {
		this.mediacraft$looping = looping;
		setChanged();
		if (this.level instanceof ServerLevel sl) {
			sl.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
			ItemStack item = getTheItem();
			if (item.getItem() instanceof CustomMusicDiscItem) {
				AudioDiscData data = CustomMusicDiscItem.getData(item);
				if (!data.isBlank()) {
					ModNetworking.broadcastJukeboxAudio(sl, getBlockPos(), data.mediaId(), data.audioFilter(), true, looping);
				}
			}
		}
	}

	@Inject(method = "saveAdditional", at = @At("TAIL"))
	private void mediacraft$saveLoopFlag(ValueOutput output, CallbackInfo ci) {
		output.putBoolean("MediaCraftLooping", this.mediacraft$looping);
	}

	@Inject(method = "loadAdditional", at = @At("TAIL"))
	private void mediacraft$loadLoopFlag(ValueInput input, CallbackInfo ci) {
		this.mediacraft$looping = input.getBooleanOr("MediaCraftLooping", false);
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private static void mediacraft$tickVanillaLoop(
			Level level,
			BlockPos pos,
			BlockState state,
			JukeboxBlockEntity jbe,
			CallbackInfo ci
	) {
		if (!level.isClientSide() && jbe instanceof MediaCraftJukeboxExt ext && ext.mediacraft$isLooping()) {
			ItemStack item = jbe.getTheItem();
			if (!item.isEmpty() && !(item.getItem() instanceof CustomMusicDiscItem)
					&& !jbe.getSongPlayer().isPlaying()) {
				jbe.tryForcePlaySong();
			}
		}
	}

	@Inject(method = "canPlaceItem", at = @At("HEAD"), cancellable = true)
	private void mediacraft$allowCustomDisc(int slot, ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
		if (stack.getItem() instanceof CustomMusicDiscItem && this.getTheItem().isEmpty()) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "setTheItem", at = @At("TAIL"))
	private void mediacraft$onSetCustomDisc(ItemStack stack, CallbackInfo ci) {
		if (!(this.level instanceof ServerLevel sl)) {
			return;
		}
		BlockPos pos = this.getBlockPos();
		BlockState state = this.getBlockState();
		if (stack.getItem() instanceof CustomMusicDiscItem) {
			if (state.hasProperty(JukeboxBlock.HAS_RECORD) && !state.getValue(JukeboxBlock.HAS_RECORD)) {
				sl.setBlock(pos, state.setValue(JukeboxBlock.HAS_RECORD, true), 3);
			}
			AudioDiscData data = CustomMusicDiscItem.getData(stack);
			if (!data.isBlank()) {
				ModNetworking.broadcastJukeboxAudio(sl, pos, data.mediaId(), data.audioFilter(), true, this.mediacraft$looping);
			}
		} else if (stack.isEmpty()) {
			if (state.hasProperty(JukeboxBlock.HAS_RECORD) && state.getValue(JukeboxBlock.HAS_RECORD)) {
				sl.setBlock(pos, state.setValue(JukeboxBlock.HAS_RECORD, false), 3);
			}
			ModNetworking.broadcastJukeboxAudio(sl, pos, Optional.empty(), AudioFilter.NONE, false, false);
		}
	}

	@Inject(method = "popOutTheItem", at = @At("HEAD"))
	private void mediacraft$onPopCustomDisc(CallbackInfo ci) {
		if (this.level instanceof ServerLevel sl && this.getTheItem().getItem() instanceof CustomMusicDiscItem) {
			ModNetworking.broadcastJukeboxAudio(sl, this.getBlockPos(), Optional.empty(), AudioFilter.NONE, false, false);
		}
	}

	@Inject(method = "setRemoved", at = @At("HEAD"))
	private void mediacraft$onJukeboxRemoved(CallbackInfo ci) {
		if (this.level instanceof ServerLevel sl && this.getTheItem().getItem() instanceof CustomMusicDiscItem) {
			ModNetworking.broadcastJukeboxAudio(sl, this.getBlockPos(), Optional.empty(), AudioFilter.NONE, false, false);
		}
	}
}
