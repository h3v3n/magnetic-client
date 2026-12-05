package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticModules;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the vanilla slot hover square with a smooth 180 ms animated rounded accent highlight that
 * matches the 18×18 slot frames of the Modern Inventory (and vanilla's own 18×18 slot cells).
 */
@Mixin(value = AbstractContainerScreen.class, priority = 1100)
public abstract class MagneticContainerHighlightMixin {
	@Shadow
	protected @Nullable Slot hoveredSlot;

	@Unique
	private MotionEngine.TimedValue magnetic$slotX;
	@Unique
	private MotionEngine.TimedValue magnetic$slotY;
	@Unique
	private boolean magnetic$hadHover = false;

	@Inject(method = "extractSlotHighlightBack", at = @At("HEAD"), cancellable = true)
	private void magnetic$modernHighlightBack(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (!MagneticModules.isModernInventoryEnabled()) {
			return;
		}
		if (this.hoveredSlot != null && this.hoveredSlot.isHighlightable()) {
			if (this.magnetic$slotX == null) {
				this.magnetic$slotX = new MotionEngine.TimedValue(this.hoveredSlot.x);
			}
			if (this.magnetic$slotY == null) {
				this.magnetic$slotY = new MotionEngine.TimedValue(this.hoveredSlot.y);
			}
			if (!this.magnetic$hadHover) {
				this.magnetic$slotX.snap(this.hoveredSlot.x);
				this.magnetic$slotY.snap(this.hoveredSlot.y);
				this.magnetic$hadHover = true;
			} else {
				this.magnetic$slotX.setTarget(this.hoveredSlot.x);
				this.magnetic$slotY.setTarget(this.hoveredSlot.y);
			}
			int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
			// Same 18×18 / 4.5 px frame as the Modern Inventory slot wells, so the highlight sits exactly on them
			Render2D.drawRoundedPanel(graphics, this.magnetic$slotX.get() - 1.0F, this.magnetic$slotY.get() - 1.0F,
				18.0F, 18.0F, 4.5F,
				MagneticTheme.withAlpha(accent, 52), MagneticTheme.withAlpha(accent, 200));
		} else {
			this.magnetic$hadHover = false;
		}
		ci.cancel();
	}

	@Inject(method = "extractSlotHighlightFront", at = @At("HEAD"), cancellable = true)
	private void magnetic$modernHighlightFront(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (MagneticModules.isModernInventoryEnabled()) {
			ci.cancel();
		}
	}
}
