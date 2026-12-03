package com.example.client.mixin;

import com.example.client.modules.hud.ScreenshotManager;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.function.Consumer;

/**
 * Intercepts Screenshot.grab callback to read back the saved PNG thumbnail
 * for Screenshot Preview HUD (180 ms slide) and trigger optional PNG clipboard copy.
 */
@Mixin(value = Screenshot.class, priority = 1100)
public class ScreenshotMixin {
	@ModifyVariable(
		method = "grab(Ljava/io/File;Ljava/lang/String;Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V",
		at = @At("HEAD"),
		argsOnly = true
	)
	private static Consumer<Component> magnetic$wrapScreenshotCallback(Consumer<Component> original) {
		return component -> {
			try {
				File savedFile = extractSavedFile(component);
				if (savedFile != null && savedFile.isFile()) {
					try (InputStream in = Files.newInputStream(savedFile.toPath())) {
						NativeImage thumb = NativeImage.read(in);
						ScreenshotManager.onScreenshotSaved(savedFile, thumb);
					}
				}
			} catch (Throwable ignored) {
			}
			if (original != null) {
				original.accept(component);
			}
		};
	}

	private static File extractSavedFile(Component component) {
		if (component == null) {
			return null;
		}
		if (component.getStyle().getClickEvent() instanceof ClickEvent.OpenFile openFile) {
			return openFile.file();
		}
		for (Component child : component.getSiblings()) {
			File nested = extractSavedFile(child);
			if (nested != null) {
				return nested;
			}
		}
		return null;
	}
}
