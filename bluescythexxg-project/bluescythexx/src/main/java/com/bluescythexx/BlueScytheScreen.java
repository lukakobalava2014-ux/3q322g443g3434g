package com.bluescythexx;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class BlueScytheScreen extends Screen {
	private static final int PANEL_W = 250;
	private static final int HEADER_H = 46;
	private static final int PAD = 10;
	private static final int ROW_H = 22;
	private static final int ROW_GAP = 4;
	private static final int FOOTER_H = 34;
	private static final int MAX_ROWS = 7;

	private static final int COL_BORDER = 0xFF2D7DFF;
	private static final int COL_PANEL = 0xFF070A12;
	private static final int COL_HEADER = 0xFF0B1220;
	private static final int COL_ROW = 0xFF0D1424;
	private static final int COL_ROW_HOVER = 0xFF15233F;
	private static final int COL_TEXT = 0xFFE6EEFF;
	private static final int COL_TEXT_DIM = 0xFF6F86B3;
	private static final int COL_ACCENT = 0xFF4DA3FF;
	private static final int COL_TRACK_OFF = 0xFF1A2236;

	private static final String[] TAB_NAMES = {"ESP", "COMBAT"};
	private static int tab = 0;

	private record Row(String label, int color, BooleanSupplier get, Consumer<Boolean> set) {
	}

	public BlueScytheScreen() {
		super(Component.literal("B L U E S C Y T H E X"));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private static List<Row> rows() {
		List<Row> rows = new ArrayList<>();
		if (tab == 0) {
			rows.add(new Row("ESP", COL_ACCENT, () -> BlueScytheXX.enabled, v -> BlueScytheXX.enabled = v));
			for (SpawnerType type : SpawnerType.values()) {
				rows.add(new Row(type.label, type.argb, () -> type.enabled, v -> type.enabled = v));
			}
		} else {
			rows.add(new Row("Mace Swap", COL_ACCENT, () -> BlueScytheXX.maceSwap, v -> BlueScytheXX.maceSwap = v));
			rows.add(new Row("Stun Slam", COL_ACCENT, () -> BlueScytheXX.stunSlam, v -> BlueScytheXX.stunSlam = v));
			rows.add(new Row("Crystal Swap", COL_ACCENT, () -> BlueScytheXX.crystalSwap, v -> BlueScytheXX.crystalSwap = v));
			rows.add(new Row("Cart Swap", COL_ACCENT, () -> BlueScytheXX.cartSwap, v -> BlueScytheXX.cartSwap = v));
		}
		return rows;
	}

	private int panelH() {
		return HEADER_H + PAD + MAX_ROWS * (ROW_H + ROW_GAP) + FOOTER_H;
	}

	private int panelX() {
		return (this.width - PANEL_W) / 2;
	}

	private int panelY() {
		return (this.height - panelH()) / 2;
	}

	private int rowX() {
		return panelX() + PAD;
	}

	private int rowW() {
		return PANEL_W - PAD * 2;
	}

	private int rowY(int index) {
		return panelY() + HEADER_H + PAD + index * (ROW_H + ROW_GAP);
	}

	private int tabX(int i) {
		return panelX() + PAD + i * 70;
	}

	private int tabY() {
		return panelY() + 22;
	}

	@Override
	protected void init() {
		// Invisible click targets. The pretty drawing is done in render(), on top of them.
		for (int i = 0; i < TAB_NAMES.length; i++) {
			final int index = i;
			addRenderableWidget(Button.builder(Component.empty(), b -> {
				tab = index;
				rebuildWidgets();
			}).bounds(tabX(i), tabY(), 64, 16).build());
		}

		List<Row> rows = rows();
		for (int i = 0; i < rows.size(); i++) {
			Row row = rows.get(i);
			addRenderableWidget(Button.builder(Component.empty(), b -> row.set().accept(!row.get().getAsBoolean()))
					.bounds(rowX(), rowY(i), rowW(), ROW_H).build());
		}

		if (tab == 0) {
			int halfW = (rowW() - 6) / 2;
			int fy = rowY(rows.size()) + 2;
			addRenderableWidget(Button.builder(Component.empty(), b -> setAllTypes(true))
					.bounds(rowX(), fy, halfW, 20).build());
			addRenderableWidget(Button.builder(Component.empty(), b -> setAllTypes(false))
					.bounds(rowX() + halfW + 6, fy, halfW, 20).build());
		}
	}

	private static void setAllTypes(boolean value) {
		for (SpawnerType type : SpawnerType.values()) {
			type.enabled = value;
		}
	}

	private static boolean inside(int mx, int my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		// Background + (invisible) widgets first, then our own drawing on top of them.
		super.render(g, mouseX, mouseY, partialTick);

		int px = panelX();
		int py = panelY();
		int ph = panelH();

		// Panel with a blue outline
		g.fill(px - 1, py - 1, px + PANEL_W + 1, py + ph + 1, COL_BORDER);
		g.fill(px, py, px + PANEL_W, py + ph, COL_PANEL);

		// Header
		g.fill(px, py, px + PANEL_W, py + HEADER_H, COL_HEADER);
		g.fill(px, py + HEADER_H - 2, px + PANEL_W, py + HEADER_H, COL_BORDER);
		g.drawString(this.font, Component.literal("B L U E S C Y T H E X").withStyle(ChatFormatting.BOLD), px + PAD, py + 7, COL_ACCENT, false);

		// Tabs
		for (int i = 0; i < TAB_NAMES.length; i++) {
			boolean selected = tab == i;
			boolean hover = inside(mouseX, mouseY, tabX(i), tabY(), 64, 16);
			g.fill(tabX(i), tabY(), tabX(i) + 64, tabY() + 16, selected ? COL_BORDER : (hover ? COL_ROW_HOVER : COL_ROW));
			int tx = tabX(i) + (64 - this.font.width(TAB_NAMES[i])) / 2;
			g.drawString(this.font, TAB_NAMES[i], tx, tabY() + 4, selected ? 0xFFFFFFFF : COL_TEXT_DIM, false);
		}

		// Rows
		List<Row> rows = rows();
		for (int i = 0; i < rows.size(); i++) {
			Row row = rows.get(i);
			drawRow(g, mouseX, mouseY, i, row.label(), row.color(), row.get().getAsBoolean());
		}

		if (tab == 0) {
			int halfW = (rowW() - 6) / 2;
			int fy = rowY(rows.size()) + 2;
			drawFooterButton(g, mouseX, mouseY, rowX(), fy, halfW, "ALL ON");
			drawFooterButton(g, mouseX, mouseY, rowX() + halfW + 6, fy, halfW, "ALL OFF");
		} else {
			int sy = rowY(rows.size()) + 4;
			g.drawString(this.font, "Status:", rowX(), sy, COL_TEXT_DIM, false);
			g.drawString(this.font, BlueScytheXX.combatStatus(), rowX(), sy + 11, BlueScytheXX.combatAllowed() ? COL_ACCENT : 0xFFD95C5C, false);
			g.drawString(this.font, "Bind Crystal/Cart swap keys in Controls.", rowX(), sy + 26, COL_TEXT_DIM, false);
		}
	}

	private void drawRow(GuiGraphics g, int mouseX, int mouseY, int index, String label, int stripeColor, boolean on) {
		int x = rowX();
		int y = rowY(index);
		int w = rowW();
		boolean hover = inside(mouseX, mouseY, x, y, w, ROW_H);

		g.fill(x, y, x + w, y + ROW_H, hover ? COL_ROW_HOVER : COL_ROW);
		g.fill(x, y, x + 3, y + ROW_H, stripeColor);
		g.drawString(this.font, label, x + 10, y + (ROW_H - 8) / 2, on ? COL_TEXT : COL_TEXT_DIM, false);

		// Toggle switch
		int tw = 28;
		int th = 12;
		int tx = x + w - tw - 8;
		int ty = y + (ROW_H - th) / 2;
		g.fill(tx, ty, tx + tw, ty + th, on ? COL_BORDER : COL_TRACK_OFF);
		int knobX = on ? tx + tw - th + 1 : tx + 1;
		g.fill(knobX, ty + 1, knobX + th - 2, ty + th - 1, on ? 0xFFFFFFFF : 0xFF5A6A8C);
	}

	private void drawFooterButton(GuiGraphics g, int mouseX, int mouseY, int x, int y, int w, String text) {
		boolean hover = inside(mouseX, mouseY, x, y, w, 20);
		g.fill(x, y, x + w, y + 20, hover ? COL_BORDER : COL_HEADER);
		g.fill(x, y, x + w, y + 1, COL_BORDER);
		g.fill(x, y + 19, x + w, y + 20, COL_BORDER);
		g.fill(x, y, x + 1, y + 20, COL_BORDER);
		g.fill(x + w - 1, y, x + w, y + 20, COL_BORDER);
		int tx = x + (w - this.font.width(text)) / 2;
		g.drawString(this.font, text, tx, y + 6, COL_TEXT, false);
	}
}
