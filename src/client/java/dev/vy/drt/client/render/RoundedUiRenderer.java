package dev.vy.drt.client.render;

import dev.vy.drt.config.ThemePreview;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Extract geometry in the same coordinate space and at the same layer as text and items. */
public final class RoundedUiRenderer {
	private RoundedUiRenderer() {}

	public static void fill(GuiGraphicsExtractor g, int x, int y, int width, int height, int radius, int color) {
		if (ThemePreview.active()) ThemePreview.record(x, y, width, height, color);
		panel(g, x, y, width, height, radius, ThemePreview.decode(color), 0);
	}

	public static void fillBordered(GuiGraphicsExtractor g, int x, int y, int width, int height, int radius,
		int borderColor, int fillColor) {
		if (ThemePreview.active()) ThemePreview.record(x, y, width, height, fillColor, borderColor);
		panel(g, x, y, width, height, radius, ThemePreview.decode(fillColor), ThemePreview.decode(borderColor));
	}

	private static void panel(GuiGraphicsExtractor g, int x, int y, int width, int height, int radius, int fill, int border) {
		if (width <= 0 || height <= 0 || ((fill | border) >>> 24) == 0) return;
		if (radius <= 0 && (border >>> 24) == 0) {
			g.fill(x, y, x + width, y + height, fill);
			return;
		}
		GuiShape.submit(g, new GuiGeometry.Panel(x, y, width, height, radius, fill, border),
			x - 1, y - 1, x + width + 1, y + height + 1);
	}

	public static void line(GuiGraphicsExtractor g, float x0, float y0, float x1, float y1, float width, int color) {
		if (ThemePreview.active()) {
			ThemePreview.record((int) Math.min(x0, x1) - 2, (int) Math.min(y0, y1) - 2,
				(int) Math.abs(x1 - x0) + 5, (int) Math.abs(y1 - y0) + 5, color);
		}
		color = ThemePreview.decode(color);
		if (width <= 0 || (color >>> 24) == 0 || (x0 == x1 && y0 == y1)) return;
		float margin = width * 0.5F + 1;
		GuiShape.submit(g, new GuiGeometry.Line(x0, y0, x1, y1, width, color),
			Math.min(x0, x1) - margin, Math.min(y0, y1) - margin,
			Math.max(x0, x1) + margin, Math.max(y0, y1) + margin);
	}

	/** The chart owns these read-only arrays and replaces them when its layout or data changes. */
	public static void graph(GuiGraphicsExtractor g, float[] xs, float[] ys, int count, float baseline,
		boolean stepped, int lineColor, int fillColor) {
		if (count < 2) return;
		float top = baseline;
		float bottom = baseline;
		for (int i = 0; i < count; i++) {
			top = Math.min(top, ys[i]);
			bottom = Math.max(bottom, ys[i]);
			if (i > 0 && ThemePreview.active()) {
				ThemePreview.record((int) xs[i - 1], (int) Math.min(ys[i - 1], ys[i]) - 3,
					Math.max(4, (int) (xs[i] - xs[i - 1])), (int) Math.abs(ys[i] - ys[i - 1]) + 7, lineColor, fillColor);
			}
		}
		GuiShape.submit(g, new GuiGeometry.Graph(xs, ys, count, baseline, stepped,
			ThemePreview.decode(lineColor), ThemePreview.decode(fillColor)),
			xs[0] - 2, top - 2, xs[count - 1] + 2, bottom + 2);
	}
}
