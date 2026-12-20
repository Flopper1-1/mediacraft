package com.flopper.mediacraft.mixin;

import com.flopper.mediacraft.core.JukeboxInteractionHelper;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(JukeboxBlock.class)
public class JukeboxBlockMixin {
	@Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
	private void mediacraft$handleCustomDiscJukebox(
			ItemStack stack,
			BlockState state,
			Level level,
			BlockPos pos,
			Player player,
			InteractionHand hand,
			BlockHitResult hitResult,
			CallbackInfoReturnable<InteractionResult> cir
	) {
		if (JukeboxInteractionHelper.shouldOpenJukeboxScreen(
				player.isShiftKeyDown(),
				state.getValue(JukeboxBlock.HAS_RECORD),
				stack.getItem() instanceof BlockItem
		)) {
			if (level.isClientSide()) {
				MediaCraftClientHooks.get().openJukeboxScreen(pos);
			}
			cir.setReturnValue(InteractionResult.SUCCESS);
			return;
		}

		if (state.getValue(JukeboxBlock.HAS_RECORD)) {
			return;
		}

		if (!(stack.getItem() instanceof CustomMusicDiscItem)) {
			return;
		}
		if (level.isClientSide()) {
			cir.setReturnValue(InteractionResult.SUCCESS);
			return;
		}

		if (level.getBlockEntity(pos) instanceof JukeboxBlockEntity jbe) {
			ItemStack inserted = stack.split(1);
			jbe.setTheItem(inserted);
			cir.setReturnValue(InteractionResult.SUCCESS);
		}
	}

	@Inject(method = "useWithoutItem", at = @At("HEAD"), cancellable = true)
	private void mediacraft$handleEmptyHandShiftMenu(
			BlockState state,
			Level level,
			BlockPos pos,
			Player player,
			BlockHitResult hitResult,
			CallbackInfoReturnable<InteractionResult> cir
	) {
		if (player.isShiftKeyDown()) {
			if (level.isClientSide()) {
				MediaCraftClientHooks.get().openJukeboxScreen(pos);
			}
			cir.setReturnValue(InteractionResult.SUCCESS);
		}
	}
}
