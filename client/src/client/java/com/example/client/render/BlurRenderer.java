package com.example.client.render;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Glassmorphism blur helper for Magnetic Client's dark UI.
 * Triggers Minecraft 26.3's native GPU blur pass between the background
 * stratum and the UI panels, and provides frosted glass surface accents.
 */
public final class BlurRenderer {
	private BlurRenderer() {
	}

	/**
	 * Applies a full-screen background blur pass before the current UI stratum.
	 * Call once after rendering the background and before rendering glass panels.
	 */
	public static void applyBackgroundBlur(GuiGraphicsExtractor graphics) {
		graphics.nextStratum();
		graphics.blurBeforeThisStratum();
	}

	/**
	 * Draws a subtle frosted-glass top rim and inner tint for glassmorphism panels.
	 */
	public static void drawFrostedOverlay(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius) {
		// Subtle top inner sheen
		Render2D.drawRoundedOutline(graphics, x + 0.75F, y + 0.75F, width - 1.5F, height - 1.5F,
			Math.max(1.0F, radius - 0.75F), 1.0F, 0x10FFFFFF);
	}
}
