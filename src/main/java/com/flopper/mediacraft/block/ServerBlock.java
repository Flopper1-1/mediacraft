package com.flopper.mediacraft.block;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.network.MediaNetworkState;
import com.flopper.mediacraft.network.ModNetworking;
import net.minecraft.ChatFormatting;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import org.jetbrains.annotations.Nullable;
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
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Optional;

/**
 * MediaCraft Server block:
 * - Supports square/rectangle same-facing clusters sharing modules, power, and password with boosted device caps.
 * - Houses an Internet Network Module + same-tier Video & Audio Modules.
 * - Shift+Right-Click with a Video Camera, Photo Camera, or Music Player pairs it directly (when open).
 */
public class ServerBlock extends BaseEntityBlock {
	public static final MapCodec<ServerBlock> CODEC = simpleCodec(ServerBlock::new);
	public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

	@Override
	protected MapCodec<? extends BaseEntityBlock> codec() {
		return CODEC;
	}
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

	public ServerBlock(Properties properties) {
		super(properties);
		this.registerDefaultState(this.stateDefinition.any()
				.setValue(FACING, Direction.NORTH)
				.setValue(POWERED, true));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, POWERED);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext ctx) {
		return this.defaultBlockState()
				.setValue(FACING, ctx.getHorizontalDirection().getOpposite())
				.setValue(POWERED, true);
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
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
		super.setPlacedBy(level, pos, state, placer, stack);
		if (!level.isClientSide() && placer instanceof ServerPlayer sp && level.getBlockEntity(pos) instanceof ServerBlockEntity rawSbe) {
			BlockPos ctrlPos = rawSbe.getControllerPos();
			ServerBlockEntity target = (!ctrlPos.equals(pos) && level.getBlockEntity(ctrlPos) instanceof ServerBlockEntity ctrl)
					? ctrl : rawSbe;
			if (target.getOwnerUuid() == null) {
				target.setOwner(sp.getUUID(), sp.getName().getString());
			}
		}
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

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
			BlockPos ctrlPos = sbe.getControllerPos();
			ServerBlockEntity survivor = null;
			for (ServerBlockEntity cand : ServerBlockEntity.getLoadedServers()) {
				if (cand != sbe && cand.getLevel() == level && ctrlPos.equals(cand.getControllerPos())) {
					survivor = cand;
					break;
				}
			}

			if (survivor != null && sbe.hasPersistentState()) {
				survivor.transferStateFrom(sbe);
				sbe.clearStateWithoutSync();
			} else if (survivor == null) {
				dropModule(level, pos, sbe.getNetworkModule());
				dropModule(level, pos, sbe.getVideoModule());
				dropModule(level, pos, sbe.getAudioModule());
				dropModule(level, pos, sbe.getHardDriveModule());
				sbe.clearStateWithoutSync();
				MediaNetworkState.getServerState().removeServer(sbe.getServerId());
			}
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
					&& level.getBlockEntity(pos) instanceof ServerBlockEntity rawSbe) {
				BlockPos ctrlPos = rawSbe.getControllerPos();
				ServerBlockEntity sbe = (!ctrlPos.equals(pos)
						&& sl.getBlockEntity(ctrlPos) instanceof ServerBlockEntity ctrl) ? ctrl : rawSbe;
				sbe.pushToServerRegistry();

				if (sbe.hasPassword()) {
					sp.displayClientMessage(Component.literal(sbe.getServerName()
							+ " is password-protected! Use the Server Picker in your device GUI.").withStyle(ChatFormatting.YELLOW), true);
					return InteractionResult.SUCCESS;
				}

				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(stack);
				String devType = switch (stack.getItem()) {
					case VideoCameraItem ignored -> "Video Camera";
					case PhotoCameraItem ignored -> "Photo Camera";
					case PortableMusicPlayerItem ignored -> "Music Player";
					default -> "Device";
				};
				String mfrTag = !link.safeManufacturerId().isEmpty() ? " [" + link.safeManufacturerId() + "]" : "";
				String label = stack.getHoverName().getString() + mfrTag + " (" + sp.getName().getString() + ")";
				var res = MediaNetworkState.getServerState().connectDevice(
						sbe.getServerId(), link.deviceId(), label, devType, sp.getName().getString(),
						sp.blockPosition(), sl.dimension().identifier().toString(), ""
				);
				if (res.ok()) {
					stack.set(ModDataComponents.DEVICE_LINK_DATA, link.withServer(Optional.of(sbe.getServerId())));
					sp.inventoryMenu.broadcastChanges();
					ModNetworking.sendNetworkDirectoryToPlayer(sp);
					sp.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
				} else {
					sp.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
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
		BlockPos ctrl = pos;
		if (level.getBlockEntity(pos) instanceof ServerBlockEntity sbe) {
			ctrl = sbe.getControllerPos();
			if (!level.isClientSide() && level.getBlockEntity(ctrl) instanceof ServerBlockEntity ctrlBe) {
				ctrlBe.pushToServerRegistry();
			}
		}
		if (level.isClientSide()) {
			MediaCraftClientHooks.get().openServerScreen(ctrl);
		}
		return InteractionResult.SUCCESS;
	}
}
