package com.example.client.mixin;

import com.example.bridge.LauncherBridge;
import com.example.client.modules.MagneticModules;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Visual-only Modern Inventory screen, styled like the ClickGUI / HUD (dark translucent glass, hairline
 * borders, 18×18 rounded slot frames, grouped sections, accent highlight on the selected hotbar slot).
 *
 * <p>Everything is drawn in the exact vanilla screen space (no pose scaling), so slot frames always line up
 * with the items vanilla renders on top of them at every GUI scale; the open animation is a fade of the dim
 * layer and the accent rim only. Zero network or slot-handling modifications (100% server-safe).</p>
 */
@Mixin(value = InventoryScreen.class, priority = 1100)
public abstract class MagneticInventoryMixin extends AbstractContainerScreen<InventoryMenu> {
	@Unique
	private static final int SLOT_FILL = 0x7A0E0E14;
	@Unique
	private static final int SLOT_BORDER = 0x14FFFFFF;
	@Unique
	private static final int GROUP_FILL = 0x330E0E14;
	@Unique
	private static final int GROUP_BORDER = 0x0FFFFFFF;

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

		// Outer glass card (same tint / border / radius language as the ClickGUI panels)
		Render2D.drawFrostedGlassPanel(graphics, xo - 4.0F, yo - 4.0F, w + 8.0F, h + 8.0F, 12.0F,
			MagneticTheme.GLASS_TINT_DARK, MagneticTheme.GLASS_BORDER, false);
		if (t < 0.999F) {
			// Accent rim that fades out as the screen settles
			Render2D.drawRoundedOutline(graphics, xo - 4.0F, yo - 4.0F, w + 8.0F, h + 8.0F, 12.0F, 1.25F,
				MagneticTheme.withAlpha(accent, Math.round(120.0F * (1.0F - t))));
		}

		// Player preview card
		Render2D.drawRoundedPanel(graphics, xo + 25.0F, yo + 7.0F, 51.0F, 72.0F, 8.0F,
			GROUP_FILL, MagneticTheme.withAlpha(accent, 40));

		// Section groups: crafting (grid + result) and the full inventory (main + hotbar, split by a hairline).
		// Armor / offhand columns keep plain slot frames – vanilla leaves no room to group them without touching
		// the player preview card.
		int n = this.menu.slots.size();
		if (n >= 46) {
			magnetic$group(graphics, xo, yo, 0, 4);
			magnetic$group(graphics, xo, yo, 9, 44);
			Slot lastMain = this.menu.slots.get(35);
			Slot firstHotbar = this.menu.slots.get(36);
			float sepY = yo + ((lastMain.y + 17.0F) + (firstHotbar.y - 1.0F)) * 0.5F - 0.5F;
			Render2D.drawRoundedRect(graphics, xo + 10.0F, sepY, w - 20.0F, 1.0F, 0.5F, 0x14FFFFFF);
			// Minimal chevron between the crafting grid and its result
			Slot grid = this.menu.slots.get(2);
			Slot out = this.menu.slots.get(0);
			float cx = xo + ((grid.x + 17.0F) + (out.x - 3.0F)) * 0.5F + 1.0F;
			float cy = yo + out.y + 8.0F;
			Render2D.drawDiagonalDivider(graphics, cx - 1.0F, cy - 4.0F, 4.0F, -2.0F, 1.5F, MagneticTheme.TEXT_MUTED);
			Render2D.drawDiagonalDivider(graphics, cx - 1.0F, cy, 4.0F, 2.0F, 1.5F, MagneticTheme.TEXT_MUTED);
		}

		int selectedHotbar = this.minecraft != null && this.minecraft.player != null
			? 36 + this.minecraft.player.getInventory().getSelectedSlot() : -1;
		for (int i = 0; i < n; i++) {
			Slot slot = this.menu.slots.get(i);
			if (!slot.isActive()) {
				continue;
			}
			float sx = xo + slot.x - 1.0F;
			float sy = yo + slot.y - 1.0F;
			boolean result = i == 0 && n >= 46;
			if (result) {
				// Crafting output: slightly larger, accent-tinted frame
				Render2D.drawRoundedPanel(graphics, sx - 2.0F, sy - 2.0F, 22.0F, 22.0F, 6.0F,
					MagneticTheme.withAlpha(accent, 22), MagneticTheme.withAlpha(accent, 90));
			}
			int border = i == selectedHotbar ? MagneticTheme.withAlpha(accent, 150) : SLOT_BORDER;
			Render2D.drawRoundedPanel(graphics, sx, sy, 18.0F, 18.0F, 4.5F, SLOT_FILL, border);
		}

		if (this.minecraft != null && this.minecraft.player != null) {
			InventoryScreen.extractEntityInInventoryFollowsMouse(
				graphics, xo + 26, yo + 8, xo + 75, yo + 78, 30, 0.0625F, this.xMouse, this.yMouse, this.minecraft.player
			);
		}
		ci.cancel();
	}

	/** Vanilla draws the "Crafting" title in dark grey (unreadable on glass) – redraw it in the client palette. */
	@Inject(method = "extractLabels", at = @At("HEAD"), cancellable = true)
	private void magnetic$extractModernLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		if (!MagneticModules.isModernInventoryEnabled()) {
			return;
		}
		SmoothFontRenderer.regular().drawString(graphics, this.title.getString(),
			this.titleLabelX, this.titleLabelY - 1.0F, 8.0F, MagneticTheme.TEXT_SECONDARY);
		ci.cancel();
	}

	@Unique
	private void magnetic$group(GuiGraphicsExtractor graphics, int xo, int yo, int from, int to) {
		float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
		boolean any = false;
		for (int i = from; i <= to; i++) {
			Slot slot = this.menu.slots.get(i);
			if (!slot.isActive()) {
				continue;
			}
			any = true;
			minX = Math.min(minX, slot.x - 1.0F);
			minY = Math.min(minY, slot.y - 1.0F);
			maxX = Math.max(maxX, slot.x + 17.0F);
			maxY = Math.max(maxY, slot.y + 17.0F);
		}
		if (!any) {
			return;
		}
		float pad = 3.0F;
		Render2D.drawRoundedPanel(graphics, xo + minX - pad, yo + minY - pad,
			maxX - minX + pad * 2.0F, maxY - minY + pad * 2.0F, 7.0F, GROUP_FILL, GROUP_BORDER);
	}
}
