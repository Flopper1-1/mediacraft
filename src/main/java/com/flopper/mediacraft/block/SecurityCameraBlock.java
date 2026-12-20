package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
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
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Wall-, ceiling-, or floor-mounted Security Camera with flush mounting bracket (never floats),
 * pan/tilt/auto-pan/zoom controls, and optional 144p live Flash Drive recording.
 */
public class SecurityCameraBlock extends BaseEntityBlock {
	public static final MapCodec<SecurityCameraBlock> CODEC = simpleCodec(SecurityCameraBlock::new);
	public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

	@Override
	protected MapCodec<? extends BaseEntityBlock> codec() {
		return CODEC;
	}
	public static final EnumProperty<AttachFace> FACE = BlockStateProperties.ATTACH_FACE;

	private static final VoxelShape SHAPE_FLOOR = Block.box(4.0, 0.0, 4.0, 12.0, 10.0, 12.0);
	private static final VoxelShape SHAPE_CEILING = Block.box(4.0, 6.0, 4.0, 12.0, 16.0, 12.0);
	private static final VoxelShape SHAPE_NORTH = Block.box(4.0, 4.0, 6.0, 12.0, 12.0, 16.0);
	private static final VoxelShape SHAPE_SOUTH = Block.box(4.0, 4.0, 0.0, 12.0, 12.0, 10.0);
	private static final VoxelShape SHAPE_WEST = Block.box(6.0, 4.0, 4.0, 16.0, 12.0, 12.0);
	private static final VoxelShape SHAPE_EAST = Block.box(0.0, 4.0, 4.0, 10.0, 12.0, 12.0);

	private final boolean panoramic;

	public SecurityCameraBlock(Properties properties) {
		this(properties, false);
	}

	public SecurityCameraBlock(Properties properties, boolean panoramic) {
		super(properties);
		this.panoramic = panoramic;
		this.registerDefaultState(this.stateDefinition.any()
				.setValue(FACING, Direction.NORTH)
				.setValue(FACE, AttachFace.WALL));
	}

	public boolean isPanoramic() {
		return panoramic;
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, FACE);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext ctx) {
		Direction clicked = ctx.getClickedFace();
		if (clicked == Direction.DOWN) {
			return this.defaultBlockState()
					.setValue(FACE, AttachFace.CEILING)
					.setValue(FACING, ctx.getHorizontalDirection().getOpposite());
		}
		if (clicked == Direction.UP) {
			return this.defaultBlockState()
					.setValue(FACE, AttachFace.FLOOR)
					.setValue(FACING, ctx.getHorizontalDirection().getOpposite());
		}
		return this.defaultBlockState()
				.setValue(FACE, AttachFace.WALL)
				.setValue(FACING, clicked);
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
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		AttachFace face = state.getValue(FACE);
		if (face == AttachFace.FLOOR) return SHAPE_FLOOR;
		if (face == AttachFace.CEILING) return SHAPE_CEILING;
		return switch (state.getValue(FACING)) {
			case SOUTH -> SHAPE_SOUTH;
			case EAST -> SHAPE_EAST;
			case WEST -> SHAPE_WEST;
			default -> SHAPE_NORTH;
		};
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new SecurityCameraBlockEntity(pos, state);
	}

	@Override
	protected void affectNeighborsAfterRemoval(
			BlockState oldState,
			net.minecraft.server.level.ServerLevel level,
			BlockPos pos,
			boolean movedByPiston
	) {
		super.affectNeighborsAfterRemoval(oldState, level, pos, movedByPiston);
		com.flopper.mediacraft.network.SecurityCameraChunkManager.setCameraChunkLoaded(level, pos, false);
		com.flopper.mediacraft.network.MediaNetworkState.getServerState()
				.removeCamera(pos, level.dimension().identifier().toString());
	}

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (level instanceof net.minecraft.server.level.ServerLevel sl
				&& level.getBlockEntity(pos) instanceof SecurityCameraBlockEntity cam) {
			com.flopper.mediacraft.network.SecurityCameraChunkManager.setCameraChunkLoaded(sl, pos, false);
			ItemStack drive = cam.getInsertedFlashDrive();
			if (!drive.isEmpty()) {
				level.addFreshEntity(new ItemEntity(
						level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, drive.copy()
				));
				cam.setInsertedFlashDrive(ItemStack.EMPTY);
			}
			com.flopper.mediacraft.network.MediaNetworkState.getServerState()
					.removeCamera(pos, sl.dimension().identifier().toString());
			cam.getLinkedServerId().ifPresent(srv ->
					com.flopper.mediacraft.network.MediaNetworkState.getServerState().disconnectDevice(srv, cam.getDeviceId()));
		}
		return super.playerWillDestroy(level, pos, state, player);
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
			MediaCraftClientHooks.get().openSecurityCameraScreen(pos);
		}
		return InteractionResult.SUCCESS;
	}
}
