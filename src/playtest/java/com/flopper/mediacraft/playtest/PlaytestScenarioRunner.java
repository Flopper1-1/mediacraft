package com.flopper.mediacraft.playtest;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.client.live.LiveSecurityCameraRenderer;
import com.flopper.mediacraft.core.BodycamHelper;
import com.flopper.mediacraft.network.ModNetworking.UpdateMonitorC2SPayload;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Deterministic end-to-end live MediaCraft playtest suite executed inside the running MC 26.3 client.
 * Exercises every major item, block, UI screen, multiblock, 360° panorama camera, and server security flow,
 * saving screenshots and auditing widget layouts for overlaps, overflow, and bounds issues.
 */
public final class PlaytestScenarioRunner {
	/** Open sunlit surface Y of MC 26.3 flat_all_dimensions (bedrock -64, 67 sandstone layers -63..3). */
	static final int ARENA_Y = 4;
	private static final int FLOOR_Y = ARENA_Y - 1;
	private static final BlockPos STD_CAM_POS = new BlockPos(4, ARENA_Y + 1, 4);
	private static final BlockPos PANO_CAM_POS = new BlockPos(2, ARENA_Y + 1, 4);
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private PlaytestScenarioRunner() {
	}

	public static JsonObject runFullSuite(Path outDir) throws Exception {
		Files.createDirectories(outDir);
		JsonArray checks = new JsonArray();
		int passed = 0;
		int failed = 0;
		int uiIssueTotal = 0;

		PlaytestLogCapture.clear();

		// 1. Setup clean flat test arena
		JsonObject c1 = setupArena();
		checks.add(c1);
		if (c1.get("passed").getAsBoolean()) passed++; else failed++;

		// 2. Portable Music Player
		JsonObject c2 = checkPortableMusicPlayer(outDir);
		checks.add(c2);
		uiIssueTotal += countIssues(c2);
		if (c2.get("passed").getAsBoolean()) passed++; else failed++;

		// 3. Jukebox Controls
		JsonObject c3 = checkJukeboxScreen(outDir);
		checks.add(c3);
		uiIssueTotal += countIssues(c3);
		if (c3.get("passed").getAsBoolean()) passed++; else failed++;

		// 4. Photo Camera
		JsonObject c4 = checkPhotoCamera(outDir);
		checks.add(c4);
		uiIssueTotal += countIssues(c4);
		if (c4.get("passed").getAsBoolean()) passed++; else failed++;

		// 5. Video Camera (Config + Watch tabs)
		JsonObject c5 = checkVideoCamera(outDir);
		checks.add(c5);
		uiIssueTotal += countIssues(c5);
		if (c5.get("passed").getAsBoolean()) passed++; else failed++;

		// 6. Headphones
		JsonObject c6 = checkHeadphones();
		checks.add(c6);
		if (c6.get("passed").getAsBoolean()) passed++; else failed++;

		// 7. Standard & 360° Panorama Security Cameras
		JsonObject c7 = checkSecurityCameras(outDir);
		checks.add(c7);
		uiIssueTotal += countIssues(c7);
		if (c7.get("passed").getAsBoolean()) passed++; else failed++;

		// 8. 2x2 Multi-Block Monitor Wall + Live Camera Feed
		JsonObject c8 = checkMonitorWall(outDir);
		checks.add(c8);
		uiIssueTotal += countIssues(c8);
		if (c8.get("passed").getAsBoolean()) passed++; else failed++;

		// 9. Wired Server Cluster, Password-Locked Settings, Private Library & WAP
		JsonObject c9 = checkServerSecurityAndWap(outDir);
		checks.add(c9);
		uiIssueTotal += countIssues(c9);
		if (c9.get("passed").getAsBoolean()) passed++; else failed++;

		// 10. Runtime Error Logs
		JsonObject logSnap = PlaytestLogCapture.snapshotJson(50, false);
		int errCount = logSnap.get("errorCount").getAsInt();
		JsonObject c10 = check("runtime_error_logs", errCount == 0,
				errCount == 0 ? "Zero ERROR/FATAL runtime log entries." : (errCount + " ERROR/FATAL log entries detected."),
				new JsonArray(), "");
		checks.add(c10);
		if (c10.get("passed").getAsBoolean()) passed++; else failed++;

		JsonObject report = new JsonObject();
		report.addProperty("timestamp", Instant.now().toString());
		report.addProperty("outDir", outDir.toAbsolutePath().toString());
		report.addProperty("passedCount", passed);
		report.addProperty("failedCount", failed);
		report.addProperty("uiIssueCount", uiIssueTotal);
		report.addProperty("errorLogCount", errCount);
		report.addProperty("overallPassed", failed == 0 && uiIssueTotal == 0 && errCount == 0);
		report.add("checks", checks);
		report.add("logs", logSnap);

		Files.writeString(outDir.resolve("suite_report.json"), GSON.toJson(report));
		return report;
	}

	private static JsonObject setupArena() throws Exception {
		try {
			PlaytestHttpServer.runCommandSafe("gamerule sendCommandFeedback false");
			PlaytestHttpServer.runCommandSafe("gamerule commandBlockOutput false");
			PlaytestHttpServer.runCommandSafe("gamerule showAdvancementMessages false");
			PlaytestHttpServer.runCommandSafe("gamerule doDaylightCycle false");
			PlaytestHttpServer.runCommandSafe("gamerule doWeatherCycle false");
			PlaytestHttpServer.runCommand("fill -12 " + FLOOR_Y + " -12 12 " + FLOOR_Y + " 12 minecraft:stone");
			PlaytestHttpServer.runCommand("fill -12 " + ARENA_Y + " -12 12 " + (ARENA_Y + 11) + " 12 minecraft:air");
			// Place colorful cardinal landmark pillars around the 360° panorama camera zone (2, ARENA_Y+1, 4)
			PlaytestHttpServer.runCommand("fill 2 " + ARENA_Y + " 10 2 " + (ARENA_Y + 5) + " 10 minecraft:red_wool");
			PlaytestHttpServer.runCommand("setblock 2 " + (ARENA_Y + 6) + " 10 minecraft:sea_lantern");
			PlaytestHttpServer.runCommand("fill 2 " + ARENA_Y + " -2 2 " + (ARENA_Y + 5) + " -2 minecraft:blue_wool");
			PlaytestHttpServer.runCommand("setblock 2 " + (ARENA_Y + 6) + " -2 minecraft:sea_lantern");
			PlaytestHttpServer.runCommand("fill 8 " + ARENA_Y + " 4 8 " + (ARENA_Y + 5) + " 4 minecraft:yellow_wool");
			PlaytestHttpServer.runCommand("setblock 8 " + (ARENA_Y + 6) + " 4 minecraft:sea_lantern");
			PlaytestHttpServer.runCommand("fill -4 " + ARENA_Y + " 4 -4 " + (ARENA_Y + 5) + " 4 minecraft:lime_wool");
			PlaytestHttpServer.runCommand("setblock -4 " + (ARENA_Y + 6) + " 4 minecraft:sea_lantern");
			PlaytestHttpServer.runCommandSafe("time set 6000");
			PlaytestHttpServer.runCommandSafe("weather clear");
			PlaytestHttpServer.runCommand("tp @s 0 " + ARENA_Y + " 0 0 0");
			PlaytestHttpServer.disableTutorialAndClearToasts();
			clearChat();
			PlaytestBridgeMod.waitTicks(6);
			return check("setup_arena", true, "Cleared 24x12x24 open sunlit stone arena with cardinal panorama pillars at (0, " + ARENA_Y + ", 0).", new JsonArray(), "");
		} catch (Throwable t) {
			return check("setup_arena", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkPortableMusicPlayer(Path outDir) {
		try {
			closeScreen();
			PlaytestHttpServer.runCommand("clear @s");
			PlaytestHttpServer.runCommand("give @s mediacraft:portable_music_player 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:custom_music_disc 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:audio_module_diamond 1");
			PlaytestBridgeMod.waitTicks(4);
			selectSlot(0);
			useItem(InteractionHand.MAIN_HAND, false);
			PlaytestBridgeMod.waitTicks(6);

			JsonObject audit = auditCurrentScreen();
			boolean opened = "PortableMusicPlayerScreen".equals(str(audit, "screenSimpleName"));
			Path shot = outDir.resolve("01_music_player.png");
			captureCleanScreenshot(shot);
			closeScreen();
			return check("portable_music_player", opened,
					opened ? "Opened PortableMusicPlayerScreen cleanly." : ("Expected PortableMusicPlayerScreen, got " + str(audit, "screenSimpleName")),
					arr(audit, "issues"), shot.toString());
		} catch (Throwable t) {
			return check("portable_music_player", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkJukeboxScreen(Path outDir) {
		try {
			closeScreen();
			BlockPos jukeboxPos = new BlockPos(2, ARENA_Y, 2);
			PlaytestHttpServer.runCommand("setblock 2 " + ARENA_Y + " 2 minecraft:jukebox");
			PlaytestBridgeMod.waitTicks(4);

			// 1. Shift-right-click while holding Portable Music Player (slot 0, non-BlockItem)
			selectSlot(0);
			interactBlock(jukeboxPos, Direction.UP, true);
			PlaytestBridgeMod.waitTicks(6);
			JsonObject heldAudit = auditCurrentScreen();
			boolean openedHeld = "JukeboxScreen".equals(str(heldAudit, "screenSimpleName"));
			Path shot = outDir.resolve("02_jukebox.png");
			captureCleanScreenshot(shot);
			closeScreen();

			// 2. Shift-right-click with an empty hand (slot 5)
			selectSlot(5);
			PlaytestBridgeMod.waitTicks(2);
			interactBlock(jukeboxPos, Direction.UP, true);
			PlaytestBridgeMod.waitTicks(6);
			JsonObject emptyAudit = auditCurrentScreen();
			boolean openedEmpty = "JukeboxScreen".equals(str(emptyAudit, "screenSimpleName"));
			closeScreen();

			JsonArray issues = new JsonArray();
			appendAll(issues, arr(heldAudit, "issues"));
			appendAll(issues, arr(emptyAudit, "issues"));
			boolean opened = openedHeld && openedEmpty;
			return check("jukebox_screen", opened,
					opened ? "Opened JukeboxScreen cleanly with both held MediaCraft item and empty hand."
							: ("JukeboxScreen check failed (held=" + str(heldAudit, "screenSimpleName")
							+ ", empty=" + str(emptyAudit, "screenSimpleName") + ")"),
					issues, shot.toString());
		} catch (Throwable t) {
			return check("jukebox_screen", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkPhotoCamera(Path outDir) {
		try {
			closeScreen();
			PlaytestHttpServer.runCommand("clear @s");
			PlaytestHttpServer.runCommand("give @s mediacraft:photo_camera 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:video_module_gold 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:photo_paper 4");
			PlaytestBridgeMod.waitTicks(4);
			selectSlot(0);
			useItem(InteractionHand.MAIN_HAND, true);
			PlaytestBridgeMod.waitTicks(6);

			JsonObject audit = auditCurrentScreen();
			boolean opened = "PhotoCameraScreen".equals(str(audit, "screenSimpleName"));
			Path shot = outDir.resolve("03_photo_camera.png");
			captureCleanScreenshot(shot);
			closeScreen();
			return check("photo_camera", opened,
					opened ? "Opened PhotoCameraScreen cleanly." : ("Expected PhotoCameraScreen, got " + str(audit, "screenSimpleName")),
					arr(audit, "issues"), shot.toString());
		} catch (Throwable t) {
			return check("photo_camera", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkVideoCamera(Path outDir) {
		try {
			closeScreen();
			PlaytestHttpServer.runCommand("clear @s");
			PlaytestHttpServer.runCommand("give @s mediacraft:video_camera 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:flash_drive 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:video_module_diamond 1");
			PlaytestHttpServer.runCommand("give @s mediacraft:audio_module_diamond 1");
			PlaytestBridgeMod.waitTicks(4);
			selectSlot(0);
			useItem(InteractionHand.MAIN_HAND, false);
			PlaytestBridgeMod.waitTicks(6);

			JsonObject auditCfg = auditCurrentScreen();
			boolean opened = "VideoCameraScreen".equals(str(auditCfg, "screenSimpleName"));
			Path shotCfg = outDir.resolve("04a_video_camera_config.png");
			captureCleanScreenshot(shotCfg);

			JsonArray allIssues = new JsonArray();
			appendAll(allIssues, arr(auditCfg, "issues"));
			boolean switchedToWatch = false;
			boolean watchTabActive = false;
			if (opened) {
				JsonObject click = new JsonObject();
				click.addProperty("label", "Tab: Deck & Modules");
				switchedToWatch = PlaytestHttpServer.clickWidget(click);
				PlaytestBridgeMod.waitTicks(5);
				JsonObject auditWatch = auditCurrentScreen();
				watchTabActive = hasWidgetLabel(auditWatch, "Tab: Watch & Edit");
				appendAll(allIssues, arr(auditWatch, "issues"));
				captureCleanScreenshot(outDir.resolve("04b_video_camera_watch.png"));
			}
			closeScreen();
			boolean ok = opened && switchedToWatch && watchTabActive;
			return check("video_camera", ok,
					ok ? "Opened VideoCameraScreen and audited Deck & Modules + Watch & Edit tabs."
							: ("VideoCameraScreen check failed (opened=" + opened
							+ ", switchedToWatch=" + switchedToWatch
							+ ", watchTabActive=" + watchTabActive
							+ ", screen=" + str(auditCfg, "screenSimpleName") + ")"),
					allIssues, shotCfg.toString());
		} catch (Throwable t) {
			return check("video_camera", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkHeadphones() {
		try {
			PlaytestHttpServer.runCommand("item replace entity @s armor.head with mediacraft:headphones");
			PlaytestBridgeMod.waitTicks(4);
			boolean equipped = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				return mc.player != null && BodycamHelper.hasHeadphonesEquipped(mc.player);
			});
			PlaytestHttpServer.runCommand("item replace entity @s armor.head with minecraft:air");
			return check("headphones_equipment", equipped,
					equipped ? "Headphones equipped and detected by BodycamHelper." : "Headphones were not detected in helmet slot.",
					new JsonArray(), "");
		} catch (Throwable t) {
			return check("headphones_equipment", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkSecurityCameras(Path outDir) {
		try {
			closeScreen();
			// Place standard camera clear of the 2x2 monitor wall at (-1..0, ARENA_Y..ARENA_Y+1, 6)
			// so its live feed has an unobstructed view of the red pillar at (2, ARENA_Y..ARENA_Y+5, 10).
			PlaytestHttpServer.runCommand("setblock 4 " + ARENA_Y + " 4 minecraft:stone_bricks");
			PlaytestHttpServer.runCommand("setblock 4 " + (ARENA_Y + 1) + " 4 mediacraft:security_camera[face=floor,facing=south]");
			PlaytestHttpServer.runCommand("setblock 2 " + ARENA_Y + " 4 minecraft:stone_bricks");
			PlaytestHttpServer.runCommand("setblock 2 " + (ARENA_Y + 1) + " 4 mediacraft:camera_360[face=floor,facing=south]");
			PlaytestBridgeMod.waitTicks(8);

			// Standard security camera
			interactBlock(STD_CAM_POS, Direction.SOUTH, false);
			waitForRealCameraFrame(STD_CAM_POS, 60);
			JsonObject stdAudit = auditCurrentScreen();
			Path stdShot = outDir.resolve("05_security_camera.png");
			captureCleanScreenshot(stdShot);
			closeScreen();

			// 360° panorama camera
			boolean isPano = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && mc.level.getBlockEntity(PANO_CAM_POS) instanceof SecurityCameraBlockEntity cam) {
					return cam.isPanoramic();
				}
				return false;
			});
			interactBlock(PANO_CAM_POS, Direction.SOUTH, false);
			waitForRealCameraFrame(PANO_CAM_POS, 80);
			JsonObject panoAudit = auditCurrentScreen();
			Path panoShot = outDir.resolve("06_camera_360_panorama.png");
			captureCleanScreenshot(panoShot);
			closeScreen();

			JsonArray issues = new JsonArray();
			appendAll(issues, arr(stdAudit, "issues"));
			appendAll(issues, arr(panoAudit, "issues"));
			boolean ok = "SecurityCameraScreen".equals(str(stdAudit, "screenSimpleName"))
					&& "SecurityCameraScreen".equals(str(panoAudit, "screenSimpleName"))
					&& isPano;
			return check("security_and_360_cameras", ok,
					ok ? "Standard & 360° Panorama cameras placed, verified panoramic=true, and captured live previews."
							: ("Camera check failed (std=" + str(stdAudit, "screenSimpleName")
							+ ", pano=" + str(panoAudit, "screenSimpleName") + ", isPanoramic=" + isPano + ")"),
					issues, panoShot.toString());
		} catch (Throwable t) {
			return check("security_and_360_cameras", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkMonitorWall(Path outDir) {
		try {
			closeScreen();
			PlaytestHttpServer.runCommand("clear @s");
			PlaytestHttpServer.runCommand("give @s mediacraft:internet_module_iron 1");
			PlaytestHttpServer.runCommand("setblock -1 " + ARENA_Y + " 6 mediacraft:monitor[facing=north]");
			PlaytestHttpServer.runCommand("setblock 0 " + ARENA_Y + " 6 mediacraft:monitor[facing=north]");
			PlaytestHttpServer.runCommand("setblock -1 " + (ARENA_Y + 1) + " 6 mediacraft:monitor[facing=north]");
			PlaytestHttpServer.runCommand("setblock 0 " + (ARENA_Y + 1) + " 6 mediacraft:monitor[facing=north]");
			PlaytestBridgeMod.waitTicks(8);

			BlockPos monitorClickPos = new BlockPos(-1, ARENA_Y, 6);
			BlockPos ctrlPos = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && mc.level.getBlockEntity(monitorClickPos) instanceof MonitorBlockEntity mbe) {
					return mbe.getControllerPos();
				}
				return monitorClickPos;
			});
			String dims = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && mc.level.getBlockEntity(ctrlPos) instanceof MonitorBlockEntity real) {
					return real.getScreenWidth() + "x" + real.getScreenHeight();
				}
				return "missing";
			});

			// Insert the Iron Internet Module and link the standard security camera for live feed verification
			BlockPos camToLink = STD_CAM_POS;
			PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null) {
					Identifier dimId = mc.level.dimension().identifier();
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							ctrlPos, UpdateMonitorC2SPayload.ACTION_SWAP_INTERNET_MODULE,
							Optional.empty(), Optional.empty(), 0, false, true
					));
					ClientPlayNetworking.send(new UpdateMonitorC2SPayload(
							ctrlPos, UpdateMonitorC2SPayload.ACTION_LINK_CAMERA,
							Optional.of(camToLink), Optional.of(dimId), -1, false, true
					));
				}
				return null;
			});
			PlaytestBridgeMod.waitTicks(8);

			boolean linkedOk = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && mc.level.getBlockEntity(ctrlPos) instanceof MonitorBlockEntity real) {
					return real.getLocalInternetTier().isPresent() && real.getLinkedCameraPos().isPresent();
				}
				return false;
			});

			interactBlock(monitorClickPos, Direction.NORTH, false);
			waitForRealCameraFrame(camToLink, 60);
			JsonObject monAudit = auditCurrentScreen();
			Path monShot = outDir.resolve("07a_monitor_screen.png");
			captureCleanScreenshot(monShot);
			closeScreen();

			// Look at the 2x2 monitor wall in 3D world with live camera feed active
			clearChat();
			PlaytestHttpServer.runCommand("tp @s -0.5 " + ARENA_Y + " 2.2 0 -4");
			waitForRealCameraFrame(camToLink, 40);
			Path worldShot = outDir.resolve("07b_monitor_3d_world.png");
			captureCleanScreenshot(worldShot);

			boolean ok = "2x2".equals(dims) && linkedOk && "MonitorScreen".equals(str(monAudit, "screenSimpleName"));
			return check("monitor_wall_2x2", ok,
					ok ? "2x2 Monitor wall formed, linked to live camera with Iron Internet Module, and audited cleanly."
							: ("Monitor check failed (dims=" + dims + ", linked=" + linkedOk + ", screen=" + str(monAudit, "screenSimpleName") + ")"),
					arr(monAudit, "issues"), worldShot.toString());
		} catch (Throwable t) {
			return check("monitor_wall_2x2", false, t.toString(), new JsonArray(), "");
		}
	}

	private static JsonObject checkServerSecurityAndWap(Path outDir) {
		try {
			closeScreen();
			PlaytestHttpServer.runCommand("tp @s 6 " + ARENA_Y + " 0 0 0");
			PlaytestHttpServer.runCommand("setblock 5 " + ARENA_Y + " 2 mediacraft:server[facing=north]");
			PlaytestHttpServer.runCommand("setblock 6 " + ARENA_Y + " 2 mediacraft:wire");
			PlaytestHttpServer.runCommand("setblock 7 " + ARENA_Y + " 2 mediacraft:wire");
			PlaytestHttpServer.runCommand("setblock 8 " + ARENA_Y + " 2 mediacraft:server[facing=north]");
			PlaytestHttpServer.runCommand("setblock 5 " + ARENA_Y + " 5 mediacraft:wireless_access_point");
			PlaytestBridgeMod.waitTicks(8);

			BlockPos srvPos = new BlockPos(5, ARENA_Y, 2);
			BlockPos wapPos = new BlockPos(5, ARENA_Y, 5);
			int clusterCount = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && mc.level.getBlockEntity(srvPos) instanceof ServerBlockEntity sbe) {
					return sbe.getClusterServerCount();
				}
				return 0;
			});

			// 1. Open unlocked ServerScreen
			clearChat();
			interactBlock(srvPos, Direction.NORTH, false);
			PlaytestBridgeMod.waitTicks(6);
			JsonObject srvOpenAudit = auditCurrentScreen();
			captureCleanScreenshot(outDir.resolve("08_server_unlocked.png"));

			// 2. Set password to "playtest99"
			JsonObject typePass = new JsonObject();
			typePass.addProperty("editBoxIndex", 1); // passwordBox (2nd EditBox widget)
			typePass.addProperty("text", "playtest99");
			boolean typed = PlaytestHttpServer.typeText(typePass);
			if (!typed) {
				JsonObject fb = new JsonObject();
				fb.addProperty("text", "playtest99");
				PlaytestHttpServer.typeText(fb);
			}
			JsonObject setPassBtn = new JsonObject();
			setPassBtn.addProperty("label", "Set Password");
			PlaytestHttpServer.clickWidget(setPassBtn);
			PlaytestBridgeMod.waitTicks(6);

			boolean hasPass = PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null && mc.level.getBlockEntity(srvPos) instanceof ServerBlockEntity sbe) {
					BlockPos ctrl = sbe.getControllerPos();
					if (mc.level.getBlockEntity(ctrl) instanceof ServerBlockEntity c) {
						return c.hasPassword();
					}
					return sbe.hasPassword();
				}
				return false;
			});
			closeScreen();

			// 3. Reopen -> verify locked settings gate appears
			interactBlock(srvPos, Direction.NORTH, false);
			PlaytestBridgeMod.waitTicks(6);
			JsonObject lockedAudit = auditCurrentScreen();
			boolean gateVisible = hasWidgetLabel(lockedAudit, "Unlock");
			Path lockedShot = outDir.resolve("09_server_locked_gate.png");
			captureCleanScreenshot(lockedShot);

			// 4. Test wrong password stays locked
			JsonObject wrongType = new JsonObject();
			wrongType.addProperty("text", "wrongpass");
			PlaytestHttpServer.typeText(wrongType);
			JsonObject unlockBtn = new JsonObject();
			unlockBtn.addProperty("label", "Unlock");
			PlaytestHttpServer.clickWidget(unlockBtn);
			PlaytestBridgeMod.waitTicks(6);
			boolean stayedLocked = hasWidgetLabel(auditCurrentScreen(), "Unlock");

			// 5. Enter correct password -> unlocks cleanly -> open Library
			JsonObject rightType = new JsonObject();
			rightType.addProperty("text", "playtest99");
			PlaytestHttpServer.typeText(rightType);
			PlaytestHttpServer.clickWidget(unlockBtn);
			PlaytestBridgeMod.waitTicks(6);
			boolean unlockedNow = hasWidgetLabel(auditCurrentScreen(), "Library");

			JsonArray issues = new JsonArray();
			appendAll(issues, arr(srvOpenAudit, "issues"));
			appendAll(issues, arr(lockedAudit, "issues"));

			if (unlockedNow) {
				JsonObject libBtn = new JsonObject();
				libBtn.addProperty("label", "Library");
				PlaytestHttpServer.clickWidget(libBtn);
				PlaytestBridgeMod.waitTicks(6);
				JsonObject libAudit = auditCurrentScreen();
				appendAll(issues, arr(libAudit, "issues"));
				captureCleanScreenshot(outDir.resolve("10_server_library.png"));
			}
			closeScreen();

			// 6. Open Wireless Access Point screen
			interactBlock(wapPos, Direction.UP, false);
			PlaytestBridgeMod.waitTicks(6);
			JsonObject wapAudit = auditCurrentScreen();
			appendAll(issues, arr(wapAudit, "issues"));
			captureCleanScreenshot(outDir.resolve("11_wap_screen.png"));
			closeScreen();

			boolean ok = clusterCount == 2 && hasPass && gateVisible && stayedLocked && unlockedNow
					&& "WirelessAccessPointScreen".equals(str(wapAudit, "screenSimpleName"));
			return check("server_security_and_wap", ok,
					"Wired cluster=" + clusterCount + ", hasPassword=" + hasPass + ", gateVisible=" + gateVisible
							+ ", wrongPassBlocked=" + stayedLocked + ", rightPassUnlocked=" + unlockedNow
							+ ", wapScreen=" + str(wapAudit, "screenSimpleName"),
					issues, lockedShot.toString());
		} catch (Throwable t) {
			return check("server_security_and_wap", false, t.toString(), new JsonArray(), "");
		}
	}

	private static void captureCleanScreenshot(Path outPath) throws Exception {
		PlaytestHttpServer.disableTutorialAndClearToasts();
		PlaytestBridgeMod.waitTicks(2);
		PlaytestHttpServer.captureScreenshot(outPath);
	}

	private static void waitForRealCameraFrame(BlockPos camPos, int maxTicks) throws Exception {
		int waited = 0;
		while (waited < maxTicks) {
			boolean ready = PlaytestHttpServer.onClientThread(() -> LiveSecurityCameraRenderer.hasRealFrame(camPos));
			if (ready) {
				PlaytestBridgeMod.waitTicks(2);
				return;
			}
			PlaytestBridgeMod.waitTicks(4);
			waited += 4;
		}
	}

	private static void clearChat() {
		try {
			PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.gui != null && mc.gui.hud != null && mc.gui.hud.getChat() != null) {
					mc.gui.hud.getChat().clearMessages(false);
				}
				return null;
			});
		} catch (Throwable ignored) {
		}
	}

	private static void closeScreen() throws Exception {
		PlaytestHttpServer.onClientThread(() -> {
			Minecraft.getInstance().gui.setScreen(null);
			return null;
		});
		PlaytestBridgeMod.waitTicks(2);
	}

	private static void selectSlot(int slot) throws Exception {
		PlaytestHttpServer.onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null) mc.player.getInventory().setSelectedSlot(slot);
			return null;
		});
	}

	private static void useItem(InteractionHand hand, boolean shift) throws Exception {
		if (shift) {
			PlaytestHttpServer.onClientThread(() -> {
				Minecraft.getInstance().options.keyShift.setDown(true);
				return null;
			});
			PlaytestBridgeMod.waitTicks(3);
		}
		try {
			PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.player != null && mc.gameMode != null) {
					mc.gameMode.useItem(mc.player, hand);
				}
				return null;
			});
			PlaytestBridgeMod.waitTicks(2);
		} finally {
			if (shift) {
				PlaytestHttpServer.onClientThread(() -> {
					Minecraft.getInstance().options.keyShift.setDown(false);
					return null;
				});
			}
		}
	}

	private static void interactBlock(BlockPos pos, Direction face, boolean shift) throws Exception {
		if (shift) {
			PlaytestHttpServer.onClientThread(() -> {
				Minecraft.getInstance().options.keyShift.setDown(true);
				return null;
			});
			PlaytestBridgeMod.waitTicks(3);
		}
		try {
			PlaytestHttpServer.onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.player != null && mc.gameMode != null) {
					mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
							new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false));
				}
				return null;
			});
			PlaytestBridgeMod.waitTicks(2);
		} finally {
			if (shift) {
				PlaytestHttpServer.onClientThread(() -> {
					Minecraft.getInstance().options.keyShift.setDown(false);
					return null;
				});
			}
		}
	}

	private static JsonObject auditCurrentScreen() throws Exception {
		return PlaytestHttpServer.onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			Screen screen = mc.gui != null ? mc.gui.screen() : null;
			return PlaytestUiAuditor.audit(mc, screen);
		});
	}

	private static boolean hasWidgetLabel(JsonObject audit, String needle) {
		JsonArray ws = arr(audit, "widgets");
		for (int i = 0; i < ws.size(); i++) {
			String txt = str(ws.get(i).getAsJsonObject(), "text");
			if (txt.equalsIgnoreCase(needle) || txt.toLowerCase().contains(needle.toLowerCase())) {
				return true;
			}
		}
		return false;
	}

	private static JsonObject check(String name, boolean passed, String details, JsonArray uiIssues, String shot) {
		JsonObject o = new JsonObject();
		o.addProperty("name", name);
		o.addProperty("passed", passed);
		o.addProperty("details", details);
		o.add("uiIssues", uiIssues != null ? uiIssues : new JsonArray());
		o.addProperty("screenshot", shot != null ? shot : "");
		return o;
	}

	private static int countIssues(JsonObject check) {
		return check.has("uiIssues") ? check.getAsJsonArray("uiIssues").size() : 0;
	}

	private static JsonArray arr(JsonObject o, String key) {
		return (o != null && o.has(key) && o.get(key).isJsonArray()) ? o.getAsJsonArray(key) : new JsonArray();
	}

	private static String str(JsonObject o, String key) {
		return (o != null && o.has(key) && !o.get(key).isJsonNull()) ? o.get(key).getAsString() : "";
	}

	private static void appendAll(JsonArray dst, JsonArray src) {
		for (int i = 0; i < src.size(); i++) {
			dst.add(src.get(i));
		}
	}
}
