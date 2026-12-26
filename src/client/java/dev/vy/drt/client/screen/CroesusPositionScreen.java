package dev.vy.drt.client.screen;

import dev.vy.drt.client.render.DrtUiText;
import dev.vy.drt.client.render.RoundedUiRenderer;
import dev.vy.drt.client.tracker.CroesusLayout;
import dev.vy.drt.client.tracker.DungeonRunTrackerFeature;
import dev.vy.drt.config.CroesusPosition;
import dev.vy.drt.config.DrtConfigManager;
import dev.vy.drt.config.DrtTheme;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

public final class CroesusPositionScreen extends Screen {
	private static final int BUTTON_W = 56, BUTTON_H = 18;
	private static final int INVENTORY_W = 176, INVENTORY_H = 222;
	private final DungeonRunTrackerFeature tracker;
	private final Screen parent;
	private final List<ItemStack> icons = List.of(new ItemStack(Items.BEDROCK), new ItemStack(Items.OBSIDIAN),
		new ItemStack(Items.EMERALD_BLOCK), new ItemStack(Items.DIAMOND_BLOCK), new ItemStack(Items.GOLD_BLOCK),
		new ItemStack(Items.OAK_LOG));
	private final ItemStack back = new ItemStack(Items.ARROW);
	private final ItemStack close = new ItemStack(Items.BARRIER);
	private final ItemStack key = new ItemStack(Items.TRIPWIRE_HOOK);
	private CroesusPosition position = DrtConfigManager.getConfig().croesusOverlayPosition;
	private boolean dragging;
	private int grabX, grabY;

	public CroesusPositionScreen(DungeonRunTrackerFeature tracker, Screen parent) {
		super(Component.literal("Croesus Overlay"));
		this.tracker = tracker;
		this.parent = parent;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {}

	private CroesusLayout panel() {
		return CroesusLayout.place(width, height, inventoryLeft() + INVENTORY_W, inventoryTop(), position,
			CroesusLayout.offers(font.lineHeight, icons.size(), true, true));
	}

	private int inventoryLeft() {
		return (width - INVENTORY_W) / 2;
	}

	private int inventoryTop() {
		return (height - INVENTORY_H) / 2;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		g.fill(0, 0, width, height, 0xE0090A13);
		drawInventory(g);
		g.nextStratum();
		CroesusLayout frame = panel();
		boolean hover = dragging || frame.contains(mouseX, mouseY);
		RoundedUiRenderer.fillBordered(g, frame.x() - 3, frame.y() - 3, frame.width() + 6, frame.height() + 6, 4,
			DrtTheme.color("control.borderActive", 0xFF829AF5), hover ? 0xFF1A203B : 0xF20B0D18);
		tracker.drawCroesusPreview(Minecraft.getInstance(), g, frame, icons);
		if (dragging) return;

		g.nextStratum();
		int y = controlsY(frame);
		int x = width - BUTTON_W * 2 - 12;
		String hint = "Drag the profit panel to move it";
		if (font.width(hint) + 14 < x && (y >= frame.y() + frame.height() || y + BUTTON_H <= frame.y())) {
			RoundedUiRenderer.fill(g, 4, y, font.width(hint) + 10, BUTTON_H, 4, 0xFF101326);
			g.text(font, hint, 8, DrtUiText.centeredTextY(font, y, BUTTON_H), 0xFFE5E7F0, true);
		}
		button(g, x, y, "Reset", mouseX, mouseY);
		button(g, x + BUTTON_W + 4, y, "Done", mouseX, mouseY);
	}

	// Keep the toolbar away from the panel, including at the bottom-right corner.
	private int controlsY(CroesusLayout frame) {
		return frame.y() + frame.height() > height - BUTTON_H - 10 ? 6 : height - BUTTON_H - 6;
	}

	private void button(GuiGraphicsExtractor g, int x, int y, String label, int mx, int my) {
		boolean hover = containsButton(x, y, mx, my);
		int fill = hover ? DrtTheme.color("control.hover", 0xFF1D2139) : DrtTheme.color("control.background", 0xFF171B30);
		RoundedUiRenderer.fillBordered(g, x, y, BUTTON_W, BUTTON_H, 4,
			DrtTheme.color("control.border", 0xFF475580), fill);
		g.centeredText(font, label, x + BUTTON_W / 2, DrtUiText.centeredTextY(font, y, BUTTON_H), 0xFFE5E7F0);
	}

	private boolean containsButton(int x, int y, int mx, int my) {
		return mx >= x && mx < x + BUTTON_W && my >= y && my < y + BUTTON_H;
	}

	private void drawInventory(GuiGraphicsExtractor g) {
		int x = inventoryLeft(), y = inventoryTop();
		RoundedUiRenderer.fillBordered(g, x, y, INVENTORY_W, INVENTORY_H, 4, 0xFF373737, 0xFFC6C6C6);
		g.text(font, "Master Catacombs - Floor VII", x + 8, y + 6, 0xFF404040, false);
		g.text(font, "Inventory", x + 8, y + 128, 0xFF404040, false);
		for (int i = 0; i < 90; i++) {
			int sx = x + 8 + i % 9 * 18;
			int sy = y + 18 + i / 9 * 18 + (i >= 54 ? 14 : 0) + (i >= 81 ? 4 : 0);
			g.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xFFFFFFFF);
			g.fill(sx - 1, sy - 1, sx + 16, sy + 16, 0xFF373737);
			g.fill(sx, sy, sx + 16, sy + 16, i < 54 ? 0xFF303039 : 0xFF8B8B8B);
			if (i >= 20 && i < 20 + icons.size()) g.item(icons.get(i - 20), sx, sy);
			if (i == 48) g.item(back, sx, sy);
			if (i == 49) g.item(close, sx, sy);
			if (i == 81) g.item(key, sx, sy);
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != 0) return false;
		int mx = (int) event.x(), my = (int) event.y();
		CroesusLayout frame = panel();
		int x = width - BUTTON_W * 2 - 12;
		int y = controlsY(frame);
		if (containsButton(x, y, mx, my)) {
			position = CroesusPosition.DEFAULT;
			DrtConfigManager.updateCroesusPosition(position);
		} else if (containsButton(x + BUTTON_W + 4, y, mx, my)) {
			onClose();
		} else if (frame.contains(mx, my)) {
			dragging = true;
			grabX = mx - frame.x();
			grabY = my - frame.y();
		} else return false;
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (!dragging || event.button() != 0) return false;
		move(event);
		return true;
	}

	private void move(MouseButtonEvent event) {
		CroesusLayout frame = panel();
		int x = (int) event.x() - grabX;
		int y = (int) event.y() - grabY;
		if (x != frame.x() || y != frame.y()) position = frame.drag(width, height, x, y, position);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (!dragging || event.button() != 0) return false;
		move(event);
		dragging = false;
		DrtConfigManager.updateCroesusPosition(position);
		return true;
	}

	@Override
	public void removed() {
		if (dragging) DrtConfigManager.updateCroesusPosition(position);
		dragging = false;
		super.removed();
	}

	@Override
	public void onClose() {
		dragging = false;
		DrtConfigManager.updateCroesusPosition(position);
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}
}
