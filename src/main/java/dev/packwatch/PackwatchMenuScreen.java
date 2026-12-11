package dev.packwatch;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Small in-game settings panel opened by /pw menu. */
public final class PackwatchMenuScreen extends Screen {
	private static final int PANEL = 0xE0101010;
	private static final int ACCENT = 0xFFFFAA00;

	public PackwatchMenuScreen() {
		super(Component.literal("Packwatch"));
	}

	@Override
	protected void init() {
		int x = this.width / 2 - 100;
		int y = 54;
		int gap = 25;
		addToggle(x, y, "HUD", Packwatch.hudEnabled, value -> Packwatch.hudEnabled = value);
		addToggle(x, y + gap, "ESP", Packwatch.espEnabled, value -> Packwatch.espEnabled = value);
		addToggle(x, y + gap * 2, "XP boxes", Packwatch.orbEspEnabled, value -> Packwatch.orbEspEnabled = value);
		addToggle(x, y + gap * 3, "Hide other Chiefs", Packwatch.hideEnabled, value -> Packwatch.hideEnabled = value);
		addToggle(x, y + gap * 4, "Auto record", Packwatch.autoRecord, value -> Packwatch.autoRecord = value);
		addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
				.bounds(x, y + gap * 5 + 8, 200, 20).build());
	}

	private void addToggle(int x, int y, String name, boolean initial, java.util.function.Consumer<Boolean> setter) {
		Button[] button = new Button[1];
		boolean[] state = {initial};
		button[0] = Button.builder(label(name, state[0]), ignored -> {
			state[0] = !state[0];
			setter.accept(state[0]);
			button[0].setMessage(label(name, state[0]));
		}).bounds(x, y, 200, 20).build();
		addRenderableWidget(button[0]);
	}

	private static Component label(String name, boolean on) {
		return Component.literal(name + ": " + (on ? "ON" : "OFF"));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
		// Screen.extractRenderStateWithTooltipAndSubtitles already drew the background
		// for this frame. A second background call throws "Can only blur once per frame".
		int left = this.width / 2 - 112;
		int top = 16;
		int right = this.width / 2 + 112;
		int bottom = 224;
		graphics.fill(left, top, right, bottom, PANEL);
		graphics.fill(left, top, left + 4, bottom, ACCENT);
		graphics.centeredText(this.font, this.title, this.width / 2, 24, ACCENT);
		graphics.centeredText(this.font, Component.literal("Click a setting to toggle it"),
				this.width / 2, 38, 0xFFB0B0B0);
		super.extractRenderState(graphics, mouseX, mouseY, partial);
		graphics.centeredText(this.font, Component.literal("XP boxes: bright boxes around every nearby experience orb"),
				this.width / 2, 216, 0xFF8FE88F);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
