package com.flopper.mediacraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Gravity-free, surface-independent network wire linking MediaCraft Server blocks across space.
 */
public class WireBlock extends Block {
	public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
	public static final BooleanProperty EAST = BlockStateProperties.EAST;
	public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
	public static final BooleanProperty WEST = BlockStateProperties.WEST;
	public static final BooleanProperty UP = BlockStateProperties.UP;
	public static final BooleanProperty DOWN = BlockStateProperties.DOWN;

	private static final VoxelShape CORE = Block.box(6.0, 6.0, 6.0, 10.0, 10.0, 10.0);
	private static final VoxelShape ARM_NORTH = Block.box(6.0, 6.0, 0.0, 10.0, 10.0, 6.0);
	private static final VoxelShape ARM_SOUTH = Block.box(6.0, 6.0, 10.0, 10.0, 10.0, 16.0);
	private static final VoxelShape ARM_WEST = Block.box(0.0, 6.0, 6.0, 6.0, 10.0, 10.0);
	private static final VoxelShape ARM_EAST = Block.box(10.0, 6.0, 6.0, 16.0, 10.0, 10.0);
	private static final VoxelShape ARM_DOWN = Block.box(6.0, 0.0, 6.0, 10.0, 6.0, 10.0);
	private static final VoxelShape ARM_UP = Block.box(6.0, 10.0, 6.0, 10.0, 16.0, 10.0);

	public WireBlock(Properties properties) {
		super(properties);
		this.registerDefaultState(this.stateDefinition.any()
				.setValue(NORTH, false)
				.setValue(EAST, false)
				.setValue(SOUTH, false)
				.setValue(WEST, false)
				.setValue(UP, false)
				.setValue(DOWN, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(NORTH, EAST, SOUTH, WEST, UP, DOWN);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext ctx) {
		Level lvl = ctx.getLevel();
		BlockPos pos = ctx.getClickedPos();
		return this.defaultBlockState()
				.setValue(NORTH, connectsTo(lvl.getBlockState(pos.north())))
				.setValue(EAST, connectsTo(lvl.getBlockState(pos.east())))
				.setValue(SOUTH, connectsTo(lvl.getBlockState(pos.south())))
				.setValue(WEST, connectsTo(lvl.getBlockState(pos.west())))
				.setValue(UP, connectsTo(lvl.getBlockState(pos.above())))
				.setValue(DOWN, connectsTo(lvl.getBlockState(pos.below())));
	}

	@Override
	protected BlockState updateShape(
			BlockState state,
			LevelReader level,
			ScheduledTickAccess scheduledTickAccess,
			BlockPos pos,
			Direction direction,
			BlockPos neighborPos,
			BlockState neighborState,
			RandomSource random
	) {
		BooleanProperty prop = propertyFor(direction);
		if (prop != null) {
			return state.setValue(prop, connectsTo(neighborState));
		}
		return state;
	}

	public static boolean connectsTo(BlockState neighbor) {
		Block b = neighbor.getBlock();
		return b instanceof WireBlock || b instanceof ServerBlock;
	}

	private static BooleanProperty propertyFor(Direction d) {
		return switch (d) {
			case NORTH -> NORTH;
			case EAST -> EAST;
			case SOUTH -> SOUTH;
			case WEST -> WEST;
			case UP -> UP;
			case DOWN -> DOWN;
		};
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		VoxelShape shape = CORE;
		if (state.getValue(NORTH)) shape = Shapes.or(shape, ARM_NORTH);
		if (state.getValue(SOUTH)) shape = Shapes.or(shape, ARM_SOUTH);
		if (state.getValue(WEST)) shape = Shapes.or(shape, ARM_WEST);
		if (state.getValue(EAST)) shape = Shapes.or(shape, ARM_EAST);
		if (state.getValue(UP)) shape = Shapes.or(shape, ARM_UP);
		if (state.getValue(DOWN)) shape = Shapes.or(shape, ARM_DOWN);
		return shape;
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
		super.onPlace(state, level, pos, oldState, movedByPiston);
		if (!level.isClientSide() && oldState.getBlock() != state.getBlock()) {
			ServerMultiblockHelper.recalculateNetworkAround(level, pos);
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
		ServerMultiblockHelper.recalculateNetworkAround(level, pos);
	}
}
