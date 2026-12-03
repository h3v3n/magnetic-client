package com.example.client.mixin;

import com.example.client.ui.MagneticTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Intercepts screen transitions on Minecraft 26.1.2's Minecraft.setScreen(Screen)
 * to replace the vanilla TitleScreen with MagneticTitleScreen while keeping
 * vanilla OptionsScreen completely intact.
 */
@Mixin(value = Minecraft.class, priority = 1100)
public class MinecraftClientMixin {
	@Shadow
	@Nullable
	public ClientLevel level;

	@ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
	private Screen magnetic$replaceTitleScreen(Screen screen) {
		if (screen instanceof TitleScreen && !(screen instanceof MagneticTitleScreen)) {
			return new MagneticTitleScreen();
		}
		if (screen == null && this.level == null) {
			return new MagneticTitleScreen();
		}
		return screen;
	}
}
