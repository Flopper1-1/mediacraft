package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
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
 * MediaCraft Server block:
 * - Houses an Internet Network Module + same-tier Video & Audio Modules.
 * - Streams plugged module capabilities wirelessly to connected devices (with WAP & Diamond+ cross-dim support).
 * - Shift+Right-Click with a Video Camera, Photo Camera, or Music Player pairs it directly!
 */
public class ServerBlock extends BaseEntityBlock {
	public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

	public ServerBlock(Properties properties) {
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
		return new ServerBlockEntity(pos, state);
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
		super.onPlace(state, level, pos, oldState, movedByPiston);
		if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
			sbe.pushToServerRegistry();
		}
	}

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
			dropModule(level, pos, sbe.getNetworkModule());
			dropModule(level, pos, sbe.getVideoModule());
			dropModule(level, pos, sbe.getAudioModule());
			sbe.setNetworkModule(ItemStack.EMPTY, null);
			MediaNetworkState.getServerState().removeServer(sbe.getServerId());
		}
		return super.playerWillDestroy(level, pos, state, player);
	}

	private static void dropModule(Level level, BlockPos pos, ItemStack stack) {
		if (!stack.isEmpty()) {
			level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy()));
		}
	}

	@Override
	protected InteractionResult useItemOn(
			ItemStack stack, BlockState state, Level level, BlockPos pos,
			Player player, InteractionHand hand, BlockHitResult hitResult
	) {
		if (player.isShiftKeyDown() && isPairableHandheld(stack.getItem())) {
			if (level instanceof ServerLevel sl && player instanceof ServerPlayer sp
					&& level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
				sbe.pushToServerRegistry();
				DeviceLinkData link = VideoCameraItem.ensureDeviceId(stack);
				String devType = switch (stack.getItem()) {
					case VideoCameraItem ignored -> "Video Camera";
					case PhotoCameraItem ignored -> "Photo Camera";
					case PortableMusicPlayerItem ignored -> "Music Player";
					default -> "Device";
				};
				String label = stack.getHoverName().getString() + " (" + sp.getName().getString() + ")";
				var res = MediaNetworkState.getServerState().connectDevice(
						sbe.getServerId(), link.deviceId(), label, devType, sp.getName().getString(),
						sp.blockPosition(), sl.dimension().identifier().toString()
				);
				if (res.ok()) {
					stack.set(ModDataComponents.DEVICE_LINK_DATA, link.withServer(Optional.of(sbe.getServerId())));
					sp.sendOverlayMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN));
				} else {
					sp.sendOverlayMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED));
				}
			}
			return InteractionResult.SUCCESS;
		}
		return InteractionResult.TRY_WITH_EMPTY_HAND;
	}

	private static boolean isPairableHandheld(Item item) {
		return item instanceof VideoCameraItem
				|| item instanceof PhotoCameraItem
				|| item instanceof PortableMusicPlayerItem;
	}

	@Override
	protected InteractionResult useWithoutItem(
			BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult
	) {
		if (level.isClientSide()) {
			MediaCraftClientHooks.get().openServerScreen(pos);
		} else if (level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
			sbe.pushToServerRegistry();
		}
		return InteractionResult.SUCCESS;
	}
}
