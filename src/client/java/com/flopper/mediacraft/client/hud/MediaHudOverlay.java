package com.flopper.mediacraft.client.hud;

import com.flopper.mediacraft.client.audio.SoftwareAudioMixer;
import com.flopper.mediacraft.client.capture.ShaderFramebufferCapture;
import com.flopper.mediacraft.core.AudioQualityTier;
import com.flopper.mediacraft.core.InternetQualityTier;
import com.flopper.mediacraft.core.MediaCraftClientHooks;
import com.flopper.mediacraft.core.ModDataComponents.DeviceLinkData;
import com.flopper.mediacraft.core.VideoQualityTier;
import com.flopper.mediacraft.item.DeviceSlotHelper;
import com.flopper.mediacraft.item.PhotoCameraItem;
import com.flopper.mediacraft.item.VideoCameraItem;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * Viewfinder HUD overlay when holding Photo Camera or Video Camera, plus live REC indicator
 * (including dark-lens warning when Video Camera is put away without a Bodycam trim).
 */
public class MediaHudOverlay implements HudElement {
	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.gui.screen() != null) {
			return;
		}
		int w = gui.guiWidth();
		int h = gui.guiHeight();
		Font font = mc.font;

		ShaderFramebufferCapture videoCap = ShaderFramebufferCapture.getInstance();
		SoftwareAudioMixer audioMixer = SoftwareAudioMixer.getInstance();

		if (videoCap.isVideoRecording()) {
			long elapsed = videoCap.getVideoElapsedMs();
			VideoQualityTier vt = videoCap.getActiveVideoTier();
			AudioQualityTier at = videoCap.getActiveVideoAudioTier();
			boolean blink = ((System.currentTimeMillis() / 500L) % 2) == 0;
			String modeTag = videoCap.isLastFrameDark()
					? " [DARK LENS — HOLD CAM OR WEAR BODYCAM]"
					: (videoCap.isLastFrameBodycam() ? " [BODYCAM]" : "");
			String recText = (blink ? "● REC " : "  REC ") + MediaCraftClientHooks.get().formatDuration(elapsed)
					+ " | " + vt.formatSpec()
					+ " | Audio: " + (at != null ? at.formatSpec() : "SILENT")
					+ " | SVC: " + (audioMixer.isVoiceChatActive() ? "ON" : "OFF")
					+ modeTag;
			gui.fill(8, 8, Math.min(w - 8, 22 + font.width(recText)), 24, 0xAA000000);
			gui.text(font, recText, 14, 12, videoCap.isLastFrameDark() ? 0xFFFFAA33 : (blink ? 0xFFFF5555 : 0xFFFFFFFF));
			drawCornerBrackets(gui, w, h, videoCap.isLastFrameDark() ? 0xAAFFAA33 : 0xAAFF4444);
			return;
		}

		if (audioMixer.isRecording()) {
			long elapsed = audioMixer.getElapsedMs();
			boolean blink = ((System.currentTimeMillis() / 500L) % 2) == 0;
			String recText = (blink ? "● REC AUDIO " : "  REC AUDIO ")
					+ MediaCraftClientHooks.get().formatDuration(elapsed) + " / 20:00"
					+ " | SVC: " + (audioMixer.isVoiceChatActive() ? "ON" : "OFF");
			gui.fill(8, 8, Math.min(w - 8, 22 + font.width(recText)), 24, 0xAA000000);
			gui.text(font, recText, 14, 12, 0xFFFF6666);
		}

		ItemStack held = mc.player.getMainHandItem();
		if (!(held.getItem() instanceof PhotoCameraItem) && !(held.getItem() instanceof VideoCameraItem)) {
			held = mc.player.getOffhandItem();
		}

		if (held.getItem() instanceof PhotoCameraItem) {
			Optional<VideoQualityTier> vt = PhotoCameraItem.getVideoTier(held);
			drawCornerBrackets(gui, w, h, vt.isPresent() ? 0x88FFFFFF : 0x88FF5555);
			String via = PhotoCameraItem.getLocalVideoTier(held).isEmpty() && vt.isPresent() ? " [Server]" : "";
			String info = vt.isPresent()
					? "PHOTO CAMERA | " + vt.get().getResolutionLabel() + " (" + vt.get().getWidth() + "x" + vt.get().getHeight()
					+ ")" + via + " [Modules: Shift+RMB] | Shaders: ON"
					: "PHOTO CAMERA | NO VIDEO MODULE (Shift+Right-Click to insert or link Server)";
			gui.fill(w / 2 - font.width(info) / 2 - 6, h - 52, w / 2 + font.width(info) / 2 + 6, h - 38, 0x88000000);
			gui.centeredText(font, info, w / 2, h - 49, vt.isPresent() ? 0xFFAAFFAA : 0xFFFF6666);
		} else if (held.getItem() instanceof VideoCameraItem) {
			Optional<VideoQualityTier> vt = VideoCameraItem.getVideoTier(held);
			Optional<AudioQualityTier> at = VideoCameraItem.getAudioTier(held);
			Optional<InternetQualityTier> nt = VideoCameraItem.getInternetTier(held);
			DeviceLinkData link = DeviceSlotHelper.readLinkData(held);
			boolean liveOn = link.liveStreaming() && link.streamMonitorPos().isPresent() && nt.isPresent();
			drawCornerBrackets(gui, w, h, liveOn ? 0x8855FF88 : (vt.isPresent() ? 0x8855FFFF : 0x88FF5555));
			String liveTag = liveOn ? " | LIVE STREAMING" : "";
			String info = vt.isPresent()
					? "VIDEO CAM | " + vt.get().formatSpec() + " | A:"
					+ (at.map(AudioQualityTier::formatSpec).orElse("NONE"))
					+ " | N:" + (nt.map(InternetQualityTier::getDisplayName).orElse("NONE"))
					+ liveTag + " | P:Photo V:Rec"
					: "VIDEO CAM | NO VIDEO MODULE (Right-Click to insert or Link Server)" + liveTag;
			gui.fill(w / 2 - font.width(info) / 2 - 6, h - 52, w / 2 + font.width(info) / 2 + 6, h - 38, 0x88000000);
			gui.centeredText(font, info, w / 2, h - 49, liveOn ? 0xFF66FF88 : (vt.isPresent() ? 0xFF88FFFF : 0xFFFF6666));
		}
	}

	private static void drawCornerBrackets(GuiGraphicsExtractor gui, int w, int h, int color) {
		int pad = 20;
		int len = 18;
		int t = 2;
		gui.fill(pad, pad, pad + len, pad + t, color);
		gui.fill(pad, pad, pad + t, pad + len, color);
		gui.fill(w - pad - len, pad, w - pad, pad + t, color);
		gui.fill(w - pad - t, pad, w - pad, pad + len, color);
		gui.fill(pad, h - pad - t, pad + len, h - pad, color);
		gui.fill(pad, h - pad - len, pad + t, h - pad, color);
		gui.fill(w - pad - len, h - pad - t, w - pad, h - pad, color);
		gui.fill(w - pad - t, h - pad - len, w - pad, h - pad, color);
	}
}
