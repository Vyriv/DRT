package dev.vy.drt.client.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.joml.Matrix3x2f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuiShapeTest {
	private static final GuiGeometry PANEL = new GuiGeometry.Panel(0, 0, 30, 20, 5, 0xAABBCCDD, 0xFF102030);

	@Test
	void extractionSnapshotsPoseAndAppliesScissorInScreenSpace() {
		var pose = new Matrix3x2f().translate(12, 8).scale(0.5F);
		var clip = new ScreenRectangle(15, 10, 6, 4);
		var shape = GuiShape.extract(PANEL, pose, clip, 4, -1, -1, 31, 21);
		pose.identity();
		assertEquals(12, shape.pose().m20());
		assertEquals(clip, shape.scissorArea());
		assertEquals(clip, shape.bounds());
		assertEquals(0.5F, shape.pixelWidth());
		assertNull(GuiShape.extract(PANEL, pose, new ScreenRectangle(50, 80, 5, 6), 1, -1, -1, 31, 21));
		var resized = GuiShape.extract(PANEL, pose, null, 1, -1, -1, 31, 21);
		assertEquals(1, resized.pixelWidth());
		assertNull(resized.scissorArea());
		assertEquals(0.5F, shape.pixelWidth());
	}

	@Test
	void vanillaGuiAcceptsUntexturedGeometryAndDropsItOnReset() {
		var state = new GuiRenderState();
		var shape = GuiShape.extract(PANEL, new Matrix3x2f(), null, 2, -1, -1, 31, 21);
		assertSame(RenderPipelines.GUI, shape.pipeline());
		assertEquals(TextureSetup.noTexture(), shape.textureSetup());
		state.addGuiElement(shape);
		var elements = new java.util.ArrayList<Object>();
		state.forEachElement(elements::add, GuiRenderState.TraverseRange.ALL);
		assertEquals(java.util.List.of(shape), elements);
		state.reset();
		state.forEachElement(element -> fail("Frame retained geometry after reset"), GuiRenderState.TraverseRange.ALL);
	}

	@Test
	void nativeGuiBufferAcceptsRoundedPanelsAntialiasingAndTransparentEdges() {
		try (var memory = new ByteBufferBuilder(4096)) {
			var bytes = build(memory, PANEL, 3);
			boolean transparent = false;
			boolean fill = false;
			boolean border = false;
			for (int vertex = 0; vertex < bytes.remaining(); vertex += 16) {
				int alpha = Byte.toUnsignedInt(bytes.get(vertex + 15));
				transparent |= alpha == 0;
				fill |= alpha == 0xAA;
				border |= alpha == 0xFF;
			}
			assertTrue(transparent && fill && border);
			assertFalse(covered(bytes, 0.1F, 0.1F));
			assertTrue(covered(bytes, 15, 10));
			assertTrue(covered(bytes, 0.5F, 10));
		}
	}

	@Test
	void graphFillSplitsAtZeroAndSteppedSegmentsRetainTheirHeight() {
		float[] xs = {0, 20};
		float[] ys = {0, 20};
		try (var memory = new ByteBufferBuilder(4096)) {
			var sloped = build(memory, new GuiGeometry.Graph(xs, ys, 2, 10, false, 0, -1), 2);
			assertTrue(covered(sloped, 3, 6));
			assertTrue(covered(sloped, 17, 14));
			assertFalse(covered(sloped, 3, 14));
			var stepped = build(memory, new GuiGeometry.Graph(xs, ys, 2, 10, true, -1, -1), 2);
			assertTrue(covered(stepped, 17, 6));
			assertFalse(covered(stepped, 17, 14));
			assertTrue(covered(stepped, 20, 17));
			build(memory, new GuiGeometry.Line(8, 5, 2, 3, 1, 0xAAFF3300), 1);
		}
	}

	@Test
	void denseGraphRetainsBothExtremesWithoutEmittingEveryPoint() {
		float[] xs = new float[10000];
		float[] ys = new float[xs.length];
		for (int i = 0; i < xs.length; i++) {
			xs[i] = 5 + i / 50000F;
			ys[i] = 10;
		}
		ys[150] = 2;
		ys[8000] = 18;
		try (var memory = new ByteBufferBuilder(4096)) {
			var data = build(memory, new GuiGeometry.Graph(xs, ys, xs.length, 10, false, -1, -1), 2);
			assertTrue(data.remaining() < 8192);
			assertTrue(covered(data, xs[150], 2));
			assertTrue(covered(data, xs[8000], 18));
		}
	}

	private static ByteBuffer build(ByteBufferBuilder memory, GuiGeometry geometry, int scale) {
		var shape = GuiShape.extract(geometry, new Matrix3x2f(), null, scale, -2, -2, 32, 22);
		var pipeline = shape.pipeline();
		//? if >=26.2 {
		var buffer = new BufferBuilder(memory, pipeline.getPrimitiveTopology(), pipeline.getVertexFormatBinding(0));
		//?} else {
		/*var buffer = new BufferBuilder(memory, pipeline.getVertexFormatMode(), pipeline.getVertexFormat());
		*///?}
		shape.buildVertices(buffer);
		try (var mesh = buffer.buildOrThrow()) {
			int count = mesh.drawState().vertexCount();
			assertEquals(0, count % 4);
			assertEquals(count / 4 * 6, mesh.drawState().indexCount());
			var bytes = mesh.vertexBuffer();
			assertEquals(count * 16, bytes.remaining());
			var copy = ByteBuffer.allocate(bytes.remaining()).order(ByteOrder.nativeOrder()).put(bytes).flip();
			for (int quad = 0; quad < count * 16; quad += 64) {
				assertTrue(winding(copy, quad, quad + 16, quad + 32) <= 0.0001F);
				assertTrue(winding(copy, quad, quad + 32, quad + 48) <= 0.0001F);
			}
			return copy;
		}
	}

	private static float winding(ByteBuffer bytes, int a, int b, int c) {
		return cross(bytes, a, b, bytes.getFloat(c), bytes.getFloat(c + 4));
	}

	private static float cross(ByteBuffer bytes, int a, int b, float x, float y) {
		float ax = bytes.getFloat(a);
		float ay = bytes.getFloat(a + 4);
		return (bytes.getFloat(b) - ax) * (y - ay) - (bytes.getFloat(b + 4) - ay) * (x - ax);
	}

	private static boolean covered(ByteBuffer bytes, float x, float y) {
		for (int a = 0; a < bytes.remaining(); a += 64) {
			for (int b = a + 16; b <= a + 32; b += 16) {
				int c = b + 16;
				if (winding(bytes, a, b, c) < 0 && cross(bytes, a, b, x, y) <= 0
					&& cross(bytes, b, c, x, y) <= 0 && cross(bytes, c, a, x, y) <= 0) return true;
			}
		}
		return false;
	}
}
