package com.flopper.mediacraft.playtest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;

/**
 * Inspects open Minecraft Screens to enumerate interactive widgets and detect layout bugs
 * (out-of-bounds widgets, overlapping widgets, overflowing text labels, zero-size widgets).
 */
public final class PlaytestUiAuditor {
	public record WidgetRecord(
			int index,
			AbstractWidget widget,
			String className,
			String text,
			int x,
			int y,
			int width,
			int height,
			boolean active,
			boolean visible,
			String editBoxValue
	) {
		JsonObject toJson() {
			JsonObject obj = new JsonObject();
			obj.addProperty("index", index);
			obj.addProperty("class", className);
			obj.addProperty("text", text);
			obj.addProperty("x", x);
			obj.addProperty("y", y);
			obj.addProperty("width", width);
			obj.addProperty("height", height);
			obj.addProperty("active", active);
			obj.addProperty("visible", visible);
			if (editBoxValue != null) {
				obj.addProperty("value", editBoxValue);
			}
			return obj;
		}
	}

	private PlaytestUiAuditor() {
	}

	public static List<WidgetRecord> collectWidgets(Screen screen) {
		List<WidgetRecord> out = new ArrayList<>();
		if (screen == null) {
			return out;
		}
		int idx = 0;
		for (GuiEventListener child : screen.children()) {
			if (child instanceof AbstractWidget w) {
				String text = w.getMessage() != null ? w.getMessage().getString() : "";
				String val = (w instanceof EditBox eb) ? eb.getValue() : null;
				out.add(new WidgetRecord(
						idx++,
						w,
						w.getClass().getSimpleName(),
						text,
						w.getX(),
						w.getY(),
						w.getWidth(),
						w.getHeight(),
						w.isActive(),
						w.isVisible(),
						val
				));
			}
		}
		return out;
	}

	public static JsonObject audit(Minecraft mc, Screen screen) {
		JsonObject out = new JsonObject();
		if (screen == null) {
			out.addProperty("open", false);
			out.addProperty("screenClass", "");
			out.add("widgets", new JsonArray());
			out.add("issues", new JsonArray());
			return out;
		}
		out.addProperty("open", true);
		out.addProperty("screenClass", screen.getClass().getName());
		out.addProperty("screenSimpleName", screen.getClass().getSimpleName());
		out.addProperty("screenWidth", screen.width);
		out.addProperty("screenHeight", screen.height);

		List<WidgetRecord> widgets = collectWidgets(screen);
		JsonArray wArr = new JsonArray();
		JsonArray issues = new JsonArray();

		for (WidgetRecord wr : widgets) {
			wArr.add(wr.toJson());
			if (!wr.visible) continue;

			String label = wr.text.isEmpty() ? (wr.className + "#" + wr.index) : ("\"" + wr.text + "\"");

			if (wr.width <= 0 || wr.height <= 0) {
				issues.add(issue("zero_size", "Widget " + label + " has non-positive size " + wr.width + "x" + wr.height));
			}
			if (wr.x < 0 || wr.y < 0 || wr.x + wr.width > screen.width || wr.y + wr.height > screen.height) {
				issues.add(issue("out_of_bounds", "Widget " + label + " at [" + wr.x + "," + wr.y + ","
						+ (wr.x + wr.width) + "," + (wr.y + wr.height) + "] extends outside screen "
						+ screen.width + "x" + screen.height));
			}
			if ((wr.widget instanceof Button || wr.widget instanceof AbstractSliderButton)
					&& !wr.text.isEmpty() && mc != null && mc.font != null) {
				int textW = mc.font.width(wr.text);
				if (textW > wr.width - 4) {
					issues.add(issue("text_overflow", "Label " + label + " width " + textW
							+ "px overflows widget width " + wr.width + "px"));
				}
			}
		}

		for (int i = 0; i < widgets.size(); i++) {
			WidgetRecord a = widgets.get(i);
			if (!a.visible || a.width <= 0 || a.height <= 0) continue;
			for (int j = i + 1; j < widgets.size(); j++) {
				WidgetRecord b = widgets.get(j);
				if (!b.visible || b.width <= 0 || b.height <= 0) continue;
				int ix0 = Math.max(a.x, b.x);
				int iy0 = Math.max(a.y, b.y);
				int ix1 = Math.min(a.x + a.width, b.x + b.width);
				int iy1 = Math.min(a.y + a.height, b.y + b.height);
				if (ix1 > ix0 && iy1 > iy0) {
					int area = (ix1 - ix0) * (iy1 - iy0);
					if (area > 4) {
						String la = a.text.isEmpty() ? (a.className + "#" + a.index) : ("\"" + a.text + "\"");
						String lb = b.text.isEmpty() ? (b.className + "#" + b.index) : ("\"" + b.text + "\"");
						issues.add(issue("overlap", "Widgets " + la + " and " + lb
								+ " overlap by " + (ix1 - ix0) + "x" + (iy1 - iy0) + "px"));
					}
				}
			}
		}

		out.add("widgets", wArr);
		out.add("issues", issues);
		return out;
	}

	private static JsonObject issue(String type, String message) {
		JsonObject o = new JsonObject();
		o.addProperty("type", type);
		o.addProperty("message", message);
		return o;
	}
}
