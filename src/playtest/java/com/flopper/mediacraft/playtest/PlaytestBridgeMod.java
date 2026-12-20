package com.flopper.mediacraft.playtest;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dev-only Fabric client bridge allowing external playtest scripts and AI sub-agents
 * to inspect, control, screenshot, and run automated E2E suites against a live MC 26.3 client.
 */
public final class PlaytestBridgeMod implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("mediacraft-playtest");

	private record TickWaiter(long targetTick, CompletableFuture<Long> future) {
	}

	private static final AtomicLong CLIENT_TICKS = new AtomicLong(0L);
	private static final List<TickWaiter> WAITERS = new CopyOnWriteArrayList<>();
	private static PlaytestHttpServer httpServer;

	@Override
	public void onInitializeClient() {
		if (!Boolean.getBoolean("mediacraft.playtest.enabled")) {
			return;
		}
		PlaytestLogCapture.install();
		int port = Integer.getInteger("mediacraft.playtest.port", 25599);
		String bind = System.getProperty("mediacraft.playtest.bind", "127.0.0.1");

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			long t = CLIENT_TICKS.incrementAndGet();
			if (!WAITERS.isEmpty()) {
				Iterator<TickWaiter> it = WAITERS.iterator();
				for (TickWaiter w : WAITERS) {
					if (t >= w.targetTick) {
						WAITERS.remove(w);
						w.future.complete(t);
					}
				}
			}
		});

		try {
			httpServer = new PlaytestHttpServer(bind, port);
			httpServer.start();
			LOGGER.info("MediaCraft Playtest Bridge listening on http://{}:{}", bind, port);
		} catch (Exception e) {
			LOGGER.error("Failed to start Playtest Bridge HTTP server on {}:{}", bind, port, e);
		}

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (httpServer != null) {
				httpServer.stop();
				httpServer = null;
			}
			for (TickWaiter w : WAITERS) {
				w.future.cancel(false);
			}
			WAITERS.clear();
		});
	}

	public static long getClientTicks() {
		return CLIENT_TICKS.get();
	}

	public static void waitTicks(int ticks) throws Exception {
		int safe = Math.max(1, ticks);
		long target = CLIENT_TICKS.get() + safe;
		CompletableFuture<Long> f = new CompletableFuture<>();
		WAITERS.add(new TickWaiter(target, f));
		f.get(Math.max(30, safe / 2 + 25), TimeUnit.SECONDS);
	}
}
