package com.flopper.mediacraft.network;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import com.flopper.mediacraft.core.AdvancementHelper;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.MediaCraftJukeboxExt;
import com.flopper.mediacraft.core.ModDataComponents;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import com.flopper.mediacraft.core.ModDataComponents.AudioTrackEntry;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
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
import com.flopper.mediacraft.item.HardDriveModuleItem;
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
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Registers all C2S and S2C payloads and handles server-side media chunk storage & device mutations.
 */
public final class ModNetworking {
	public static final int CHUNK_SIZE = 30 * 1024;
	private static final Map<UUID, UploadAccumulator> PENDING_UPLOADS = new ConcurrentHashMap<>();
	private static final AtomicBoolean NETWORK_SYNC_PENDING = new AtomicBoolean(false);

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
			Optional<AudioQualityTier> audioTier,
			Optional<UUID> targetServerId
	) implements CustomPacketPayload {
		public FinalizeVideoC2SPayload(
				boolean fromSecurityCam, BlockPos securityCamPos, int handOrdinal, UUID mediaId,
				String title, long durationMs, VideoQualityTier videoTier, Optional<AudioQualityTier> audioTier
		) {
			this(fromSecurityCam, securityCamPos, handOrdinal, mediaId, title, durationMs, videoTier, audioTier, Optional.empty());
		}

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
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), FinalizeVideoC2SPayload::targetServerId,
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
		public static final byte ACTION_SET_MODULE_SOURCE = 16;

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
		public static final byte ACTION_SWAP_INTERNET_MODULE = 10;
		public static final byte ACTION_LINK_NEARBY_MONITOR = 11;
		public static final byte ACTION_UNLINK_MONITOR = 12;
		public static final byte ACTION_TOGGLE_LIVE_STREAM = 13;
		public static final byte ACTION_SET_MODULE_SOURCE = 14;
		public static final byte ACTION_TOGGLE_STORAGE_MODE = 15;
		public static final byte ACTION_UPLOAD_CLIP_TO_SERVER = 16;
		public static final byte ACTION_COPY_SERVER_VIDEO_TO_DRIVE = 17;

		public static final Type<VideoCameraActionC2SPayload> ID = new Type<>(MediaCraftMod.id("video_camera_action"));
		public static final StreamCodec<RegistryFriendlyByteBuf, VideoCameraActionC2SPayload> CODEC = StreamCodec.of(
				(buf, p) -> {
					buf.writeVarInt(p.handOrdinal());
					buf.writeByte(p.action());
					buf.writeVarInt(p.invSlot());
					ModDataComponents.VIDEO_FILTER_STREAM_CODEC.encode(buf, p.videoFilter());
					ModDataComponents.AUDIO_FILTER_STREAM_CODEC.encode(buf, p.audioFilter());
					buf.writeFloat(p.brightness());
					buf.writeFloat(p.contrast());
					buf.writeFloat(p.saturation());
					buf.writeVarInt(p.previewMaxHeight());
					buf.writeVarInt(p.previewMaxFps());
					buf.writeVarInt(p.previewMaxAudioKbps());
					buf.writeBoolean(p.previewForceMono());
					ByteBufCodecs.STRING_UTF8.encode(buf, p.textValue());
				},
				buf -> new VideoCameraActionC2SPayload(
						buf.readVarInt(),
						buf.readByte(),
						buf.readVarInt(),
						ModDataComponents.VIDEO_FILTER_STREAM_CODEC.decode(buf),
						ModDataComponents.AUDIO_FILTER_STREAM_CODEC.decode(buf),
						buf.readFloat(),
						buf.readFloat(),
						buf.readFloat(),
						buf.readVarInt(),
						buf.readVarInt(),
						buf.readVarInt(),
						buf.readBoolean(),
						ByteBufCodecs.STRING_UTF8.decode(buf)
				)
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
		public static final byte ACTION_SET_MODULE_SOURCE = 2;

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
		public static final StreamCodec<RegistryFriendlyByteBuf, UpdateSecurityCameraC2SPayload> CODEC = StreamCodec.of(
				(buf, p) -> {
					BlockPos.STREAM_CODEC.encode(buf, p.pos());
					buf.writeByte(p.action());
					buf.writeVarInt(p.invSlot());
					ByteBufCodecs.STRING_UTF8.encode(buf, p.cameraName());
					buf.writeFloat(p.yawOffset());
					buf.writeFloat(p.pitch());
					buf.writeBoolean(p.active());
					buf.writeBoolean(p.autoPan());
					buf.writeFloat(p.panSpeed());
					buf.writeFloat(p.panRange());
					buf.writeFloat(p.zoom());
					buf.writeBoolean(p.recordAudio16kbps());
					buf.writeBoolean(p.recording());
				},
				buf -> new UpdateSecurityCameraC2SPayload(
						BlockPos.STREAM_CODEC.decode(buf),
						buf.readByte(),
						buf.readVarInt(),
						ByteBufCodecs.STRING_UTF8.decode(buf),
						buf.readFloat(),
						buf.readFloat(),
						buf.readBoolean(),
						buf.readBoolean(),
						buf.readFloat(),
						buf.readFloat(),
						buf.readFloat(),
						buf.readBoolean(),
						buf.readBoolean()
				)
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
			Optional<Identifier> cameraDim,
			int invSlot,
			boolean playing,
			boolean looping,
			String textValue
	) implements CustomPacketPayload {
		public static final byte ACTION_LINK_CAMERA = 0;
		public static final byte ACTION_UNLINK_CAMERA = 1;
		public static final byte ACTION_SWAP_DRIVE = 2;
		public static final byte ACTION_SET_PLAYBACK = 3;
		public static final byte ACTION_SELECT_CLIP = 4;
		public static final byte ACTION_TOGGLE_ALTERNATE = 5;
		public static final byte ACTION_SWAP_INTERNET_MODULE = 6;
		public static final byte ACTION_UNLINK_VIDEO_CAM = 7;
		public static final byte ACTION_RENAME = 8;
		public static final byte ACTION_SET_MODULE_SOURCE = 9;
		public static final byte ACTION_PLAY_SERVER_VIDEO = 10;
		public static final byte ACTION_UPLOAD_DRIVE_TO_SERVER = 11;

		public UpdateMonitorC2SPayload(
				BlockPos controllerPos, byte action, Optional<BlockPos> cameraPos, Optional<Identifier> cameraDim,
				int invSlot, boolean playing, boolean looping
		) {
			this(controllerPos, action, cameraPos, cameraDim, invSlot, playing, looping, "");
		}

		public static final Type<UpdateMonitorC2SPayload> ID = new Type<>(MediaCraftMod.id("update_monitor"));
		public static final StreamCodec<RegistryFriendlyByteBuf, UpdateMonitorC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, UpdateMonitorC2SPayload::controllerPos,
				ByteBufCodecs.BYTE, UpdateMonitorC2SPayload::action,
				ByteBufCodecs.optional(BlockPos.STREAM_CODEC), UpdateMonitorC2SPayload::cameraPos,
				ByteBufCodecs.optional(Identifier.STREAM_CODEC), UpdateMonitorC2SPayload::cameraDim,
				ByteBufCodecs.VAR_INT, UpdateMonitorC2SPayload::invSlot,
				ByteBufCodecs.BOOL, UpdateMonitorC2SPayload::playing,
				ByteBufCodecs.BOOL, UpdateMonitorC2SPayload::looping,
				ByteBufCodecs.STRING_UTF8, UpdateMonitorC2SPayload::textValue,
				UpdateMonitorC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record UpdateServerC2SPayload(
			BlockPos pos,
			byte action,
			int invSlot,
			String textValue,
			Optional<UUID> targetDeviceId,
			String currentPassword
	) implements CustomPacketPayload {
		public static final byte ACTION_RENAME = 0;
		public static final byte ACTION_SWAP_NET_MODULE = 1;
		public static final byte ACTION_SWAP_VIDEO_MODULE = 2;
		public static final byte ACTION_SWAP_AUDIO_MODULE = 3;
		public static final byte ACTION_DISCONNECT_DEVICE = 4;
		public static final byte ACTION_BAN_DEVICE = 5;
		public static final byte ACTION_UNBAN_DEVICE = 6;
		public static final byte ACTION_TOGGLE_POWER = 7;
		public static final byte ACTION_SET_PASSWORD = 8;
		public static final byte ACTION_SWAP_HARD_DRIVE = 9;
		public static final byte ACTION_TOGGLE_AUTO_DELETE = 10;
		public static final byte ACTION_DELETE_SERVER_VIDEO = 11;
		public static final byte ACTION_VERIFY_PASSWORD = 12;
		public static final byte ACTION_SET_VIDEO_PUBLISHED = 13;

		public UpdateServerC2SPayload(
				BlockPos pos, byte action, int invSlot, String textValue, Optional<UUID> targetDeviceId
		) {
			this(pos, action, invSlot, textValue, targetDeviceId, "");
		}

		public static final Type<UpdateServerC2SPayload> ID = new Type<>(MediaCraftMod.id("update_server"));
		public static final StreamCodec<RegistryFriendlyByteBuf, UpdateServerC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, UpdateServerC2SPayload::pos,
				ByteBufCodecs.BYTE, UpdateServerC2SPayload::action,
				ByteBufCodecs.VAR_INT, UpdateServerC2SPayload::invSlot,
				ByteBufCodecs.STRING_UTF8, UpdateServerC2SPayload::textValue,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), UpdateServerC2SPayload::targetDeviceId,
				ByteBufCodecs.STRING_UTF8, UpdateServerC2SPayload::currentPassword,
				UpdateServerC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record ServerLibraryActionC2SPayload(
			UUID serverId,
			byte action,
			Optional<UUID> mediaId,
			Optional<UUID> deviceId,
			String password
	) implements CustomPacketPayload {
		public static final byte ACTION_UNLOCK_LIBRARY = 0;
		public static final byte ACTION_PUBLISH_VIDEO = 1;
		public static final byte ACTION_UNPUBLISH_VIDEO = 2;

		public static final Type<ServerLibraryActionC2SPayload> ID = new Type<>(MediaCraftMod.id("server_library_action"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ServerLibraryActionC2SPayload> CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, ServerLibraryActionC2SPayload::serverId,
				ByteBufCodecs.BYTE, ServerLibraryActionC2SPayload::action,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), ServerLibraryActionC2SPayload::mediaId,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), ServerLibraryActionC2SPayload::deviceId,
				ByteBufCodecs.STRING_UTF8, ServerLibraryActionC2SPayload::password,
				ServerLibraryActionC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record UpdateWapC2SPayload(BlockPos pos, int invSlot) implements CustomPacketPayload {
		public static final Type<UpdateWapC2SPayload> ID = new Type<>(MediaCraftMod.id("update_wap"));
		public static final StreamCodec<RegistryFriendlyByteBuf, UpdateWapC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, UpdateWapC2SPayload::pos,
				ByteBufCodecs.VAR_INT, UpdateWapC2SPayload::invSlot,
				UpdateWapC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record LinkDeviceServerC2SPayload(
			int handOrdinal,
			Optional<BlockPos> blockDevicePos,
			Optional<UUID> serverId,
			boolean connect,
			String password
	) implements CustomPacketPayload {
		public LinkDeviceServerC2SPayload(int handOrdinal, Optional<BlockPos> blockDevicePos, Optional<UUID> serverId, boolean connect) {
			this(handOrdinal, blockDevicePos, serverId, connect, "");
		}

		public static final Type<LinkDeviceServerC2SPayload> ID = new Type<>(MediaCraftMod.id("link_device_server"));
		public static final StreamCodec<RegistryFriendlyByteBuf, LinkDeviceServerC2SPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, LinkDeviceServerC2SPayload::handOrdinal,
				ByteBufCodecs.optional(BlockPos.STREAM_CODEC), LinkDeviceServerC2SPayload::blockDevicePos,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), LinkDeviceServerC2SPayload::serverId,
				ByteBufCodecs.BOOL, LinkDeviceServerC2SPayload::connect,
				ByteBufCodecs.STRING_UTF8, LinkDeviceServerC2SPayload::password,
				LinkDeviceServerC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record ServerActionFeedbackS2CPayload(boolean ok, String message) implements CustomPacketPayload {
		public static final Type<ServerActionFeedbackS2CPayload> ID = new Type<>(MediaCraftMod.id("server_action_feedback"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ServerActionFeedbackS2CPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, ServerActionFeedbackS2CPayload::ok,
				ByteBufCodecs.STRING_UTF8, ServerActionFeedbackS2CPayload::message,
				ServerActionFeedbackS2CPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record StreamLiveFrameC2SPayload(
			BlockPos monitorPos,
			Identifier monitorDim,
			UUID sourceDeviceId,
			boolean isSecurityCam,
			int width,
			int height,
			byte[] jpegBytes
	) implements CustomPacketPayload {
		public static final Type<StreamLiveFrameC2SPayload> ID = new Type<>(MediaCraftMod.id("stream_live_frame_c2s"));
		public static final StreamCodec<RegistryFriendlyByteBuf, StreamLiveFrameC2SPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, StreamLiveFrameC2SPayload::monitorPos,
				Identifier.STREAM_CODEC, StreamLiveFrameC2SPayload::monitorDim,
				UUIDUtil.STREAM_CODEC, StreamLiveFrameC2SPayload::sourceDeviceId,
				ByteBufCodecs.BOOL, StreamLiveFrameC2SPayload::isSecurityCam,
				ByteBufCodecs.VAR_INT, StreamLiveFrameC2SPayload::width,
				ByteBufCodecs.VAR_INT, StreamLiveFrameC2SPayload::height,
				ByteBufCodecs.BYTE_ARRAY, StreamLiveFrameC2SPayload::jpegBytes,
				StreamLiveFrameC2SPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record StreamLiveFrameS2CPayload(
			BlockPos monitorPos,
			Identifier monitorDim,
			int width,
			int height,
			byte[] jpegBytes
	) implements CustomPacketPayload {
		public static final Type<StreamLiveFrameS2CPayload> ID = new Type<>(MediaCraftMod.id("stream_live_frame_s2c"));
		public static final StreamCodec<RegistryFriendlyByteBuf, StreamLiveFrameS2CPayload> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, StreamLiveFrameS2CPayload::monitorPos,
				Identifier.STREAM_CODEC, StreamLiveFrameS2CPayload::monitorDim,
				ByteBufCodecs.VAR_INT, StreamLiveFrameS2CPayload::width,
				ByteBufCodecs.VAR_INT, StreamLiveFrameS2CPayload::height,
				ByteBufCodecs.BYTE_ARRAY, StreamLiveFrameS2CPayload::jpegBytes,
				StreamLiveFrameS2CPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	public record NetworkDirectoryS2CPayload(String jsonSnapshot) implements CustomPacketPayload {
		public static final Type<NetworkDirectoryS2CPayload> ID = new Type<>(MediaCraftMod.id("network_directory"));
		private static final int MAX_COMPRESSED_BYTES = 900_000;
		private static final StreamCodec<io.netty.buffer.ByteBuf, byte[]> BYTE_CODEC = ByteBufCodecs.byteArray(MAX_COMPRESSED_BYTES);

		public static final StreamCodec<RegistryFriendlyByteBuf, NetworkDirectoryS2CPayload> CODEC = StreamCodec.of(
				(buf, payload) -> BYTE_CODEC.encode(buf, compressSnapshotJson(payload.jsonSnapshot())),
				buf -> new NetworkDirectoryS2CPayload(decompressSnapshotJson(BYTE_CODEC.decode(buf)))
		);

		private static byte[] compressSnapshotJson(String json) {
			byte[] raw = (json != null ? json : "").getBytes(StandardCharsets.UTF_8);
			try (ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(4096, raw.length));
				 GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
				gzip.write(raw);
				gzip.finish();
				return baos.toByteArray();
			} catch (IOException e) {
				throw new IllegalStateException("Failed compressing network_directory snapshot", e);
			}
		}

		private static String decompressSnapshotJson(byte[] compressed) {
			if (compressed == null || compressed.length == 0) {
				return "";
			}
			try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
				return new String(gzip.readAllBytes(), StandardCharsets.UTF_8);
			} catch (IOException e) {
				throw new IllegalStateException("Failed decompressing network_directory snapshot", e);
			}
		}

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return ID;
		}
	}

	// --- Registration ---

	public static void initialize() {
		PayloadTypeRegistry.playC2S().register(MediaUploadChunkC2SPayload.ID, MediaUploadChunkC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(RequestMediaC2SPayload.ID, RequestMediaC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(FinalizePhotoC2SPayload.ID, FinalizePhotoC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(RenamePhotoC2SPayload.ID, RenamePhotoC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(FinalizeDiskC2SPayload.ID, FinalizeDiskC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(FinalizeVideoC2SPayload.ID, FinalizeVideoC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(MusicPlayerActionC2SPayload.ID, MusicPlayerActionC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(VideoCameraActionC2SPayload.ID, VideoCameraActionC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(PhotoCameraActionC2SPayload.ID, PhotoCameraActionC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(JukeboxActionC2SPayload.ID, JukeboxActionC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(UpdateSecurityCameraC2SPayload.ID, UpdateSecurityCameraC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(UpdateMonitorC2SPayload.ID, UpdateMonitorC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(UpdateServerC2SPayload.ID, UpdateServerC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(ServerLibraryActionC2SPayload.ID, ServerLibraryActionC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(UpdateWapC2SPayload.ID, UpdateWapC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(LinkDeviceServerC2SPayload.ID, LinkDeviceServerC2SPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(StreamLiveFrameC2SPayload.ID, StreamLiveFrameC2SPayload.CODEC);

		PayloadTypeRegistry.playS2C().register(MediaDownloadChunkS2CPayload.ID, MediaDownloadChunkS2CPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(PortableAudioStateS2CPayload.ID, PortableAudioStateS2CPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(JukeboxAudioS2CPayload.ID, JukeboxAudioS2CPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(ToggleJukeboxRecordS2CPayload.ID, ToggleJukeboxRecordS2CPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(StreamLiveFrameS2CPayload.ID, StreamLiveFrameS2CPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(NetworkDirectoryS2CPayload.ID, NetworkDirectoryS2CPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(ServerActionFeedbackS2CPayload.ID, ServerActionFeedbackS2CPayload.CODEC);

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

		ServerPlayNetworking.registerGlobalReceiver(UpdateServerC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleUpdateServer(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(ServerLibraryActionC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleServerLibraryAction(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(UpdateWapC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleUpdateWap(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(LinkDeviceServerC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleLinkDeviceServer(player, payload));
		});

		ServerPlayNetworking.registerGlobalReceiver(StreamLiveFrameC2SPayload.ID, (payload, ctx) -> {
			ServerPlayer player = ctx.player();
			ctx.server().execute(() -> handleStreamLiveFrame(player, payload));
		});
	}

	public static void scheduleNetworkDirectorySync() {
		NETWORK_SYNC_PENDING.set(true);
	}

	public static void flushScheduledNetworkSync(MinecraftServer server) {
		if (server == null || !NETWORK_SYNC_PENDING.compareAndSet(true, false)) {
			return;
		}
		MediaNetworkState net = MediaNetworkState.getServerState();
		for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
			ServerPlayNetworking.send(sp, new NetworkDirectoryS2CPayload(
					net.toClientSnapshotJsonForPlayer(sp.getUUID())
			));
		}
	}

	public static void sendNetworkDirectoryToPlayer(ServerPlayer player) {
		if (player != null) {
			ServerPlayNetworking.send(player, new NetworkDirectoryS2CPayload(
					MediaNetworkState.getServerState().toClientSnapshotJsonForPlayer(player.getUUID())
			));
		}
	}

	public static void sendActionFeedback(ServerPlayer player, boolean ok, String message) {
		if (player != null) {
			ServerPlayNetworking.send(player, new ServerActionFeedbackS2CPayload(ok, message != null ? message : ""));
		}
	}

	public static void sendLiveFrameToPlayers(
			List<ServerPlayer> players, BlockPos monPos, Identifier monDim, int w, int h, byte[] jpegBytes
	) {
		StreamLiveFrameS2CPayload pkt = new StreamLiveFrameS2CPayload(monPos, monDim, w, h, jpegBytes);
		for (ServerPlayer p : players) {
			ServerPlayNetworking.send(p, pkt);
		}
	}

	private static Optional<AudioQualityTier> resolveEffectiveAudioTier(ServerPlayer player, ItemStack device) {
		Optional<AudioQualityTier> local = Optional.empty();
		if (device.getItem() instanceof VideoCameraItem) {
			local = VideoCameraItem.getLocalAudioTier(device);
		} else if (device.getItem() instanceof PortableMusicPlayerItem) {
			local = PortableMusicPlayerItem.getLocalWriterTier(device);
		}
		DeviceLinkData link = DeviceSlotHelper.readLinkData(device);
		int mode = link.moduleSourceMode();
		if (mode == DeviceLinkData.SOURCE_LOCAL_ONLY) return local;
		Optional<AudioQualityTier> srv = Optional.empty();
		if (player.level() instanceof ServerLevel sl && link.linkedServerId().isPresent()) {
			srv = MediaNetworkState.getServerState().resolveStreamedModules(
					link.linkedServerId().get(), link.deviceId(), player.blockPosition(), sl.dimension().identifier().toString()
			).audioTier();
		}
		if (mode == DeviceLinkData.SOURCE_PREFER_SERVER) return srv.isPresent() ? srv : local;
		if (local.isPresent() && srv.isPresent()) {
			return local.get().ordinal() >= srv.get().ordinal() ? local : srv;
		}
		return local.isPresent() ? local : srv;
	}

	private static Optional<InternetQualityTier> resolveEffectiveInternetTier(ServerPlayer player, ItemStack device) {
		Optional<InternetQualityTier> local = VideoCameraItem.getLocalInternetTier(device);
		DeviceLinkData link = DeviceSlotHelper.readLinkData(device);
		int mode = link.moduleSourceMode();
		if (mode == DeviceLinkData.SOURCE_LOCAL_ONLY) return local;
		Optional<InternetQualityTier> srv = Optional.empty();
		if (player.level() instanceof ServerLevel sl && link.linkedServerId().isPresent()) {
			srv = MediaNetworkState.getServerState().resolveStreamedModules(
					link.linkedServerId().get(), link.deviceId(), player.blockPosition(), sl.dimension().identifier().toString()
			).internetTier();
		}
		if (mode == DeviceLinkData.SOURCE_PREFER_SERVER) return srv.isPresent() ? srv : local;
		if (local.isPresent() && srv.isPresent()) {
			return local.get().ordinal() >= srv.get().ordinal() ? local : srv;
		}
		return local.isPresent() ? local : srv;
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
				player.displayClientMessage(
						Component.literal("You need Photo Paper to print a photograph!").withStyle(ChatFormatting.RED)
				, true);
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
						player.displayClientMessage(Component.literal("Custom Disk is full (20:00 limit)!").withStyle(ChatFormatting.RED), true);
						return;
					}
					current.set(ModDataComponents.AUDIO_DISC_DATA, old.withAppendedTrack(trackEntry));
					jbe.setChanged();
					AdvancementHelper.grant(player, "mixtape_master");
					player.displayClientMessage(
							Component.literal("Jukebox saved track (" + payload.writtenTier().formatSpec() + ")!")
									.withStyle(ChatFormatting.GREEN)
					, true);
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
					player.displayClientMessage(Component.literal("Custom Disk is full (20:00 total limit)!").withStyle(ChatFormatting.RED), true);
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

		if (payload.targetServerId().isPresent()) {
			UUID srvId = payload.targetServerId().get();
			MediaNetworkState net = MediaNetworkState.getServerState();
			var srvEntry = net.getServer(srvId);
			if (srvEntry == null || !srvEntry.powered) {
				String msg = "Linked Server is offline!";
				sendActionFeedback(player, false, msg);
				player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.RED), true);
				return;
			}
			InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
			ItemStack camStack = player.getItemInHand(hand);
			DeviceLinkData camLink = DeviceSlotHelper.readLinkData(camStack);
			boolean hasAccess = srvEntry.isOwner(player.getUUID()) || net.hasDeviceAccess(srvId, camLink.deviceId());
			if (!hasAccess) {
				String msg = "No access to " + srvEntry.name + " (connect device first)!";
				sendActionFeedback(player, false, msg);
				player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.RED), true);
				return;
			}
			if (srvEntry.hasPassword && !net.hasLibraryUnlocked(srvId, player.getUUID()) && !srvEntry.isOwner(player.getUUID())) {
				String msg = "Unlock " + srvEntry.name + " Library with the Server password to save clips!";
				sendActionFeedback(player, false, msg);
				player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.RED), true);
				return;
			}
			var svEntry = new MediaNetworkState.ServerVideoEntry(
					payload.mediaId(),
					sanitizeTitle(payload.title(), "Cloud Clip"),
					player.getName().getString(),
					player.getUUID(),
					clampedMs,
					payload.videoTier(),
					payload.audioTier().orElse(null),
					System.currentTimeMillis(),
					false
			);
			var res = net.addVideoToServer(srvId, svEntry);
			sendNetworkDirectoryToPlayer(player);
			sendActionFeedback(player, res.ok(), res.message());
			player.displayClientMessage(Component.literal(res.message())
					.withStyle(res.ok() ? ChatFormatting.GREEN : ChatFormatting.RED), true);
			if (res.ok()) {
				AdvancementHelper.grant(player, "lights_camera_action");
			}
			return;
		}

		if (payload.fromSecurityCam()) {
			if (player.level() instanceof ServerLevel sl
					&& sl.getBlockEntity(payload.securityCamPos()) instanceof SecurityCameraBlockEntity cam) {
				ItemStack drive = cam.getInsertedFlashDrive();
				if (drive.getItem() instanceof FlashDriveItem) {
					FlashDriveData cur = FlashDriveItem.getData(drive);
					if (cur.remainingDurationMs() <= 0L) {
						player.displayClientMessage(Component.literal("Security Cam Flash Drive is full (20:00 limit)!")
								.withStyle(ChatFormatting.RED), true);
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
			player.displayClientMessage(Component.literal("Flash Drive is full (20:00 total limit)!")
					.withStyle(ChatFormatting.RED), true);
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
				List<PlaylistEntry> added = extractDiscPlaylistEntries(player.registryAccess(), disc, true);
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
				collectUniqueEntries(player.registryAccess(), PortableMusicPlayerItem.getInsertedDisc(device), seenMedia, seenVanilla, toAdd);
				Inventory inv = player.getInventory();
				for (int i = 0; i < inv.getContainerSize(); i++) {
					collectUniqueEntries(player.registryAccess(), inv.getItem(i), seenMedia, seenVanilla, toAdd);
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
			case MusicPlayerActionC2SPayload.ACTION_SET_MODULE_SOURCE -> {
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(device);
				device.set(ModDataComponents.DEVICE_LINK_DATA, link.withModuleSourceMode(payload.invSlot()));
			}
		}
		player.inventoryMenu.broadcastChanges();
	}

	private static List<PlaylistEntry> extractDiscPlaylistEntries(net.minecraft.core.HolderLookup.Provider registries, ItemStack disc, boolean activeOnly) {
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
		var songOpt = JukeboxSong.fromStack(registries, disc);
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
			net.minecraft.core.HolderLookup.Provider registries, ItemStack disc, Set<UUID> seenMedia, Set<Identifier> seenVanilla, List<PlaylistEntry> out
	) {
		for (PlaylistEntry e : extractDiscPlaylistEntries(registries, disc, false)) {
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
			case VideoCameraActionC2SPayload.ACTION_SWAP_INTERNET_MODULE -> {
				swapDeviceSlot(player, camera, VideoCameraItem.SLOT_COUNT,
						VideoCameraItem.SLOT_INTERNET_MODULE, payload.invSlot(),
						s -> s.getItem() instanceof InternetUpgradeModuleItem);
				VideoCameraItem.syncDataFromSlots(camera);
			}
			case VideoCameraActionC2SPayload.ACTION_LINK_NEARBY_MONITOR -> {
				if (!(player.level() instanceof ServerLevel sl)) return;
				Optional<InternetQualityTier> camNet = resolveEffectiveInternetTier(player, camera);
				if (camNet.isEmpty()) {
					player.displayClientMessage(Component.literal("Video Camera needs an Internet Module to stream!")
							.withStyle(ChatFormatting.RED), true);
					return;
				}
				MonitorBlockEntity nearest = findNearestMonitor(sl, player.blockPosition(), 10.0);
				if (nearest == null) {
					player.displayClientMessage(Component.literal("Stand near a Monitor (within 10 blocks) to link!")
							.withStyle(ChatFormatting.RED), true);
					return;
				}
				var monCov = nearest.inspectInternetCoverage(sl);
				if (monCov.effectiveTier() == null) {
					player.displayClientMessage(Component.literal("Monitor needs an Internet Module to receive live streams!")
							.withStyle(ChatFormatting.RED), true);
					return;
				}
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
				camera.set(ModDataComponents.DEVICE_LINK_DATA, link.withStreamMonitor(
						Optional.of(nearest.getControllerPos()),
						Optional.of(sl.dimension().identifier()),
						true
				));
				nearest.setLinkedVideoCamera(Optional.of(link.deviceId()), player.getName().getString() + "'s Video Cam");
				player.displayClientMessage(Component.literal("Video Camera linked for LIVE STREAM (" + monCov.effectiveRange() + "m)!")
						.withStyle(ChatFormatting.GREEN), true);
			}
			case VideoCameraActionC2SPayload.ACTION_UNLINK_MONITOR -> {
				DeviceLinkData link = DeviceSlotHelper.readLinkData(camera);
				camera.set(ModDataComponents.DEVICE_LINK_DATA, link.withStreamMonitor(Optional.empty(), Optional.empty(), false));
			}
			case VideoCameraActionC2SPayload.ACTION_TOGGLE_LIVE_STREAM -> {
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
				if (link.streamMonitorPos().isEmpty()) {
					player.displayClientMessage(Component.literal("Link to a nearby Monitor first!").withStyle(ChatFormatting.RED), true);
					return;
				}
				boolean next = !link.liveStreaming();
				if (next && resolveEffectiveInternetTier(player, camera).isEmpty()) {
					player.displayClientMessage(Component.literal("Video Camera needs an Internet Module to stream!")
							.withStyle(ChatFormatting.RED), true);
					return;
				}
				camera.set(ModDataComponents.DEVICE_LINK_DATA, link.withLiveStreaming(next));
			}
			case VideoCameraActionC2SPayload.ACTION_SAVE_EDITS -> {
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) return;
				FlashDriveData old = FlashDriveItem.getData(drive);
				if (old.isBlank() || old.activeClip().isEmpty()) return;

				Optional<AudioQualityTier> camAudio = resolveEffectiveAudioTier(player, camera);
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
						cur.videoModuleTier(), cur.audioModuleTier(), cur.internetModuleTier(),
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
			case VideoCameraActionC2SPayload.ACTION_SET_MODULE_SOURCE -> {
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
				camera.set(ModDataComponents.DEVICE_LINK_DATA, link.withModuleSourceMode(payload.invSlot()));
			}
			case VideoCameraActionC2SPayload.ACTION_TOGGLE_STORAGE_MODE -> {
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
				boolean nextServerMode = !link.useServerStorage();
				if (nextServerMode) {
					if (link.linkedServerId().isEmpty()) {
						sendActionFeedback(player, false, "Connect to a Server with a Hard Drive first!");
						return;
					}
					var srv = MediaNetworkState.getServerState().getServer(link.linkedServerId().get());
					if (srv == null || !srv.powered || srv.hardDriveTier() == null) {
						sendActionFeedback(player, false, "Linked Server needs an active Hard Drive Module!");
						return;
					}
				}
				camera.set(ModDataComponents.DEVICE_LINK_DATA, link.withUseServerStorage(nextServerMode));
				sendActionFeedback(player, true, nextServerMode ? "Storage: Server Hard Drive" : "Storage: Flash Drive");
			}
			case VideoCameraActionC2SPayload.ACTION_UPLOAD_CLIP_TO_SERVER -> {
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
				if (link.linkedServerId().isEmpty()) {
					sendActionFeedback(player, false, "Connect to a Server first!");
					return;
				}
				UUID srvId = link.linkedServerId().get();
				MediaNetworkState net = MediaNetworkState.getServerState();
				var srv = net.getServer(srvId);
				if (srv == null || !srv.powered) {
					sendActionFeedback(player, false, "Server unavailable or turned OFF.");
					return;
				}
				if (!srv.isOwner(player.getUUID()) && !net.hasDeviceAccess(srvId, link.deviceId())) {
					sendActionFeedback(player, false, "Connect this device to " + srv.name + " first!");
					return;
				}
				if (srv.hasPassword && !net.hasLibraryUnlocked(srvId, player.getUUID())) {
					sendActionFeedback(player, false, "Enter Server password to unlock Private Library before uploading!");
					return;
				}
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) {
					sendActionFeedback(player, false, "Insert a Flash Drive with a clip to upload!");
					return;
				}
				FlashDriveData fd = FlashDriveItem.getData(drive);
				if (fd.isBlank() || fd.activeClip().isEmpty()) {
					sendActionFeedback(player, false, "Flash Drive has no clip selected!");
					return;
				}
				VideoClipEntry c = fd.activeClip().get();
				var res = net.addVideoToServer(
						srvId,
						new MediaNetworkState.ServerVideoEntry(
								c.mediaId(), c.title(), c.author(), player.getUUID(), c.durationMs(),
								c.videoTier(), c.audioTier().orElse(null), c.createdAt(), false
						)
				);
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, res.ok(), res.message());
			}
			case VideoCameraActionC2SPayload.ACTION_COPY_SERVER_VIDEO_TO_DRIVE -> {
				DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
				if (link.linkedServerId().isEmpty()) {
					sendActionFeedback(player, false, "Connect to a Server first!");
					return;
				}
				UUID srvId = link.linkedServerId().get();
				MediaNetworkState net = MediaNetworkState.getServerState();
				ItemStack drive = VideoCameraItem.getFlashDrive(camera);
				if (!(drive.getItem() instanceof FlashDriveItem)) {
					sendActionFeedback(player, false, "Insert a Flash Drive into Video Camera first!");
					return;
				}
				var srv = net.getServer(srvId);
				if (srv == null || srv.storedVideos == null) {
					sendActionFeedback(player, false, "Server unavailable.");
					return;
				}
				UUID targetMediaId;
				try {
					targetMediaId = UUID.fromString(payload.textValue().trim());
				} catch (Exception ex) {
					sendActionFeedback(player, false, "Invalid video selection.");
					return;
				}
				var found = srv.storedVideos.stream().filter(v -> targetMediaId.equals(v.mediaId)).findFirst();
				if (found.isEmpty()) {
					sendActionFeedback(player, false, "Video not found on Server.");
					return;
				}
				var sv = found.get();
				if (!sv.published && !srv.isOwner(player.getUUID()) && !net.hasLibraryUnlocked(srvId, player.getUUID())) {
					sendActionFeedback(player, false, "Video is private! Unlock Server Library with the Server password.");
					return;
				}
				FlashDriveData fd = FlashDriveItem.getData(drive);
				if (fd.remainingDurationMs() < Math.min(200L, sv.durationMs)) {
					sendActionFeedback(player, false, "Flash Drive is full (20:00 cap)!");
					return;
				}
				VideoClipEntry copyEntry = new VideoClipEntry(
						sv.mediaId, sv.title, sv.ownerName, sv.durationMs,
						sv.videoTier(), sv.audioTier(), VideoFilter.NONE, AudioFilter.NONE,
						0.0f, 1.0f, 1.0f, sv.createdAt
				);
				drive.set(ModDataComponents.FLASH_DRIVE_DATA, fd.withAppendedClip(copyEntry));
				DeviceSlotHelper.setSlot(camera, VideoCameraItem.SLOT_COUNT, VideoCameraItem.SLOT_FLASH_DRIVE, drive);
				// Server video remains permanently on the Server!
				sendActionFeedback(player, true, "Exported \"" + sv.title + "\" to Flash Drive (kept on Server)!");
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
		} else if (payload.action() == PhotoCameraActionC2SPayload.ACTION_SET_MODULE_SOURCE) {
			DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(camera);
			camera.set(ModDataComponents.DEVICE_LINK_DATA, link.withModuleSourceMode(payload.invSlot()));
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
					player.displayClientMessage(Component.literal("Carry an Audio Upgrade Module to record on a Jukebox!")
							.withStyle(ChatFormatting.RED), true);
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
					Identifier camDim = payload.cameraDim().orElse(sl.dimension().identifier());
					if (!mbe.canConnectToCamera(sl, camPos, camDim)) {
						var cov = mbe.inspectInternetCoverage(sl);
						boolean crossDim = !camDim.equals(sl.dimension().identifier());
						Component err;
						if (crossDim) {
							err = Component.literal("Multi-dimensional streaming requires a Diamond or Netherite Internet Module!")
									.withStyle(ChatFormatting.RED);
						} else if (cov.effectiveTier() != null) {
							err = Component.literal("Camera out of " + cov.effectiveTier().getDisplayName()
									+ " Internet range (max " + cov.effectiveRange() + "m)!").withStyle(ChatFormatting.RED);
						} else {
							err = Component.literal("No Internet Module: wire with Redstone or insert/connect an Internet Module!")
									.withStyle(ChatFormatting.RED);
						}
						player.displayClientMessage(err, true);
						return;
					}
					mbe.setLinkedCamera(payload.cameraPos(), Optional.of(camDim));
					AdvancementHelper.grant(player, "big_brother");
					if (!camDim.equals(sl.dimension().identifier())) {
						AdvancementHelper.grant(player, "cross_dim_stream");
					}
				} else {
					mbe.setLinkedCamera(Optional.empty(), Optional.empty());
				}
			}
			case UpdateMonitorC2SPayload.ACTION_UNLINK_CAMERA -> mbe.setLinkedCamera(Optional.empty(), Optional.empty());
			case UpdateMonitorC2SPayload.ACTION_UNLINK_VIDEO_CAM -> mbe.setLinkedVideoCamera(Optional.empty(), "");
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
						sendNetworkDirectoryToPlayer(player);
						sendActionFeedback(player, true, "Monitor Internet Module updated!");
						return;
					}
				}
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					mbe.setInsertedInternetModule(ItemStack.EMPTY);
					player.inventoryMenu.broadcastChanges();
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Ejected Monitor Internet Module.");
				}
			}
			case UpdateMonitorC2SPayload.ACTION_RENAME -> {
				mbe.renameMonitor(payload.textValue());
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Renamed Monitor: " + mbe.getMonitorName());
			}
			case UpdateMonitorC2SPayload.ACTION_SET_MODULE_SOURCE -> {
				mbe.setModuleSourceMode(payload.invSlot());
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Updated Monitor module source.");
			}
			case UpdateMonitorC2SPayload.ACTION_PLAY_SERVER_VIDEO -> {
				if (mbe.getLinkedServerId().isEmpty()) {
					sendActionFeedback(player, false, "Monitor is not connected to a Server!");
					return;
				}
				String raw = payload.textValue() != null ? payload.textValue() : "";
				if (raw.isEmpty()) {
					mbe.setPlayingServerVideo(Optional.empty(), "");
					sendActionFeedback(player, true, "Stopped Server video playback.");
					return;
				}
				String[] parts = raw.split("\\|", 2);
				try {
					UUID vidId = UUID.fromString(parts[0].trim());
					UUID srvId = mbe.getLinkedServerId().get();
					MediaNetworkState net = MediaNetworkState.getServerState();
					var srv = net.getServer(srvId);
					if (srv == null || srv.storedVideos == null) {
						sendActionFeedback(player, false, "Server unavailable.");
						return;
					}
					var found = srv.storedVideos.stream().filter(v -> vidId.equals(v.mediaId)).findFirst();
					if (found.isEmpty()) {
						sendActionFeedback(player, false, "Video not found on Server.");
						return;
					}
					var sv = found.get();
					if (!sv.published && !srv.isOwner(player.getUUID()) && !net.hasLibraryUnlocked(srvId, player.getUUID())) {
						sendActionFeedback(player, false, "Video is private! Unlock Server Library with the Server password.");
						return;
					}
					String title = parts.length > 1 && !parts[1].isBlank() ? parts[1] : sv.title;
					mbe.setPlayingServerVideo(Optional.of(vidId), title);
					sendActionFeedback(player, true, "Streaming from Server: " + title);
				} catch (Exception ex) {
					sendActionFeedback(player, false, "Invalid Server video ID.");
				}
			}
			case UpdateMonitorC2SPayload.ACTION_UPLOAD_DRIVE_TO_SERVER -> {
				if (mbe.getLinkedServerId().isEmpty()) {
					sendActionFeedback(player, false, "Monitor is not connected to a Server!");
					return;
				}
				UUID srvId = mbe.getLinkedServerId().get();
				MediaNetworkState net = MediaNetworkState.getServerState();
				var srv = net.getServer(srvId);
				if (srv == null || !srv.powered) {
					sendActionFeedback(player, false, "Server unavailable or turned OFF.");
					return;
				}
				if (!srv.isOwner(player.getUUID()) && !net.hasDeviceAccess(srvId, mbe.getDeviceId())) {
					sendActionFeedback(player, false, "Connect this Monitor to " + srv.name + " first!");
					return;
				}
				if (srv.hasPassword && !net.hasLibraryUnlocked(srvId, player.getUUID())) {
					sendActionFeedback(player, false, "Enter Server password to unlock Private Library before uploading!");
					return;
				}
				ItemStack drive = mbe.getInsertedFlashDrive();
				if (!(drive.getItem() instanceof FlashDriveItem)) {
					sendActionFeedback(player, false, "Insert a Flash Drive into the Monitor first!");
					return;
				}
				FlashDriveData fd = FlashDriveItem.getData(drive);
				if (fd.isBlank() || fd.activeClip().isEmpty()) {
					sendActionFeedback(player, false, "Monitor Flash Drive has no clip selected!");
					return;
				}
				VideoClipEntry c = fd.activeClip().get();
				var res = net.addVideoToServer(
						srvId,
						new MediaNetworkState.ServerVideoEntry(
								c.mediaId(), c.title(), c.author(), player.getUUID(), c.durationMs(),
								c.videoTier(), c.audioTier().orElse(null), c.createdAt(), false
						)
				);
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, res.ok(), res.message());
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
						var songOpt = JukeboxSong.fromStack(owner.registryAccess(), disc);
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

	private static MonitorBlockEntity findNearestMonitor(ServerLevel sl, BlockPos origin, double maxDist) {
		double bestSq = maxDist * maxDist;
		MonitorBlockEntity best = null;
		for (MonitorBlockEntity m : MonitorBlockEntity.getLoadedMonitors()) {
			if (m.getLevel() != sl || !m.isController()) continue;
			double d = m.getBlockPos().distSqr(origin);
			if (d <= bestSq) {
				bestSq = d;
				best = m;
			}
		}
		return best;
	}

	private static void handleUpdateServer(ServerPlayer player, UpdateServerC2SPayload payload) {
		if (!(player.level() instanceof ServerLevel sl)) return;
		if (player.position().distanceToSqr(Vec3.atCenterOf(payload.pos())) > 144.0) return;
		if (!(sl.getBlockEntity(payload.pos()) instanceof ServerBlockEntity rawSbe)) return;
		BlockPos ctrlPos = rawSbe.getControllerPos();
		ServerBlockEntity sbe = (!ctrlPos.equals(payload.pos())
				&& sl.getBlockEntity(ctrlPos) instanceof ServerBlockEntity ctrl) ? ctrl : rawSbe;
		sbe.pushToServerRegistry();

		if (payload.action() == UpdateServerC2SPayload.ACTION_VERIFY_PASSWORD) {
			if (sbe.verifyPassword(payload.currentPassword())) {
				MediaNetworkState.getServerState().unlockServerWithPassword(
						sbe.getServerId(), player.getUUID(), payload.currentPassword()
				);
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Server unlocked.");
			} else {
				sendActionFeedback(player, false, "Incorrect Server password!");
			}
			return;
		}

		// Require valid Server Password for ALL Server settings & management actions
		if (sbe.hasPassword() && !sbe.verifyPassword(payload.currentPassword())) {
			sendActionFeedback(player, false, "Server password required to edit Server settings!");
			return;
		}

		Inventory inv = player.getInventory();
		switch (payload.action()) {
			case UpdateServerC2SPayload.ACTION_RENAME -> {
				sbe.renameServer(payload.textValue());
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Renamed Server: " + sbe.getServerName());
			}
			case UpdateServerC2SPayload.ACTION_TOGGLE_POWER -> {
				sbe.setPowered(!sbe.isPowered());
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, sbe.getServerName() + " turned " + (sbe.isPowered() ? "ON" : "OFF"));
			}
			case UpdateServerC2SPayload.ACTION_SET_PASSWORD -> {
				String newPass = payload.textValue() != null ? payload.textValue().trim() : "";
				sbe.setPassword(newPass);
				MediaNetworkState.getServerState().revokePasswordSessions(sbe.getServerId());
				if (sbe.hasPassword()) {
					MediaNetworkState.getServerState().unlockServerWithPassword(
							sbe.getServerId(), player.getUUID(), sbe.getPassword()
					);
				}
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, sbe.hasPassword()
						? "Server password updated."
						: "Server password cleared (Open access).");
			}
			case UpdateServerC2SPayload.ACTION_SWAP_HARD_DRIVE -> {
				ItemStack cur = sbe.getHardDriveModule();
				int slot = payload.invSlot();
				if (slot >= 0 && slot < inv.getContainerSize()) {
					ItemStack cand = inv.getItem(slot);
					if (cand.getItem() instanceof HardDriveModuleItem hd) {
						ItemStack inserted = cand.split(1);
						if (!cur.isEmpty() && !inv.add(cur)) dropItemAtPlayer(player, cur);
						sbe.setHardDriveModule(inserted);
						player.inventoryMenu.broadcastChanges();
						sendNetworkDirectoryToPlayer(player);
						String msg = "Server Hard Drive: " + hd.getTier().getDisplayName()
								+ " (" + (sbe.getEffectiveMaxStorageMs() / 60_000L) + " min max)";
						sendActionFeedback(player, true, msg);
						return;
					}
				}
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					sbe.setHardDriveModule(ItemStack.EMPTY);
					player.inventoryMenu.broadcastChanges();
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Ejected Server Hard Drive.");
				}
			}
			case UpdateServerC2SPayload.ACTION_TOGGLE_AUTO_DELETE -> {
				sbe.setAutoDeleteOldest(!sbe.isAutoDeleteOldest());
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, sbe.isAutoDeleteOldest()
						? "Auto-Delete Oldest Videos: ON"
						: "Auto-Delete Oldest Videos: OFF");
			}
			case UpdateServerC2SPayload.ACTION_DELETE_SERVER_VIDEO -> {
				if (payload.targetDeviceId().isPresent()) {
					var res = MediaNetworkState.getServerState().deleteServerVideo(
							sbe.getServerId(), payload.targetDeviceId().get()
					);
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, res.ok(), res.message());
				}
			}
			case UpdateServerC2SPayload.ACTION_SET_VIDEO_PUBLISHED -> {
				if (payload.targetDeviceId().isPresent()) {
					var res = MediaNetworkState.getServerState().setVideoPublished(
							sbe.getServerId(), payload.targetDeviceId().get(), payload.invSlot() != 0
					);
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, res.ok(), res.message());
				}
			}
			case UpdateServerC2SPayload.ACTION_SWAP_NET_MODULE -> {
				ItemStack cur = sbe.getNetworkModule();
				int slot = payload.invSlot();
				if (slot >= 0 && slot < inv.getContainerSize()) {
					ItemStack cand = inv.getItem(slot);
					if (cand.getItem() instanceof InternetUpgradeModuleItem mod) {
						ItemStack inserted = cand.split(1);
						if (!cur.isEmpty() && !inv.add(cur)) dropItemAtPlayer(player, cur);
						sbe.setNetworkModule(inserted, displaced -> {
							if (!inv.add(displaced)) dropItemAtPlayer(player, displaced);
						});
						AdvancementHelper.grant(player, "server_admin");
						player.inventoryMenu.broadcastChanges();
						sendNetworkDirectoryToPlayer(player);
						String msg = "Server Network Module: " + mod.getTier().getDisplayName()
								+ " (Max " + sbe.getEffectiveMaxDevices() + " devices)";
						sendActionFeedback(player, true, msg);
						player.displayClientMessage(Component.literal(msg).withStyle(ChatFormatting.AQUA), true);
						return;
					}
				}
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					sbe.setNetworkModule(ItemStack.EMPTY, displaced -> {
						if (!inv.add(displaced)) dropItemAtPlayer(player, displaced);
					});
					player.inventoryMenu.broadcastChanges();
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Ejected Server Network Module.");
				}
			}
			case UpdateServerC2SPayload.ACTION_SWAP_VIDEO_MODULE -> {
				var netTier = sbe.getNetworkTier();
				if (netTier.isEmpty()) {
					String err = "Insert a Server Network Module first!";
					sendActionFeedback(player, false, err);
					player.displayClientMessage(Component.literal(err).withStyle(ChatFormatting.RED), true);
					return;
				}
				ItemStack cur = sbe.getVideoModule();
				int slot = payload.invSlot();
				if (slot >= 0 && slot < inv.getContainerSize()) {
					ItemStack cand = inv.getItem(slot);
					if (cand.getItem() instanceof VideoUpgradeModuleItem vm) {
						if (!netTier.get().matchesVideoTier(vm.getTier())) {
							String err = "Video Module must match Server tier (" + netTier.get().getDisplayName() + ")!";
							sendActionFeedback(player, false, err);
							player.displayClientMessage(Component.literal(err).withStyle(ChatFormatting.RED), true);
							return;
						}
						ItemStack inserted = cand.split(1);
						if (!cur.isEmpty() && !inv.add(cur)) dropItemAtPlayer(player, cur);
						sbe.setVideoModule(inserted);
						player.inventoryMenu.broadcastChanges();
						sendNetworkDirectoryToPlayer(player);
						sendActionFeedback(player, true, "Installed " + vm.getTier().getDisplayName() + " Video Module!");
						return;
					}
				}
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					sbe.setVideoModule(ItemStack.EMPTY);
					player.inventoryMenu.broadcastChanges();
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Ejected Server Video Module.");
				}
			}
			case UpdateServerC2SPayload.ACTION_SWAP_AUDIO_MODULE -> {
				var netTier = sbe.getNetworkTier();
				if (netTier.isEmpty()) {
					String err = "Insert a Server Network Module first!";
					sendActionFeedback(player, false, err);
					player.displayClientMessage(Component.literal(err).withStyle(ChatFormatting.RED), true);
					return;
				}
				ItemStack cur = sbe.getAudioModule();
				int slot = payload.invSlot();
				if (slot >= 0 && slot < inv.getContainerSize()) {
					ItemStack cand = inv.getItem(slot);
					if (cand.getItem() instanceof AudioUpgradeModuleItem am) {
						if (!netTier.get().matchesAudioTier(am.getTier())) {
							String err = "Audio Module must match Server tier (" + netTier.get().getDisplayName() + ")!";
							sendActionFeedback(player, false, err);
							player.displayClientMessage(Component.literal(err).withStyle(ChatFormatting.RED), true);
							return;
						}
						ItemStack inserted = cand.split(1);
						if (!cur.isEmpty() && !inv.add(cur)) dropItemAtPlayer(player, cur);
						sbe.setAudioModule(inserted);
						player.inventoryMenu.broadcastChanges();
						sendNetworkDirectoryToPlayer(player);
						sendActionFeedback(player, true, "Installed " + am.getTier().getDisplayName() + " Audio Module!");
						return;
					}
				}
				if (!cur.isEmpty()) {
					if (!inv.add(cur)) dropItemAtPlayer(player, cur);
					sbe.setAudioModule(ItemStack.EMPTY);
					player.inventoryMenu.broadcastChanges();
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Ejected Server Audio Module.");
				}
			}
			case UpdateServerC2SPayload.ACTION_DISCONNECT_DEVICE -> {
				payload.targetDeviceId().ifPresent(id -> MediaNetworkState.getServerState().disconnectDevice(sbe.getServerId(), id));
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Disconnected device.");
			}
			case UpdateServerC2SPayload.ACTION_BAN_DEVICE -> {
				payload.targetDeviceId().ifPresent(id -> MediaNetworkState.getServerState().banDevice(sbe.getServerId(), id, payload.textValue()));
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Banned device!");
			}
			case UpdateServerC2SPayload.ACTION_UNBAN_DEVICE -> {
				payload.targetDeviceId().ifPresent(id -> MediaNetworkState.getServerState().unbanDevice(sbe.getServerId(), id));
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Unbanned device.");
			}
		}
	}

	private static void handleServerLibraryAction(ServerPlayer player, ServerLibraryActionC2SPayload payload) {
		MediaNetworkState net = MediaNetworkState.getServerState();
		var srv = net.getServer(payload.serverId());
		if (srv == null) {
			sendActionFeedback(player, false, "Server not found.");
			return;
		}
		if (payload.action() == ServerLibraryActionC2SPayload.ACTION_UNLOCK_LIBRARY) {
			if (net.unlockServerWithPassword(payload.serverId(), player.getUUID(), payload.password())) {
				sendNetworkDirectoryToPlayer(player);
				sendActionFeedback(player, true, "Server Library unlocked!");
			} else {
				sendActionFeedback(player, false, "Incorrect Server password!");
			}
			return;
		}
		if (payload.action() == ServerLibraryActionC2SPayload.ACTION_PUBLISH_VIDEO
				|| payload.action() == ServerLibraryActionC2SPayload.ACTION_UNPUBLISH_VIDEO) {
			if (!srv.powered) {
				sendActionFeedback(player, false, srv.name + " is turned OFF.");
				return;
			}
			boolean hasAccess = srv.isOwner(player.getUUID())
					|| (payload.deviceId().isPresent() && net.hasDeviceAccess(payload.serverId(), payload.deviceId().get()));
			if (!hasAccess) {
				sendActionFeedback(player, false, "Only users with access to " + srv.name + " can publish videos!");
				return;
			}
			if (srv.hasPassword
					&& !net.hasLibraryUnlocked(payload.serverId(), player.getUUID())
					&& !srv.verifyPassword(payload.password())) {
				sendActionFeedback(player, false, "Server password required to publish or unpublish videos!");
				return;
			}
			if (payload.mediaId().isEmpty()) {
				sendActionFeedback(player, false, "No video selected.");
				return;
			}
			boolean publish = payload.action() == ServerLibraryActionC2SPayload.ACTION_PUBLISH_VIDEO;
			var res = net.setVideoPublished(payload.serverId(), payload.mediaId().get(), publish);
			sendNetworkDirectoryToPlayer(player);
			sendActionFeedback(player, res.ok(), res.message());
		}
	}

	private static void handleUpdateWap(ServerPlayer player, UpdateWapC2SPayload payload) {
		if (!(player.level() instanceof ServerLevel sl)) return;
		if (player.position().distanceToSqr(Vec3.atCenterOf(payload.pos())) > 144.0) return;
		if (!(sl.getBlockEntity(payload.pos()) instanceof WirelessAccessPointBlockEntity wbe)) return;

		ItemStack cur = wbe.getInsertedInternetModule();
		Inventory inv = player.getInventory();
		int slot = payload.invSlot();
		if (slot >= 0 && slot < inv.getContainerSize()) {
			ItemStack cand = inv.getItem(slot);
			if (cand.getItem() instanceof InternetUpgradeModuleItem mod) {
				ItemStack inserted = cand.split(1);
				if (!cur.isEmpty() && !inv.add(cur)) dropItemAtPlayer(player, cur);
				wbe.setInsertedInternetModule(inserted);
				player.inventoryMenu.broadcastChanges();
				AdvancementHelper.grant(player, "mesh_network");
				player.displayClientMessage(Component.literal("WAP Internet Module: " + mod.getTier().getDisplayName())
						.withStyle(ChatFormatting.AQUA), true);
				return;
			}
		}
		if (!cur.isEmpty()) {
			if (!inv.add(cur)) dropItemAtPlayer(player, cur);
			wbe.setInsertedInternetModule(ItemStack.EMPTY);
			player.inventoryMenu.broadcastChanges();
		}
	}

	private static void handleLinkDeviceServer(ServerPlayer player, LinkDeviceServerC2SPayload payload) {
		if (!(player.level() instanceof ServerLevel sl)) return;
		String dimId = sl.dimension().identifier().toString();
		MediaNetworkState net = MediaNetworkState.getServerState();
		String pass = payload.password() != null ? payload.password() : "";

		if (payload.blockDevicePos().isPresent()) {
			BlockPos bPos = payload.blockDevicePos().get();
			if (player.position().distanceToSqr(Vec3.atCenterOf(bPos)) > 144.0) return;
			var be = sl.getBlockEntity(bPos);
			if (be instanceof MonitorBlockEntity rawMbe) {
				MonitorBlockEntity mbe = (rawMbe.getControllerPos() != null && !rawMbe.getControllerPos().equals(bPos)
						&& sl.getBlockEntity(rawMbe.getControllerPos()) instanceof MonitorBlockEntity realCtrl)
						? realCtrl : rawMbe;
				UUID monId = mbe.getDeviceId();
				if (!payload.connect() || payload.serverId().isEmpty()) {
					mbe.getLinkedServerId().ifPresent(srv -> net.disconnectDevice(srv, monId));
					mbe.setLinkedServerId(Optional.empty());
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Monitor disconnected from Server.");
					player.displayClientMessage(Component.literal("Monitor disconnected from Server.").withStyle(ChatFormatting.YELLOW), true);
					return;
				}
				UUID srvId = payload.serverId().get();
				String monLabel = mbe.getMonitorName() + " [" + mbe.getManufacturerId() + "]";
				var res = net.connectDevice(srvId, monId, monLabel,
						"Monitor", player.getName().getString(), mbe.getControllerPos(), dimId, pass);
				if (res.ok()) {
					mbe.getLinkedServerId().filter(old -> !old.equals(srvId))
							.ifPresent(old -> net.disconnectDevice(old, monId));
					mbe.setLinkedServerId(Optional.of(srvId));
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Monitor " + res.message());
					player.displayClientMessage(Component.literal("Monitor " + res.message()).withStyle(ChatFormatting.GREEN), true);
				} else {
					sendActionFeedback(player, false, res.message());
					player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
				}
			} else if (be instanceof SecurityCameraBlockEntity cam) {
				if (!payload.connect() || payload.serverId().isEmpty()) {
					cam.getLinkedServerId().ifPresent(srv -> net.disconnectDevice(srv, cam.getDeviceId()));
					cam.setLinkedServerId(Optional.empty());
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Camera disconnected from Server.");
					return;
				}
				UUID srvId = payload.serverId().get();
				String camLabel = cam.getCameraName() + " [" + cam.getManufacturerId() + "]";
				var res = net.connectDevice(srvId, cam.getDeviceId(),
						camLabel, "Security Camera", player.getName().getString(), bPos, dimId, pass);
				if (res.ok()) {
					cam.getLinkedServerId().filter(old -> !old.equals(srvId))
							.ifPresent(old -> net.disconnectDevice(old, cam.getDeviceId()));
					cam.setLinkedServerId(Optional.of(srvId));
					sendNetworkDirectoryToPlayer(player);
					sendActionFeedback(player, true, "Camera " + res.message());
					player.displayClientMessage(Component.literal("Camera " + res.message()).withStyle(ChatFormatting.GREEN), true);
				} else {
					sendActionFeedback(player, false, res.message());
					player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
				}
			}
			return;
		}

		InteractionHand hand = payload.handOrdinal() == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
		ItemStack stack = player.getItemInHand(hand);
		if (stack.isEmpty()) return;
		DeviceLinkData link = DeviceSlotHelper.ensureDeviceId(stack);
		if (!payload.connect() || payload.serverId().isEmpty()) {
			link.linkedServerId().ifPresent(srv -> net.disconnectDevice(srv, link.deviceId()));
			stack.set(ModDataComponents.DEVICE_LINK_DATA, link.withServer(Optional.empty()));
			player.inventoryMenu.broadcastChanges();
			sendNetworkDirectoryToPlayer(player);
			sendActionFeedback(player, true, "Disconnected device from Server.");
			player.displayClientMessage(Component.literal("Disconnected device from Server.").withStyle(ChatFormatting.YELLOW), true);
			return;
		}
		String devType = switch (stack.getItem()) {
			case VideoCameraItem ignored -> "Video Camera";
			case PhotoCameraItem ignored -> "Photo Camera";
			case PortableMusicPlayerItem ignored -> "Music Player";
			default -> "Device";
		};
		String mfrTag = !link.safeManufacturerId().isEmpty() ? " [" + link.safeManufacturerId() + "]" : "";
		UUID srvId = payload.serverId().get();
		var res = net.connectDevice(srvId, link.deviceId(),
				stack.getHoverName().getString() + mfrTag + " (" + player.getName().getString() + ")",
				devType, player.getName().getString(), player.blockPosition(), dimId, pass);
		if (res.ok()) {
			link.linkedServerId().filter(old -> !old.equals(srvId))
					.ifPresent(old -> net.disconnectDevice(old, link.deviceId()));
			stack.set(ModDataComponents.DEVICE_LINK_DATA, link.withServer(Optional.of(srvId)));
			player.inventoryMenu.broadcastChanges();
			sendNetworkDirectoryToPlayer(player);
			sendActionFeedback(player, true, res.message());
			player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
		} else {
			sendActionFeedback(player, false, res.message());
			player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
		}
	}

	private static void handleStreamLiveFrame(ServerPlayer sender, StreamLiveFrameC2SPayload payload) {
		if (!(sender.level() instanceof ServerLevel senderLevel) || payload.jpegBytes().length == 0
				|| payload.jpegBytes().length > 120_000) {
			return;
		}
		ResourceKey<Level> monKey = ResourceKey.create(Registries.DIMENSION, payload.monitorDim());
		ServerLevel monLevel = senderLevel.getServer().getLevel(monKey);
		if (monLevel == null || !monLevel.isLoaded(payload.monitorPos())) {
			return;
		}
		if (!(monLevel.getBlockEntity(payload.monitorPos()) instanceof MonitorBlockEntity mbe)) {
			return;
		}
		String monDimStr = payload.monitorDim().toString();
		String senderDimStr = senderLevel.dimension().identifier().toString();

		if (payload.isSecurityCam()) {
			if (mbe.getLinkedCameraPos().isEmpty()) return;
			BlockPos camPos = mbe.getLinkedCameraPos().get();
			var reach = MediaNetworkState.getServerState().canMonitorReachTarget(
					mbe.getControllerPos(), monDimStr, mbe.getLocalInternetTier(),
					mbe.getLinkedServerId(), mbe.getDeviceId(), camPos, senderDimStr
			);
			if (!reach.connected()) return;
			ServerCrossDimCameraRenderer.noteClientRelay(payload.monitorPos(), monDimStr);
		} else {
			if (mbe.getLinkedVideoCameraId().isEmpty()
					|| !mbe.getLinkedVideoCameraId().get().equals(payload.sourceDeviceId())) {
				return;
			}
			// Verify the player carries the matching Video Camera with an effective Internet Module
			boolean hasCamNet = false;
			Inventory inv = sender.getInventory();
			for (int i = 0; i < inv.getContainerSize(); i++) {
				ItemStack st = inv.getItem(i);
				if (st.getItem() instanceof VideoCameraItem) {
					DeviceLinkData ld = DeviceSlotHelper.readLinkData(st);
					if (ld.deviceId().equals(payload.sourceDeviceId()) && ld.liveStreaming()
							&& resolveEffectiveInternetTier(sender, st).isPresent()) {
						hasCamNet = true;
						break;
					}
				}
			}
			if (!hasCamNet) return;

			var reach = MediaNetworkState.getServerState().canMonitorReachTarget(
					mbe.getControllerPos(), monDimStr, mbe.getLocalInternetTier(),
					mbe.getLinkedServerId(), mbe.getDeviceId(), sender.blockPosition(), senderDimStr
			);
			if (!reach.connected()) return;
		}

		List<ServerPlayer> viewers = PlayerLookup.around(monLevel, Vec3.atCenterOf(payload.monitorPos()), 64.0)
				.stream().toList();
		if (!viewers.isEmpty()) {
			sendLiveFrameToPlayers(viewers, payload.monitorPos(), payload.monitorDim(),
					payload.width(), payload.height(), payload.jpegBytes());
		}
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
