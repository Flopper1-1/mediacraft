package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.MediaCraftMod;
import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.media.ClientMediaCache;
import com.flopper.mediacraft.client.network.ClientNetworkDirectory;
import com.flopper.mediacraft.core.AudioFilter;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlayerData;
import com.flopper.mediacraft.core.ModDataComponents.MusicPlaylistData;
import com.flopper.mediacraft.core.ModDataComponents.PlaylistEntry;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.PortableMusicPlayerItem;
import com.flopper.mediacraft.media.AudioFileImporter;
import com.flopper.mediacraft.media.MediaStorageManager;
import com.flopper.mediacraft.network.ModNetworking;
import com.flopper.mediacraft.network.ModNetworking.MusicPlayerActionC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/**
 * Portable Music Player UI:
 * - Tab 1 (Player & Disk): play, loop (without resetting track), multi-track switching, rename disk & track,
 *   Module Picker & Server Picker with live status updates, 20:00 total disk capacity live record & file import.
 * - Tab 2 (Playlist): unlimited track collection gathered from any custom or vanilla audio disks.
 */
public class PortableMusicPlayerScreen extends Screen implements LiveRefreshableScreen {
	private final InteractionHand hand;
	private boolean playlistTab = false;
	private int playlistPage = 0;

	private EditBox diskNameBox;
	private EditBox titleBox;
	private EditBox importPathBox;
	private String savedDiskName = null;
	private String savedTitle = null;
	private String savedImportPath = null;
	private AudioFilter selectedFilter = AudioFilter.NONE;
	private String statusMessage = "";
	private boolean statusError = false;
	private long lastSnapshotVersion = -1L;

	public PortableMusicPlayerScreen(InteractionHand hand) {
		super(Component.literal("Portable Music Player"));
		this.hand = hand;
	}

	private ItemStack getDevice() {
		if (minecraft == null || minecraft.player == null) return ItemStack.EMPTY;
		return minecraft.player.getItemInHand(hand);
	}

	@Override
	protected void init() {
		if (this.diskNameBox != null) this.savedDiskName = this.diskNameBox.getValue();
		if (this.titleBox != null) this.savedTitle = this.titleBox.getValue();
		if (this.importPathBox != null) this.savedImportPath = this.importPathBox.getValue();
		clearWidgets();
		this.lastSnapshotVersion = ClientNetworkDirectory.getSnapshotVersion();
		int cx = this.width / 2;
		int top = Math.max(10, this.height / 2 - 125);

		ItemStack device = getDevice();
		MusicPlayerData data = PortableMusicPlayerItem.getData(device);
		MusicPlaylistData playlist = PortableMusicPlayerItem.getPlaylist(device);

		this.addRenderableWidget(Button.builder(
				Component.literal(playlistTab ? "Tab: Playlist (" + playlist.size() + ")" : "Tab: Player & Disk"),
				b -> {
					playlistTab = !playlistTab;
					init();
				}
		).bounds(cx - 190, top + 2, 136, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Mode: " + (playlist.playlistMode() ? "Playlist" : "Single Disk")),
				b -> {
					boolean nextMode = !PortableMusicPlayerItem.getPlaylist(getDevice()).playlistMode();
					sendAction(MusicPlayerActionC2SPayload.ACTION_SET_PLAYLIST_MODE, 0, nextMode, data.looping(), data.volume(), "");
					b.setMessage(Component.literal("Mode: " + (nextMode ? "Playlist" : "Single Disk")));
					statusMessage = nextMode ? "Playing from Unlimited Playlist." : "Playing from inserted Disc.";
				}
		).bounds(cx - 50, top + 2, 150, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
				.bounds(cx + 104, top + 2, 86, 18).build());

		if (!playlistTab) {
			initPlayerTab(cx, top, device, data);
		} else {
			initPlaylistTab(cx, top, data, playlist);
		}
	}

	private void initPlayerTab(int cx, int top, ItemStack device, MusicPlayerData data) {
		Optional<AudioQualityTier> writerTier = PortableMusicPlayerItem.getWriterTier(device);
		if (writerTier.isEmpty() || !writerTier.get().canUseAudioFilter(selectedFilter)) {
			selectedFilter = AudioFilter.NONE;
		}
		ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
		AudioDiscData discData = (disc.getItem() instanceof CustomMusicDiscItem)
				? CustomMusicDiscItem.getData(disc)
				: AudioDiscData.BLANK;

		this.addRenderableWidget(Button.builder(Component.literal("Insert/Eject Disc"), b -> cycleDiscSlot())
				.bounds(cx - 190, top + 36, 184, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Pick Writer Module"), b -> openWriterModulePicker())
				.bounds(cx + 6, top + 36, 184, 18).build());

		// Play / Pause / Loop / Volume / Multi-track
		this.addRenderableWidget(Button.builder(
				Component.literal(data.playing() ? "Pause" : "Play"),
				b -> {
					MusicPlayerData cur = PortableMusicPlayerItem.getData(getDevice());
					boolean next = !cur.playing();
					sendAction(MusicPlayerActionC2SPayload.ACTION_SET_PLAY, -1, next, cur.looping(), cur.volume(), "");
					b.setMessage(Component.literal(next ? "Pause" : "Play"));
				}
		).bounds(cx - 190, top + 58, 56, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Loop: " + (data.looping() ? "ON" : "OFF")),
				b -> {
					MusicPlayerData cur = PortableMusicPlayerItem.getData(getDevice());
					boolean nextLoop = !cur.looping();
					sendAction(MusicPlayerActionC2SPayload.ACTION_SET_OPTIONS, -1, cur.playing(), nextLoop, cur.volume(), "");
					b.setMessage(Component.literal("Loop: " + (nextLoop ? "ON" : "OFF")));
				}
		).bounds(cx - 130, top + 58, 66, 18).build());

		this.addRenderableWidget(new AbstractSliderButton(
				cx - 60, top + 58, 114, 18,
				Component.literal("Vol: " + Math.round(data.volume() * 100) + "%"),
				Math.min(1.0, data.volume() / 1.5)
		) {
			@Override
			protected void updateMessage() {
				setMessage(Component.literal("Vol: " + Math.round(this.value * 150) + "%"));
			}

			@Override
			protected void applyValue() {
				MusicPlayerData cur = PortableMusicPlayerItem.getData(getDevice());
				sendAction(MusicPlayerActionC2SPayload.ACTION_SET_OPTIONS, -1,
						cur.playing(), cur.looping(), (float) (this.value * 1.5), "");
			}
		});

		this.addRenderableWidget(Button.builder(Component.literal("<"), b -> selectTrackOffset(-1))
				.bounds(cx + 58, top + 58, 18, 18).build());
		this.addRenderableWidget(Button.builder(Component.literal(">"), b -> selectTrackOffset(1))
				.bounds(cx + 78, top + 58, 18, 18).build());
		this.addRenderableWidget(Button.builder(
				Component.literal("Trk " + (discData.isBlank() ? "0/0" : (discData.safeIndex() + 1) + "/" + discData.trackCount())),
				b -> selectTrackOffset(1)
		).bounds(cx + 98, top + 58, 56, 18).build());
		this.addRenderableWidget(Button.builder(Component.literal("Del"), b -> {
			sendAction(MusicPlayerActionC2SPayload.ACTION_DELETE_TRACK, 0, false, false, 1f, "");
			statusMessage = "Deleted active track from Custom Disk.";
		}).bounds(cx + 156, top + 58, 34, 18).build());

		// Rename Disk & Collect to Playlist row
		this.diskNameBox = new EditBox(this.font, cx - 190, top + 82, 140, 18, Component.literal("Disk Name"));
		this.diskNameBox.setMaxLength(48);
		this.diskNameBox.setValue(savedDiskName != null ? savedDiskName : (discData.diskName() != null ? discData.diskName() : ""));
		this.diskNameBox.setHint(Component.literal("Disk name..."));
		this.addRenderableWidget(this.diskNameBox);

		this.addRenderableWidget(Button.builder(Component.literal("Rename Disk"), b -> {
			if (!(PortableMusicPlayerItem.getInsertedDisc(getDevice()).getItem() instanceof CustomMusicDiscItem)) {
				statusMessage = "Insert a Custom Audio Disk to rename!";
				return;
			}
			sendAction(MusicPlayerActionC2SPayload.ACTION_RENAME_DISK, 0, false, false, 1f, diskNameBox.getValue());
			statusMessage = "Renamed disk!";
		}).bounds(cx - 46, top + 82, 82, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("+ Playlist"), b -> {
			sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_ADD_TRACK, 0, false, false, 1f, "");
			statusMessage = "Added inserted track to Playlist!";
		}).bounds(cx + 40, top + 82, 72, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("+ All Disks"), b -> {
			sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_ADD_ALL, 0, false, false, 1f, "");
			statusMessage = "Collected all audio tracks from your disks!";
		}).bounds(cx + 114, top + 82, 76, 18).build());

		// Track title & Rename Track + Audio Filter
		this.titleBox = new EditBox(this.font, cx - 190, top + 104, 140, 18, Component.literal("Track Title"));
		this.titleBox.setMaxLength(48);
		this.titleBox.setValue(savedTitle != null ? savedTitle : (!discData.isBlank() ? discData.title() : "Custom Recording"));
		this.addRenderableWidget(this.titleBox);

		this.addRenderableWidget(Button.builder(Component.literal("Rename Trk"), b -> {
			ItemStack d = PortableMusicPlayerItem.getInsertedDisc(getDevice());
			if (!(d.getItem() instanceof CustomMusicDiscItem) || CustomMusicDiscItem.getData(d).isBlank()) {
				statusMessage = "No track selected on Custom Disk!";
				return;
			}
			sendAction(MusicPlayerActionC2SPayload.ACTION_RENAME_TRACK, 0, false, false, 1f, titleBox.getValue());
			statusMessage = "Renamed track!";
		}).bounds(cx - 46, top + 104, 82, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Filter: " + selectedFilter.getDisplayName()),
				b -> {
					Optional<AudioQualityTier> tierOpt = PortableMusicPlayerItem.getWriterTier(getDevice());
					if (tierOpt.isEmpty() || tierOpt.get().getFilterTier() == 0) {
						statusMessage = "Insert Diamond or Netherite Audio Module to unlock filters!";
						return;
					}
					AudioQualityTier tier = tierOpt.get();
					AudioFilter[] all = AudioFilter.values();
					int idx = selectedFilter.ordinal();
					for (int step = 1; step <= all.length; step++) {
						AudioFilter cand = all[(idx + step) % all.length];
						if (tier.canUseAudioFilter(cand)) {
							selectedFilter = cand;
							break;
						}
					}
					b.setMessage(Component.literal("Filter: " + selectedFilter.getDisplayName()));
				}
		).bounds(cx + 40, top + 104, 150, 18).build());

		// Live Record Button
		SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
		this.addRenderableWidget(Button.builder(
				Component.literal(mixer.isPortableDiskRecording()
						? "Stop & Save Track to Disk"
						: "Record New Track onto Disk (20:00 disk cap)"),
				b -> toggleLiveRecording(b)
		).bounds(cx - 190, top + 130, 380, 18).build());

		// Audio File Import (.wav, .ogg, .mp3) + Server Link row
		this.importPathBox = new EditBox(this.font, cx - 190, top + 164, 232, 18, Component.literal("Audio File Path"));
		this.importPathBox.setMaxLength(512);
		if (savedImportPath != null) {
			this.importPathBox.setValue(savedImportPath);
		}
		this.importPathBox.setHint(Component.literal("Path to .wav, .ogg, or .mp3..."));
		this.addRenderableWidget(this.importPathBox);

		this.addRenderableWidget(Button.builder(Component.literal("Browse"), b -> openFileDialog())
				.bounds(cx + 46, top + 164, 58, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Burn Track"), b -> importAudioToDisk())
				.bounds(cx + 108, top + 164, 82, 18).build());

		DeviceLinkData link = DeviceSlotHelper.readLinkData(device);
		BlockPos origin = (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO;
		this.addRenderableWidget(Button.builder(
				Component.literal(ServerLinkUiHelper.describeServer(link.linkedServerId(), link.deviceId(), origin, ServerLinkUiHelper.currentDimId()) + " [Pick Server]"),
				b -> openServerPicker()
		).bounds(cx - 190, top + 188, 380, 18).build());
	}

	private void openWriterModulePicker() {
		if (minecraft == null) return;
		minecraft.gui.setScreen(new ModulePickerScreen(
				this,
				"Music Player",
				ModulePickerScreen.ModuleKind.AUDIO,
				() -> PortableMusicPlayerItem.getWriterModuleStack(getDevice()),
				() -> PortableMusicPlayerItem.getWriterTier(getDevice())
						.map(t -> "Effective Writer: " + t.getDisplayName() + " (" + t.formatSpec() + ")")
						.orElse("Effective Writer: NONE"),
				null,
				() -> DeviceSlotHelper.readLinkData(getDevice()).moduleSourceMode(),
				mode -> sendAction(MusicPlayerActionC2SPayload.ACTION_SET_MODULE_SOURCE, mode, false, false, 1f, ""),
				slot -> sendAction(MusicPlayerActionC2SPayload.ACTION_SWAP_MODULE, slot, false, false, 1f, "")
		));
	}

	private void openServerPicker() {
		if (minecraft == null) return;
		minecraft.gui.setScreen(new ServerPickerScreen(
				this,
				"Portable Music Player",
				hand.ordinal(),
				Optional.empty(),
				() -> DeviceSlotHelper.readLinkData(getDevice()).linkedServerId(),
				() -> DeviceSlotHelper.readLinkData(getDevice()).deviceId(),
				() -> (minecraft != null && minecraft.player != null) ? minecraft.player.blockPosition() : BlockPos.ZERO
		));
	}

	@Override
	public void tick() {
		super.tick();
		if (ClientNetworkDirectory.getSnapshotVersion() != lastSnapshotVersion) {
			init();
		}
	}

	@Override
	public void onLiveNetworkUpdate(@Nullable Boolean actionOk, @Nullable String feedbackMessage) {
		if (feedbackMessage != null && !feedbackMessage.isBlank()) {
			this.statusMessage = feedbackMessage;
			this.statusError = Boolean.FALSE.equals(actionOk);
		}
		init();
	}

	private void initPlaylistTab(int cx, int top, MusicPlayerData data, MusicPlaylistData playlist) {
		this.addRenderableWidget(Button.builder(Component.literal("Prev"), b ->
						sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_PREV, 0, true, data.looping(), data.volume(), ""))
				.bounds(cx - 190, top + 28, 46, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal(data.playing() ? "Pause" : "Play"),
				b -> {
					boolean next = !PortableMusicPlayerItem.getData(getDevice()).playing();
					sendAction(MusicPlayerActionC2SPayload.ACTION_SET_PLAY, 0, next, data.looping(), data.volume(), "");
					b.setMessage(Component.literal(next ? "Pause" : "Play"));
				}
		).bounds(cx - 140, top + 28, 54, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Next"), b ->
						sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_NEXT, 0, true, data.looping(), data.volume(), ""))
				.bounds(cx - 82, top + 28, 46, 18).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Loop: " + (data.looping() ? "ON" : "OFF")),
				b -> {
					MusicPlayerData cur = PortableMusicPlayerItem.getData(getDevice());
					boolean nextLoop = !cur.looping();
					sendAction(MusicPlayerActionC2SPayload.ACTION_SET_OPTIONS, -1, cur.playing(), nextLoop, cur.volume(), "");
					b.setMessage(Component.literal("Loop: " + (nextLoop ? "ON" : "OFF")));
				}
		).bounds(cx - 32, top + 28, 66, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("+ All Disks"), b -> {
			sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_ADD_ALL, 0, false, false, 1f, "");
			statusMessage = "Collected all disk tracks!";
		}).bounds(cx + 38, top + 28, 86, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
			sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_CLEAR, 0, false, false, 1f, "");
			playlistPage = 0;
			statusMessage = "Cleared playlist.";
		}).bounds(cx + 128, top + 28, 62, 18).build());

		int perPage = 6;
		int total = playlist.size();
		int maxPage = Math.max(0, (total - 1) / perPage);
		playlistPage = Math.max(0, Math.min(maxPage, playlistPage));
		int start = playlistPage * perPage;

		for (int row = 0; row < perPage; row++) {
			int idx = start + row;
			if (idx >= total) break;
			PlaylistEntry e = playlist.entries().get(idx);
			int ry = top + 54 + row * 22;
			boolean isCurrent = (idx == playlist.safeIndex());
			String prefix = isCurrent ? ">> " : ((idx + 1) + ". ");
			String dur = MediaCraftClientHooks.get().formatDuration(e.durationMs());
			String title = prefix + e.title() + " (" + dur + ")";
			if (title.length() > 42) {
				title = title.substring(0, 39) + "...";
			}
			final int entryIdx = idx;
			this.addRenderableWidget(Button.builder(Component.literal(title), b -> {
				sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_SELECT, entryIdx, true, data.looping(), data.volume(), "");
				statusMessage = "Playing: " + e.title();
			}).bounds(cx - 190, ry, 344, 19).build());

			this.addRenderableWidget(Button.builder(Component.literal("X"), b -> {
				sendAction(MusicPlayerActionC2SPayload.ACTION_PLAYLIST_REMOVE, entryIdx, false, false, 1f, "");
				init();
			}).bounds(cx + 158, ry, 32, 19).build());
		}

		this.addRenderableWidget(Button.builder(Component.literal("< Prev Page"), b -> {
			playlistPage = Math.max(0, playlistPage - 1);
			init();
		}).bounds(cx - 190, top + 194, 96, 18).build());

		this.addRenderableWidget(Button.builder(Component.literal("Next Page >"), b -> {
			playlistPage = Math.min(maxPage, playlistPage + 1);
			init();
		}).bounds(cx + 94, top + 194, 96, 18).build());
	}

	private void sendAction(byte action, int invSlot, boolean playing, boolean looping, float volume, String text) {
		ClientPlayNetworking.send(new MusicPlayerActionC2SPayload(
				hand.ordinal(), action, invSlot, playing, looping, volume, text != null ? text : ""
		));
	}

	private void selectTrackOffset(int delta) {
		ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(getDevice());
		if (!(disc.getItem() instanceof CustomMusicDiscItem)) {
			statusMessage = "Insert a Custom Audio Disk to switch tracks.";
			return;
		}
		AudioDiscData data = CustomMusicDiscItem.getData(disc);
		if (data.trackCount() <= 1) {
			statusMessage = data.isBlank() ? "Disk has no tracks." : "Only 1 track on this disk.";
			return;
		}
		int nextIdx = Math.floorMod(data.safeIndex() + delta, data.trackCount());
		sendAction(MusicPlayerActionC2SPayload.ACTION_SELECT_TRACK, nextIdx, false, false, 1f, "");
		statusMessage = "Selected track " + (nextIdx + 1) + "/" + data.trackCount();
	}

	private void cycleDiscSlot() {
		if (minecraft == null || minecraft.player == null) return;
		ItemStack device = getDevice();
		ItemStack current = PortableMusicPlayerItem.getInsertedDisc(device);
		if (!current.isEmpty()) {
			sendAction(MusicPlayerActionC2SPayload.ACTION_SWAP_DISC, -1, false, false, 1f, "");
			statusMessage = "Ejected disc.";
			return;
		}
		Inventory inv = minecraft.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (PortableMusicPlayerItem.isPlayableDisc(s)) {
				sendAction(MusicPlayerActionC2SPayload.ACTION_SWAP_DISC, i, false, false, 1f, "");
				statusMessage = "Inserted " + s.getHoverName().getString();
				return;
			}
		}
		statusMessage = "No music disc or Custom Disk in inventory!";
	}

	private void toggleLiveRecording(Button button) {
		SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
		if (mixer.isPortableDiskRecording()) {
			button.setMessage(Component.literal("Record New Track onto Disk (20:00 disk cap)"));
			finishDiskRecording();
			return;
		}
		ItemStack device = getDevice();
		Optional<AudioQualityTier> tierOpt = PortableMusicPlayerItem.getWriterTier(device);
		if (tierOpt.isEmpty()) {
			statusMessage = "Insert an Audio Upgrade Module first!";
			return;
		}
		ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
		if (!(disc.getItem() instanceof CustomMusicDiscItem)) {
			statusMessage = "Insert a Custom Audio Disk first!";
			return;
		}
		AudioDiscData discData = CustomMusicDiscItem.getData(disc);
		long remainingMs = discData.remainingDurationMs();
		if (remainingMs <= 0L) {
			statusMessage = "Custom Disk is full (20:00 total)! Delete a track or use another disk.";
			return;
		}

		AudioQualityTier tier = tierOpt.get();
		UUID mediaId = UUID.randomUUID();
		String title = titleBox.getValue();
		AudioFilter filter = selectedFilter;
		int handOrd = hand.ordinal();
		mixer.startDiskRecording(mediaId, title, tier, filter, handOrd, false, null, remainingMs, (finishedId, dur) ->
				uploadAndFinalizeDisk(finishedId, dur, title, tier, filter, handOrd));
		button.setMessage(Component.literal("Stop & Save Track to Disk"));
		statusMessage = "Recording at " + tier.formatSpec() + " (Space left: "
				+ MediaCraftClientHooks.get().formatDuration(remainingMs) + ")";
	}

	private void finishDiskRecording() {
		SoftwareAudioMixer.DiskRecordingResult res =
				SoftwareAudioMixer.getInstance().stopDiskRecordingWithMetadata(ClientMediaCache.getCacheRoot());
		if (res != null) {
			uploadAndFinalizeDisk(res.mediaId(), res.durationMs(), res.title(), res.tier(), res.filter(), res.handOrdinal());
		} else {
			statusMessage = "Recording stopped (no audio captured).";
		}
	}

	private void uploadAndFinalizeDisk(
			UUID mediaId, long durationMs, String title, AudioQualityTier tier, AudioFilter filter, int handOrd
	) {
		Path file = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_AUDIO, mediaId);
		ClientMediaCache.uploadFile(MediaStorageManager.TYPE_AUDIO, mediaId, file);
		ClientPlayNetworking.send(new ModNetworking.FinalizeDiskC2SPayload(
				false, net.minecraft.core.BlockPos.ZERO, handOrd,
				mediaId, title, durationMs, tier, filter
		));
		statusMessage = "Saved track (" + MediaCraftClientHooks.get().formatDuration(durationMs) + " at " + tier.formatSpec() + ")!";
	}

	private void openFileDialog() {
		Thread t = new Thread(() -> {
			try {
				Frame dummy = new Frame();
				FileDialog fd = new FileDialog(dummy, "Select Audio (.wav, .ogg, .mp3)", FileDialog.LOAD);
				fd.setFile("*.wav;*.ogg;*.mp3");
				fd.setVisible(true);
				String file = fd.getFile();
				String dir = fd.getDirectory();
				dummy.dispose();
				if (file != null && dir != null && minecraft != null) {
					String full = Path.of(dir, file).toString();
					minecraft.execute(() -> {
						importPathBox.setValue(full);
						int dot = file.lastIndexOf('.');
						titleBox.setValue(dot > 0 ? file.substring(0, dot) : file);
					});
				}
			} catch (Throwable ignored) {
				if (minecraft != null) {
					minecraft.execute(() -> statusMessage = "Type/paste the file path directly into the box.");
				}
			}
		}, "MediaCraft-FileDialog");
		t.setDaemon(true);
		t.start();
	}

	private void importAudioToDisk() {
		ItemStack device = getDevice();
		Optional<AudioQualityTier> tierOpt = PortableMusicPlayerItem.getWriterTier(device);
		if (tierOpt.isEmpty()) {
			statusMessage = "Insert an Audio Upgrade Module first!";
			return;
		}
		ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
		if (!(disc.getItem() instanceof CustomMusicDiscItem)) {
			statusMessage = "Insert a Custom Audio Disk to burn tracks!";
			return;
		}
		AudioDiscData discData = CustomMusicDiscItem.getData(disc);
		long remainingMs = discData.remainingDurationMs();
		if (remainingMs <= 0L) {
			statusMessage = "Custom Disk is full (20:00 total)! Delete a track or use another disk.";
			return;
		}
		String rawPath = importPathBox.getValue().trim().replace("\"", "");
		if (rawPath.isEmpty()) {
			statusMessage = "Enter or browse a .wav, .ogg, or .mp3 file path.";
			return;
		}
		Path src = Path.of(rawPath);
		if (!Files.isRegularFile(src)) {
			statusMessage = "File not found: " + rawPath;
			return;
		}
		AudioQualityTier tier = tierOpt.get();
		AudioFilter filter = tier.canUseAudioFilter(selectedFilter) ? selectedFilter : AudioFilter.NONE;
		String title = titleBox.getValue();
		UUID mediaId = UUID.randomUUID();
		statusMessage = "Encoding track at " + tier.formatSpec() + "...";

		Thread importer = new Thread(() -> {
			try {
				Path out = ClientMediaCache.getMediaPath(MediaStorageManager.TYPE_AUDIO, mediaId);
				long durMs = AudioFileImporter.importToMca(src, out, tier, filter, remainingMs);
				Minecraft.getInstance().execute(() -> uploadAndFinalizeDisk(mediaId, durMs, title, tier, filter, hand.ordinal()));
			} catch (Exception e) {
				MediaCraftMod.LOGGER.error("Audio import failed", e);
				Minecraft.getInstance().execute(() -> statusMessage = "Import error: " + e.getMessage());
			}
		}, "MediaCraft-AudioImport");
		importer.setDaemon(true);
		importer.start();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(10, this.height / 2 - 125);
		gui.fill(cx - 200, top - 8, cx + 200, top + 225, 0xEE181A22);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		if (playlistTab) {
			MusicPlaylistData pl = PortableMusicPlayerItem.getPlaylist(getDevice());
			String tot = MediaCraftClientHooks.get().formatDuration(pl.totalDurationMs());
			gui.centeredText(this.font,
					"Unlimited Playlist: " + pl.size() + " tracks (Total " + tot + " — Collects from Audio Disks)",
					cx, top + 186, 0xFFE0B0FF);
			if (!statusMessage.isEmpty()) {
				gui.centeredText(this.font, statusMessage, cx, top + 214, 0xFFAAFFAA);
			}
			return;
		}

		ItemStack device = getDevice();
		ItemStack disc = PortableMusicPlayerItem.getInsertedDisc(device);
		Optional<AudioQualityTier> writerTier = PortableMusicPlayerItem.getWriterTier(device);

		String discText;
		if (disc.isEmpty()) {
			discText = "Disc: [Empty]";
		} else if (disc.getItem() instanceof CustomMusicDiscItem) {
			AudioDiscData d = CustomMusicDiscItem.getData(disc);
			discText = "Disk (" + d.trackCount() + "t): "
					+ MediaCraftClientHooks.get().formatDuration(d.totalDurationMs()) + "/20:00";
		} else {
			discText = "Disc: " + disc.getHoverName().getString();
		}
		gui.text(this.font, discText, cx - 190, top + 24, 0xFFFFDD66);
		String via = PortableMusicPlayerItem.getLocalWriterTier(device).isEmpty() && writerTier.isPresent() ? " [Srv]" : "";
		String modText = writerTier.isPresent()
				? "Writer: " + writerTier.get().getDisplayName() + " (" + writerTier.get().formatSpec() + ")" + via
				: "Writer: NONE (Insert Audio Module!)";
		gui.text(this.font, modText, cx + 6, top + 24, writerTier.isPresent() ? 0xFF66EEFF : 0xFFFF6666);

		SoftwareAudioMixer mixer = SoftwareAudioMixer.getInstance();
		if (mixer.isRecording()) {
			String rec = "REC " + MediaCraftClientHooks.get().formatDuration(mixer.getElapsedMs());
			gui.text(this.font, rec, cx - 190, top + 152, 0xFFFF5555);
			int vuW = Math.round(mixer.getVuLevel() * 140);
			gui.fill(cx - 60, top + 153, cx + 80, top + 159, 0xFF222222);
			gui.fill(cx - 60, top + 153, cx - 60 + vuW, top + 159, 0xFF55FF55);
		}
		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 211, statusError ? 0xFFFF6666 : 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
