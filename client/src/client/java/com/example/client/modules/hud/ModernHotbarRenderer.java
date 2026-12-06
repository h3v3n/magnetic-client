package com.example.client.modules.hud;

import com.example.client.modules.MagneticModules;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Modern Hotbar shared by both MC versions (the version mixins only supply the vanilla slot/item drawer).
 *
 * <p>Uses the same surface language as the ClickGUI / HUD widgets: dark translucent glass, 1 px hairline
 * border, 9 px outer radius, faint 18×18 slot wells and an accent selection pill. The pill glides between slots
 * on the Hyprland curve in 90 ms (2× the UI default, snappy for PvP) while its trailing edge lags slightly behind, so it stretches in the direction of
 * travel and settles back to a single slot. All geometry is integer-aligned to the vanilla item positions so
 * nothing drifts or clips at any GUI scale. Bar footprint is unchanged (186×26, 2 px above the screen edge),
 * keeping vitals / XP layouts that are anchored to it intact.</p>
 */
public final class ModernHotbarRenderer {
	@FunctionalInterface
	public interface SlotDrawer {
		void draw(int x, int y, ItemStack stack, int seed);
	}

	public static final float BAR_W = 186.0F;
	public static final float BAR_H = 26.0F;
	private static final float PITCH = 20.0F;
	private static final float RADIUS = 9.0F;
	private static final float WELL_RADIUS = 5.0F;

	private static final MotionEngine.TimedValue SLOT_ANIM = new MotionEngine.TimedValue(0.0F, MotionEngine.DURATION_NANOS / 2L);
	private static float trailing = Float.NaN;

	private ModernHotbarRenderer() {
	}

	public static void render(Minecraft mc, GuiGraphicsExtractor graphics, Player player, int accent, boolean useBlur, SlotDrawer drawer) {
		int center = graphics.guiWidth() / 2;
		int screenH = graphics.guiHeight();
		int selected = Mth.clamp(player.getInventory().getSelectedSlot(), 0, 8);

		// ── Selection motion: eased leading edge + lagging trailing edge (elastic stretch) ──
		float prevTarget = SLOT_ANIM.target();
		if (Math.abs(prevTarget - selected) >= 5.0F) {
			// Wrap-around scroll (8 ↔ 0): jump instead of sweeping across the whole bar
			SLOT_ANIM.snap(selected);
			trailing = selected;
		}
		SLOT_ANIM.setTarget(selected);
		float lead = SLOT_ANIM.get();
		if (Float.isNaN(trailing)) {
			trailing = lead;
		}
		trailing += (lead - trailing) * MotionEngine.smoothFactor(32.0F);
		trailing = Mth.clamp(trailing, lead - 1.2F, lead + 1.2F);
		if (Math.abs(trailing - lead) < 0.002F) {
			trailing = lead;
		}

		float barX = center - BAR_W * 0.5F;
		float barY = screenH - 28.0F;

		// ── Surface ──
		surface(graphics, barX, barY, BAR_W, BAR_H, RADIUS, useBlur);

		// ── Slot wells ──
		for (int slot = 0; slot < 9; slot++) {
			float wx = barX + 4.0F + slot * PITCH;
			Render2D.drawRoundedRect(graphics, wx, barY + 4.0F, 18.0F, 18.0F, WELL_RADIUS, 0x0FFFFFFF);
		}

		// ── Selection pill ──
		float from = Math.min(lead, trailing);
		float to = Math.max(lead, trailing);
		float pillX = barX + 3.0F + from * PITCH;
		float pillW = PITCH + (to - from) * PITCH;
		float pillY = barY + 3.0F;
		float pillH = BAR_H - 6.0F;
		Render2D.drawRoundedOutline(graphics, pillX - 1.5F, pillY - 1.5F, pillW + 3.0F, pillH + 3.0F, 8.0F, 2.0F,
			MagneticTheme.withAlpha(accent, 46));
		Render2D.drawRoundedPanel(graphics, pillX, pillY, pillW, pillH, 6.5F,
			MagneticTheme.withAlpha(accent, 44), MagneticTheme.withAlpha(accent, 210));
		// Accent tick along the bottom edge of the selected slot
		float tickW = 8.0F;
		Render2D.drawRoundedRect(graphics, pillX + (pillW - tickW) * 0.5F, pillY + pillH - 2.5F, tickW, 1.5F, 0.75F,
			MagneticTheme.withAlpha(accent, 230));

		// ── Items ──
		for (int slot = 0; slot < 9; slot++) {
			drawer.draw(Math.round(barX + 5.0F + slot * PITCH), Math.round(barY + 5.0F), player.getInventory().getItem(slot), slot + 1);
		}

		// ── Offhand (opposite to the main arm, like vanilla) ──
		boolean offhandLeft = player.getMainArm().getOpposite() == HumanoidArm.LEFT;
		ItemStack offhand = player.getOffhandItem();
		if (!offhand.isEmpty()) {
			float ox = offhandLeft ? (barX - 30.0F) : (barX + BAR_W + 4.0F);
			surface(graphics, ox, barY, 26.0F, BAR_H, RADIUS, useBlur);
			Render2D.drawRoundedRect(graphics, ox + 4.0F, barY + 4.0F, 18.0F, 18.0F, WELL_RADIUS, 0x0FFFFFFF);
			drawer.draw(Math.round(ox + 5.0F), Math.round(barY + 5.0F), offhand, 10);
		}

		// ── Attack cooldown gauge (main-arm side, never overlapping the offhand card) ──
		if (mc.options.attackIndicator().get() == AttackIndicatorStatus.HOTBAR) {
			float strength = player.getAttackStrengthScale(0.0F);
			if (strength < 1.0F) {
				float gw = 10.0F;
				float gx = offhandLeft ? (barX + BAR_W + 4.0F) : (barX - 4.0F - gw);
				surface(graphics, gx, barY, gw, BAR_H, 5.0F, useBlur);
				float trackH = BAR_H - 8.0F;
				float trackX = gx + (gw - 4.0F) * 0.5F;
				Render2D.drawRoundedRect(graphics, trackX, barY + 4.0F, 4.0F, trackH, 2.0F, 0x1CFFFFFF);
				float fillH = Math.max(4.0F, trackH * Mth.clamp(strength, 0.0F, 1.0F));
				Render2D.drawRoundedRect(graphics, trackX, barY + 4.0F + trackH - fillH, 4.0F, fillH, 2.0F,
					MagneticTheme.withAlpha(accent, 225));
			}
		}
	}

	private static void surface(GuiGraphicsExtractor graphics, float x, float y, float w, float h, float r, boolean useBlur) {
		if (useBlur) {
			Render2D.drawFrostedGlassPanel(graphics, x, y, w, h, r, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER, false);
		} else {
			Render2D.drawRoundedPanel(graphics, x, y, w, h, r, MagneticTheme.GLASS_TINT_DARK, MagneticTheme.GLASS_BORDER);
		}
	}

	/** Whether the blurred glass surface can be used this frame. */
	public static boolean blurAvailable(boolean blurTextureReady) {
		return MagneticModules.config().hudRealTimeBlur
			&& !com.example.client.modules.compat.OptimizationCompat.isIrisShaderActive()
			&& blurTextureReady;
	}
}
