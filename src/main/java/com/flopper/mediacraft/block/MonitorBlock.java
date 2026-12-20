package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.AdvancementHelper;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import net.minecraft.ChatFormatting;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Optional;

/**
 * Attachable Monitor block: placing adjacent same-facing Monitor blocks automatically merges them
 * into a seamless multi-block screen (up to 8x6) displaying live Security Camera feeds or Flash Drive videos.
 */
public class MonitorBlock extends BaseEntityBlock {
	public static final MapCodec<MonitorBlock> CODEC = simpleCodec(MonitorBlock::new);
	public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

	@Override
	protected MapCodec<? extends BaseEntityBlock> codec() {
		return CODEC;
	}

	public MonitorBlock(Properties properties) {
		super(properties);
		this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext ctx) {
		return this.defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
	}

	@Override
	protected BlockState rotate(BlockState state, Rotation rotation) {
		return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
	}

	@Override
	protected BlockState mirror(BlockState state, Mirror mirror) {
		return state.rotate(mirror.getRotation(state.getValue(FACING)));
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new MonitorBlockEntity(pos, state);
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
		super.onPlace(state, level, pos, oldState, movedByPiston);
		if (!level.isClientSide() && oldState.getBlock() != state.getBlock()) {
			MonitorMultiblockHelper.recalculateAround(level, pos, state.getValue(FACING));
		}
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
		super.setPlacedBy(level, pos, state, placer, stack);
		if (!level.isClientSide() && placer instanceof ServerPlayer sp
				&& level.getBlockEntity(pos) instanceof MonitorBlockEntity mbe) {
			BlockPos ctrlPos = mbe.getControllerPos();
			if (level.getBlockEntity(ctrlPos) instanceof MonitorBlockEntity ctrl
					&& ctrl.getScreenWidth() >= 2 && ctrl.getScreenHeight() >= 2) {
				AdvancementHelper.grant(sp, "big_screen");
			}
		}
	}

	@Override
	protected void affectNeighborsAfterRemoval(
			BlockState oldState,
			ServerLevel level,
			BlockPos pos,
			boolean movedByPiston
	) {
		super.affectNeighborsAfterRemoval(oldState, level, pos, movedByPiston);
		MonitorMultiblockHelper.recalculateAround(level, pos, oldState.getValue(FACING));
	}

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (level instanceof ServerLevel sl && level.getBlockEntity(pos) instanceof MonitorBlockEntity mbe) {
			Direction facing = state.getValue(FACING);
			Direction right = MonitorMultiblockHelper.screenRight(facing);
			Direction left = right.getOpposite();
			MonitorBlockEntity survivor = null;
			for (BlockPos nb : new BlockPos[]{pos.relative(right), pos.relative(left), pos.above(), pos.below()}) {
				BlockState ns = level.getBlockState(nb);
				if (ns.getBlock() instanceof MonitorBlock && ns.getValue(FACING) == facing
						&& level.getBlockEntity(nb) instanceof MonitorBlockEntity cand) {
					survivor = cand;
					break;
				}
			}
			if (survivor != null && mbe.hasPersistentMediaState()) {
				survivor.transferMediaStateFrom(mbe);
				mbe.clearMediaStateWithoutSync();
			} else if (survivor == null) {
				ItemStack drive = mbe.getInsertedFlashDrive();
				if (!drive.isEmpty()) {
					level.addFreshEntity(new ItemEntity(
							level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, drive.copy()
					));
					mbe.setInsertedFlashDrive(ItemStack.EMPTY);
				}
				ItemStack netMod = mbe.getInsertedInternetModule();
				if (!netMod.isEmpty()) {
					level.addFreshEntity(new ItemEntity(
							level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, netMod.copy()
					));
					mbe.setInsertedInternetModule(ItemStack.EMPTY);
				}
				MediaNetworkState.getServerState().removeMonitor(pos, sl.dimension().identifier().toString());
				mbe.getLinkedServerId().ifPresent(srv ->
						MediaNetworkState.getServerState().disconnectDevice(srv, mbe.getDeviceId()));
			}
		}
		return super.playerWillDestroy(level, pos, state, player);
	}

	@Override
	protected InteractionResult useItemOn(
			ItemStack stack,
			BlockState state,
			Level level,
			BlockPos pos,
			Player player,
			InteractionHand hand,
			BlockHitResult hitResult
	) {
		if (player.isShiftKeyDown() && stack.getItem() instanceof VideoCameraItem) {
			if (level instanceof ServerLevel sl && player instanceof ServerPlayer sp
					&& level.getBlockEntity(pos) instanceof MonitorBlockEntity mbe) {
				BlockPos ctrlPos = mbe.getControllerPos();
				if (sl.getBlockEntity(ctrlPos) instanceof MonitorBlockEntity ctrl) {
					mbe = ctrl;
				}
				DeviceLinkData link = VideoCameraItem.ensureDeviceId(stack);
				var camNet = MediaNetworkState.getServerState().inspectDeviceInternet(
						sp.blockPosition(), sl.dimension().identifier().toString(),
						VideoCameraItem.getLocalInternetTier(stack), link.linkedServerId(), link.deviceId()
				);
				var monNet = mbe.inspectInternetCoverage(sl);
				if (camNet.effectiveTier() == null) {
					sp.displayClientMessage(Component.literal("Video Camera needs an Internet Module to stream!")
							.withStyle(ChatFormatting.RED), true);
					return InteractionResult.SUCCESS;
				}
				if (monNet.effectiveTier() == null) {
					sp.displayClientMessage(Component.literal("Monitor needs an Internet Module to receive live Video Camera streams!")
							.withStyle(ChatFormatting.RED), true);
					return InteractionResult.SUCCESS;
				}
				Identifier monDim = sl.dimension().identifier();
				stack.set(ModDataComponents.DEVICE_LINK_DATA,
						link.withStreamMonitor(Optional.of(mbe.getControllerPos()), Optional.of(monDim), true));
				mbe.setLinkedVideoCamera(Optional.of(link.deviceId()), sp.getName().getString() + "'s Video Cam");
				sp.displayClientMessage(Component.literal("Video Camera LIVE STREAMING to Monitor ("
						+ monNet.effectiveRange() + "m max range)!").withStyle(ChatFormatting.GREEN), true);
			}
			return InteractionResult.SUCCESS;
		}
		return InteractionResult.TRY_WITH_EMPTY_HAND;
	}

	@Override
	protected InteractionResult useWithoutItem(
			BlockState state,
			Level level,
			BlockPos pos,
			Player player,
			BlockHitResult hitResult
	) {
		if (level.isClientSide()) {
			BlockPos ctrl = pos;
			if (level.getBlockEntity(pos) instanceof MonitorBlockEntity mbe) {
				ctrl = mbe.getControllerPos();
			}
			MediaCraftClientHooks.get().openMonitorScreen(ctrl);
		}
		return InteractionResult.SUCCESS;
	}
}
