package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticModules;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Visual-only Obsidian Minimalist Inventory Screen with 180 ms Kawase blur & pop-in cards.
 * Zero network or slot-handling modifications (100% server-safe).
 */
@Mixin(value = InventoryScreen.class, priority = 1100)
public abstract class MagneticInventoryMixin extends AbstractContainerScreen<InventoryMenu> {
	@Shadow
	private float xMouse;

	@Shadow
	private float yMouse;

	@Unique
	private MotionEngine.TimedValue magnetic$popInAnim;

	protected MagneticInventoryMixin() {
		super(null, null, null);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void magnetic$onInit(CallbackInfo ci) {
		if (this.magnetic$popInAnim == null) {
			this.magnetic$popInAnim = new MotionEngine.TimedValue(0.0F);
		} else {
			this.magnetic$popInAnim.snap(0.0F);
		}
		this.magnetic$popInAnim.setTarget(1.0F);
	}

	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void magnetic$extractModernBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
		if (!MagneticModules.isModernInventoryEnabled()) {
			return;
		}
		MotionEngine.beginFrame();
		Render2D.warmup();

		if (this.magnetic$popInAnim == null) {
			this.magnetic$popInAnim = new MotionEngine.TimedValue(0.0F);
			this.magnetic$popInAnim.setTarget(1.0F);
		}
		float t = this.magnetic$popInAnim.get();
		float scale = Mth.lerp(t, 0.94F, 1.0F);

		graphics.nextStratum();
		graphics.blurBeforeThisStratum();
		int dimAlpha = Math.round(t * 116.0F);
		graphics.fill(0, 0, this.width, this.height, (dimAlpha << 24) | 0x05060A);
		graphics.nextStratum();

		LauncherBridge.BridgeState bridge = LauncherBridge.getCachedState();
		int accent = MagneticTheme.resolveAccentColor(bridge);

		int xo = this.leftPos;
		int yo = this.topPos;
		int w = this.imageWidth;
		int h = this.imageHeight;
		float cx = xo + w * 0.5F;
		float cy = yo + h * 0.5F;

		graphics.pose().pushMatrix();
		graphics.pose().translate(cx, cy);
		graphics.pose().scale(scale, scale);
		graphics.pose().translate(-cx, -cy);

		// Outer Obsidian Minimalist card
		Render2D.drawFrostedGlassPanel(graphics, xo - 4.0F, yo - 4.0F, w + 8.0F, h + 8.0F, 12.0F,
			0xCC090A0E, MagneticTheme.GLASS_BORDER_BRIGHT, false);

		// 3D Player preview card
		Render2D.drawRoundedPanel(graphics, xo + 25.0F, yo + 7.0F, 51.0F, 72.0F, 8.0F,
			0x8806070B, MagneticTheme.withAlpha(accent, 48));

		// Subtle rounded slot backgrounds at exact vanilla slot positions
		for (Slot slot : this.menu.slots) {
			if (!slot.isActive()) continue;
			float sx = xo + slot.x;
			float sy = yo + slot.y;
			Render2D.drawRoundedPanel(graphics, sx, sy, 16.0F, 16.0F, 4.0F, 0x6E12141C, 0x16FFFFFF);
		}

		if (this.minecraft != null && this.minecraft.player != null) {
			InventoryScreen.extractEntityInInventoryFollowsMouse(
				graphics, xo + 26, yo + 8, xo + 75, yo + 78, 30, 0.0625F, this.xMouse, this.yMouse, this.minecraft.player
			);
		}

		graphics.pose().popMatrix();
		ci.cancel();
	}
}
