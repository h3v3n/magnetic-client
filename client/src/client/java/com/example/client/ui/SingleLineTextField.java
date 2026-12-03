package com.example.client.ui;

import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.TextFieldHelper;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.util.Mth;
import net.minecraft.util.StringUtil;

/**
 * Single-line text input helper backed by Minecraft's TextFieldHelper
 * with SDL3-compatible editing, clipboard paste truncation, and smooth caret rendering.
 */
public final class SingleLineTextField {
	private final int maxLength;
	private String value;
	private final TextFieldHelper helper;
	private int viewStart = 0;
	private boolean focused = false;

	public SingleLineTextField(String initialValue, int maxLength) {
		this.maxLength = Math.max(1, maxLength);
		this.value = sanitize(initialValue);
		this.helper = new TextFieldHelper(
			() -> this.value,
			val -> this.value = val,
			() -> sanitizeClipboard(Minecraft.getInstance()),
			text -> TextFieldHelper.setClipboardContents(Minecraft.getInstance(), text),
			val -> val.length() <= this.maxLength
		);
	}

	public String getText() {
		return this.value;
	}

	public void setText(String text) {
		this.value = sanitize(text);
		this.viewStart = 0;
		this.helper.setCursorToEnd();
	}

	public boolean isEmpty() {
		return this.value.isEmpty();
	}

	public boolean isBlank() {
		return this.value.isBlank();
	}

	public void setCursorToEnd() {
		this.helper.setCursorToEnd();
	}

	public void setFocused(boolean focused) {
		if (this.focused == focused) {
			return;
		}
		this.focused = focused;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.textInputManager() != null) {
			com.example.client.compat.McCompat.onTextInputFocusChange(mc, this, focused);
		}
	}

	public boolean isFocused() {
		return this.focused;
	}

	public boolean charTyped(CharacterEvent event) {
		return this.helper.charTyped(event);
	}

	public boolean keyPressed(KeyEvent event) {
		if (event.isPaste()) {
			pasteSanitized();
			return true;
		}
		return this.helper.keyPressed(event);
	}

	public void render(GuiGraphicsExtractor graphics, SmoothFontRenderer font, float x, float y, float maxWidth,
					   float fontSize, int textColor, int placeholderColor, int accentColor,
					   String placeholder, boolean focused) {
		if (this.focused != focused) {
			setFocused(focused);
		}
		Minecraft mc = Minecraft.getInstance();
		if (focused && mc != null && mc.textInputManager() != null) {
			int ix0 = Math.round(x);
			int iy0 = Math.round(y);
			int ix1 = Math.round(x + Math.max(10.0F, maxWidth));
			int iy1 = Math.round(y + Math.max(10.0F, font.getLineHeight(fontSize)));
			mc.textInputManager().setTextInputArea(ix0, iy0, ix1, iy1);
		}
		if (this.value.isEmpty()) {
			if (placeholder != null && !placeholder.isEmpty()) {
				font.drawString(graphics, clipRight(font, placeholder, fontSize, maxWidth), x, y, fontSize, placeholderColor);
			}
			if (focused && isCaretVisible()) {
				drawCaret(graphics, x, y, font.getLineHeight(fontSize), textColor);
			}
			return;
		}

		int len = this.value.length();
		int cursor = Mth.clamp(this.helper.getCursorPos(), 0, len);
		int sel = Mth.clamp(this.helper.getSelectionPos(), 0, len);
		this.viewStart = Mth.clamp(this.viewStart, 0, len);

		if (cursor < this.viewStart) {
			this.viewStart = cursor;
		}
		while (this.viewStart < cursor && font.getWidth(this.value.substring(this.viewStart, cursor), fontSize) > maxWidth - 2.0F) {
			this.viewStart++;
		}
		while (this.viewStart > 0 && font.getWidth(this.value.substring(this.viewStart - 1, len), fontSize) <= maxWidth - 2.0F) {
			this.viewStart--;
		}

		int viewEnd = len;
		while (viewEnd > this.viewStart && font.getWidth(this.value.substring(this.viewStart, viewEnd), fontSize) > maxWidth) {
			viewEnd--;
		}
		String visible = this.value.substring(this.viewStart, viewEnd);
		float lineH = font.getLineHeight(fontSize);

		if (focused && sel != cursor) {
			int selStart = Mth.clamp(Math.min(sel, cursor), this.viewStart, viewEnd);
			int selEnd = Mth.clamp(Math.max(sel, cursor), this.viewStart, viewEnd);
			if (selEnd > selStart) {
				float hx0 = x + font.getWidth(this.value.substring(this.viewStart, selStart), fontSize);
				float hx1 = x + font.getWidth(this.value.substring(this.viewStart, selEnd), fontSize);
				Render2D.QuadBatch highlight = new Render2D.QuadBatch(1);
				highlight.rect(hx0, y, hx1, y + lineH, Render2D.withAlpha(accentColor, 0x55));
				highlight.submit(graphics);
			}
		}

		font.drawString(graphics, visible, x, y, fontSize, textColor);

		if (focused && isCaretVisible()) {
			int caretIdx = Mth.clamp(cursor, this.viewStart, viewEnd);
			float caretX = x + font.getWidth(this.value.substring(this.viewStart, caretIdx), fontSize);
			drawCaret(graphics, caretX, y, lineH, textColor);
		}
	}

	private void pasteSanitized() {
		String clip = sanitizeClipboard(Minecraft.getInstance());
		if (clip.isEmpty()) {
			return;
		}
		int selLen = Math.abs(this.helper.getCursorPos() - this.helper.getSelectionPos());
		int remaining = this.maxLength - (this.value.length() - selLen);
		if (remaining <= 0) {
			return;
		}
		if (clip.length() > remaining) {
			clip = clip.substring(0, remaining);
		}
		this.helper.insertText(clip);
	}

	private String sanitize(String input) {
		if (input == null || input.isEmpty()) {
			return "";
		}
		String filtered = StringUtil.filterText(input, false);
		return filtered.length() > this.maxLength ? filtered.substring(0, this.maxLength) : filtered;
	}

	private static String sanitizeClipboard(Minecraft mc) {
		String raw = TextFieldHelper.getClipboardContents(mc);
		String stripped = ChatFormatting.stripFormatting(raw);
		return StringUtil.filterText(stripped != null ? stripped : "", false);
	}

	private static boolean isCaretVisible() {
		return (System.currentTimeMillis() / 500L) % 2L == 0L;
	}

	private static void drawCaret(GuiGraphicsExtractor graphics, float x, float y, float height, int color) {
		Render2D.QuadBatch caret = new Render2D.QuadBatch(1);
		caret.rect(x, y + 1.0F, x + 1.5F, y + Math.max(4.0F, height - 1.0F), color);
		caret.submit(graphics);
	}

	private static String clipRight(SmoothFontRenderer font, String text, float size, float maxW) {
		if (font.getWidth(text, size) <= maxW) {
			return text;
		}
		StringBuilder sb = new StringBuilder(text);
		while (sb.length() > 1 && font.getWidth(sb + "...", size) > maxW) {
			sb.deleteCharAt(sb.length() - 1);
		}
		return sb + "...";
	}
}
