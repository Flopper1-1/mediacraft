package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.AdvancementHelper;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import net.minecraft.ChatFormatting;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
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
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Wireless Access Point (WAP) block: houses an Internet Upgrade Module so nearby internet-connected
 * devices, Monitors, or Servers adopt its extended wireless range.
 */
public class WirelessAccessPointBlock extends BaseEntityBlock {
	public static final MapCodec<WirelessAccessPointBlock> CODEC = simpleCodec(WirelessAccessPointBlock::new);
	public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

	@Override
	protected MapCodec<? extends BaseEntityBlock> codec() {
		return CODEC;
	}
	private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 6.0, 14.0);

	public WirelessAccessPointBlock(Properties properties) {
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
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return SHAPE;
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new WirelessAccessPointBlockEntity(pos, state);
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
		super.onPlace(state, level, pos, oldState, movedByPiston);
		if (!level.isClientSide() && level.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity wbe) {
			wbe.pushToServerRegistry();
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
		MediaNetworkState.getServerState().removeWap(pos, level.dimension().identifier().toString());
	}

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (!level.isClientSide() && level.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity wbe) {
			ItemStack mod = wbe.getInsertedInternetModule();
			if (!mod.isEmpty()) {
				level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, mod.copy()));
				wbe.setInsertedInternetModule(ItemStack.EMPTY);
			}
			if (level instanceof ServerLevel sl) {
				MediaNetworkState.getServerState().removeWap(pos, sl.dimension().identifier().toString());
			}
		}
		return super.playerWillDestroy(level, pos, state, player);
	}

	@Override
	protected InteractionResult useItemOn(
			ItemStack stack, BlockState state, Level level, BlockPos pos,
			Player player, InteractionHand hand, BlockHitResult hitResult
	) {
		if (player.isShiftKeyDown() && stack.getItem() instanceof InternetUpgradeModuleItem mod) {
			if (level instanceof ServerLevel && player instanceof ServerPlayer sp
					&& level.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity wbe) {
				ItemStack cur = wbe.getInsertedInternetModule();
				ItemStack inserted = stack.split(1);
				if (!cur.isEmpty() && !player.getInventory().add(cur)) {
					level.addFreshEntity(new ItemEntity(level, player.getX(), player.getY() + 0.5, player.getZ(), cur));
				}
				wbe.setInsertedInternetModule(inserted);
				sp.displayClientMessage(Component.literal("WAP Internet Module: " + mod.getTier().getDisplayName()
						+ " (" + mod.getTier().formatSpec() + ")").withStyle(ChatFormatting.AQUA), true);
				AdvancementHelper.grant(sp, "mesh_network");
			}
			return InteractionResult.SUCCESS;
		}
		return InteractionResult.TRY_WITH_EMPTY_HAND;
	}

	@Override
	protected InteractionResult useWithoutItem(
			BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult
	) {
		if (level.isClientSide()) {
			MediaCraftClientHooks.get().openWapScreen(pos);
		} else if (level.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity wbe) {
			wbe.pushToServerRegistry();
		}
		return InteractionResult.SUCCESS;
	}
}
