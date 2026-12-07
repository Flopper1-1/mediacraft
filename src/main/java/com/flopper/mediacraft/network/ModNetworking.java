package com.flopper.mediacraft.network;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.core.AdvancementHelper;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.MediaCraftJukeboxExt;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import com.flopper.mediacraft.core.ModDataComponents.AudioTrackEntry;
import com.flopper.mediacraft.core.ModDataComponents.FlashDriveData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlayerData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlaylistData;
import com.flopper.mediacraft.core.ModDataComponents.PhotoCameraData;
import com.flopper.mediacraft.core.ModDataComponents.PlaylistEntry;
import com.flopper.mediacraft.core.ModDataComponents.PrintedPhotoData;
import com.flopper.mediacraft.core.ModDataComponents.VideoCameraData;
import com.flopper.mediacraft.core.ModDataComponents.VideoClipEntry;
import com.flopper.mediacraft.core.VideoFilter;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.AudioUpgradeModuleItem;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.FlashDriveItem;
import com.flopper.mediacraft.item.InternetUpgradeModuleItem;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import com.flopper.mediacraft.item.VideoUpgradeModuleItem;
import com.flopper.mediacraft.media.McavAsyncWriter;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.registry.ModItems;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registers all C2S and S2C payloads and handles server-side media chunk storage & device mutations.
 */
public final class ModNetworking {
	public static final int CHUNK_SIZE = 30 * 1024;
	private static final Map<UUID, UploadAccumulator> PENDING_UPLOADS = new ConcurrentHashMap<>();

	private static final class UploadAccumulator {
		final byte mediaType;
		final int totalChunks;
		final byte[][] chunks;
		int received = 0;

		UploadAccumulator(byte mediaType, int totalChunks) {
			this.mediaType = mediaType;
			this.totalChunks = totalChunks;
			this.chunks = new byte[totalChunks][];
		}

		synchronized byte[] addChunk(int index, byte[] data) {
			if (index < 0 || index >= totalChunks) return null;
			if (chunks[index] == null) {
				chunks[index] = data;
				received++;
			}
			if (received == totalChunks) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				for (byte[] chunk : chunks) {
					out.writeBytes(chunk);
				}
				return out.toByteArray();
			}
			return null;
		}
	}

	private ModNetworking() {
	}

	// --- Payloads ---

	public record MediaUploadChunkC2SPayload(
			UUID mediaId, byte mediaType, int chunkIndex, int totalChunks, byte[] data
	) implements CustomPacketPayload {
		public static final Type<MediaUploadChunkC2SPayload> ID = new Type<>(MediaCraftMod.id("media_upload_chunk"));
		public static final StreamCodec<RegistryFriendlyByteBuf, MediaUploadChunkC2SPayload> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, MediaUploadChunkC2SPayload::mediaId,
				ByteBufCodecs.BYTE, MediaUploadChunkC2SPayload::mediaType,
				ByteBufCodecs.VAR_INT, MediaUploadChunkC2SPayload::chunkIndex,
				ByteBufCodecs.VAR_INT, MediaUploadChunkC2SPayload::totalChunks,
				ByteBufCodecs.BYTE_ARRAY, MediaUploadChunkC2SPayload::data,
				MediaUploadChunkC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record RequestMediaC2SPayload(UUID mediaId, byte mediaType) implements CustomPacketPayload {
		public static final Type<RequestMediaC2SPayload> ID = new Type<>(MediaCraftMod.id("request_media"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RequestMediaC2SPayload> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, RequestMediaC2SPayload::mediaId,
				ByteBufCodecs.BYTE, RequestMediaC2SPayload::mediaType,
				RequestMediaC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record MediaDownloadChunkS2CPayload(
			UUID mediaId, byte mediaType, int chunkIndex, int totalChunks, byte[] data
	) implements CustomPacketPayload {
		public static final Type<MediaDownloadChunkS2CPayload> ID = new Type<>(MediaCraftMod.id("media_download_chunk"));
		public static final StreamCodec<RegistryFriendlyByteBuf, MediaDownloadChunkS2CPayload> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, MediaDownloadChunkS2CPayload::mediaId,
				ByteBufCodecs.BYTE, MediaDownloadChunkS2CPayload::mediaType,
				ByteBufCodecs.VAR_INT, MediaDownloadChunkS2CPayload::chunkIndex,
				ByteBufCodecs.VAR_INT, MediaDownloadChunkS2CPayload::totalChunks,
				ByteBufCodecs.BYTE_ARRAY, MediaDownloadChunkS2CPayload::data,
				MediaDownloadChunkS2CPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record FinalizePhotoC2SPayload(UUID mediaId, int width, int height, String title)
			implements CustomPacketPayload {
		public static final Type<FinalizePhotoC2SPayload> ID = new Type<>(MediaCraftMod.id("finalize_photo"));
		public static final StreamCodec<RegistryFriendlyByteBuf, FinalizePhotoC2SPayload> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, FinalizePhotoC2SPayload::mediaId,
				ByteBufCodecs.VAR_INT, FinalizePhotoC2SPayload::width,
				ByteBufCodecs.VAR_INT, FinalizePhotoC2SPayload::height,
				ByteBufCodecs.STRING_UTF8, FinalizePhotoC2SPayload::title,
				FinalizePhotoC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record RenamePhotoC2SPayload(int handOrdinal, String title) implements CustomPacketPayload {
		public static final Type<RenamePhotoC2SPayload> ID = new Type<>(MediaCraftMod.id("rename_photo"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RenamePhotoC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, RenamePhotoC2SPayload::handOrdinal,
				ByteBufCodecs.STRING_UTF8, RenamePhotoC2SPayload::title,
				RenamePhotoC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record FinalizeDiskC2SPayload(
			boolean fromJukebox,
			BlockPos jukeboxPos,
			int handOrdinal,
			UUID mediaId,
			String title,
			long durationMs,
			AudioQualityTier writtenTier,
			AudioFilter audioFilter
	) implements CustomPacketPayload {
		public static final Type<FinalizeDiskC2SPayload> ID = new Type<>(MediaCraftMod.id("finalize_disk"));
		public static final StreamCodec<RegistryFriendlyByteBuf, FinalizeDiskC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, FinalizeDiskC2SPayload::fromJukebox,
				BlockPos.STREAM_CODEC, FinalizeDiskC2SPayload::jukeboxPos,
				ByteBufCodecs.VAR_INT, FinalizeDiskC2SPayload::handOrdinal,
				UUIDUtil.STREAM_CODEC, FinalizeDiskC2SPayload::mediaId,
				ByteBufCodecs.STRING_UTF8, FinalizeDiskC2SPayload::title,
				ByteBufCodecs.VAR_LONG, FinalizeDiskC2SPayload::durationMs,
				ModDataComponents.AUDIO_TIER_STREAM_CODEC, FinalizeDiskC2SPayload::writtenTier,
				ModDataComponents.AUDIO_FILTER_STREAM_CODEC, FinalizeDiskC2SPayload::audioFilter,
				FinalizeDiskC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record FinalizeVideoC2SPayload(
			boolean fromSecurityCam,
			BlockPos securityCamPos,
			int handOrdinal,
			UUID mediaId,
			String title,
			long durationMs,
			VideoQualityTier videoTier,
			Optional<AudioQualityTier> audioTier
	) implements CustomPacketPayload {
		public static final Type<FinalizeVideoC2SPayload> ID = new Type<>(MediaCraftMod.id("finalize_video"));
		public static final StreamCodec<RegistryFriendlyByteBuf, FinalizeVideoC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, FinalizeVideoC2SPayload::fromSecurityCam,
				BlockPos.STREAM_CODEC, FinalizeVideoC2SPayload::securityCamPos,
				ByteBufCodecs.VAR_INT, FinalizeVideoC2SPayload::handOrdinal,
				UUIDUtil.STREAM_CODEC, FinalizeVideoC2SPayload::mediaId,
				ByteBufCodecs.STRING_UTF8, FinalizeVideoC2SPayload::title,
				ByteBufCodecs.VAR_LONG, FinalizeVideoC2SPayload::durationMs,
				ModDataComponents.VIDEO_TIER_STREAM_CODEC, FinalizeVideoC2SPayload::videoTier,
				ByteBufCodecs.optional(ModDataComponents.AUDIO_TIER_STREAM_CODEC), FinalizeVideoC2SPayload::audioTier,
				FinalizeVideoC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record MusicPlayerActionC2SPayload(
			int handOrdinal,
			byte action,
			int invSlot,
			boolean playing,
			boolean looping,
			float volume,
			String textValue
	) implements CustomPacketPayload {
		public static final byte ACTION_SWAP_DISC = 0;
		public static final byte ACTION_SWAP_MODULE = 1;
		public static final byte ACTION_SET_PLAY = 2;
		public static final byte ACTION_SET_OPTIONS = 3;
		public static final byte ACTION_SELECT_TRACK = 4;
		public static final byte ACTION_DELETE_TRACK = 5;
		public static final byte ACTION_RENAME_DISK = 6;
		public static final byte ACTION_RENAME_TRACK = 7;
		public static final byte ACTION_PLAYLIST_ADD_TRACK = 8;
		public static final byte ACTION_PLAYLIST_ADD_ALL = 9;
		public static final byte ACTION_PLAYLIST_REMOVE = 10;
		public static final byte ACTION_PLAYLIST_SELECT = 11;
		public static final byte ACTION_PLAYLIST_NEXT = 12;
		public static final byte ACTION_PLAYLIST_PREV = 13;
		public static final byte ACTION_SET_PLAYLIST_MODE = 14;
		public static final byte ACTION_PLAYLIST_CLEAR = 15;

		public static final Type<MusicPlayerActionC2SPayload> ID = new Type<>(MediaCraftMod.id("music_player_action"));
		public static final StreamCodec<RegistryFriendlyByteBuf, MusicPlayerActionC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, MusicPlayerActionC2SPayload::handOrdinal,
				ByteBufCodecs.BYTE, MusicPlayerActionC2SPayload::action,
				ByteBufCodecs.VAR_INT, MusicPlayerActionC2SPayload::invSlot,
				ByteBufCodecs.BOOL, MusicPlayerActionC2SPayload::playing,
				ByteBufCodecs.BOOL, MusicPlayerActionC2SPayload::looping,
				ByteBufCodecs.FLOAT, MusicPlayerActionC2SPayload::volume,
				ByteBufCodecs.STRING_UTF8, MusicPlayerActionC2SPayload::textValue,
				MusicPlayerActionC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record VideoCameraActionC2SPayload(
			int handOrdinal,
			byte action,
			int invSlot,
			VideoFilter videoFilter,
			AudioFilter audioFilter,
			float brightness,
			float contrast,
			float saturation,
			int previewMaxHeight,
			int previewMaxFps,
			int previewMaxAudioKbps,
			boolean previewForceMono,
			String textValue
	) implements CustomPacketPayload {
		public static final byte ACTION_SWAP_DRIVE = 0;
		public static final byte ACTION_SWAP_VIDEO_MODULE = 1;
		public static final byte ACTION_SWAP_AUDIO_MODULE = 2;
		public static final byte ACTION_SAVE_EDITS = 3;
		public static final byte ACTION_SELECT_CLIP = 5;
		public static final byte ACTION_DELETE_CLIP = 6;
		public static final byte ACTION_SET_RECORD_OPT = 7;
		public static final byte ACTION_RENAME_DRIVE = 8;
		public static final byte ACTION_RENAME_CLIP = 9;

		public static final Type<VideoCameraActionC2SPayload> ID = new Type<>(MediaCraftMod.id("video_camera_action"));
		public static final StreamCodec<RegistryFriendlyByteBuf, VideoCameraActionC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, VideoCameraActionC2SPayload::handOrdinal,
				ByteBufCodecs.BYTE, VideoCameraActionC2SPayload::action,
				ByteBufCodecs.VAR_INT, VideoCameraActionC2SPayload::invSlot,
				ModDataComponents.VIDEO_FILTER_STREAM_CODEC, VideoCameraActionC2SPayload::videoFilter,
				ModDataComponents.AUDIO_FILTER_STREAM_CODEC, VideoCameraActionC2SPayload::audioFilter,
				ByteBufCodecs.FLOAT, VideoCameraActionC2SPayload::brightness,
				ByteBufCodecs.FLOAT, VideoCameraActionC2SPayload::contrast,
				ByteBufCodecs.FLOAT, VideoCameraActionC2SPayload::saturation,
				ByteBufCodecs.VAR_INT, VideoCameraActionC2SPayload::previewMaxHeight,
				ByteBufCodecs.VAR_INT, VideoCameraActionC2SPayload::previewMaxFps,
				ByteBufCodecs.VAR_INT, VideoCameraActionC2SPayload::previewMaxAudioKbps,
				ByteBufCodecs.BOOL, VideoCameraActionC2SPayload::previewForceMono,
				ByteBufCodecs.STRING_UTF8, VideoCameraActionC2SPayload::textValue,
				VideoCameraActionC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record PhotoCameraActionC2SPayload(
			int handOrdinal,
			byte action,
			int invSlot,
			int optMaxHeight
	) implements CustomPacketPayload {
		public static final byte ACTION_SWAP_VIDEO_MODULE = 0;
		public static final byte ACTION_SET_OPT = 1;

		public static final Type<PhotoCameraActionC2SPayload> ID = new Type<>(MediaCraftMod.id("photo_camera_action"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PhotoCameraActionC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, PhotoCameraActionC2SPayload::handOrdinal,
				ByteBufCodecs.BYTE, PhotoCameraActionC2SPayload::action,
				ByteBufCodecs.VAR_INT, PhotoCameraActionC2SPayload::invSlot,
				ByteBufCodecs.VAR_INT, PhotoCameraActionC2SPayload::optMaxHeight,
				PhotoCameraActionC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record PortableAudioStateS2CPayload(
			int playerEntityId,
			Optional<UUID> mediaId,
			Optional<Identifier> vanillaSoundId,
			AudioFilter audioFilter,
			float volume,
			boolean looping,
			boolean playing,
			boolean playlistMode
	) implements CustomPacketPayload {
		public static final Type<PortableAudioStateS2CPayload> ID = new Type<>(MediaCraftMod.id("portable_audio_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PortableAudioStateS2CPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, PortableAudioStateS2CPayload::playerEntityId,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), PortableAudioStateS2CPayload::mediaId,
				ByteBufCodecs.optional(Identifier.STREAM_CODEC), PortableAudioStateS2CPayload::vanillaSoundId,
				ModDataComponents.AUDIO_FILTER_STREAM_CODEC, PortableAudioStateS2CPayload::audioFilter,
				ByteBufCodecs.FLOAT, PortableAudioStateS2CPayload::volume,
				ByteBufCodecs.BOOL, PortableAudioStateS2CPayload::looping,
				ByteBufCodecs.BOOL, PortableAudioStateS2CPayload::playing,
				ByteBufCodecs.BOOL, PortableAudioStateS2CPayload::playlistMode,
				PortableAudioStateS2CPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record JukeboxAudioS2CPayload(
			BlockPos pos,
			Optional<UUID> mediaId,
			AudioFilter audioFilter,
			boolean playing,
			boolean looping
	) implements CustomPacketPayload {
		public static final Type<JukeboxAudioS2CPayload> ID = new Type<>(MediaCraftMod.id("jukebox_audio"));
		public static final StreamCodec<RegistryFriendlyByteBuf, JukeboxAudioS2CPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, JukeboxAudioS2CPayload::pos,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), JukeboxAudioS2CPayload::mediaId,
				ModDataComponents.AUDIO_FILTER_STREAM_CODEC, JukeboxAudioS2CPayload::audioFilter,
				ByteBufCodecs.BOOL, JukeboxAudioS2CPayload::playing,
				ByteBufCodecs.BOOL, JukeboxAudioS2CPayload::looping,
				JukeboxAudioS2CPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record ToggleJukeboxRecordS2CPayload(BlockPos pos, Optional<AudioQualityTier> writerTier)
			implements CustomPacketPayload {
		public static final Type<ToggleJukeboxRecordS2CPayload> ID = new Type<>(MediaCraftMod.id("toggle_jukebox_record"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ToggleJukeboxRecordS2CPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, ToggleJukeboxRecordS2CPayload::pos,
				ByteBufCodecs.optional(ModDataComponents.AUDIO_TIER_STREAM_CODEC), ToggleJukeboxRecordS2CPayload::writerTier,
				ToggleJukeboxRecordS2CPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record JukeboxActionC2SPayload(BlockPos pos, byte action, int index) implements CustomPacketPayload {
		public static final byte ACTION_TOGGLE_LOOP = 0;
		public static final byte ACTION_SELECT_TRACK = 1;
		public static final byte ACTION_TOGGLE_RECORD = 2;
		public static final byte ACTION_EJECT = 3;

		public static final Type<JukeboxActionC2SPayload> ID = new Type<>(MediaCraftMod.id("jukebox_action"));
		public static final StreamCodec<RegistryFriendlyByteBuf, JukeboxActionC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, JukeboxActionC2SPayload::pos,
				ByteBufCodecs.BYTE, JukeboxActionC2SPayload::action,
				ByteBufCodecs.VAR_INT, JukeboxActionC2SPayload::index,
				JukeboxActionC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record UpdateSecurityCameraC2SPayload(
			BlockPos pos,
			byte action,
			int invSlot,
			String cameraName,
			float yawOffset,
			float pitch,
			boolean active,
			boolean autoPan,
			float panSpeed,
			float panRange,
			float zoom,
			boolean recordAudio16kbps,
			boolean recording
	) implements CustomPacketPayload {
		public static final byte ACTION_UPDATE_SETTINGS = 0;
		public static final byte ACTION_SWAP_DRIVE = 1;

		public static final Type<UpdateSecurityCameraC2SPayload> ID = new Type<>(MediaCraftMod.id("update_security_camera"));
		public static final StreamCodec<RegistryFriendlyByteBuf, UpdateSecurityCameraC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, UpdateSecurityCameraC2SPayload::pos,
				ByteBufCodecs.BYTE, UpdateSecurityCameraC2SPayload::action,
				ByteBufCodecs.VAR_INT, UpdateSecurityCameraC2SPayload::invSlot,
				ByteBufCodecs.STRING_UTF8, UpdateSecurityCameraC2SPayload::cameraName,
				ByteBufCodecs.FLOAT, UpdateSecurityCameraC2SPayload::yawOffset,
				ByteBufCodecs.FLOAT, UpdateSecurityCameraC2SPayload::pitch,
				ByteBufCodecs.BOOL, UpdateSecurityCameraC2SPayload::active,
				ByteBufCodecs.BOOL, UpdateSecurityCameraC2SPayload::autoPan,
				ByteBufCodecs.FLOAT, UpdateSecurityCameraC2SPayload::panSpeed,
				ByteBufCodecs.FLOAT, UpdateSecurityCameraC2SPayload::panRange,
				ByteBufCodecs.FLOAT, UpdateSecurityCameraC2SPayload::zoom,
				ByteBufCodecs.BOOL, UpdateSecurityCameraC2SPayload::recordAudio16kbps,
				ByteBufCodecs.BOOL, UpdateSecurityCameraC2SPayload::recording,
				UpdateSecurityCameraC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record UpdateMonitorC2SPayload(
			BlockPos controllerPos,
			byte action,
			Optional<BlockPos> cameraPos,
			int invSlot,
			boolean playing,
			boolean looping
	) implements CustomPacketPayload {
		public static final byte ACTION_LINK_CAMERA = 0;
		public static final byte ACTION_UNLINK_CAMERA = 1;
		public static final byte ACTION_SWAP_DRIVE = 2;
		public static final byte ACTION_SET_PLAYBACK = 3;
		public static final byte ACTION_SELECT_CLIP = 4;
		public static final byte ACTION_TOGGLE_ALTERNATE = 5;
		public static final byte ACTION_SWAP_INTERNET_MODULE = 6;

		public static final Type<UpdateMonitorC2SPayload> ID = new Type<>(MediaCraftMod.id("update_monitor"));
		public static final StreamCodec<RegistryFriendlyByteBuf, UpdateMonitorC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, UpdateMonitorC2SPayload::controllerPos,
				ByteBufCodecs.BYTE, UpdateMonitorC2SPayload::action,
				ByteBufCodecs.optional(BlockPos.STREAM_CODEC), UpdateMonitorC2SPayload::cameraPos,
				ByteBufCodecs.VAR_INT, UpdateMonitorC2SPayload::invSlot,
				ByteBufCodecs.BOOL, UpdateMonitorC2SPayload::playing,
				ByteBufCodecs.BOOL, UpdateMonitorC2SPayload::looping,
				UpdateMonitorC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	// --- Registration ---

	public static void initialize() {
		PayloadTypeRegistry.serverboundPlay().register(MediaUploadChunkC2SPayload.ID, MediaUploadChunkC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RequestMediaC2SPayload.ID, RequestMediaC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(FinalizePhotoC2SPayload.ID, FinalizePhotoC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RenamePhotoC2SPayload.ID, RenamePhotoC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(FinalizeDiskC2SPayload.ID, FinalizeDiskC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(FinalizeVideoC2SPayload.ID, FinalizeVideoC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(MusicPlayerActionC2SPayload.ID, MusicPlayerActionC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(VideoCameraActionC2SPayload.ID, VideoCameraActionC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(PhotoCameraActionC2SPayload.ID, PhotoCameraActionC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(JukeboxActionC2SPayload.ID, JukeboxActionC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(UpdateSecurityCameraC2SPayload.ID, UpdateSecurityCameraC2SPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(UpdateMonitorC2SPayload.ID, UpdateMonitorC2SPayload.CODEC);

		PayloadTypeRegistry.clientboundPlay().register(MediaDownloadChunkS2CPayload.ID, MediaDownloadChunkS2CPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PortableAudioStateS2CPayload.ID, PortableAudioStateS2CPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(JukeboxAudioS2CPayload.ID, JukeboxAudioS2CPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ToggleJukeboxRecordS2CPayload.ID, ToggleJukeboxRecordS2CPayload.CODEC);

		registerServerReceivers();
	}

	private static void registerServerReceivers() {
		ServerPlayNetworking.registerGlobalReceiver(MediaUploadChunkC2SPayload.ID, (payload, ctx) -> {
			MinecraftServer server = ctx.server();
			server.execute(() -> handleUploadChunk(server, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(RequestMediaC2SPayload.ID, (payload, ctx) -> {
			MinecraftServer server = ctx.server();
			ServerPlayer player = ctx.player();
			server.execute(() -> handleDownloadRequest(server, player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(FinalizePhotoC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleFinalizePhoto(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(RenamePhotoC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> {
				InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
				ItemStack stack = player.getItemInHand(hand);
				PrintedPhotoData old = stack.get(ModDataComponents.PRINTED_PHOTO_DATA);
				if (old != null) {
					stack.set(ModDataComponents.PRINTED_PHOTO_DATA, new PrintedPhotoData(
							old.mediaId(), sanitizeTitle(payload.title(), "Photo"), old.author(),
							old.width(), old.height(), old.createdAt()
					));
				}
			});
		});

		ServerPlayNetworking.registerGlobalReceiver(FinalizeDiskC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleFinalizeDisk(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(FinalizeVideoC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleFinalizeVideo(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(MusicPlayerActionC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleMusicPlayerAction(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(VideoCameraActionC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleVideoCameraAction(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(PhotoCameraActionC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handlePhotoCameraAction(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(JukeboxActionC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleJukeboxAction(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(UpdateSecurityCameraC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleUpdateSecurityCamera(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(UpdateMonitorC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleUpdateMonitor(player, payload));
		});
	}

	private static void handleUploadChunk(MinecraftServer server, MediaUploadChunkC2SPayload payload) {
		if (payload.totalChunks() <= 0 || payload.totalChunks() > 200_000) return;
		UploadAccumulator acc = PENDING_UPLOADS.computeIfAbsent(
				payload.mediaId(),
				id -> new UploadAccumulator(payload.mediaType(), payload.totalChunks())
		);
		byte[] complete = acc.addChunk(payload.chunkIndex(), payload.data());
		if (complete != null) {
			PENDING_UPLOADS.remove(payload.mediaId());
			Path worldRoot = server.getWorldPath(LevelResource.ROOT);
			Path dest = MediaStorageManager.resolveMediaPath(worldRoot, payload.mediaType(), payload.mediaId());
			try {
				Files.createDirectories(dest.getParent());
				Path tmp = dest.resolveSibling(dest.getFileName().toString() + ".tmp");
				Files.write(tmp, complete);
				Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException e) {
				MediaCraftMod.LOGGER.error("Failed to save uploaded media {}", payload.mediaId(), e);
			}
		}
	}

	private static void handleDownloadRequest(MinecraftServer server, ServerPlayer player, RequestMediaC2SPayload payload) {
		Path worldRoot = server.getWorldPath(LevelResource.ROOT);
		Path src = MediaStorageManager.resolveMediaPath(worldRoot, payload.mediaType(), payload.mediaId());
		if (!Files.isRegularFile(src)) {
			return;
		}
		try {
			byte[] all = Files.readAllBytes(src);
			int totalChunks = Math.max(1, (all.length + CHUNK_SIZE - 1) / CHUNK_SIZE);
			for (int i = 0; i < totalChunks; i++) {
				int start = i * CHUNK_SIZE;
				int end = Math.min(all.length, start + CHUNK_SIZE);
				byte[] slice = new byte[end - start];
				System.arraycopy(all, start, slice, 0, slice.length);
				ServerPlayNetworking.send(player, new MediaDownloadChunkS2CPayload(
						payload.mediaId(), payload.mediaType(), i, totalChunks, slice
				));
			}
		} catch (IOException e) {
			MediaCraftMod.LOGGER.error("Failed to stream media {} to {}", payload.mediaId(), player.getName().getString(), e);
		}
	}

	private static void handleFinalizePhoto(ServerPlayer player, FinalizePhotoC2SPayload payload) {
		if (!player.getAbilities().instabuild) {
			Inventory inv = player.getInventory();
			int paperSlot = inv.findSlotMatchingItem(new ItemStack(ModItems.PHOTO_PAPER));
			if (paperSlot < 0) {
				player.sendOverlayMessage(
						Component.literal("You need Photo Paper to print a photograph!").withStyle(ChatFormatting.RED)
				);
				return;
			}
			inv.getItem(paperSlot).shrink(1);
		}
		ItemStack printed = new ItemStack(ModItems.PRINTED_PHOTO);
		printed.set(ModDataComponents.PRINTED_PHOTO_DATA, new PrintedPhotoData(
				payload.mediaId(),
				sanitizeTitle(payload.title(), "Snapshot"),
				player.getName().getString(),
				payload.width(),
				payload.height(),
				System.currentTimeMillis()
		));
		if (!player.getInventory().add(printed)) {
			dropItemAtPlayer(player, printed);
		}
		player.inventoryMenu.broadcastChanges();
		AdvancementHelper.grant(player, "say_cheese");
	}

	private static void handleFinalizeDisk(ServerPlayer player, FinalizeDiskC2SPayload payload) {
		long clampedMs = Math.min(Math.max(20L, payload.durationMs()), AudioDiscData.MAX_TOTAL_DURATION_MS);
		AudioTrackEntry trackEntry = new AudioTrackEntry(
				payload.mediaId(),
				sanitizeTitle(payload.title(), "Custom Track"),
				player.getName().getString(),
				clampedMs,
				payload.writtenTier(),
				payload.audioFilter(),
				System.currentTimeMillis()
		);

		if (payload.fromJukebox()) {
			if (player.level() instanceof ServerLevel sl && sl.getBlockEntity(payload.jukeboxPos()) instanceof JukeboxBlockEntity jbe) {
				ItemStack current = jbe.getTheItem();
				if (current.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(current);
					if (old.remainingDurationMs() <= 0L) {
						player.sendOverlayMessage(Component.literal("Custom Disk is full (20:00 limit)!").withStyle(ChatFormatting.RED));
						return;
					}
					current.set(ModDataComponents.AUDIO_DISC_DATA, old.withAppendedTrack(trackEntry));
					jbe.setChanged();
					AdvancementHelper.grant(player, "mixtape_master");
					player.sendOverlayMessage(
							Component.literal("Jukebox saved track (" + payload.writtenTier().formatSpec() + ")!")
									.withStyle(ChatFormatting.GREEN)
					);
					return;
				}
			}
			for (InteractionHand h : InteractionHand.values()) {
				ItemStack s = player.getItemInHand(h);
				if (s.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(s);
					if (old.remainingDurationMs() > 0L) {
						s.set(ModDataComponents.AUDIO_DISC_DATA, old.withAppendedTrack(trackEntry));
						player.inventoryMenu.broadcastChanges();
						return;
					}
				}
			}
			return;
		}

		InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
		ItemStack device = player.getItemInHand(hand);
		boolean saved = applyTrackToDeviceOrDisc(player, device, trackEntry);
		if (!saved) {
			Inventory inv = player.getInventory();
			for (int i = 0; i < inv.getContainerSize(); i++) {
				if (applyTrackToDeviceOrDisc(player, inv.getItem(i), trackEntry)) {
					saved = true;
					break;
				}
			}
		}
		if (saved) {
			player.inventoryMenu.broadcastChanges();
			AdvancementHelper.grant(player, "mixtape_master");
		}
	}

	private static boolean applyTrackToDeviceOrDisc(ServerPlayer player, ItemStack candidate, AudioTrackEntry trackEntry) {
		if (candidate.getItem() instanceof PortableMusicPlayerItem) {
			ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(candidate);
			if (disc.getItem() instanceof CustomMusicDiscItem) {
				AudioDiscData old = CustomMusicDiscItem.getData(disc);
				if (old.remainingDurationMs() <= 0L) {
					player.sendOverlayMessage(Component.literal("Custom Disk is full (20:00 total limit)!").withStyle(ChatFormatting.RED));
					return false;
				}
				disc.set(ModDataComponents.AUDIO_DISC_DATA, old.withAppendedTrack(trackEntry));
				DeviceSlotHelper.setSlot(candidate, PortableMusicPlayerItem.SLOT_COUNT, PortableMusicPlayerItem.SLOT_DISC, disc);
				return true;
			}
		} else if (candidate.getItem() instanceof CustomMusicDiscItem) {
			AudioDiscData old = CustomMusicDiscItem.getData(candidate);
			if (old.remainingDurationMs() > 0L) {
				candidate.set(ModDataComponents.AUDIO_DISC_DATA, old.withAppendedTrack(trackEntry));
				return true;
			}
		}
		return false;
	}

	private static void handleFinalizeVideo(ServerPlayer player, FinalizeVideoC2SPayload payload) {
		long clampedMs = Math.min(Math.max(200L, payload.durationMs()), FlashDriveData.MAX_TOTAL_DURATION_MS);
		VideoClipEntry entry = new VideoClipEntry(
				payload.mediaId(),
				sanitizeTitle(payload.title(), "Recorded Clip"),
				player.getName().getString(),
				clampedMs,
				payload.videoTier(),
				payload.audioTier(),
				VideoFilter.NONE,
				AudioFilter.NONE,
				0.0f,
				1.0f,
				1.0f,
				System.currentTimeMillis()
		);

		if (payload.fromSecurityCam()) {
			if (player.level() instanceof ServerLevel sl
					&& sl.getBlockEntity(payload.securityCamPos()) instanceof SecurityCameraBlockEntity cam) {
				ItemStack drive = cam.getInsertedFlashDrive();
				if (drive.getItem() instanceof FlashDriveItem) {
					FlashDriveData cur = FlashDriveItem.getData(drive);
					if (cur.remainingDurationMs() <= 0L) {
						player.sendOverlayMessage(Component.literal("Security Cam Flash Drive is full (20:00 limit)!")
								.withStyle(ChatFormatting.RED));
						return;
					}
					drive.set(ModDataComponents.FLASH_DRIVE_DATA, cur.withAppendedClip(entry));
					cam.setInsertedFlashDrive(drive);
					AdvancementHelper.grant(player, "lights_camera_action");
				}
			}
			return;
		}

		InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
		ItemStack camera = player.getItemInHand(hand);
		boolean saved = applyFlashDriveToCamera(player, camera, entry);
		if (!saved) {
			Inventory inv = player.getInventory();
			for (int i = 0; i < inv.getContainerSize(); i++) {
				if (applyFlashDriveToCamera(player, inv.getItem(i), entry)) {
					saved = true;
					break;
				}
			}
		}
		if (saved) {
			player.inventoryMenu.broadcastChanges();
			AdvancementHelper.grant(player, "lights_camera_action");
		}
	}

	private static boolean applyFlashDriveToCamera(ServerPlayer player, ItemStack camera, VideoClipEntry entry) {
		if (!(camera.getItem() instanceof VideoCameraItem)) {
			return false;
		}
		ItemStack drive = VideoCameraItem.getFlashDrive(camera);
		if (!(drive.getItem() instanceof FlashDriveItem)) {
			return false;
		}
		FlashDriveData cur = FlashDriveItem.getData(drive);
		if (cur.remainingDurationMs() <= 0L) {
			player.sendOverlayMessage(Component.literal("Flash Drive is full (20:00 total limit)!")
					.withStyle(ChatFormatting.RED));
			return false;
		}
		drive.set(ModDataComponents.FLASH_DRIVE_DATA, cur.withAppendedClip(entry));
		DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
		return true;
	}

	private static void handleMusicPlayerAction(ServerPlayer player, MusicPlayerActionC2SPayload payload) {
		InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
		ItemStack device = player.getItemInHand(hand);
		if (!(device.getItem() instanceof PortableMusicPlayerItem)) {
			return;
		}

		MusicPlayerData cur = PortableMusicPlayerItem.getData(device);
		MusicPlaylistData pl = PortableMusicPlayerItem.getPlaylist(device);

		switch (payload.action()) {
			case MusicPlayerActionC2SPayload.ACTION_SWAP_DISC -> {
				swapDeviceSlot(player, device, PortableMusicPlayerItem.SLOT_COUNT,
						PortableMusicPlayerItem.SLOT_DISC, payload.invSlot(), PortableMusicPlayerItem::isPlayableDisc);
				PortableMusicPlayerItem.syncDataFromSlots(device);
				if (PortableMusicPlayerItem.getInsertedDisc(device).isEmpty() && !pl.playlistMode()) {
					broadcastPortableAudio(player, device, false);
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_SWAP_MODULE -> {
				swapDeviceSlot(player, device, PortableMusicPlayerItem.SLOT_COUNT,
						PortableMusicPlayerItem.SLOT_WRITER_AUDIO_MODULE, payload.invSlot(),
						s -> s.getItem() instanceof AudioUpgradeModuleItem);
				PortableMusicPlayerItem.syncDataFromSlots(device);
			}
			case MusicPlayerActionC2SPayload.ACTION_SET_PLAY -> {
				boolean hasSource = pl.playlistMode()
						? !pl.isEmpty()
						: !PortableMusicPlayerItem.getInsertedDisc(device).isEmpty();
				boolean willPlay = payload.playing() && hasSource;
				device.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
						cur.writerModuleTier(), cur.looping(), cur.volume(), willPlay
				));
				broadcastPortableAudio(player, device, willPlay);
			}
			case MusicPlayerActionC2SPayload.ACTION_SET_OPTIONS -> {
				float vol = Math.max(0.0f, Math.min(1.5f, payload.volume()));
				device.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
						cur.writerModuleTier(), payload.looping(), vol, cur.playing()
				));
				if (cur.playing()) {
					broadcastPortableAudio(player, device, true);
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_SELECT_TRACK -> {
				ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
				if (disc.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(disc);
					if (!old.isBlank()) {
						disc.set(ModDataComponents.AUDIO_DISC_DATA, old.withActiveIndex(payload.invSlot()));
						DeviceSlotHelper.setSlot(device, PortableMusicPlayerItem.SLOT_COUNT, PortableMusicPlayerItem.SLOT_DISC, disc);
						if (cur.playing() && !pl.playlistMode()) {
							broadcastPortableAudio(player, device, true);
						}
					}
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_DELETE_TRACK -> {
				ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
				if (disc.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(disc);
					if (!old.isBlank()) {
						AudioDiscData next = old.withDeletedActiveTrack();
						disc.set(ModDataComponents.AUDIO_DISC_DATA, next);
						DeviceSlotHelper.setSlot(device, PortableMusicPlayerItem.SLOT_COUNT, PortableMusicPlayerItem.SLOT_DISC, disc);
						if (next.isBlank() && !pl.playlistMode()) {
							broadcastPortableAudio(player, device, false);
						}
					}
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_RENAME_DISK -> {
				ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
				if (disc.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(disc);
					disc.set(ModDataComponents.AUDIO_DISC_DATA, old.withRenamedDisk(payload.textValue()));
					DeviceSlotHelper.setSlot(device, PortableMusicPlayerItem.SLOT_COUNT, PortableMusicPlayerItem.SLOT_DISC, disc);
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_RENAME_TRACK -> {
				ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
				if (disc.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(disc);
					if (!old.isBlank()) {
						disc.set(ModDataComponents.AUDIO_DISC_DATA, old.withRenamedActiveTrack(payload.textValue()));
						DeviceSlotHelper.setSlot(device, PortableMusicPlayerItem.SLOT_COUNT, PortableMusicPlayerItem.SLOT_DISC, disc);
					}
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_ADD_TRACK -> {
				ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
				List<PlaylistEntry> added = extractDiscPlaylistEntries(disc, true);
				if (!added.isEmpty()) {
					device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, pl.withAddedAll(added));
					AdvancementHelper.grant(player, "dj_playlist");
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_ADD_ALL -> {
				Set<UUID> seenMedia = new HashSet<>();
				Set<Identifier> seenVanilla = new HashSet<>();
				for (PlaylistEntry existing : pl.entries()) {
					existing.mediaId().ifPresent(seenMedia::add);
					existing.vanillaSoundId().ifPresent(seenVanilla::add);
				}
				List<PlaylistEntry> toAdd = new ArrayList<>();
				collectUniqueEntries(PortableMusicPlayerItem.getInsertedDisc(device), seenMedia, seenVanilla, toAdd);
				Inventory inv = player.getInventory();
				for (int i = 0; i < inv.getContainerSize(); i++) {
					collectUniqueEntries(inv.getItem(i), seenMedia, seenVanilla, toAdd);
				}
				if (!toAdd.isEmpty()) {
					device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, pl.withAddedAll(toAdd));
					AdvancementHelper.grant(player, "dj_playlist");
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_REMOVE -> {
				MusicPlaylistData nextPl = pl.withRemoved(payload.invSlot());
				device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, nextPl);
				if (nextPl.playlistMode() && cur.playing()) {
					broadcastPortableAudio(player, device, !nextPl.isEmpty());
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_SELECT -> {
				if (!pl.isEmpty()) {
					MusicPlaylistData nextPl = pl.withState(payload.invSlot(), true);
					device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, nextPl);
					device.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
							cur.writerModuleTier(), cur.looping(), cur.volume(), true
					));
					broadcastPortableAudio(player, device, true);
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_NEXT -> {
				if (!pl.isEmpty()) {
					int rawNext = pl.safeIndex() + 1;
					if (rawNext >= pl.size() && !cur.looping()) {
						device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, pl.withState(0, true));
						device.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
								cur.writerModuleTier(), cur.looping(), cur.volume(), false
						));
						broadcastPortableAudio(player, device, false);
					} else {
						int nextIdx = Math.floorMod(rawNext, pl.size());
						MusicPlaylistData nextPl = pl.withState(nextIdx, true);
						device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, nextPl);
						device.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
								cur.writerModuleTier(), cur.looping(), cur.volume(), true
						));
						broadcastPortableAudio(player, device, true);
					}
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_PREV -> {
				if (!pl.isEmpty()) {
					int prevIdx = Math.floorMod(pl.safeIndex() - 1, pl.size());
					MusicPlaylistData nextPl = pl.withState(prevIdx, true);
					device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, nextPl);
					device.set(ModDataComponents.MUSIC_PLAYER_DATA, new MusicPlayerData(
							cur.writerModuleTier(), cur.looping(), cur.volume(), true
					));
					broadcastPortableAudio(player, device, true);
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_SET_PLAYLIST_MODE -> {
				MusicPlaylistData nextPl = pl.withState(pl.safeIndex(), payload.playing());
				device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, nextPl);
				if (cur.playing()) {
					broadcastPortableAudio(player, device, true);
				}
			}
			case MusicPlayerActionC2SPayload.ACTION_PLAYLIST_CLEAR -> {
				device.set(ModDataComponents.MUSIC_PLAYLIST_DATA, MusicPlaylistData.EMPTY);
				if (pl.playlistMode() && cur.playing()) {
					broadcastPortableAudio(player, device, false);
				}
			}
		}
		player.inventoryMenu.broadcastChanges();
	}

	private static List<PlaylistEntry> extractDiscPlaylistEntries(ItemStack disc, boolean activeOnly) {
		if (disc.isEmpty()) return List.of();
		if (disc.getItem() instanceof CustomMusicDiscItem) {
			AudioDiscData d = CustomMusicDiscItem.getData(disc);
			if (d.isBlank()) return List.of();
			List<PlaylistEntry> out = new ArrayList<>();
			if (activeOnly) {
				d.activeTrack().ifPresent(t -> out.add(new PlaylistEntry(
						Optional.of(t.mediaId()), Optional.empty(), t.title(), t.author(), t.durationMs(), t.audioFilter()
				)));
			} else {
				for (AudioTrackEntry t : d.tracks()) {
					out.add(new PlaylistEntry(
							Optional.of(t.mediaId()), Optional.empty(), t.title(), t.author(), t.durationMs(), t.audioFilter()
					));
				}
			}
			return out;
		}
		var songOpt = JukeboxSong.fromStack(disc);
		if (songOpt.isPresent()) {
			var song = songOpt.get().value();
			Identifier id = song.soundEvent().value().location();
			String name = disc.getHoverName().getString();
			return List.of(new PlaylistEntry(
					Optional.empty(), Optional.of(id), name, "Minecraft",
					Math.round(song.lengthInSeconds() * 1000.0), AudioFilter.NONE
			));
		}
		return List.of();
	}

	private static void collectUniqueEntries(
			ItemStack disc, Set<UUID> seenMedia, Set<Identifier> seenVanilla, List<PlaylistEntry> out
	) {
		for (PlaylistEntry e : extractDiscPlaylistEntries(disc, false)) {
			if (e.mediaId().isPresent() && seenMedia.add(e.mediaId().get())) {
				out.add(e);
			} else if (e.vanillaSoundId().isPresent() && seenVanilla.add(e.vanillaSoundId().get())) {
				out.add(e);
			}
		}
	}

	private static void handleVideoCameraAction(ServerPlayer player, VideoCameraActionC2SPayload payload) {
		InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
		ItemStack camera = player.getItemInHand(hand);
		if (!(camera.getItem() instanceof VideoCameraItem)) {
			return;
		}

		switch (payload.action()) {
			case VideoCameraActionC2SPayload.ACTION_SWAP_DRIVE -> {
				swapDeviceSlot(player, camera, VideoCameraItem.SLOT_COUNT,
						VideoCameraItem.SLOT_FLASH_DRIVE, payload.invSlot(),
						s -> s.getItem() instanceof FlashDriveItem);
				VideoCameraItem.syncDataFromSlots(camera);
			}
			case VideoCameraActionC2SPayload.ACTION_SWAP_VIDEO_MODULE -> {
				swapDeviceSlot(player, camera, VideoCameraItem.SLOT_COUNT,
						VideoCameraItem.SLOT_VIDEO_MODULE, payload.invSlot(),
						s -> s.getItem() instanceof VideoUpgradeModuleItem);
				VideoCameraItem.syncDataFromSlots(camera);
			}
			case VideoCameraActionC2SPayload.ACTION_SWAP_AUDIO_MODULE -> {
				swapDeviceSlot(player, camera, VideoCameraItem.SLOT_COUNT,
						VideoCameraItem.SLOT_AUDIO_MODULE, payload.invSlot(),
						s -> s.getItem() instanceof AudioUpgradeModuleItem);
				VideoCameraItem.syncDataFromSlots(camera);
			}
			case VideoCameraActionC2SPayload.ACTION_SAVE_EDITS -> {
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) return;
				FlashDriveData old = FlashDriveItem.getData(drive);
				if (old.isBlank() || old.activeClip().isEmpty()) return;

				Optional<AudioQualityTier> camAudio = VideoCameraItem.getAudioTier(camera);
				int unlockedTier = camAudio.map(AudioQualityTier::getFilterTier).orElse(0);
				VideoClipEntry clip = old.activeClip().get();
				VideoFilter nextVf = payload.videoFilter().getRequiredTier() <= unlockedTier
						? payload.videoFilter() : clip.videoFilter();
				AudioFilter nextAf = payload.audioFilter().getRequiredTier() <= unlockedTier
						? payload.audioFilter() : clip.audioFilter();
				boolean allowSliders = unlockedTier >= 2;
				float b = allowSliders ? Math.max(-1f, Math.min(1f, payload.brightness())) : clip.brightness();
				float c = allowSliders ? Math.max(0.2f, Math.min(2.5f, payload.contrast())) : clip.contrast();
				float sat = allowSliders ? Math.max(0f, Math.min(2.5f, payload.saturation())) : clip.saturation();

				VideoClipEntry updatedClip = new VideoClipEntry(
						clip.mediaId(), clip.title(), clip.author(), clip.durationMs(),
						clip.videoTier(), clip.audioTier(),
						nextVf, nextAf, b, c, sat, clip.createdAt()
				);
				FlashDriveData withClip = old.withUpdatedActiveClip(updatedClip);
				drive.set(ModDataComponents.FLASH_DRIVE_DATA, new FlashDriveData(
						withClip.driveName(),
						withClip.clips(),
						withClip.activeClipIndex(),
						Math.max(0, payload.previewMaxHeight()),
						Math.max(0, payload.previewMaxFps()),
						Math.max(0, payload.previewMaxAudioKbps()),
						payload.previewForceMono()
				));
				DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
			}
			case VideoCameraActionC2SPayload.ACTION_SELECT_CLIP -> {
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) return;
				FlashDriveData old = FlashDriveItem.getData(drive);
				if (old.isBlank()) return;
				drive.set(ModDataComponents.FLASH_DRIVE_DATA, old.withActiveIndex(payload.invSlot()));
				DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
			}
			case VideoCameraActionC2SPayload.ACTION_DELETE_CLIP -> {
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) return;
				FlashDriveData old = FlashDriveItem.getData(drive);
				if (old.isBlank()) return;
				drive.set(ModDataComponents.FLASH_DRIVE_DATA, old.withDeletedActiveClip());
				DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
			}
			case VideoCameraActionC2SPayload.ACTION_SET_RECORD_OPT -> {
				VideoCameraData cur = VideoCameraItem.getData(camera);
				camera.set(ModDataComponents.VIDEO_CAMERA_DATA, new VideoCameraData(
						cur.videoModuleTier(), cur.audioModuleTier(),
						Math.max(0, payload.previewMaxHeight()),
						Math.max(0, payload.previewMaxFps()),
						Math.max(0, payload.previewMaxAudioKbps())
				));
			}
			case VideoCameraActionC2SPayload.ACTION_RENAME_DRIVE -> {
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) return;
				FlashDriveData old = FlashDriveItem.getData(drive);
				drive.set(ModDataComponents.FLASH_DRIVE_DATA, old.withRenamedDrive(payload.textValue()));
				DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
			}
			case VideoCameraActionC2SPayload.ACTION_RENAME_CLIP -> {
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) return;
				FlashDriveData old = FlashDriveItem.getData(drive);
				if (!old.isBlank()) {
					drive.set(ModDataComponents.FLASH_DRIVE_DATA, old.withRenamedActiveClip(payload.textValue()));
					DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
				}
			}
		}
		player.inventoryMenu.broadcastChanges();
	}

	private static void handlePhotoCameraAction(ServerPlayer player, PhotoCameraActionC2SPayload payload) {
		InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
		ItemStack camera = player.getItemInHand(hand);
		if (!(camera.getItem() instanceof PhotoCameraItem)) {
			return;
		}
		if (payload.action() == PhotoCameraActionC2SPayload.ACTION_SWAP_VIDEO_MODULE) {
			swapDeviceSlot(player, camera, PhotoCameraItem.SLOT_COUNT,
					PhotoCameraItem.SLOT_VIDEO_MODULE, payload.invSlot(),
					s -> s.getItem() instanceof VideoUpgradeModuleItem);
			PhotoCameraItem.syncDataFromSlots(camera);
		} else if (payload.action() == PhotoCameraActionC2SPayload.ACTION_SET_OPT) {
			PhotoCameraData cur = PhotoCameraItem.getData(camera);
			camera.set(ModDataComponents.PHOTO_CAMERA_DATA, new PhotoCameraData(
					cur.videoModuleTier(), Math.max(0, payload.optMaxHeight())
			));
		}
		player.inventoryMenu.broadcastChanges();
	}

	private static void handleJukeboxAction(ServerPlayer player, JukeboxActionC2SPayload payload) {
		if (!(player.level() instanceof ServerLevel sl)) return;
		if (player.position().distanceToSqr(Vec3.atCenterOf(payload.pos())) > 144.0) return;
		if (!(sl.getBlockEntity(payload.pos()) instanceof JukeboxBlockEntity jbe)) return;

		ItemStack disc = jbe.getTheItem();
		switch (payload.action()) {
			case JukeboxActionC2SPayload.ACTION_TOGGLE_LOOP -> {
				if (jbe instanceof MediaCraftJukeboxExt ext) {
					ext.mediacraft$setLooping(!ext.mediacraft$isLooping());
				}
			}
			case JukeboxActionC2SPayload.ACTION_SELECT_TRACK -> {
				if (disc.getItem() instanceof CustomMusicDiscItem) {
					AudioDiscData old = CustomMusicDiscItem.getData(disc);
					if (!old.isBlank()) {
						AudioDiscData next = old.withActiveIndex(payload.index());
						disc.set(ModDataComponents.AUDIO_DISC_DATA, next);
						jbe.setChanged();
						boolean loop = (jbe instanceof MediaCraftJukeboxExt ext) && ext.mediacraft$isLooping();
						broadcastJukeboxAudio(sl, payload.pos(), next.mediaId(), next.audioFilter(), true, loop);
					}
				}
			}
			case JukeboxActionC2SPayload.ACTION_TOGGLE_RECORD -> {
				Optional<AudioQualityTier> tier = findHighestAudioModuleInInventory(player);
				if (tier.isEmpty()) {
					player.sendOverlayMessage(Component.literal("Carry an Audio Upgrade Module to record on a Jukebox!")
							.withStyle(ChatFormatting.RED));
					return;
				}
				ServerPlayNetworking.send(player, new ToggleJukeboxRecordS2CPayload(payload.pos(), tier));
			}
			case JukeboxActionC2SPayload.ACTION_EJECT -> jbe.popOutTheItem();
		}
	}

	private static void handleUpdateSecurityCamera(ServerPlayer player, UpdateSecurityCameraC2SPayload payload) {
		if (!(player.level() instanceof ServerLevel sl)) return;
		if (player.position().distanceToSqr(Vec3.atCenterOf(payload.pos())) > 144.0) return;
		if (!(sl.getBlockEntity(payload.pos()) instanceof SecurityCameraBlockEntity cam)) return;

		if (payload.action() == UpdateSecurityCameraC2SPayload.ACTION_SWAP_DRIVE) {
			ItemStack cur = cam.getInsertedFlashDrive();
			Inventory inv = player.getInventory();
			if (!cur.isEmpty()) {
				if (!inv.add(cur)) dropItemAtPlayer(player, cur);
				cam.setInsertedFlashDrive(ItemStack.EMPTY);
				player.inventoryMenu.broadcastChanges();
				return;
			}
			int slot = payload.invSlot();
			if (slot >= 0 && slot < inv.getContainerSize()) {
				ItemStack cand = inv.getItem(slot);
				if (cand.getItem() instanceof FlashDriveItem) {
					cam.setInsertedFlashDrive(cand.split(1));
					player.inventoryMenu.broadcastChanges();
				}
			}
			return;
		}

		cam.updateSettings(
				payload.cameraName(),
				payload.yawOffset(),
				payload.pitch(),
				payload.active(),
				payload.autoPan(),
				payload.panSpeed(),
				payload.panRange(),
				payload.zoom(),
				payload.recordAudio16kbps(),
				payload.recording()
		);
	}

	private static void handleUpdateMonitor(ServerPlayer player, UpdateMonitorC2SPayload payload) {
		if (!(player.level() instanceof ServerLevel sl)) return;
		if (player.position().distanceToSqr(Vec3.atCenterOf(payload.controllerPos())) > 144.0) return;
		if (!(sl.getBlockEntity(payload.controllerPos()) instanceof MonitorBlockEntity mbe)) return;
		BlockPos ctrlPos = mbe.getControllerPos();
		if (!ctrlPos.equals(payload.controllerPos())
				&& sl.getBlockEntity(ctrlPos) instanceof MonitorBlockEntity realCtrl) {
			mbe = realCtrl;
		}
		switch (payload.action()) {
			case UpdateMonitorC2SPayload.ACTION_LINK_CAMERA -> {
				if (payload.cameraPos().isPresent()) {
					BlockPos camPos = payload.cameraPos().get();
					if (!mbe.canConnectToCamera(sl, camPos)) {
						var tierOpt = mbe.getInternetTier();
						Component err = tierOpt.isPresent()
								? Component.literal("Camera out of " + tierOpt.get().getDisplayName()
								+ " Internet range (max " + tierOpt.get().getMaxRangeBlocks() + "m)!")
								.withStyle(ChatFormatting.RED)
								: Component.literal("No Internet Module: connect Monitor & Camera with Redstone wire!")
								.withStyle(ChatFormatting.RED);
						player.sendOverlayMessage(err);
						return;
					}
				}
				mbe.setLinkedCameraPos(payload.cameraPos());
				if (payload.cameraPos().isPresent()) {
					AdvancementHelper.grant(player, "big_brother");
				}
			}
			case UpdateMonitorC2SPayload.ACTION_UNLINK_CAMERA -> mbe.setLinkedCameraPos(Optional.empty());
			case UpdateMonitorC2SPayload.ACTION_SWAP_DRIVE -> {
				ItemStack cur = mbe.getInsertedFlashDrive();
				Inventory inv = player.getInventory();
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					mbe.setInsertedFlashDrive(ItemStack.EMPTY);
					player.inventoryMenu.broadcastChanges();
					return;
				}
				int slot = payload.invSlot();
				if (slot >= 0 && slot < inv.getContainerSize()) {
					ItemStack cand = inv.getItem(slot);
					if (cand.getItem() instanceof FlashDriveItem) {
						mbe.setInsertedFlashDrive(cand.split(1));
						player.inventoryMenu.broadcastChanges();
					}
				}
			}
			case UpdateMonitorC2SPayload.ACTION_SET_PLAYBACK -> mbe.setVideoPlayback(payload.playing(), payload.looping());
			case UpdateMonitorC2SPayload.ACTION_SELECT_CLIP -> {
				ItemStack drive = mbe.getInsertedFlashDrive();
				if (drive.getItem() instanceof FlashDriveItem) {
					FlashDriveData old = FlashDriveItem.getData(drive);
					if (!old.isBlank()) {
						drive.set(ModDataComponents.FLASH_DRIVE_DATA, old.withActiveIndex(payload.invSlot()));
						mbe.setInsertedFlashDrive(drive);
					}
				}
			}
			case UpdateMonitorC2SPayload.ACTION_TOGGLE_ALTERNATE -> mbe.setAlternateClips(!mbe.isAlternateClips());
			case UpdateMonitorC2SPayload.ACTION_SWAP_INTERNET_MODULE -> {
				ItemStack cur = mbe.getInsertedInternetModule();
				Inventory inv = player.getInventory();
				int slot = payload.invSlot();
				if (slot >= 0 && slot < inv.getContainerSize()) {
					ItemStack cand = inv.getItem(slot);
					if (cand.getItem() instanceof InternetUpgradeModuleItem) {
						ItemStack inserted = cand.split(1);
						if (!cur.isEmpty() && !inv.add(cur)) {
							dropItemAtPlayer(player, cur);
						}
						mbe.setInsertedInternetModule(inserted);
						player.inventoryMenu.broadcastChanges();
						AdvancementHelper.grant(player, "wireless_network");
						return;
					}
				}
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					mbe.setInsertedInternetModule(ItemStack.EMPTY);
					player.inventoryMenu.broadcastChanges();
				}
			}
		}
	}

	private static void swapDeviceSlot(
			ServerPlayer player,
			ItemStack device,
			int slotCount,
			int deviceSlot,
			int invSlot,
			java.util.function.Predicate<ItemStack> validator
	) {
		ItemStack currentInDevice = DeviceSlotHelper.getSlot(device, slotCount, deviceSlot);
		Inventory inv = player.getInventory();
		if (invSlot < 0 || invSlot >= inv.getContainerSize()) {
			if (!currentInDevice.isEmpty()) {
				if (!inv.add(currentInDevice)) {
					dropItemAtPlayer(player, currentInDevice);
				}
				DeviceSlotHelper.setSlot(device, slotCount, deviceSlot, ItemStack.EMPTY);
			}
			return;
		}
		ItemStack candidate = inv.getItem(invSlot);
		if (candidate.isEmpty()) {
			if (!currentInDevice.isEmpty()) {
				inv.setItem(invSlot, currentInDevice);
				DeviceSlotHelper.setSlot(device, slotCount, deviceSlot, ItemStack.EMPTY);
			}
			return;
		}
		if (!validator.test(candidate)) {
			return;
		}
		ItemStack inserted = candidate.copyWithCount(1);
		candidate.shrink(1);
		if (!currentInDevice.isEmpty() && !inv.add(currentInDevice)) {
			dropItemAtPlayer(player, currentInDevice);
		}
		DeviceSlotHelper.setSlot(device, slotCount, deviceSlot, inserted);
	}

	public static void broadcastPortableAudio(ServerPlayer owner, ItemStack playerStack, boolean playing) {
		if (!(owner.level() instanceof ServerLevel sl)) return;
		MusicPlayerData data = PortableMusicPlayerItem.getData(playerStack);
		MusicPlaylistData playlist = PortableMusicPlayerItem.getPlaylist(playerStack);
		Optional<UUID> mediaId = Optional.empty();
		Optional<Identifier> vanillaSound = Optional.empty();
		AudioFilter filter = AudioFilter.NONE;

		if (playing) {
			if (playlist.playlistMode() && !playlist.isEmpty()) {
				var entry = playlist.activeEntry().orElse(null);
				if (entry != null) {
					mediaId = entry.mediaId();
					vanillaSound = entry.vanillaSoundId();
					filter = entry.audioFilter();
				}
			} else {
				ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(playerStack);
				if (!disc.isEmpty()) {
					if (disc.getItem() instanceof CustomMusicDiscItem) {
						AudioDiscData d = CustomMusicDiscItem.getData(disc);
						mediaId = d.mediaId();
						filter = d.audioFilter();
					} else {
						var songOpt = JukeboxSong.fromStack(disc);
						if (songOpt.isPresent()) {
							vanillaSound = Optional.of(songOpt.get().value().soundEvent().value().location());
						}
					}
				}
			}
		}

		PortableAudioStateS2CPayload packet = new PortableAudioStateS2CPayload(
				owner.getId(), mediaId, vanillaSound, filter, data.volume(), data.looping(),
				playing && (mediaId.isPresent() || vanillaSound.isPresent()),
				playlist.playlistMode()
		);
		for (ServerPlayer viewer : PlayerLookup.around(sl, owner.position(), 64.0)) {
			ServerPlayNetworking.send(viewer, packet);
		}
	}

	public static void broadcastJukeboxAudio(
			ServerLevel level, BlockPos pos, Optional<UUID> mediaId, AudioFilter filter, boolean playing, boolean looping
	) {
		JukeboxAudioS2CPayload packet = new JukeboxAudioS2CPayload(pos, mediaId, filter, playing, looping);
		for (ServerPlayer viewer : PlayerLookup.around(level, Vec3.atCenterOf(pos), 64.0)) {
			ServerPlayNetworking.send(viewer, packet);
		}
	}

	public static Optional<AudioQualityTier> findHighestAudioModuleInInventory(ServerPlayer player) {
		AudioQualityTier best = null;
		Inventory inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (s.getItem() instanceof AudioUpgradeModuleItem mod
					&& (best == null || mod.getTier().ordinal() > best.ordinal())) {
				best = mod.getTier();
			}
		}
		return Optional.ofNullable(best);
	}

	private static void dropItemAtPlayer(ServerPlayer player, ItemStack stack) {
		if (!stack.isEmpty()) {
			player.level().addFreshEntity(new ItemEntity(
					player.level(), player.getX(), player.getY() + 0.5, player.getZ(), stack
			));
		}
	}

	private static String sanitizeTitle(String input, String fallback) {
		if (input == null) return fallback;
		String trimmed = input.trim();
		if (trimmed.isEmpty()) return fallback;
		return trimmed.length() > 48 ? trimmed.substring(0, 48) : trimmed;
	}
}
