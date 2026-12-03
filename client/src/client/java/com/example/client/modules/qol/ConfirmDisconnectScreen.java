package com.example.client.modules.qol;

import com.example.bridge.LauncherBridge;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Obsidian Minimalist confirmation screen for Confirm Disconnect (#46) when modal mode is selected.
 */
public class ConfirmDisconnectScreen extends Screen {
	private final @Nullable Screen parent;
	private final MotionEngine.TimedValue openAnim = new MotionEngine.TimedValue(0.0F);
	private float btnConfirmX, btnConfirmY, btnCancelX, btnCancelY, btnW, btnH;

	public ConfirmDisconnectScreen(@Nullable Screen parent) {
		super(Component.literal(com.example.client.ui.MagneticI18n.tr("Confirm Disconnect", "Potwierdź wyjście")));
		this.parent = parent;
	}

	@Override
	protected void init() {
		super.init();
		Render2D.warmup();
		SmoothFontRenderer.warmup();
		this.openAnim.snap(0.0F);
		this.openAnim.setTarget(1.0F);
	}

	@Override
	public void onClose() {
		com.example.client.compat.McCompat.setScreen(this.minecraft, this.parent);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		this.extractBlurredBackground(graphics);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		MotionEngine.beginFrame();
		float t = this.openAnim.get();
		if (t < 0.04F) t = 0.04F;
		int accent = MagneticTheme.resolveAccentColor(LauncherBridge.getCachedState());
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		SmoothFontRenderer regular = SmoothFontRenderer.regular();

		float targetW = 300.0F;
		float targetH = 128.0F;
		float pw = 40.0F + (targetW - 40.0F) * t;
		float ph = 40.0F + (targetH - 40.0F) * t;
		float px = (this.width - pw) * 0.5F;
		float py = (this.height - ph) * 0.5F;

		Render2D.drawFrostedGlassPanel(graphics, px, py, pw, ph, 14.0F, MagneticTheme.GLASS_TINT, MagneticTheme.GLASS_BORDER_BRIGHT);
		if (t < 0.60F) {
			return;
		}

		bold.drawString(graphics, com.example.client.ui.MagneticI18n.tr("Confirm Disconnect", "Potwierdź rozłączenie"), px + 18.0F, py + 16.0F, 12.0F, MagneticTheme.TEXT_PRIMARY);
		regular.drawString(graphics, com.example.client.ui.MagneticI18n.tr("Leave this world or server?", "Czy na pewno chcesz opuścić ten świat lub serwer?"), px + 18.0F, py + 38.0F, 8.8F, MagneticTheme.TEXT_SECONDARY);

		this.btnW = (pw - 46.0F) * 0.5F;
		this.btnH = 30.0F;
		this.btnCancelX = px + 18.0F;
		this.btnCancelY = py + ph - 46.0F;
		this.btnConfirmX = this.btnCancelX + this.btnW + 10.0F;
		this.btnConfirmY = this.btnCancelY;

		boolean hovCancel = mouseX >= this.btnCancelX && mouseX <= this.btnCancelX + this.btnW
			&& mouseY >= this.btnCancelY && mouseY <= this.btnCancelY + this.btnH;
		boolean hovConfirm = mouseX >= this.btnConfirmX && mouseX <= this.btnConfirmX + this.btnW
			&& mouseY >= this.btnConfirmY && mouseY <= this.btnConfirmY + this.btnH;

		MagneticTheme.drawPillButton(graphics, bold, this.btnCancelX, this.btnCancelY, this.btnW, this.btnH,
			com.example.client.ui.MagneticI18n.tr("Cancel", "Anuluj"), 9.0F, false, hovCancel, false, accent);
		MagneticTheme.drawPillButton(graphics, bold, this.btnConfirmX, this.btnConfirmY, this.btnW, this.btnH,
			com.example.client.ui.MagneticI18n.tr("Disconnect", "Tak, rozłącz"), 9.0F, false, hovConfirm, true, 0xFFEF4444);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		float mx = (float) event.x();
		float my = (float) event.y();
		if (mx >= this.btnCancelX && mx <= this.btnCancelX + this.btnW && my >= this.btnCancelY && my <= this.btnCancelY + this.btnH) {
			this.onClose();
			return true;
		}
		if (mx >= this.btnConfirmX && mx <= this.btnConfirmX + this.btnW && my >= this.btnConfirmY && my <= this.btnConfirmY + this.btnH) {
			this.minecraft.getReportingContext().draftReportHandled(
				this.minecraft, this, () -> this.minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE), true
			);
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_ESCAPE) {
			this.onClose();
			return true;
		}
		return super.keyPressed(event);
	}
}
