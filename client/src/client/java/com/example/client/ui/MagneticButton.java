package com.example.client.ui;

import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/**
 * Custom dark-UI smoked-glass rounded button using SmoothFontRenderer
 * and smooth hover interpolation. Operates in virtual 1600x900 space.
 */
public class MagneticButton {
	private static final int DEFAULT_FILL = 0xBD111114;
	private static final int HOVER_FILL = 0xE618181D;
	private static final int DEFAULT_BORDER = 0x18FFFFFF;
	private static final int HOVER_BORDER = 0xFFF4F4F5;
	private static final int DEFAULT_TEXT = 0xFFD4D4D8;
	private static final int HOVER_TEXT = 0xFFFFFFFF;
	private static final int SUBTITLE_TEXT = 0xFFA1A1AA;

	private float x;
	private float y;
	private float width;
	private float height;
	private String label;
	private String subtitle;
	private final float radius;
	private final float fontSize;
	private final Runnable onClick;

	private float hoverProgress;
	private int accentBorderColor = HOVER_BORDER;
	private float alpha = 1.0F;
	private boolean active = false;

	public MagneticButton(float x, float y, float width, float height, String label, float radius, float fontSize, Runnable onClick) {
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
		this.label = label;
		this.radius = radius;
		this.fontSize = fontSize;
		this.onClick = onClick;
	}

	public void setBounds(float x, float y, float width, float height) {
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
	}

	public float getX() { return this.x; }
	public float getY() { return this.y; }
	public float getWidth() { return this.width; }
	public float getHeight() { return this.height; }

	public void setAlpha(float alpha) {
		this.alpha = Math.max(0.0F, Math.min(1.0F, alpha));
	}

	public void setActive(boolean active) {
		this.active = active;
	}

	public void setLabel(String label) {
		this.label = label;
	}

	public void setSubtitle(String subtitle) {
		this.subtitle = subtitle;
	}

	public void setAccentBorderColor(int accentBorderColor) {
		this.accentBorderColor = accentBorderColor;
	}

	public boolean isHovered(double virtualMouseX, double virtualMouseY) {
		return this.alpha > 0.2F
			&& virtualMouseX >= this.x && virtualMouseX < this.x + this.width
			&& virtualMouseY >= this.y && virtualMouseY < this.y + this.height;
	}

	public void render(GuiGraphicsExtractor graphics, float virtualMouseX, float virtualMouseY, float step) {
		if (this.alpha <= 0.01F || this.width <= 1.0F || this.height <= 1.0F) {
			return;
		}
		boolean hovered = isHovered(virtualMouseX, virtualMouseY);
		float target = (hovered || this.active) ? 1.0F : 0.0F;
		this.hoverProgress += (target - this.hoverProgress) * Math.min(1.0F, step);

		int fillColor = Render2D.multiplyAlpha(Render2D.lerpColor(DEFAULT_FILL, HOVER_FILL, this.hoverProgress), this.alpha);
		int borderColor = Render2D.multiplyAlpha(Render2D.lerpColor(DEFAULT_BORDER, this.accentBorderColor, this.hoverProgress), this.alpha);
		int textColor = Render2D.multiplyAlpha(Render2D.lerpColor(DEFAULT_TEXT, HOVER_TEXT, this.hoverProgress), this.alpha);

		if (this.hoverProgress > 0.04F) {
			int glowAlpha = Math.round(0x30 * this.hoverProgress * this.alpha);
			int glowColor = Render2D.withAlpha(this.accentBorderColor, glowAlpha);
			Render2D.drawRoundedOutline(graphics, this.x - 1.5F, this.y - 1.5F, this.width + 3.0F, this.height + 3.0F,
				this.radius + 1.5F, 2.0F, glowColor);
		}

		Render2D.drawRoundedBlurPanel(graphics, this.x, this.y, this.width, this.height, this.radius, fillColor, borderColor);
		Render2D.drawCursorRevealGlow(graphics, this.x, this.y, this.width, this.height, this.radius,
			virtualMouseX, virtualMouseY, (0.4F + 0.65F * this.hoverProgress) * this.alpha);

		SmoothFontRenderer font = SmoothFontRenderer.bold();
		float cx = this.x + this.width * 0.5F;
		float lineH = font.getLineHeight(this.fontSize);

		if (this.subtitle == null || this.subtitle.isEmpty()) {
			float ty = this.y + (this.height - lineH) * 0.5F;
			font.drawCenteredString(graphics, this.label, cx, ty, this.fontSize, textColor);
		} else {
			float subSize = this.fontSize * 0.72F;
			float subH = SmoothFontRenderer.regular().getLineHeight(subSize);
			float totalH = lineH + subH + 2.0F;
			float startY = this.y + (this.height - totalH) * 0.5F;
			font.drawCenteredString(graphics, this.label, cx, startY, this.fontSize, textColor);
			int subColor = Render2D.multiplyAlpha(SUBTITLE_TEXT, this.alpha);
			SmoothFontRenderer.regular().drawCenteredString(graphics, this.subtitle, cx, startY + lineH + 2.0F, subSize, subColor);
		}
	}

	public boolean mouseClicked(double virtualMouseX, double virtualMouseY, int button) {
		if (button == 1 && isHovered(virtualMouseX, virtualMouseY)) {
			Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
			if (this.onClick != null) {
				this.onClick.run();
			}
			return true;
		}
		return false;
	}
}
