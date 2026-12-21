package dev.vy.updater;

import com.mojang.blaze3d.vertex.VertexConsumer;
//? if >=26.3 {
/*import com.mojang.renderpearl.api.pipeline.RenderPipeline;
*///?} else {
import com.mojang.blaze3d.pipeline.RenderPipeline;
//?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/** Minecraft owns the buffers, render pass, clipping, blending and backend selection. */
record UpdaterShape(UpdaterGeometry geometry, Matrix3x2fc pose, ScreenRectangle scissorArea,
	ScreenRectangle bounds, float pixelWidth) implements GuiElementRenderState {

	static void submit(GuiGraphicsExtractor graphics, UpdaterGeometry geometry, float left, float top, float right, float bottom) {
		var window = Minecraft.getInstance().getWindow();
		UpdaterShape shape = extract(geometry, graphics.pose(), graphics.scissorStack.peek(),
			window.getGuiScale(), left, top, right, bottom);
		if (shape != null) graphics.guiRenderState.addGuiElement(shape);
	}

	static UpdaterShape extract(UpdaterGeometry geometry, Matrix3x2fc transform, ScreenRectangle clip, int guiScale,
		float left, float top, float right, float bottom) {
		float scale = (float) Math.hypot(transform.m00(), transform.m01()) * guiScale;
		if (!(scale > 0) || !Float.isFinite(scale) || !Float.isFinite(left + top + right + bottom)) {
			return null;
		}
		int x = (int) Math.floor(left);
		int y = (int) Math.floor(top);
		ScreenRectangle bounds = new ScreenRectangle(x, y, (int) Math.ceil(right) - x, (int) Math.ceil(bottom) - y)
			.transformMaxBounds(transform);
		if (clip != null) bounds = clip.intersection(bounds);
		if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) return null;
		return new UpdaterShape(geometry, new Matrix3x2f(transform), clip, bounds, 1 / scale);
	}

	@Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
	@Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }

	@Override
	public void buildVertices(VertexConsumer vertices) {
		geometry.draw(new UpdaterGeometry.Mesh(vertices, pose, pixelWidth));
	}
}
