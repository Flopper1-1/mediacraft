package com.flopper.mediacraft.core;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.media.OpusAudioCodec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Strongly-typed DataComponents for all MediaCraft items and devices.
 */
public final class ModDataComponents {
	private ModDataComponents() {
	}

	private static <E extends Enum<E>> Codec<E> enumCodec(E[] values, Function<String, E> byId, Function<E, String> toId) {
		return Codec.STRING.xmap(byId, toId);
	}

	private static <E extends Enum<E>> StreamCodec<RegistryFriendlyByteBuf, E> enumStreamCodec(E[] values) {
		return ByteBufCodecs.VAR_INT.map(i -> values[Math.max(0, Math.min(values.length - 1, i))], Enum::ordinal).cast();
	}

	public static final Codec<AudioQualityTier> AUDIO_TIER_CODEC =
			enumCodec(AudioQualityTier.values(), AudioQualityTier::fromId, AudioQualityTier::getId);
	public static final StreamCodec<RegistryFriendlyByteBuf, AudioQualityTier> AUDIO_TIER_STREAM_CODEC =
			enumStreamCodec(AudioQualityTier.values());

	public static final Codec<VideoQualityTier> VIDEO_TIER_CODEC =
			enumCodec(VideoQualityTier.values(), VideoQualityTier::fromId, VideoQualityTier::getId);
	public static final StreamCodec<RegistryFriendlyByteBuf, VideoQualityTier> VIDEO_TIER_STREAM_CODEC =
			enumStreamCodec(VideoQualityTier.values());

	public static final Codec<VideoFilter> VIDEO_FILTER_CODEC =
			enumCodec(VideoFilter.values(), VideoFilter::fromId, VideoFilter::getId);
	public static final StreamCodec<RegistryFriendlyByteBuf, VideoFilter> VIDEO_FILTER_STREAM_CODEC =
			enumStreamCodec(VideoFilter.values());

	public static final Codec<AudioFilter> AUDIO_FILTER_CODEC =
			enumCodec(AudioFilter.values(), AudioFilter::fromId, AudioFilter::getId);
	public static final StreamCodec<RegistryFriendlyByteBuf, AudioFilter> AUDIO_FILTER_STREAM_CODEC =
			enumStreamCodec(AudioFilter.values());

	public static final Codec<InternetQualityTier> INTERNET_TIER_CODEC =
			enumCodec(InternetQualityTier.values(), InternetQualityTier::fromId, InternetQualityTier::getId);
	public static final StreamCodec<RegistryFriendlyByteBuf, InternetQualityTier> INTERNET_TIER_STREAM_CODEC =
			enumStreamCodec(InternetQualityTier.values());

	// --- Component Records ---

	public record AudioTrackEntry(
			UUID mediaId,
			String title,
			String author,
			long durationMs,
			AudioQualityTier writtenTier,
			AudioFilter audioFilter,
			long createdAt
	) {
		public static final Codec<AudioTrackEntry> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				UUIDUtil.CODEC.fieldOf("media_id").forGetter(AudioTrackEntry::mediaId),
				Codec.STRING.fieldOf("title").forGetter(AudioTrackEntry::title),
				Codec.STRING.fieldOf("author").forGetter(AudioTrackEntry::author),
				Codec.LONG.fieldOf("duration_ms").forGetter(AudioTrackEntry::durationMs),
				AUDIO_TIER_CODEC.fieldOf("written_tier").forGetter(AudioTrackEntry::writtenTier),
				AUDIO_FILTER_CODEC.fieldOf("audio_filter").forGetter(AudioTrackEntry::audioFilter),
				Codec.LONG.fieldOf("created_at").forGetter(AudioTrackEntry::createdAt)
		).apply(inst, AudioTrackEntry::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, AudioTrackEntry> STREAM_CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, AudioTrackEntry::mediaId,
				ByteBufCodecs.STRING_UTF8, AudioTrackEntry::title,
				ByteBufCodecs.STRING_UTF8, AudioTrackEntry::author,
				ByteBufCodecs.VAR_LONG, AudioTrackEntry::durationMs,
				AUDIO_TIER_STREAM_CODEC, AudioTrackEntry::writtenTier,
				AUDIO_FILTER_STREAM_CODEC, AudioTrackEntry::audioFilter,
				ByteBufCodecs.VAR_LONG, AudioTrackEntry::createdAt,
				AudioTrackEntry::new
		);
	}

	/**
	 * Multi-track Custom Audio Disk storage (20-minute TOTAL combined limit + disk/track renaming).
	 */
	public record AudioDiscData(
			String diskName,
			List<AudioTrackEntry> tracks,
			int activeTrackIndex
	) {
		public static final int MAX_TRACKS = 32;
		public static final long MAX_TOTAL_DURATION_MS = OpusAudioCodec.MAX_DURATION_MS;
		public static final AudioDiscData BLANK = new AudioDiscData("", List.of(), 0);

		public static final Codec<AudioDiscData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				Codec.STRING.optionalFieldOf("disk_name", "").forGetter(AudioDiscData::diskName),
				AudioTrackEntry.CODEC.listOf().fieldOf("tracks").forGetter(AudioDiscData::tracks),
				Codec.INT.optionalFieldOf("active_track", 0).forGetter(AudioDiscData::activeTrackIndex)
		).apply(inst, AudioDiscData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, AudioDiscData> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, AudioDiscData::diskName,
				AudioTrackEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), AudioDiscData::tracks,
				ByteBufCodecs.VAR_INT, AudioDiscData::activeTrackIndex,
				AudioDiscData::new
		);

		public boolean isBlank() {
			return tracks == null || tracks.isEmpty();
		}

		public int trackCount() {
			return tracks == null ? 0 : tracks.size();
		}

		public int safeIndex() {
			if (isBlank()) return 0;
			return Math.max(0, Math.min(tracks.size() - 1, activeTrackIndex));
		}

		public Optional<AudioTrackEntry> activeTrack() {
			if (isBlank()) return Optional.empty();
			return Optional.of(tracks.get(safeIndex()));
		}

		public long totalDurationMs() {
			if (tracks == null) return 0L;
			long sum = 0L;
			for (AudioTrackEntry t : tracks) {
				sum += Math.max(0L, t.durationMs());
			}
			return sum;
		}

		public long remainingDurationMs() {
			return Math.max(0L, MAX_TOTAL_DURATION_MS - totalDurationMs());
		}

		public Optional<UUID> mediaId() {
			return activeTrack().map(AudioTrackEntry::mediaId);
		}

		public String title() {
			return activeTrack().map(AudioTrackEntry::title).orElse("Empty Custom Disk");
		}

		public String author() {
			return activeTrack().map(AudioTrackEntry::author).orElse("");
		}

		public long durationMs() {
			return activeTrack().map(AudioTrackEntry::durationMs).orElse(0L);
		}

		public AudioQualityTier writtenTier() {
			return activeTrack().map(AudioTrackEntry::writtenTier).orElse(AudioQualityTier.COPPER);
		}

		public AudioFilter audioFilter() {
			return activeTrack().map(AudioTrackEntry::audioFilter).orElse(AudioFilter.NONE);
		}

		public AudioDiscData withAppendedTrack(AudioTrackEntry entry) {
			long rem = remainingDurationMs();
			if (rem <= 0L) {
				return this;
			}
			long clampedDur = Math.min(Math.max(0L, entry.durationMs()), rem);
			AudioTrackEntry clampedEntry = clampedDur == entry.durationMs()
					? entry
					: new AudioTrackEntry(entry.mediaId(), entry.title(), entry.author(),
					clampedDur, entry.writtenTier(), entry.audioFilter(), entry.createdAt());
			List<AudioTrackEntry> updated = new ArrayList<>(tracks != null ? tracks : List.of());
			if (updated.size() >= MAX_TRACKS) {
				updated.remove(0);
			}
			updated.add(clampedEntry);
			return new AudioDiscData(diskName != null ? diskName : "", List.copyOf(updated), updated.size() - 1);
		}

		public AudioDiscData withDeletedActiveTrack() {
			if (isBlank()) return this;
			int idx = safeIndex();
			List<AudioTrackEntry> updated = new ArrayList<>(tracks);
			updated.remove(idx);
			int nextIdx = updated.isEmpty() ? 0 : Math.min(idx, updated.size() - 1);
			return new AudioDiscData(diskName != null ? diskName : "", List.copyOf(updated), nextIdx);
		}

		public AudioDiscData withActiveIndex(int index) {
			if (isBlank()) return this;
			return new AudioDiscData(diskName != null ? diskName : "", tracks, Math.floorMod(index, tracks.size()));
		}

		public AudioDiscData withRenamedDisk(String newName) {
			String safe = newName != null ? newName.trim() : "";
			if (safe.length() > 48) safe = safe.substring(0, 48);
			return new AudioDiscData(safe, tracks != null ? tracks : List.of(), safeIndex());
		}

		public AudioDiscData withRenamedActiveTrack(String newTitle) {
			if (isBlank()) return this;
			String safe = (newTitle == null || newTitle.isBlank()) ? "Untitled Track" : newTitle.trim();
			if (safe.length() > 48) safe = safe.substring(0, 48);
			int idx = safeIndex();
			AudioTrackEntry cur = tracks.get(idx);
			List<AudioTrackEntry> updated = new ArrayList<>(tracks);
			updated.set(idx, new AudioTrackEntry(
					cur.mediaId(), safe, cur.author(), cur.durationMs(),
					cur.writtenTier(), cur.audioFilter(), cur.createdAt()
			));
			return new AudioDiscData(diskName != null ? diskName : "", List.copyOf(updated), idx);
		}
	}

	public record PlaylistEntry(
			Optional<UUID> mediaId,
			Optional<Identifier> vanillaSoundId,
			String title,
			String author,
			long durationMs,
			AudioFilter audioFilter
	) {
		public static final Codec<PlaylistEntry> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				UUIDUtil.CODEC.optionalFieldOf("media_id").forGetter(PlaylistEntry::mediaId),
				Identifier.CODEC.optionalFieldOf("vanilla_sound_id").forGetter(PlaylistEntry::vanillaSoundId),
				Codec.STRING.fieldOf("title").forGetter(PlaylistEntry::title),
				Codec.STRING.optionalFieldOf("author", "").forGetter(PlaylistEntry::author),
				Codec.LONG.optionalFieldOf("duration_ms", 0L).forGetter(PlaylistEntry::durationMs),
				AUDIO_FILTER_CODEC.optionalFieldOf("audio_filter", AudioFilter.NONE).forGetter(PlaylistEntry::audioFilter)
		).apply(inst, PlaylistEntry::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, PlaylistEntry> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), PlaylistEntry::mediaId,
				ByteBufCodecs.optional(Identifier.STREAM_CODEC), PlaylistEntry::vanillaSoundId,
				ByteBufCodecs.STRING_UTF8, PlaylistEntry::title,
				ByteBufCodecs.STRING_UTF8, PlaylistEntry::author,
				ByteBufCodecs.VAR_LONG, PlaylistEntry::durationMs,
				AUDIO_FILTER_STREAM_CODEC, PlaylistEntry::audioFilter,
				PlaylistEntry::new
		);
	}

	/**
	 * Unlimited playlist stored on the Portable Music Player collecting tracks from any audio disks.
	 */
	public record MusicPlaylistData(
			List<PlaylistEntry> entries,
			int currentIndex,
			boolean playlistMode
	) {
		public static final MusicPlaylistData EMPTY = new MusicPlaylistData(List.of(), 0, false);

		public static final Codec<MusicPlaylistData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				PlaylistEntry.CODEC.listOf().fieldOf("entries").forGetter(MusicPlaylistData::entries),
				Codec.INT.optionalFieldOf("current_index", 0).forGetter(MusicPlaylistData::currentIndex),
				Codec.BOOL.optionalFieldOf("playlist_mode", false).forGetter(MusicPlaylistData::playlistMode)
		).apply(inst, MusicPlaylistData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, MusicPlaylistData> STREAM_CODEC = StreamCodec.composite(
				PlaylistEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), MusicPlaylistData::entries,
				ByteBufCodecs.VAR_INT, MusicPlaylistData::currentIndex,
				ByteBufCodecs.BOOL, MusicPlaylistData::playlistMode,
				MusicPlaylistData::new
		);

		public int size() {
			return entries == null ? 0 : entries.size();
		}

		public boolean isEmpty() {
			return size() == 0;
		}

		public int safeIndex() {
			if (isEmpty()) return 0;
			return Math.max(0, Math.min(entries.size() - 1, currentIndex));
		}

		public Optional<PlaylistEntry> activeEntry() {
			if (isEmpty()) return Optional.empty();
			return Optional.of(entries.get(safeIndex()));
		}

		public long totalDurationMs() {
			if (entries == null) return 0L;
			long sum = 0L;
			for (PlaylistEntry e : entries) {
				sum += Math.max(0L, e.durationMs());
			}
			return sum;
		}

		public MusicPlaylistData withAdded(PlaylistEntry entry) {
			List<PlaylistEntry> updated = new ArrayList<>(entries != null ? entries : List.of());
			updated.add(entry);
			return new MusicPlaylistData(List.copyOf(updated), safeIndex(), playlistMode);
		}

		public MusicPlaylistData withAddedAll(List<PlaylistEntry> additions) {
			if (additions == null || additions.isEmpty()) return this;
			List<PlaylistEntry> updated = new ArrayList<>(entries != null ? entries : List.of());
			updated.addAll(additions);
			return new MusicPlaylistData(List.copyOf(updated), safeIndex(), playlistMode);
		}

		public MusicPlaylistData withRemoved(int index) {
			if (isEmpty() || index < 0 || index >= entries.size()) return this;
			List<PlaylistEntry> updated = new ArrayList<>(entries);
			updated.remove(index);
			int nextIdx = updated.isEmpty() ? 0 : Math.min(safeIndex(), updated.size() - 1);
			return new MusicPlaylistData(List.copyOf(updated), nextIdx, playlistMode);
		}

		public MusicPlaylistData withCleared() {
			return new MusicPlaylistData(List.of(), 0, false);
		}

		public MusicPlaylistData withState(int index, boolean nextPlaylistMode) {
			int safe = isEmpty() ? 0 : Math.floorMod(index, entries.size());
			return new MusicPlaylistData(entries != null ? entries : List.of(), safe, nextPlaylistMode && !isEmpty());
		}
	}

	/**
	 * Portable Music Player state: starts with NO writer Audio Upgrade Module installed.
	 */
	public record MusicPlayerData(
			Optional<AudioQualityTier> writerModuleTier,
			boolean looping,
			float volume,
			boolean playing
	) {
		public static final MusicPlayerData DEFAULT = new MusicPlayerData(Optional.empty(), false, 1.0f, false);

		public static final Codec<MusicPlayerData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				AUDIO_TIER_CODEC.optionalFieldOf("writer_module").forGetter(MusicPlayerData::writerModuleTier),
				Codec.BOOL.fieldOf("looping").forGetter(MusicPlayerData::looping),
				Codec.FLOAT.fieldOf("volume").forGetter(MusicPlayerData::volume),
				Codec.BOOL.fieldOf("playing").forGetter(MusicPlayerData::playing)
		).apply(inst, MusicPlayerData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, MusicPlayerData> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.optional(AUDIO_TIER_STREAM_CODEC), MusicPlayerData::writerModuleTier,
				ByteBufCodecs.BOOL, MusicPlayerData::looping,
				ByteBufCodecs.FLOAT, MusicPlayerData::volume,
				ByteBufCodecs.BOOL, MusicPlayerData::playing,
				MusicPlayerData::new
		);

		public boolean hasWriterModule() {
			return writerModuleTier.isPresent();
		}
	}

	/**
	 * Photo Camera state: starts with NO Video Upgrade Module installed; resolution comes from inserted Video Module.
	 */
	public record PhotoCameraData(
			Optional<VideoQualityTier> videoModuleTier,
			int optMaxHeight
	) {
		public static final PhotoCameraData DEFAULT = new PhotoCameraData(Optional.empty(), 0);

		public static final Codec<PhotoCameraData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				VIDEO_TIER_CODEC.optionalFieldOf("video_module").forGetter(PhotoCameraData::videoModuleTier),
				Codec.INT.optionalFieldOf("opt_max_height", 0).forGetter(PhotoCameraData::optMaxHeight)
		).apply(inst, PhotoCameraData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, PhotoCameraData> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.optional(VIDEO_TIER_STREAM_CODEC), PhotoCameraData::videoModuleTier,
				ByteBufCodecs.VAR_INT, PhotoCameraData::optMaxHeight,
				PhotoCameraData::new
		);
	}

	public record PrintedPhotoData(
			UUID mediaId,
			String title,
			String author,
			int width,
			int height,
			long createdAt
	) {
		public static final Codec<PrintedPhotoData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				UUIDUtil.CODEC.fieldOf("media_id").forGetter(PrintedPhotoData::mediaId),
				Codec.STRING.fieldOf("title").forGetter(PrintedPhotoData::title),
				Codec.STRING.fieldOf("author").forGetter(PrintedPhotoData::author),
				Codec.INT.fieldOf("width").forGetter(PrintedPhotoData::width),
				Codec.INT.fieldOf("height").forGetter(PrintedPhotoData::height),
				Codec.LONG.fieldOf("created_at").forGetter(PrintedPhotoData::createdAt)
		).apply(inst, PrintedPhotoData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, PrintedPhotoData> STREAM_CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, PrintedPhotoData::mediaId,
				ByteBufCodecs.STRING_UTF8, PrintedPhotoData::title,
				ByteBufCodecs.STRING_UTF8, PrintedPhotoData::author,
				ByteBufCodecs.VAR_INT, PrintedPhotoData::width,
				ByteBufCodecs.VAR_INT, PrintedPhotoData::height,
				ByteBufCodecs.VAR_LONG, PrintedPhotoData::createdAt,
				PrintedPhotoData::new
		);
	}

	/**
	 * Video Camera hardware modules + free optimization downscale caps.
	 * Starts with NO Video, Audio, or Internet Upgrade Module installed!
	 */
	public record VideoCameraData(
			Optional<VideoQualityTier> videoModuleTier,
			Optional<AudioQualityTier> audioModuleTier,
			Optional<InternetQualityTier> internetModuleTier,
			int optMaxHeight,
			int optMaxFps,
			int optAudioKbps
	) {
		public static final VideoCameraData DEFAULT = new VideoCameraData(
				Optional.empty(), Optional.empty(), Optional.empty(), 0, 0, 0
		);

		public VideoCameraData(
				Optional<VideoQualityTier> videoModuleTier,
				Optional<AudioQualityTier> audioModuleTier,
				int optMaxHeight,
				int optMaxFps,
				int optAudioKbps
		) {
			this(videoModuleTier, audioModuleTier, Optional.empty(), optMaxHeight, optMaxFps, optAudioKbps);
		}

		public static final Codec<VideoCameraData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				VIDEO_TIER_CODEC.optionalFieldOf("video_module").forGetter(VideoCameraData::videoModuleTier),
				AUDIO_TIER_CODEC.optionalFieldOf("audio_module").forGetter(VideoCameraData::audioModuleTier),
				INTERNET_TIER_CODEC.optionalFieldOf("internet_module").forGetter(VideoCameraData::internetModuleTier),
				Codec.INT.optionalFieldOf("opt_max_height", 0).forGetter(VideoCameraData::optMaxHeight),
				Codec.INT.optionalFieldOf("opt_max_fps", 0).forGetter(VideoCameraData::optMaxFps),
				Codec.INT.optionalFieldOf("opt_audio_kbps", 0).forGetter(VideoCameraData::optAudioKbps)
		).apply(inst, VideoCameraData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, VideoCameraData> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.optional(VIDEO_TIER_STREAM_CODEC), VideoCameraData::videoModuleTier,
				ByteBufCodecs.optional(AUDIO_TIER_STREAM_CODEC), VideoCameraData::audioModuleTier,
				ByteBufCodecs.optional(INTERNET_TIER_STREAM_CODEC), VideoCameraData::internetModuleTier,
				ByteBufCodecs.VAR_INT, VideoCameraData::optMaxHeight,
				ByteBufCodecs.VAR_INT, VideoCameraData::optMaxFps,
				ByteBufCodecs.VAR_INT, VideoCameraData::optAudioKbps,
				VideoCameraData::new
		);

		public boolean hasVideoModule() {
			return videoModuleTier.isPresent();
		}

		public boolean hasAudioModule() {
			return audioModuleTier.isPresent();
		}

		public boolean hasInternetModule() {
			return internetModuleTier.isPresent();
		}
	}

	/**
	 * Persistent Server & Monitor live-streaming identity/link component on handheld devices.
	 * moduleSourceMode: 0 = Auto (Best), 1 = Prefer Server, 2 = Local Only
	 */
	public record DeviceLinkData(
			UUID deviceId,
			Optional<UUID> linkedServerId,
			Optional<net.minecraft.core.BlockPos> streamMonitorPos,
			Optional<Identifier> streamMonitorDim,
			boolean liveStreaming,
			String manufacturerId,
			int moduleSourceMode,
			boolean useServerStorage
	) {
		public static final int SOURCE_AUTO = 0;
		public static final int SOURCE_PREFER_SERVER = 1;
		public static final int SOURCE_LOCAL_ONLY = 2;

		public static final Codec<DeviceLinkData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				UUIDUtil.CODEC.fieldOf("device_id").forGetter(DeviceLinkData::deviceId),
				UUIDUtil.CODEC.optionalFieldOf("linked_server_id").forGetter(DeviceLinkData::linkedServerId),
				net.minecraft.core.BlockPos.CODEC.optionalFieldOf("stream_monitor_pos").forGetter(DeviceLinkData::streamMonitorPos),
				Identifier.CODEC.optionalFieldOf("stream_monitor_dim").forGetter(DeviceLinkData::streamMonitorDim),
				Codec.BOOL.optionalFieldOf("live_streaming", false).forGetter(DeviceLinkData::liveStreaming),
				Codec.STRING.optionalFieldOf("manufacturer_id", "").forGetter(DeviceLinkData::manufacturerId),
				Codec.INT.optionalFieldOf("module_source_mode", 0).forGetter(DeviceLinkData::moduleSourceMode),
				Codec.BOOL.optionalFieldOf("use_server_storage", false).forGetter(DeviceLinkData::useServerStorage)
		).apply(inst, DeviceLinkData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, DeviceLinkData> STREAM_CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, DeviceLinkData::deviceId,
				ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), DeviceLinkData::linkedServerId,
				ByteBufCodecs.optional(net.minecraft.core.BlockPos.STREAM_CODEC), DeviceLinkData::streamMonitorPos,
				ByteBufCodecs.optional(Identifier.STREAM_CODEC), DeviceLinkData::streamMonitorDim,
				ByteBufCodecs.BOOL, DeviceLinkData::liveStreaming,
				ByteBufCodecs.STRING_UTF8, DeviceLinkData::manufacturerId,
				ByteBufCodecs.VAR_INT, DeviceLinkData::moduleSourceMode,
				ByteBufCodecs.BOOL, DeviceLinkData::useServerStorage,
				DeviceLinkData::new
		);

		public static DeviceLinkData createNew() {
			return new DeviceLinkData(
					UUID.randomUUID(), Optional.empty(), Optional.empty(), Optional.empty(), false,
					ManufacturerIdHelper.generate(), SOURCE_AUTO, false
			);
		}

		public DeviceLinkData withServer(Optional<UUID> serverId) {
			return new DeviceLinkData(deviceId, serverId != null ? serverId : Optional.empty(),
					streamMonitorPos, streamMonitorDim, liveStreaming, ensureMfr(manufacturerId), moduleSourceMode, useServerStorage);
		}

		public DeviceLinkData withStreamMonitor(Optional<net.minecraft.core.BlockPos> pos, Optional<Identifier> dim, boolean streaming) {
			return new DeviceLinkData(deviceId, linkedServerId,
					pos != null ? pos : Optional.empty(),
					dim != null ? dim : Optional.empty(),
					streaming, ensureMfr(manufacturerId), moduleSourceMode, useServerStorage);
		}

		public DeviceLinkData withLiveStreaming(boolean streaming) {
			return new DeviceLinkData(deviceId, linkedServerId, streamMonitorPos, streamMonitorDim, streaming,
					ensureMfr(manufacturerId), moduleSourceMode, useServerStorage);
		}

		public DeviceLinkData withManufacturerId(String id) {
			return new DeviceLinkData(deviceId, linkedServerId, streamMonitorPos, streamMonitorDim, liveStreaming,
					ManufacturerIdHelper.ensureValid(id), moduleSourceMode, useServerStorage);
		}

		public DeviceLinkData withModuleSourceMode(int mode) {
			int clamped = Math.max(0, Math.min(2, mode));
			return new DeviceLinkData(deviceId, linkedServerId, streamMonitorPos, streamMonitorDim, liveStreaming,
					ensureMfr(manufacturerId), clamped, useServerStorage);
		}

		public DeviceLinkData withUseServerStorage(boolean serverStorage) {
			return new DeviceLinkData(deviceId, linkedServerId, streamMonitorPos, streamMonitorDim, liveStreaming,
					ensureMfr(manufacturerId), moduleSourceMode, serverStorage);
		}

		public DeviceLinkData ensureManufacturerId() {
			return ManufacturerIdHelper.isValid(manufacturerId)
					? this
					: withManufacturerId(ManufacturerIdHelper.generate());
		}

		public String safeManufacturerId() {
			return ManufacturerIdHelper.isValid(manufacturerId) ? manufacturerId : "";
		}

		private static String ensureMfr(String id) {
			return id != null ? id : "";
		}
	}

	/**
	 * Individual saved video clip stored on a Flash Drive.
	 */
	public record VideoClipEntry(
			UUID mediaId,
			String title,
			String author,
			long durationMs,
			VideoQualityTier videoTier,
			Optional<AudioQualityTier> audioTier,
			VideoFilter videoFilter,
			AudioFilter audioFilter,
			float brightness,
			float contrast,
			float saturation,
			long createdAt
	) {
		public static final Codec<VideoClipEntry> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				UUIDUtil.CODEC.fieldOf("media_id").forGetter(VideoClipEntry::mediaId),
				Codec.STRING.fieldOf("title").forGetter(VideoClipEntry::title),
				Codec.STRING.fieldOf("author").forGetter(VideoClipEntry::author),
				Codec.LONG.fieldOf("duration_ms").forGetter(VideoClipEntry::durationMs),
				VIDEO_TIER_CODEC.fieldOf("video_tier").forGetter(VideoClipEntry::videoTier),
				AUDIO_TIER_CODEC.optionalFieldOf("audio_tier").forGetter(VideoClipEntry::audioTier),
				VIDEO_FILTER_CODEC.fieldOf("video_filter").forGetter(VideoClipEntry::videoFilter),
				AUDIO_FILTER_CODEC.fieldOf("audio_filter").forGetter(VideoClipEntry::audioFilter),
				Codec.FLOAT.fieldOf("brightness").forGetter(VideoClipEntry::brightness),
				Codec.FLOAT.fieldOf("contrast").forGetter(VideoClipEntry::contrast),
				Codec.FLOAT.fieldOf("saturation").forGetter(VideoClipEntry::saturation),
				Codec.LONG.fieldOf("created_at").forGetter(VideoClipEntry::createdAt)
		).apply(inst, VideoClipEntry::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, VideoClipEntry> STREAM_CODEC = StreamCodec.composite(
				UUIDUtil.STREAM_CODEC, VideoClipEntry::mediaId,
				ByteBufCodecs.STRING_UTF8, VideoClipEntry::title,
				ByteBufCodecs.STRING_UTF8, VideoClipEntry::author,
				ByteBufCodecs.VAR_LONG, VideoClipEntry::durationMs,
				VIDEO_TIER_STREAM_CODEC, VideoClipEntry::videoTier,
				ByteBufCodecs.optional(AUDIO_TIER_STREAM_CODEC), VideoClipEntry::audioTier,
				VIDEO_FILTER_STREAM_CODEC, VideoClipEntry::videoFilter,
				AUDIO_FILTER_STREAM_CODEC, VideoClipEntry::audioFilter,
				ByteBufCodecs.FLOAT, VideoClipEntry::brightness,
				ByteBufCodecs.FLOAT, VideoClipEntry::contrast,
				ByteBufCodecs.FLOAT, VideoClipEntry::saturation,
				ByteBufCodecs.VAR_LONG, VideoClipEntry::createdAt,
				VideoClipEntry::new
		);
	}

	/**
	 * Multi-video Flash Drive storage (20-minute TOTAL combined limit + drive/clip renaming + optimization settings).
	 */
	public record FlashDriveData(
			String driveName,
			List<VideoClipEntry> clips,
			int activeClipIndex,
			int previewMaxHeight,
			int previewMaxFps,
			int previewMaxAudioKbps,
			boolean previewForceMono
	) {
		public static final int MAX_CLIPS = 24;
		public static final long MAX_TOTAL_DURATION_MS = OpusAudioCodec.MAX_DURATION_MS;
		public static final FlashDriveData BLANK = new FlashDriveData("", List.of(), 0, 0, 0, 0, false);

		public static final Codec<FlashDriveData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
				Codec.STRING.optionalFieldOf("drive_name", "").forGetter(FlashDriveData::driveName),
				VideoClipEntry.CODEC.listOf().fieldOf("clips").forGetter(FlashDriveData::clips),
				Codec.INT.fieldOf("active_clip").forGetter(FlashDriveData::activeClipIndex),
				Codec.INT.optionalFieldOf("preview_max_height", 0).forGetter(FlashDriveData::previewMaxHeight),
				Codec.INT.optionalFieldOf("preview_max_fps", 0).forGetter(FlashDriveData::previewMaxFps),
				Codec.INT.optionalFieldOf("preview_max_audio_kbps", 0).forGetter(FlashDriveData::previewMaxAudioKbps),
				Codec.BOOL.optionalFieldOf("preview_force_mono", false).forGetter(FlashDriveData::previewForceMono)
		).apply(inst, FlashDriveData::new));

		public static final StreamCodec<RegistryFriendlyByteBuf, FlashDriveData> STREAM_CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, FlashDriveData::driveName,
				VideoClipEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), FlashDriveData::clips,
				ByteBufCodecs.VAR_INT, FlashDriveData::activeClipIndex,
				ByteBufCodecs.VAR_INT, FlashDriveData::previewMaxHeight,
				ByteBufCodecs.VAR_INT, FlashDriveData::previewMaxFps,
				ByteBufCodecs.VAR_INT, FlashDriveData::previewMaxAudioKbps,
				ByteBufCodecs.BOOL, FlashDriveData::previewForceMono,
				FlashDriveData::new
		);

		public boolean isBlank() {
			return clips == null || clips.isEmpty();
		}

		public int clipCount() {
			return clips == null ? 0 : clips.size();
		}

		public int safeIndex() {
			if (isBlank()) return 0;
			return Math.max(0, Math.min(clips.size() - 1, activeClipIndex));
		}

		public Optional<VideoClipEntry> activeClip() {
			if (isBlank()) return Optional.empty();
			return Optional.of(clips.get(safeIndex()));
		}

		public long totalDurationMs() {
			if (clips == null) return 0L;
			long sum = 0L;
			for (VideoClipEntry c : clips) {
				sum += Math.max(0L, c.durationMs());
			}
			return sum;
		}

		public long remainingDurationMs() {
			return Math.max(0L, MAX_TOTAL_DURATION_MS - totalDurationMs());
		}

		public Optional<UUID> mediaId() {
			return activeClip().map(VideoClipEntry::mediaId);
		}

		public String title() {
			return activeClip().map(VideoClipEntry::title).orElse("Empty Flash Drive");
		}

		public String author() {
			return activeClip().map(VideoClipEntry::author).orElse("");
		}

		public long durationMs() {
			return activeClip().map(VideoClipEntry::durationMs).orElse(0L);
		}

		public VideoQualityTier videoTier() {
			return activeClip().map(VideoClipEntry::videoTier).orElse(VideoQualityTier.COPPER);
		}

		public Optional<AudioQualityTier> audioTier() {
			return activeClip().flatMap(VideoClipEntry::audioTier);
		}

		public boolean hasAudio() {
			return audioTier().isPresent();
		}

		public VideoFilter videoFilter() {
			return activeClip().map(VideoClipEntry::videoFilter).orElse(VideoFilter.NONE);
		}

		public AudioFilter audioFilter() {
			return activeClip().map(VideoClipEntry::audioFilter).orElse(AudioFilter.NONE);
		}

		public float brightness() {
			return activeClip().map(VideoClipEntry::brightness).orElse(0.0f);
		}

		public float contrast() {
			return activeClip().map(VideoClipEntry::contrast).orElse(1.0f);
		}

		public float saturation() {
			return activeClip().map(VideoClipEntry::saturation).orElse(1.0f);
		}

		public FlashDriveData withAppendedClip(VideoClipEntry entry) {
			long rem = remainingDurationMs();
			if (rem <= 0L) {
				return this;
			}
			long clampedDur = Math.min(Math.max(0L, entry.durationMs()), rem);
			VideoClipEntry clampedEntry = clampedDur == entry.durationMs()
					? entry
					: new VideoClipEntry(entry.mediaId(), entry.title(), entry.author(), clampedDur,
					entry.videoTier(), entry.audioTier(), entry.videoFilter(), entry.audioFilter(),
					entry.brightness(), entry.contrast(), entry.saturation(), entry.createdAt());
			List<VideoClipEntry> updated = new ArrayList<>(clips != null ? clips : List.of());
			if (updated.size() >= MAX_CLIPS) {
				updated.remove(0);
			}
			updated.add(clampedEntry);
			return new FlashDriveData(
					driveName != null ? driveName : "",
					List.copyOf(updated),
					updated.size() - 1,
					previewMaxHeight,
					previewMaxFps,
					previewMaxAudioKbps,
					previewForceMono
			);
		}

		public FlashDriveData withUpdatedActiveClip(VideoClipEntry replacement) {
			if (isBlank()) return this;
			int idx = safeIndex();
			List<VideoClipEntry> updated = new ArrayList<>(clips);
			updated.set(idx, replacement);
			return new FlashDriveData(
					driveName != null ? driveName : "",
					List.copyOf(updated), idx, previewMaxHeight, previewMaxFps, previewMaxAudioKbps, previewForceMono
			);
		}

		public FlashDriveData withDeletedActiveClip() {
			if (isBlank()) return this;
			int idx = safeIndex();
			List<VideoClipEntry> updated = new ArrayList<>(clips);
			updated.remove(idx);
			int nextIdx = updated.isEmpty() ? 0 : Math.min(idx, updated.size() - 1);
			return new FlashDriveData(
					driveName != null ? driveName : "",
					List.copyOf(updated), nextIdx, previewMaxHeight, previewMaxFps, previewMaxAudioKbps, previewForceMono
			);
		}

		public FlashDriveData withActiveIndex(int index) {
			if (isBlank()) return this;
			return new FlashDriveData(
					driveName != null ? driveName : "",
					clips, Math.floorMod(index, clips.size()),
					previewMaxHeight, previewMaxFps, previewMaxAudioKbps, previewForceMono
			);
		}

		public FlashDriveData withRenamedDrive(String newName) {
			String safe = newName != null ? newName.trim() : "";
			if (safe.length() > 48) safe = safe.substring(0, 48);
			return new FlashDriveData(
					safe, clips != null ? clips : List.of(), safeIndex(),
					previewMaxHeight, previewMaxFps, previewMaxAudioKbps, previewForceMono
			);
		}

		public FlashDriveData withRenamedActiveClip(String newTitle) {
			if (isBlank()) return this;
			String safe = (newTitle == null || newTitle.isBlank()) ? "Untitled Clip" : newTitle.trim();
			if (safe.length() > 48) safe = safe.substring(0, 48);
			VideoClipEntry cur = clips.get(safeIndex());
			return withUpdatedActiveClip(new VideoClipEntry(
					cur.mediaId(), safe, cur.author(), cur.durationMs(), cur.videoTier(), cur.audioTier(),
					cur.videoFilter(), cur.audioFilter(), cur.brightness(), cur.contrast(), cur.saturation(), cur.createdAt()
			));
		}
	}

	// --- Registered DataComponentTypes ---

	public static final DataComponentType<AudioDiscData> AUDIO_DISC_DATA = register(
			"audio_disc_data", AudioDiscData.CODEC, AudioDiscData.STREAM_CODEC
	);
	public static final DataComponentType<MusicPlayerData> MUSIC_PLAYER_DATA = register(
			"music_player_data", MusicPlayerData.CODEC, MusicPlayerData.STREAM_CODEC
	);
	public static final DataComponentType<MusicPlaylistData> MUSIC_PLAYLIST_DATA = register(
			"music_playlist_data", MusicPlaylistData.CODEC, MusicPlaylistData.STREAM_CODEC
	);
	public static final DataComponentType<PhotoCameraData> PHOTO_CAMERA_DATA = register(
			"photo_camera_data", PhotoCameraData.CODEC, PhotoCameraData.STREAM_CODEC
	);
	public static final DataComponentType<PrintedPhotoData> PRINTED_PHOTO_DATA = register(
			"printed_photo_data", PrintedPhotoData.CODEC, PrintedPhotoData.STREAM_CODEC
	);
	public static final DataComponentType<VideoCameraData> VIDEO_CAMERA_DATA = register(
			"video_camera_data", VideoCameraData.CODEC, VideoCameraData.STREAM_CODEC
	);
	public static final DataComponentType<FlashDriveData> FLASH_DRIVE_DATA = register(
			"flash_drive_data", FlashDriveData.CODEC, FlashDriveData.STREAM_CODEC
	);
	public static final DataComponentType<Boolean> BODYCAM_ATTACHED = register(
			"bodycam_attached", Codec.BOOL, ByteBufCodecs.BOOL
	);
	public static final DataComponentType<DeviceLinkData> DEVICE_LINK_DATA = register(
			"device_link_data", DeviceLinkData.CODEC, DeviceLinkData.STREAM_CODEC
	);

	private static <T> DataComponentType<T> register(
			String name,
			Codec<T> codec,
			StreamCodec<? super RegistryFriendlyByteBuf, T> streamCodec
	) {
		return Registry.register(
				BuiltInRegistries.DATA_COMPONENT_TYPE,
				MediaCraftMod.id(name),
				DataComponentType.<T>builder().persistent(codec).networkSynchronized(streamCodec).build()
		);
	}

	public static void initialize() {
		// Triggers static initialization
	}
}
