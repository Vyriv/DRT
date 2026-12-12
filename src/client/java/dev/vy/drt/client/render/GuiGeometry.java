package dev.vy.drt.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix3x2fc;

/** Position/color quads in vanilla GUI winding order. Edge coverage spans one physical pixel. */
sealed interface GuiGeometry {
	void draw(Mesh mesh);

	record Panel(float x, float y, float width, float height, float radius, int fill, int border) implements GuiGeometry {
		private static final int STEPS = 6;
		private static final float[] COS = new float[STEPS + 1];
		static {
			for (int i = 0; i < STEPS; i++) COS[i] = (float) Math.cos(Math.PI * i / (2 * STEPS));
		}

		@Override public void draw(Mesh mesh) {
			float half = Math.min(width, height) / 2;
			float r = Math.clamp(radius, 0, half);
			float aa = Math.min(mesh.pixel / 2, half);
			if ((fill >>> 24) != 0) {
				band(mesh, r, aa, -aa, fill, fill & 0xFFFFFF, true);
			}
			if ((border >>> 24) == 0 || half <= 0.5F) return;
			aa = Math.min(aa, 0.5F);
			int transparent = border & 0xFFFFFF;
			band(mesh, r, aa, -aa, border, transparent, false);
			if (1 - aa > aa) band(mesh, r, 1 - aa, aa, border, border, false);
			band(mesh, r, Math.min(half, 1 + aa), 1 - aa, transparent, border, false);
		}

		// Walk the inner and outer contours together. No intermediate point lists or native buffers.
		private void band(Mesh mesh, float r, float inner, float outer, int innerColor, int outerColor, boolean solid) {
			float ir = Math.max(0, r - inner);
			float or = Math.max(0, r - outer);
			float ix = x + inner + ir;
			float iy = y + inner;
			float ox = x + outer + or;
			float oy = y + outer;
			for (int corner = 0; corner < 4; corner++) {
				boolean right = corner == 0 || corner == 1;
				boolean bottom = corner == 1 || corner == 2;
				float cx = right ? x + width : x;
				float cy = bottom ? y + height : y;
				float sx = right ? 1 : -1;
				float sy = bottom ? 1 : -1;
				for (int step = 0; step <= STEPS; step++) {
					int index = (corner & 1) == 0 ? step : STEPS - step;
					float dx = 1 - COS[STEPS - index];
					float dy = 1 - COS[index];
					float nextIx = cx - sx * (inner + ir * dx);
					float nextIy = cy - sy * (inner + ir * dy);
					float nextOx = cx - sx * (outer + or * dx);
					float nextOy = cy - sy * (outer + or * dy);
					if (solid) {
						// The last two vertices coincide to represent a triangle in a quad pipeline.
						mesh.vertex(ix, iy, innerColor);
						mesh.vertex(x + width / 2, y + height / 2, innerColor);
						mesh.vertex(nextIx, nextIy, innerColor);
						mesh.vertex(nextIx, nextIy, innerColor);
					}
					mesh.strip(ix, iy, nextIx, nextIy, nextOx, nextOy, ox, oy, innerColor, outerColor);
					ix = nextIx;
					iy = nextIy;
					ox = nextOx;
					oy = nextOy;
				}
			}
		}
	}

	record Line(float x0, float y0, float x1, float y1, float width, int color) implements GuiGeometry {
		@Override public void draw(Mesh mesh) {
			mesh.line(x0, y0, x1, y1, width, color);
		}
	}

	record Graph(float[] xs, float[] ys, int count, float baseline, boolean stepped, int stroke, int fill)
		implements GuiGeometry {
		@Override public void draw(Mesh mesh) {
			if ((fill >>> 24) != 0) path(mesh, true);
			if ((stroke >>> 24) != 0) path(mesh, false);
		}

		// Bound tessellation for long histories. Within each physical pixel column
		// keep both ends and both extrema, in order. Hover lookup still uses all samples.
		private void path(Mesh mesh, boolean area) {
			int previous = 0;
			if (!area) mesh.roundJoin(xs[0], ys[0], stroke);
			for (int first = 0; first < count; ) {
				int low = first;
				int high = first;
				int end = first + 1;
				float edge = ((float) Math.floor(xs[first] / mesh.pixel) + 1) * mesh.pixel;
				while (end < count && xs[end] < edge) {
					if (ys[end] < ys[low]) low = end;
					if (ys[end] > ys[high]) high = end;
					end++;
				}
				if (previous != first) segment(mesh, previous, first, area);
				previous = first;
				int earlier = Math.min(low, high);
				int later = Math.max(low, high);
				if (earlier > previous) {
					segment(mesh, previous, earlier, area);
					previous = earlier;
				}
				if (later > previous) {
					segment(mesh, previous, later, area);
					previous = later;
				}
				if (end - 1 > previous) segment(mesh, previous, end - 1, area);
				previous = end - 1;
				first = end;
			}
		}

		private void segment(Mesh mesh, int from, int to, boolean area) {
			float y = stepped ? ys[from] : ys[to];
			if (area) {
				mesh.area(xs[from], ys[from], xs[to], y, baseline, fill);
				return;
			}
			mesh.line(xs[from], ys[from], xs[to], y, 1.2F, stroke);
			if (stepped && y != ys[to]) {
				mesh.line(xs[to], y, xs[to], ys[to], 1.2F, stroke);
				mesh.roundJoin(xs[to], y, stroke);
			}
			mesh.roundJoin(xs[to], ys[to], stroke);
		}
	}

	record Mesh(VertexConsumer vertices, Matrix3x2fc pose, float pixel) {
		void vertex(float x, float y, int color) {
			vertices.addVertexWith2DPose(pose, x, y).setColor(color);
		}

		void strip(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int a, int b) {
			vertex(x0, y0, a);
			vertex(x1, y1, a);
			vertex(x2, y2, b);
			vertex(x3, y3, b);
		}

		void line(float x0, float y0, float x1, float y1, float width, int color) {
			float dx = x1 - x0;
			float dy = y1 - y0;
			float length = (float) Math.hypot(dx, dy);
			if (length == 0) return;
			float nx = -dy / length;
			float ny = dx / length;
			float inside = Math.max(0, (width - pixel) / 2);
			float outside = (width + pixel) / 2;
			if (width < pixel) color = (color & 0xFFFFFF) | (Math.round((color >>> 24) * width / pixel) << 24);
			int clear = color & 0xFFFFFF;
			if (inside > 0) lineBand(x0, y0, x1, y1, nx, ny, -inside, inside, color, color);
			lineBand(x0, y0, x1, y1, nx, ny, -outside, -inside, clear, color);
			lineBand(x0, y0, x1, y1, nx, ny, inside, outside, color, clear);
		}

		private void lineBand(float x0, float y0, float x1, float y1, float nx, float ny,
			float from, float to, int a, int b) {
			strip(x1 + nx * from, y1 + ny * from, x0 + nx * from, y0 + ny * from,
				x0 + nx * to, y0 + ny * to, x1 + nx * to, y1 + ny * to, a, b);
		}

		private static final float[] CIRCLE = {1, 0.707107F, 0, -0.707107F, -1, -0.707107F, 0, 0.707107F};

		void roundJoin(float x, float y, int color) {
			float inner = Math.max(0, 0.6F - pixel / 2);
			float outer = 0.6F + pixel / 2;
			float ix = x + inner;
			float iy = y;
			float ox = x + outer;
			float oy = y;
			for (int i = 1; i <= 8; i++) {
				float dx = CIRCLE[i % 8];
				float dy = CIRCLE[(i + 6) % 8];
				float nextIx = x + inner * dx;
				float nextIy = y + inner * dy;
				float nextOx = x + outer * dx;
				float nextOy = y + outer * dy;
				strip(ix, iy, x, y, nextIx, nextIy, nextIx, nextIy, color, color);
				strip(ix, iy, nextIx, nextIy, nextOx, nextOy, ox, oy, color, color & 0xFFFFFF);
				ix = nextIx;
				iy = nextIy;
				ox = nextOx;
				oy = nextOy;
			}
		}

		void area(float x0, float y0, float x1, float y1, float baseline, int color) {
			if (x0 == x1 || (y0 == baseline && y1 == baseline)) return;
			if ((y0 - baseline) * (y1 - baseline) < 0) {
				float crossing = x0 + (x1 - x0) * (baseline - y0) / (y1 - y0);
				area(x0, y0, crossing, baseline, baseline, color);
				area(crossing, baseline, x1, y1, baseline, color);
			} else if (y0 <= baseline && y1 <= baseline) {
				strip(x0, y0, x0, baseline, x1, baseline, x1, y1, color, color);
			} else {
				strip(x0, baseline, x0, y0, x1, y1, x1, baseline, color, color);
			}
		}
	}
}
