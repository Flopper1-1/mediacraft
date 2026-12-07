package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import com.flopper.mediacraft.entity.PhotoFrameEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Physical printed photograph: inspect full-screen in-hand or place onto a wall as a PhotoFrameEntity.
 */
public class PrintedPhotoItem extends Item {
	public PrintedPhotoItem(Properties properties) {
		super(properties);
	}

	public static Optional<PrintedPhotoData> getData(ItemStack stack) {
		return Optional.ofNullable(stack.get(ModDataComponents.PRINTED_PHOTO_DATA));
	}

	@Override
	public Component getName(ItemStack stack) {
		Optional<PrintedPhotoData> data = getData(stack);
		if (data.isPresent() && data.get().title() != null && !data.get().title().isBlank()) {
			return Component.literal("Photo: " + data.get().title());
		}
		return super.getName(stack);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		Optional<PrintedPhotoData> data = getData(stack);
		if (data.isPresent() && level.isClientSide()) {
			MediaCraftClientHooks.get().openPhotoViewerScreen(data.get());
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		Direction face = context.getClickedFace();
		if (face.getAxis().isVertical()) {
			return InteractionResult.PASS;
		}
		Player player = context.getPlayer();
		ItemStack stack = context.getItemInHand();
		Level level = context.getLevel();
		BlockPos attachPos = context.getClickedPos().relative(face);
		if (player != null && !player.mayUseItemAt(attachPos, face, stack)) {
			return InteractionResult.FAIL;
		}
		Optional<PrintedPhotoData> data = getData(stack);
		if (data.isEmpty()) {
			return InteractionResult.PASS;
		}

		PhotoFrameEntity frame = new PhotoFrameEntity(level, attachPos, face, stack.copyWithCount(1));
		if (frame.survives()) {
			if (!level.isClientSide()) {
				frame.playPlacementSound();
				level.gameEvent(player, GameEvent.ENTITY_PLACE, frame.position());
				level.addFreshEntity(frame);
				if (player == null || !player.getAbilities().instabuild) {
					stack.shrink(1);
				}
			}
			return InteractionResult.SUCCESS;
		}
		return InteractionResult.FAIL;
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		Optional<PrintedPhotoData> opt = getData(stack);
		if (opt.isEmpty()) {
			tooltip.accept(Component.literal("Blank Photo Print").withStyle(ChatFormatting.GRAY));
			return;
		}
		PrintedPhotoData data = opt.get();
		tooltip.accept(Component.literal("Resolution: " + data.width() + "x" + data.height())
				.withStyle(ChatFormatting.GREEN));
		if (!data.author().isBlank()) {
			tooltip.accept(Component.literal("Taken by: " + data.author()).withStyle(ChatFormatting.GRAY));
		}
		tooltip.accept(Component.literal("Right-click air: View & Rename | Right-click wall: Hang on Wall")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
