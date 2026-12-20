package com.flopper.mediacraft.playtest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Lightweight Log4j2 ring buffer capturing WARN, ERROR, and FATAL runtime logs for automated checks.
 */
public final class PlaytestLogCapture {
	public record Entry(String timestamp, String level, String logger, String message, String throwable) {
		JsonObject toJson() {
			JsonObject obj = new JsonObject();
			obj.addProperty("timestamp", timestamp);
			obj.addProperty("level", level);
			obj.addProperty("logger", logger);
			obj.addProperty("message", message);
			if (throwable != null && !throwable.isEmpty()) {
				obj.addProperty("throwable", throwable);
			}
			return obj;
		}
	}

	private static final int MAX_ENTRIES = 500;
	private static final Deque<Entry> ERRORS = new ArrayDeque<>();
	private static final Deque<Entry> WARNINGS = new ArrayDeque<>();
	private static boolean installed = false;

	private PlaytestLogCapture() {
	}

	public static synchronized void install() {
		if (installed) {
			return;
		}
		installed = true;
		try {
			LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
			Configuration cfg = ctx.getConfiguration();
			AbstractAppender appender = new AbstractAppender(
					"mediacraft-playtest-log-capture",
					null,
					PatternLayout.createDefaultLayout(cfg),
					false,
					Property.EMPTY_ARRAY
			) {
				@Override
				public void append(LogEvent event) {
					Level lvl = event.getLevel();
					if (lvl == null) return;
					boolean isErr = lvl.isMoreSpecificThan(Level.ERROR);
					boolean isWarn = !isErr && lvl.isMoreSpecificThan(Level.WARN);
					if (!isErr && !isWarn) return;

					String msg = event.getMessage() != null ? event.getMessage().getFormattedMessage() : "";
					String errStr = null;
					Throwable t = event.getThrown();
					if (t != null) {
						StringBuilder sb = new StringBuilder();
						sb.append(t.getClass().getName()).append(": ").append(t.getMessage());
						StackTraceElement[] st = t.getStackTrace();
						for (int i = 0; i < Math.min(6, st.length); i++) {
							sb.append("\n  at ").append(st[i]);
						}
						errStr = sb.toString();
					}
					Entry e = new Entry(
							Instant.ofEpochMilli(event.getTimeMillis()).toString(),
							lvl.name(),
							event.getLoggerName(),
							msg,
							errStr
					);
					synchronized (PlaytestLogCapture.class) {
						Deque<Entry> target = isErr ? ERRORS : WARNINGS;
						if (target.size() >= MAX_ENTRIES) {
							target.removeFirst();
						}
						target.addLast(e);
					}
				}
			};
			appender.start();
			cfg.addAppender(appender);
			LoggerConfig root = cfg.getRootLogger();
			root.addAppender(appender, Level.WARN, null);
			ctx.updateLoggers();
		} catch (Throwable ignored) {
		}
	}

	public static synchronized int getErrorCount() {
		return ERRORS.size();
	}

	public static synchronized int getWarningCount() {
		return WARNINGS.size();
	}

	public static synchronized List<Entry> getErrors(int limit) {
		return tail(ERRORS, limit);
	}

	public static synchronized List<Entry> getWarnings(int limit) {
		return tail(WARNINGS, limit);
	}

	public static synchronized void clear() {
		ERRORS.clear();
		WARNINGS.clear();
	}

	public static synchronized JsonObject snapshotJson(int limit, boolean clearAfter) {
		JsonObject out = new JsonObject();
		JsonArray errArr = new JsonArray();
		for (Entry e : tail(ERRORS, limit)) {
			errArr.add(e.toJson());
		}
		JsonArray warnArr = new JsonArray();
		for (Entry e : tail(WARNINGS, limit)) {
			warnArr.add(e.toJson());
		}
		out.addProperty("errorCount", ERRORS.size());
		out.addProperty("warningCount", WARNINGS.size());
		out.add("errors", errArr);
		out.add("warnings", warnArr);
		if (clearAfter) {
			ERRORS.clear();
			WARNINGS.clear();
		}
		return out;
	}

	private static List<Entry> tail(Deque<Entry> q, int limit) {
		int n = limit <= 0 ? q.size() : Math.min(limit, q.size());
		List<Entry> all = new ArrayList<>(q);
		return all.subList(Math.max(0, all.size() - n), all.size());
	}
}
