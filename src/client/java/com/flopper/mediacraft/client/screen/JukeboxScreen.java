package com.flopper.mediacraft.client.screen;

import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.MediaCraftJukeboxExt;
import com.flopper.mediacraft.core.ModDataComponents.AudioDiscData;
import com.flopper.mediacraft.item.CustomMusicDiscItem;
import com.flopper.mediacraft.network.ModNetworking.JukeboxActionC2SPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;

/**
 * Jukebox control screen opened via Shift+Right-Click when a disc is inserted:
 * - Toggle Loop ON/OFF (works for both Vanilla Music Discs and Custom Audio Disks)
 * - Switch active track on multi-track Custom Audio Disks
 * - Start/Stop live Jukebox recording (requires Audio Upgrade Module in inventory)
 * - Eject inserted disc
 */
public class JukeboxScreen extends Screen {
	private final BlockPos jukeboxPos;
	private String statusMessage = "";

	public JukeboxScreen(BlockPos jukeboxPos) {
		super(Component.literal("Jukebox Controls"));
		this.jukeboxPos = jukeboxPos;
	}

	private JukeboxBlockEntity getJukebox() {
		if (minecraft != null && minecraft.level != null
				&& minecraft.level.getBlockEntity(jukeboxPos) instanceof JukeboxBlockEntity jbe) {
			return jbe;
		}
		return null;
	}

	@Override
	protected void init() {
		clearWidgets();
		JukeboxBlockEntity jbe = getJukebox();
		boolean looping = (jbe instanceof MediaCraftJukeboxExt ext) && ext.mediacraft$isLooping();
		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 80);

		this.addRenderableWidget(Button.builder(
				Component.literal("Loop: " + (looping ? "ON" : "OFF")),
				b -> {
					ClientPlayNetworking.send(new JukeboxActionC2SPayload(
							jukeboxPos, JukeboxActionC2SPayload.ACTION_TOGGLE_LOOP, 0
					));
					boolean cur = (getJukebox() instanceof MediaCraftJukeboxExt ext) && ext.mediacraft$isLooping();
					b.setMessage(Component.literal("Loop: " + (!cur ? "ON" : "OFF")));
					statusMessage = !cur ? "Jukebox Loop enabled." : "Jukebox Loop disabled.";
				}
		).bounds(cx - 120, top + 46, 240, 20).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("< Prev Track"),
				b -> switchTrack(-1)
		).bounds(cx - 120, top + 72, 116, 20).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Next Track >"),
				b -> switchTrack(1)
		).bounds(cx + 4, top + 72, 116, 20).build());

		boolean recNow = SoftwareAudioMixer.getInstance().isRecording();
		this.addRenderableWidget(Button.builder(
				Component.literal(recNow ? "Stop Recording" : "Record onto Disk"),
				b -> {
					ClientPlayNetworking.send(new JukeboxActionC2SPayload(
							jukeboxPos, JukeboxActionC2SPayload.ACTION_TOGGLE_RECORD, 0
					));
					onClose();
				}
		).bounds(cx - 120, top + 98, 116, 20).build());

		this.addRenderableWidget(Button.builder(
				Component.literal("Eject Disc"),
				b -> {
					ClientPlayNetworking.send(new JukeboxActionC2SPayload(
							jukeboxPos, JukeboxActionC2SPayload.ACTION_EJECT, 0
					));
					onClose();
				}
		).bounds(cx + 4, top + 98, 116, 20).build());

		this.addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
				.bounds(cx - 50, top + 126, 100, 20).build());
	}

	private void switchTrack(int delta) {
		JukeboxBlockEntity jbe = getJukebox();
		if (jbe == null || !(jbe.getTheItem().getItem() instanceof CustomMusicDiscItem)) {
			statusMessage = "Insert a Custom Audio Disk to switch tracks.";
			return;
		}
		AudioDiscData data = CustomMusicDiscItem.getData(jbe.getTheItem());
		if (data.trackCount() <= 1) {
			statusMessage = "Disk has " + data.trackCount() + " track(s).";
			return;
		}
		int nextIdx = Math.floorMod(data.safeIndex() + delta, data.trackCount());
		ClientPlayNetworking.send(new JukeboxActionC2SPayload(
				jukeboxPos, JukeboxActionC2SPayload.ACTION_SELECT_TRACK, nextIdx
		));
		statusMessage = "Selected Track " + (nextIdx + 1) + "/" + data.trackCount();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = Math.max(20, this.height / 2 - 80);
		gui.fill(cx - 140, top - 10, cx + 140, top + 170, 0xEE14161D);
		super.extractRenderState(gui, mouseX, mouseY, partialTick);

		gui.centeredText(this.font, "Jukebox Controls", cx, top - 2, 0xFFFFFFFF);
		JukeboxBlockEntity jbe = getJukebox();
		if (jbe != null && !jbe.getTheItem().isEmpty()) {
			ItemStack disc = jbe.getTheItem();
			String label = disc.getHoverName().getString();
			if (disc.getItem() instanceof CustomMusicDiscItem) {
				AudioDiscData data = CustomMusicDiscItem.getData(disc);
				label = (data.isBlank() ? "Empty Custom Disk" : data.title())
						+ " [" + data.trackCount() + "t | "
						+ MediaCraftClientHooks.get().formatDuration(data.totalDurationMs()) + "/20:00]";
			}
			gui.centeredText(this.font, label, cx, top + 20, 0xFFFFDD66);
		} else {
			gui.centeredText(this.font, "Empty Jukebox", cx, top + 20, 0xFFAAAAAA);
		}

		if (!statusMessage.isEmpty()) {
			gui.centeredText(this.font, statusMessage, cx, top + 154, 0xFFAAFFAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
