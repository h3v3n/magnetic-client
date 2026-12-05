package com.example.client.ui;

import com.example.client.render.Render2D;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * PNG icon set bundled in {@code assets/magnetic-client/textures/gui/icons/} (48×48, white on transparent).
 * Icons are tinted per draw call, so a single asset serves every state (idle / hover / active / accent).
 * Positions are snapped to the GUI pixel grid and icons are drawn at their requested size, which keeps them
 * crisp at every GUI scale (the 48 px source is always down-sampled, never magnified, up to GUI scale 3).
 */
public final class MagneticIcons {
	public static final Identifier BACK = icon("back");
	public static final Identifier SEARCH = icon("search");
	public static final Identifier SETTINGS = icon("settings");
	public static final Identifier HUD_EDITOR = icon("hud_editor");
	public static final Identifier CLOSE = icon("close");
	public static final Identifier LOGO = icon("logo");
	public static final Identifier CAT_ALL = icon("cat_all");
	public static final Identifier CAT_HUD = icon("cat_hud");
	public static final Identifier CAT_VISUAL = icon("cat_visual");
	public static final Identifier CAT_PVP = icon("cat_pvp");
	public static final Identifier CAT_QOL = icon("cat_qol");
	public static final Identifier CAT_COSMETICS = icon("cat_cosmetics");

	private MagneticIcons() {
	}

	private static Identifier icon(String name) {
		return Identifier.fromNamespaceAndPath("magnetic-client", "textures/gui/icons/" + name + ".png");
	}

	/** Draws {@code icon} as a {@code size}×{@code size} square with its top-left corner at (x, y), tinted by {@code color}. */
	public static void draw(GuiGraphicsExtractor graphics, Identifier icon, float x, float y, float size, int color) {
		if ((color >>> 24) == 0 || size <= 0.0F) {
			return;
		}
		Render2D.drawTextureId(graphics, Minecraft.getInstance(), icon,
			Math.round(x * 2.0F) * 0.5F, Math.round(y * 2.0F) * 0.5F, size, size, color);
	}

	/** Draws {@code icon} centred on (cx, cy). */
	public static void drawCentered(GuiGraphicsExtractor graphics, Identifier icon, float cx, float cy, float size, int color) {
		draw(graphics, icon, cx - size * 0.5F, cy - size * 0.5F, size, color);
	}
}
