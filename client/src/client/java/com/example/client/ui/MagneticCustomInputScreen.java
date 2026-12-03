package com.example.client.ui;

import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * Internal hook interface allowing Mixin-styled vanilla screens (ConnectScreen, CreateWorldScreen)
 * to handle Liquid Glass mouse and text input without duplicating Mojang backend state.
 */
public interface MagneticCustomInputScreen {
	boolean magnetic$mouseClicked(MouseButtonEvent event, boolean doubleClick);

	default boolean magnetic$charTyped(CharacterEvent event) {
		return false;
	}
}
