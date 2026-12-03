package com.example.client.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;

/**
 * Contract for animated overlay views rendered inside MagneticTitleScreen's
 * 3-column layout. All coordinates are in virtual 1600x900 space.
 */
public interface OverlayView {
	void onOpen(MagneticTitleScreen parent);

	default void onClose() {
	}

	default void tick() {
	}

	void render(GuiGraphicsExtractor graphics, float vMouseX, float vMouseY, float dtSeconds, float animStep,
				float morphProgress, float centerX, float centerY, float centerW, float centerH, int accentColor);

	boolean mouseClicked(float vMouseX, float vMouseY, int button);

	default boolean mouseReleased(float vMouseX, float vMouseY, int button) {
		return false;
	}

	default boolean mouseDragged(float vMouseX, float vMouseY, int button, double dx, double dy) {
		return false;
	}

	default boolean mouseScrolled(float vMouseX, float vMouseY, double horizontal, double vertical) {
		return false;
	}

	default boolean charTyped(CharacterEvent event) {
		return false;
	}

	default boolean keyPressed(KeyEvent event) {
		return false;
	}

	default boolean hasActiveModal() {
		return false;
	}

	default boolean capturesInput() {
		return false;
	}
}
