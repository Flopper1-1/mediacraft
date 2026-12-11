package com.flopper.mediacraft.item;

import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlayerData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlaylistData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Portable Music Player: plays inserted discs or unlimited collected playlists without quality limits.
 * Starts with NO writer Audio Upgrade Module installed; uses inserted module or a connected Server's Audio Module.
 */
public class PortableMusicPlayerItem extends Item {
	public static final int SLOT_COUNT = 2;
	public static final int SLOT_DISC = 0;
	public static final int SLOT_WRITER_AUDIO_MODULE = 1;

	public PortableMusicPlayerItem(Properties properties) {
		super(properties);
	}

	public static MusicPlayerData getData(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.MUSIC_PLAYER_DATA, MusicPlayerData.DEFAULT);
	}

	public static MusicPlaylistData getPlaylist(ItemStack stack) {
		return stack.getOrDefault(ModDataComponents.MUSIC_PLAYLIST_DATA, MusicPlaylistData.EMPTY);
	}

	public static ItemStack getInsertedDisc(ItemStack playerStack) {
		return DeviceSlotHelper.getSlot(playerStack, SLOT_COUNT, SLOT_DISC);
	}

	public static ItemStack getWriterModuleStack(ItemStack playerStack) {
		return DeviceSlotHelper.getSlot(playerStack, SLOT_COUNT, SLOT_WRITER_AUDIO_MODULE);
	}

	public static Optional<AudioQualityTier> getLocalWriterTier(ItemStack playerStack) {
		ItemStack modStack = getWriterModuleStack(playerStack);
		if (modStack.getItem() instanceof AudioUpgradeModuleItem mod) {
			return Optional.of(mod.getTier());
		}
		return getData(playerStack).writerModuleTier();
	}

	public static Optional<AudioQualityTier> getWriterTier(ItemStack playerStack) {
		Optional<AudioQualityTier> local = getLocalWriterTier(playerStack);
		int mode = DeviceSlotHelper.readLinkData(playerStack).moduleSourceMode();
		if (mode == ModDataComponents.DeviceLinkData.SOURCE_LOCAL_ONLY) return local;
		Optional<AudioQualityTier> srv = MediaCraftClientHooks.get().resolveClientServerAudioTier(playerStack);
		if (mode == ModDataComponents.DeviceLinkData.SOURCE_PREFER_SERVER) {
			return srv.isPresent() ? srv : local;
		}
		if (local.isPresent() && srv.isPresent()) {
			return local.get().ordinal() >= srv.get().ordinal() ? local : srv;
		}
		return local.isPresent() ? local : srv;
	}

	public static void syncDataFromSlots(ItemStack playerStack) {
		ItemStack modStack = getWriterModuleStack(playerStack);
		Optional<AudioQualityTier> writerTier = modStack.getItem() instanceof AudioUpgradeModuleItem mod
				? Optional.of(mod.getTier())
				: Optional.empty();
		MusicPlayerData cur = getData(playerStack);
		playerStack.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
				writerTier, cur.looping(), cur.volume(), cur.playing()
		));
	}

	public static boolean isPlayableDisc(ItemStack stack) {
		return !stack.isEmpty() && (stack.getItem() instanceof CustomMusicDiscItem || stack.has(DataComponents.JUKEBOX_PLAYABLE));
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (level.isClientSide()) {
			if (player.isShiftKeyDown()) {
				MediaCraftClientHooks.get().togglePortablePlayerPlayback(hand);
			} else {
				MediaCraftClientHooks.get().openMusicPlayerScreen(hand);
			}
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public void appendHoverText(
			ItemStack stack,
			TooltipContext context,
			TooltipDisplay display,
			Consumer<Component> tooltip,
			TooltipFlag flag
	) {
		ItemStack disc = getInsertedDisc(stack);
		MusicPlayerData data = getData(stack);
		MusicPlaylistData playlist = getPlaylist(stack);
		if (disc.isEmpty()) {
			tooltip.accept(Component.literal("No disc inserted").withStyle(ChatFormatting.GRAY));
		} else {
			tooltip.accept(Component.literal("Disc: ").withStyle(ChatFormatting.GRAY)
					.append(disc.getHoverName().copy().withStyle(ChatFormatting.GOLD)));
		}
		Optional<AudioQualityTier> writerTier = getWriterTier(stack);
		if (writerTier.isPresent()) {
			String via = getLocalWriterTier(stack).isEmpty() ? " [Server]" : "";
			tooltip.accept(Component.literal("Disk Writer Module: " + writerTier.get().getDisplayName()
					+ " (" + writerTier.get().formatSpec() + ")" + via).withStyle(ChatFormatting.AQUA));
		} else {
			tooltip.accept(Component.literal("Disk Writer Module: NONE (Insert Audio Module or Link Server)")
					.withStyle(ChatFormatting.RED));
		}
		tooltip.accept(Component.literal("Playlist: " + playlist.size() + " track(s)"
				+ (playlist.playlistMode() ? " [ACTIVE]" : "")).withStyle(ChatFormatting.LIGHT_PURPLE));
		tooltip.accept(Component.literal("Playback: Unlimited Quality" + (data.playing() ? " [PLAYING]" : ""))
				.withStyle(ChatFormatting.GREEN));
		tooltip.accept(Component.literal("Right-click: Open Player | Shift+Right-click: Play/Pause")
				.withStyle(ChatFormatting.DARK_GRAY));
	}
}
