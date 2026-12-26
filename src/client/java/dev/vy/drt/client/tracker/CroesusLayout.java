package dev.vy.drt.client.tracker;

import dev.vy.drt.config.CroesusPosition;
import java.util.ArrayList;
import java.util.List;

/** Screen coordinates outside the panel, unscaled GUI pixels inside it. */
public record CroesusLayout(int x, int y, int width, int height, float scale, List<Row> rows) {
	public static final int WIDTH = 178;
	private static final int MARGIN = 4;
	private static final int ICON = 16;
	private static final int LABEL_OFFSET = 4;

	public enum Part { CHESTS, OFFER, OPEN, NORMAL, KEY_OPEN, TITLE, ENTRY, VALUE, COST, KEY, KISMET, WHEEL, KUUDRA, PROFIT }

	public record Row(Part part, int index, int top, int height) {
		// An inventory icon starts four pixels above the label.
		public int textY() {
			return top + LABEL_OFFSET;
		}
	}

	public static List<Row> offers(int fontHeight, int count, boolean normal, boolean key) {
		List<Row> rows = new ArrayList<>(count + 4);
		int line = fontHeight + 2;
		int stride = Math.max(ICON, line + 4);
		rows.add(new Row(Part.CHESTS, 0, 0, line + 4));
		int top = line + 8;
		for (int i = 0; i < count; i++, top += stride) rows.add(new Row(Part.OFFER, i, top, stride));
		if (normal || key) {
			top += 8;
			rows.add(new Row(Part.OPEN, 0, top, line + 4));
			top += line + 6;
			if (normal) rows.add(new Row(Part.NORMAL, 0, top, stride));
			if (key) rows.add(new Row(Part.KEY_OPEN, 0, normal ? top + stride : top, stride));
		}
		return rows;
	}

	public static List<Row> breakdown(int fontHeight, int count, boolean key, boolean kismet, boolean wheel, boolean kuudra) {
		List<Row> rows = new ArrayList<>(count + 8);
		int line = fontHeight + 2;
		int stride = Math.max(ICON, line + 4);
		rows.add(new Row(Part.TITLE, 0, 0, stride));
		int top = stride + 4;
		for (int i = 0; i < count; i++, top += stride) rows.add(new Row(Part.ENTRY, i, top, stride));
		top += 8;
		rows.add(new Row(Part.VALUE, 0, top, line + 4));
		top += line + 8;
		rows.add(new Row(Part.COST, 0, top, line + 4));
		top += line + 4;
		if (key) {
			rows.add(new Row(Part.KEY, 0, top, stride));
			top += stride;
		}
		if (kismet) {
			rows.add(new Row(Part.KISMET, 0, top, stride));
			top += stride;
		}
		if (wheel) {
			rows.add(new Row(Part.WHEEL, 0, top, stride));
			top += stride;
		}
		if (kuudra) {
			rows.add(new Row(Part.KUUDRA, 0, top, stride));
			top += stride;
		}
		rows.add(new Row(Part.PROFIT, 0, top + 8, line + 4));
		return rows;
	}

	public static CroesusLayout place(int screenW, int screenH, int containerRight, int containerTop,
			CroesusPosition position, List<Row> rows) {
		int availableW = Math.max(1, screenW - MARGIN * 2);
		int availableH = Math.max(1, screenH - MARGIN * 2);
		Row last = rows.getLast();
		int fullHeight = last.top + last.height;
		float scale = Math.min(1f, Math.min((float) availableW / WIDTH, (float) availableH / fullHeight));
		int w = Math.min(availableW, (int) Math.ceil(WIDTH * scale));
		int h = Math.min(availableH, (int) Math.ceil(fullHeight * scale));
		int travelX = availableW - w;
		int travelY = availableH - h;
		int x = position.custom() ? (int) Math.round(position.x() * travelX) : containerRight + 8 - MARGIN;
		// Default placement follows the original first label, two pixels below the inventory top.
		int y = position.custom() ? (int) Math.round(position.y() * travelY) : containerTop + 2 - LABEL_OFFSET - MARGIN;
		return new CroesusLayout(MARGIN + Math.clamp(x, 0, travelX), MARGIN + Math.clamp(y, 0, travelY), w, h, scale, rows);
	}

	public CroesusPosition drag(int screenW, int screenH, int left, int top, CroesusPosition original) {
		return new CroesusPosition(true, fraction(left, screenW - width, original.x()),
			fraction(top, screenH - height, original.y()));
	}

	private static double fraction(int pixel, int space, double fallback) {
		int travel = space - 2 * MARGIN;
		return travel <= 0 ? fallback : Math.clamp((double) (pixel - MARGIN) / travel, 0, 1);
	}

	public boolean contains(int mx, int my) {
		return mx >= x && mx < x + width && my >= y && my < y + height;
	}

	public Row rowAt(int mx, int my) {
		if (!contains(mx, my)) return null;
		for (Row row : rows) {
			if (my >= y + Math.round(row.top * scale) && my < y + Math.round((row.top + row.height) * scale)) return row;
		}
		return null;
	}
}
