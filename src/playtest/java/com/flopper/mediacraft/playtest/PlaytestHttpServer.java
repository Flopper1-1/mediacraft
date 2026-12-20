package com.flopper.mediacraft.playtest;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.block.SecurityCameraBlockEntity;
import com.flopper.mediacraft.block.ServerBlockEntity;
import com.flopper.mediacraft.block.WirelessAccessPointBlockEntity;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Loopback-only HTTP+JSON control bridge (127.0.0.1) for automated MediaCraft playtesting.
 */
public final class PlaytestHttpServer {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private final HttpServer server;

	public PlaytestHttpServer(int port) throws IOException {
		this("127.0.0.1", port);
	}

	public PlaytestHttpServer(String bindHost, int port) throws IOException {
		this.server = HttpServer.create(new InetSocketAddress(bindHost, port), 0);
		this.server.setExecutor(Executors.newCachedThreadPool(r -> {
			Thread t = new Thread(r, "MediaCraft-PlaytestHTTP");
			t.setDaemon(true);
			return t;
		}));
		this.server.createContext("/health", ex -> handle(ex, this::handleHealth));
		this.server.createContext("/state", ex -> handle(ex, this::handleState));
		this.server.createContext("/logs", ex -> handle(ex, this::handleLogs));
		this.server.createContext("/world/create", ex -> handle(ex, this::handleCreateWorld));
		this.server.createContext("/command", ex -> handle(ex, this::handleCommand));
		this.server.createContext("/screenshot", ex -> handle(ex, this::handleScreenshot));
		this.server.createContext("/action", ex -> handle(ex, this::handleAction));
		this.server.createContext("/suite/run", ex -> handle(ex, this::handleRunSuite));
	}

	public void start() {
		this.server.start();
	}

	public void stop() {
		this.server.stop(0);
	}

	@FunctionalInterface
	private interface EndpointHandler {
		JsonObject apply(HttpExchange ex, JsonObject body) throws Exception;
	}

	private void handle(HttpExchange ex, EndpointHandler handler) throws IOException {
		try {
			JsonObject body = new JsonObject();
			if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
				try (InputStream in = ex.getRequestBody()) {
					String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
					if (!raw.isBlank()) {
						body = JsonParser.parseString(raw).getAsJsonObject();
					}
				}
			}
			JsonObject resp = handler.apply(ex, body);
			sendJson(ex, 200, resp);
		} catch (Throwable t) {
			JsonObject err = new JsonObject();
			err.addProperty("ok", false);
			err.addProperty("error", t.getClass().getSimpleName() + ": " + t.getMessage());
			sendJson(ex, 500, err);
		}
	}

	private static void sendJson(HttpExchange ex, int code, JsonObject obj) throws IOException {
		byte[] bytes = GSON.toJson(obj).getBytes(StandardCharsets.UTF_8);
		ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		ex.sendResponseHeaders(code, bytes.length);
		try (OutputStream out = ex.getResponseBody()) {
			out.write(bytes);
		}
	}

	static <T> T onClientThread(Callable<T> task) throws Exception {
		Minecraft mc = Minecraft.getInstance();
		if (mc.isSameThread()) {
			return task.call();
		}
		CompletableFuture<T> cf = new CompletableFuture<>();
		mc.execute(() -> {
			try {
				cf.complete(task.call());
			} catch (Throwable t) {
				cf.completeExceptionally(t);
			}
		});
		return cf.get(30, TimeUnit.SECONDS);
	}

	static void onServerThread(Runnable task) throws Exception {
		Minecraft mc = Minecraft.getInstance();
		IntegratedServer srv = onClientThread(mc::getSingleplayerServer);
		if (srv == null) {
			throw new IllegalStateException("No integrated server running (enter a world first).");
		}
		CompletableFuture<Void> cf = new CompletableFuture<>();
		srv.execute(() -> {
			try {
				task.run();
				cf.complete(null);
			} catch (Throwable t) {
				cf.completeExceptionally(t);
			}
		});
		cf.get(20, TimeUnit.SECONDS);
	}

	static void runCommandSafe(String cmd) {
		try {
			runCommand(cmd);
		} catch (Throwable ignored) {
		}
	}

	static void runCommand(String cmd) throws Exception {
		String clean = cmd.startsWith("/") ? cmd.substring(1) : cmd;
		Minecraft mc = Minecraft.getInstance();
		IntegratedServer srv = onClientThread(mc::getSingleplayerServer);
		if (srv == null) {
			throw new IllegalStateException("No integrated server running.");
		}
		CompletableFuture<Void> cf = new CompletableFuture<>();
		srv.execute(() -> {
			try {
				ServerPlayer sp = srv.getPlayerList().getPlayers().stream().findFirst().orElse(null);
				if (sp != null) {
					srv.getCommands().performPrefixedCommand(sp.createCommandSourceStack().withPermission(
							net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER
					), clean);
				} else {
					srv.getCommands().performPrefixedCommand(srv.createCommandSourceStack(), clean);
				}
				cf.complete(null);
			} catch (Throwable t) {
				cf.completeExceptionally(t);
			}
		});
		cf.get(20, TimeUnit.SECONDS);
	}

	static void disableTutorialAndClearToasts() {
		try {
			onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.options != null && mc.options.tutorialStep != TutorialSteps.NONE) {
					mc.options.tutorialStep = TutorialSteps.NONE;
					mc.options.save();
				}
				if (mc.getTutorial() != null) {
					mc.getTutorial().setStep(TutorialSteps.NONE);
				}
				if (mc.gui != null && mc.gui.toastManager() != null) {
					mc.gui.toastManager().clear();
				}
				return null;
			});
		} catch (Throwable ignored) {
		}
	}

	static JsonObject captureScreenshot(Path outPath) throws Exception {
		Files.createDirectories(outPath.toAbsolutePath().getParent());
		disableTutorialAndClearToasts();
		CompletableFuture<JsonObject> cf = new CompletableFuture<>();
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			try {
				Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> {
					try {
						int w = img.getWidth();
						int h = img.getHeight();
						img.writeToFile(outPath);
						JsonObject o = new JsonObject();
						o.addProperty("ok", true);
						o.addProperty("path", outPath.toAbsolutePath().toString());
						o.addProperty("width", w);
						o.addProperty("height", h);
						cf.complete(o);
					} catch (Throwable t) {
						cf.completeExceptionally(t);
					} finally {
						img.close();
					}
				});
			} catch (Throwable t) {
				cf.completeExceptionally(t);
			}
		});
		return cf.get(45, TimeUnit.SECONDS);
	}

	private JsonObject handleHealth(HttpExchange ex, JsonObject body) throws Exception {
		String modVer = FabricLoader.getInstance().getModContainer("mediacraft")
				.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
		return onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			Screen screen = mc.gui != null ? mc.gui.screen() : null;
			JsonObject o = new JsonObject();
			o.addProperty("ok", true);
			o.addProperty("ready", true);
			o.addProperty("inWorld", mc.level != null && mc.player != null);
			o.addProperty("screenClass", screen != null ? screen.getClass().getSimpleName() : "");
			o.addProperty("fps", mc.getFps());
			o.addProperty("clientTicks", PlaytestBridgeMod.getClientTicks());
			o.addProperty("modVersion", modVer);
			return o;
		});
	}

	private JsonObject handleState(HttpExchange ex, JsonObject body) throws Exception {
		return onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			JsonObject o = new JsonObject();
			o.addProperty("ok", true);
			boolean inWorld = mc.level != null && mc.player != null;
			o.addProperty("inWorld", inWorld);
			if (inWorld) {
				o.addProperty("dimension", mc.level.dimension().identifier().toString());
				JsonObject pos = new JsonObject();
				pos.addProperty("x", mc.player.getX());
				pos.addProperty("y", mc.player.getY());
				pos.addProperty("z", mc.player.getZ());
				o.add("playerPos", pos);
				o.addProperty("yaw", mc.player.getYRot());
				o.addProperty("pitch", mc.player.getXRot());
				o.addProperty("heldMainHand", mc.player.getMainHandItem().getItem().toString());
				o.addProperty("heldOffHand", mc.player.getOffhandItem().getItem().toString());
			}
			Screen screen = mc.gui != null ? mc.gui.screen() : null;
			o.add("screen", PlaytestUiAuditor.audit(mc, screen));
			JsonObject counts = new JsonObject();
			counts.addProperty("servers", ServerBlockEntity.getLoadedServers().size());
			counts.addProperty("monitors", MonitorBlockEntity.getLoadedMonitors().size());
			counts.addProperty("cameras", SecurityCameraBlockEntity.getLoadedCameras().size());
			counts.addProperty("waps", WirelessAccessPointBlockEntity.getLoadedWaps().size());
			o.add("loadedCounts", counts);
			o.addProperty("errorLogCount", PlaytestLogCapture.getErrorCount());
			return o;
		});
	}

	private JsonObject handleLogs(HttpExchange ex, JsonObject body) {
		String query = ex.getRequestURI().getQuery();
		boolean clear = query != null && query.contains("clear=true");
		JsonObject out = PlaytestLogCapture.snapshotJson(100, clear);
		out.addProperty("ok", true);
		return out;
	}

	private JsonObject handleCreateWorld(HttpExchange ex, JsonObject body) throws Exception {
		String worldName = body.has("name") ? body.get("name").getAsString() : "playtest_auto";
		String safeName = worldName.replaceAll("[^a-zA-Z0-9_\\-]", "_");
		onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level != null) {
				mc.disconnectWithSavingScreen();
			}
			LevelSettings settings = new LevelSettings(
					safeName,
					GameType.CREATIVE,
					LevelSettings.DifficultySettings.DEFAULT,
					true,
					WorldDataConfiguration.DEFAULT
			);
			mc.createWorldOpenFlows().createFreshLevel(
					safeName,
					settings,
					WorldOptions.testWorldWithRandomSeed(),
					WorldPresets::createTestWorldDimensions,
					null
			);
			return null;
		});

		long deadline = System.currentTimeMillis() + 120_000L;
		while (System.currentTimeMillis() < deadline) {
			boolean ready = onClientThread(() -> {
				Minecraft mc = Minecraft.getInstance();
				return mc.level != null && mc.player != null && mc.getSingleplayerServer() != null;
			});
			if (ready) break;
			Thread.sleep(250);
		}
		boolean inWorld = onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			return mc.level != null && mc.player != null && mc.getSingleplayerServer() != null;
		});
		if (!inWorld) {
			throw new IllegalStateException("Timed out waiting for creative test world to load.");
		}
		PlaytestBridgeMod.waitTicks(10);
		runCommandSafe("gamerule doDaylightCycle false");
		runCommandSafe("gamerule doWeatherCycle false");
		runCommandSafe("gamerule sendCommandFeedback false");
		runCommandSafe("gamerule commandBlockOutput false");
		runCommandSafe("gamerule showAdvancementMessages false");
		runCommandSafe("time set 6000");
		runCommandSafe("weather clear");
		runCommandSafe("difficulty peaceful");
		runCommandSafe("tp @s 0 " + PlaytestScenarioRunner.ARENA_Y + " 0 0 0");
		disableTutorialAndClearToasts();
		onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.gui != null && mc.gui.hud != null && mc.gui.hud.getChat() != null) {
				mc.gui.hud.getChat().clearMessages(false);
			}
			return null;
		});
		PlaytestBridgeMod.waitTicks(5);

		return onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			JsonObject out = new JsonObject();
			out.addProperty("ok", true);
			out.addProperty("worldName", safeName);
			JsonObject pos = new JsonObject();
			pos.addProperty("x", mc.player.getX());
			pos.addProperty("y", mc.player.getY());
			pos.addProperty("z", mc.player.getZ());
			out.add("playerPos", pos);
			return out;
		});
	}

	private JsonObject handleCommand(HttpExchange ex, JsonObject body) throws Exception {
		String cmd = body.get("command").getAsString();
		runCommand(cmd);
		PlaytestBridgeMod.waitTicks(2);
		JsonObject o = new JsonObject();
		o.addProperty("ok", true);
		o.addProperty("command", cmd);
		return o;
	}

	private JsonObject handleScreenshot(HttpExchange ex, JsonObject body) throws Exception {
		String rawPath = body.has("path") ? body.get("path").getAsString()
				: Path.of("tools/playtester/artifacts/screenshot.png").toAbsolutePath().toString();
		return captureScreenshot(Path.of(rawPath));
	}

	private JsonObject handleAction(HttpExchange ex, JsonObject body) throws Exception {
		String type = body.get("type").getAsString();
		JsonObject out = new JsonObject();
		out.addProperty("type", type);
		switch (type) {
			case "wait_ticks" -> {
				int ticks = body.has("ticks") ? body.get("ticks").getAsInt() : 5;
				PlaytestBridgeMod.waitTicks(ticks);
				out.addProperty("ok", true);
			}
			case "close_screen" -> {
				onClientThread(() -> {
					Minecraft.getInstance().gui.setScreen(null);
					return null;
				});
				PlaytestBridgeMod.waitTicks(2);
				out.addProperty("ok", true);
			}
			case "click_widget" -> {
				boolean ok = clickWidget(body);
				PlaytestBridgeMod.waitTicks(3);
				out.addProperty("ok", ok);
			}
			case "type_text" -> {
				boolean ok = typeText(body);
				PlaytestBridgeMod.waitTicks(2);
				out.addProperty("ok", ok);
			}
			case "select_slot" -> {
				int slot = body.get("slot").getAsInt();
				onClientThread(() -> {
					Minecraft mc = Minecraft.getInstance();
					if (mc.player != null) {
						mc.player.getInventory().setSelectedSlot(Math.max(0, Math.min(8, slot)));
					}
					return null;
				});
				out.addProperty("ok", true);
			}
			case "look_at" -> {
				float yaw = body.get("yaw").getAsFloat();
				float pitch = body.get("pitch").getAsFloat();
				onClientThread(() -> {
					Minecraft mc = Minecraft.getInstance();
					if (mc.player != null) {
						mc.player.setYRot(yaw);
						mc.player.setXRot(pitch);
						mc.player.setYHeadRot(yaw);
					}
					return null;
				});
				PlaytestBridgeMod.waitTicks(2);
				out.addProperty("ok", true);
			}
			case "use_item" -> {
				InteractionHand hand = "off".equalsIgnoreCase(body.has("hand") ? body.get("hand").getAsString() : "main")
						? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
				boolean shift = body.has("shift") && body.get("shift").getAsBoolean();
				if (shift) {
					onClientThread(() -> {
						Minecraft.getInstance().options.keyShift.setDown(true);
						return null;
					});
					PlaytestBridgeMod.waitTicks(3);
				}
				try {
					onClientThread(() -> {
						Minecraft mc = Minecraft.getInstance();
						if (mc.player != null && mc.gameMode != null) {
							mc.gameMode.useItem(mc.player, hand);
						}
						return null;
					});
					PlaytestBridgeMod.waitTicks(2);
				} finally {
					if (shift) {
						onClientThread(() -> {
							Minecraft.getInstance().options.keyShift.setDown(false);
							return null;
						});
					}
				}
				PlaytestBridgeMod.waitTicks(2);
				out.addProperty("ok", true);
			}
			case "interact_block" -> {
				int bx = body.get("x").getAsInt();
				int by = body.get("y").getAsInt();
				int bz = body.get("z").getAsInt();
				String faceName = body.has("face") ? body.get("face").getAsString() : "up";
				Direction face = Direction.byName(faceName.toLowerCase());
				if (face == null) face = Direction.UP;
				InteractionHand hand = "off".equalsIgnoreCase(body.has("hand") ? body.get("hand").getAsString() : "main")
						? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
				boolean shift = body.has("shift") && body.get("shift").getAsBoolean();
				final Direction finalFace = face;
				if (shift) {
					onClientThread(() -> {
						Minecraft.getInstance().options.keyShift.setDown(true);
						return null;
					});
					PlaytestBridgeMod.waitTicks(3);
				}
				try {
					onClientThread(() -> {
						Minecraft mc = Minecraft.getInstance();
						if (mc.player != null && mc.gameMode != null) {
							BlockPos bp = new BlockPos(bx, by, bz);
							BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(bp), finalFace, bp, false);
							mc.gameMode.useItemOn(mc.player, hand, hit);
						}
						return null;
					});
					PlaytestBridgeMod.waitTicks(2);
				} finally {
					if (shift) {
						onClientThread(() -> {
							Minecraft.getInstance().options.keyShift.setDown(false);
							return null;
						});
					}
				}
				PlaytestBridgeMod.waitTicks(2);
				out.addProperty("ok", true);
			}
			case "shutdown" -> {
				out.addProperty("ok", true);
				Minecraft.getInstance().execute(() -> Minecraft.getInstance().stop());
			}
			default -> throw new IllegalArgumentException("Unknown action type: " + type);
		}
		return out;
	}

	static boolean clickWidget(JsonObject body) throws Exception {
		return onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			Screen screen = mc.gui != null ? mc.gui.screen() : null;
			if (screen == null) return false;
			if (body.has("x") && body.has("y")) {
				double cx = body.get("x").getAsDouble();
				double cy = body.get("y").getAsDouble();
				return screen.mouseClicked(new MouseButtonEvent(cx, cy, new MouseButtonInfo(0, 0)), false);
			}
			List<PlaytestUiAuditor.WidgetRecord> widgets = PlaytestUiAuditor.collectWidgets(screen);
			PlaytestUiAuditor.WidgetRecord match = null;
			if (body.has("index")) {
				int idx = body.get("index").getAsInt();
				if (idx >= 0 && idx < widgets.size()) {
					match = widgets.get(idx);
				}
			} else if (body.has("label")) {
				String target = body.get("label").getAsString();
				boolean exact = body.has("exact") && body.get("exact").getAsBoolean();
				for (PlaytestUiAuditor.WidgetRecord wr : widgets) {
					if (!wr.visible()) continue;
					if (exact ? wr.text().equalsIgnoreCase(target) : wr.text().toLowerCase().contains(target.toLowerCase())) {
						match = wr;
						break;
					}
				}
			}
			if (match == null) return false;
			if (match.widget() instanceof Button btn) {
				if (!btn.isActive()) return false;
				btn.onPress(new MouseButtonInfo(0, 0));
				return true;
			}
			double cx = match.x() + match.width() * 0.5;
			double cy = match.y() + match.height() * 0.5;
			return screen.mouseClicked(new MouseButtonEvent(cx, cy, new MouseButtonInfo(0, 0)), false);
		});
	}

	static boolean typeText(JsonObject body) throws Exception {
		String text = body.has("text") ? body.get("text").getAsString() : "";
		return onClientThread(() -> {
			Minecraft mc = Minecraft.getInstance();
			Screen screen = mc.gui != null ? mc.gui.screen() : null;
			if (screen == null) return false;
			List<PlaytestUiAuditor.WidgetRecord> widgets = PlaytestUiAuditor.collectWidgets(screen);
			EditBox target = null;
			if (body.has("editBoxIndex")) {
				int targetEbIdx = body.get("editBoxIndex").getAsInt();
				int ebCount = 0;
				for (PlaytestUiAuditor.WidgetRecord wr : widgets) {
					if (wr.widget() instanceof EditBox eb) {
						if (ebCount == targetEbIdx) {
							target = eb;
							break;
						}
						ebCount++;
					}
				}
			} else if (body.has("index")) {
				int idx = body.get("index").getAsInt();
				if (idx >= 0 && idx < widgets.size() && widgets.get(idx).widget() instanceof EditBox eb) {
					target = eb;
				}
			} else if (body.has("hint")) {
				String h = body.get("hint").getAsString().toLowerCase();
				for (PlaytestUiAuditor.WidgetRecord wr : widgets) {
					if (wr.widget() instanceof EditBox eb && wr.text().toLowerCase().contains(h)) {
						target = eb;
						break;
					}
				}
			}
			if (target == null) {
				for (PlaytestUiAuditor.WidgetRecord wr : widgets) {
					if (wr.widget() instanceof EditBox eb && eb.isVisible()) {
						target = eb;
						break;
					}
				}
			}
			if (target == null) return false;
			target.setFocused(true);
			target.setValue(text);
			return true;
		});
	}

	private JsonObject handleRunSuite(HttpExchange ex, JsonObject body) throws Exception {
		Path outDir = body.has("outDir")
				? Path.of(body.get("outDir").getAsString())
				: Path.of("tools/playtester/artifacts/latest_run").toAbsolutePath();
		return PlaytestScenarioRunner.runFullSuite(outDir);
	}
}
