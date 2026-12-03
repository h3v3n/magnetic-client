package com.example.client.modules.qol;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.compat.OptimizationCompat;
import com.example.client.render.MagneticBlurRenderer;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;

import java.util.List;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat Visuals & Tweaks controller (#43):
 * - Frosted Obsidian blurred chat card backdrop
 * - 180 ms Hyprland smooth slide-in animations for new lines
 * - Duplicate stacking ("[xN]") on repeated identical messages
 * - Cross-server chat history preservation
 * - Right-click to copy chat line text + visual confirmation badge
 */
public final class ChatTweaksController {
	private static final Pattern STACK_SUFFIX = Pattern.compile("^(.*)\\s\\[x(\\d+)\\]$");
	private static final WeakHashMap<GuiMessage, Long> MESSAGE_ARRIVAL_NANOS = new WeakHashMap<>();

	private static long lastCopyToastNanos = 0L;
	private static String lastCopiedPreview = "";
	private static final ThreadLocal<GuiMessage.Line> CURRENT_LINE = new ThreadLocal<>();

	private ChatTweaksController() {
	}

	public static void setCurrentRenderLine(GuiMessage.Line line) {
		CURRENT_LINE.set(line);
	}

	public static float currentLineSlideX() {
		GuiMessage.Line line = CURRENT_LINE.get();
		return line != null ? slideOffsetX(line.parent()) : 0.0F;
	}

	public static boolean isEnabled() {
		return MagneticModules.isEnabled(ModuleId.CHAT_VISUALS);
	}

	public static boolean shouldPreserveHistory() {
		return isEnabled() && MagneticModules.config().chatPreserveHistory;
	}

	public static boolean shouldUseGlassBackdrop() {
		return isEnabled() && MagneticModules.config().chatGlassBackground;
	}

	public static void recordIncoming(GuiMessage message) {
		if (message != null) {
			MESSAGE_ARRIVAL_NANOS.put(message, System.nanoTime());
		}
	}

	/**
	 * Computes the horizontal 180 ms Hyprland slide-in offset (in pixels) for a message line.
	 */
	public static float slideOffsetX(GuiMessage message) {
		if (!isEnabled() || !MagneticModules.config().chatSlideAnimation || message == null) {
			return 0.0F;
		}
		Long t0 = MESSAGE_ARRIVAL_NANOS.get(message);
		if (t0 == null) {
			return 0.0F;
		}
		long elapsed = System.nanoTime() - t0;
		if (elapsed >= MotionEngine.DURATION_NANOS) {
			return 0.0F;
		}
		float progress = MotionEngine.easeHyprland(Mth.clamp((float) elapsed / MotionEngine.DURATION_NANOS, 0.0F, 1.0F));
		return (1.0F - progress) * -22.0F;
	}

	/**
	 * Checks if an identical message appeared recently in allMessages; if so, removes the old
	 * entry from allMessages (and trimmedMessages matching it) and returns an updated Component with [xN].
	 */
	public static Component stackDuplicateIfPresent(List<GuiMessage> allMessages, List<GuiMessage.Line> trimmedMessages, Component incoming) {
		if (!isEnabled() || !MagneticModules.config().chatStackDuplicates || incoming == null || allMessages.isEmpty()) {
			return incoming;
		}
		String cleanNew = stripFormatting(incoming.getString()).trim();
		if (cleanNew.isEmpty()) {
			return incoming;
		}
		int checkLimit = Math.min(6, allMessages.size());
		for (int i = 0; i < checkLimit; i++) {
			GuiMessage prev = allMessages.get(i);
			String prevRaw = stripFormatting(prev.content().getString()).trim();
			int prevCount = 1;
			String basePrev = prevRaw;
			Matcher m = STACK_SUFFIX.matcher(prevRaw);
			if (m.matches()) {
				basePrev = m.group(1).trim();
				try {
					prevCount = Integer.parseInt(m.group(2));
				} catch (NumberFormatException ignored) {
				}
			}
			if (basePrev.equals(cleanNew)) {
				allMessages.remove(i);
				trimmedMessages.removeIf(line -> line.parent() == prev);
				MutableComponent copy = incoming.copy();
				copy.append(Component.literal(" [x" + (prevCount + 1) + "]").withStyle(ChatFormatting.GRAY));
				return copy;
			}
		}
		return incoming;
	}

	public static void renderGlassBackdrop(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom, float alpha) {
		float w = right - left;
		float h = bottom - top;
		if (w <= 2.0F || h <= 2.0F || alpha <= 0.02F) {
			return;
		}
		int bgAlpha = Mth.clamp(Math.round(alpha * 168.0F), 16, 210);
		int fill = (bgAlpha << 24) | 0x09090D;
		int border = (Mth.clamp(Math.round(alpha * 38.0F), 6, 48) << 24) | 0xFFFFFF;
		boolean canBlur = MagneticModules.config().hudRealTimeBlur
			&& !OptimizationCompat.isIrisShaderActive()
			&& MagneticBlurRenderer.getInstance().getBlurTextureView(true) != null;
		if (canBlur) {
			Render2D.drawFrostedGlassPanel(graphics, left, top, w, h, 8.0F, fill, border, true);
		} else {
			Render2D.drawRoundedPanel(graphics, left, top, w, h, 8.0F, fill, border);
		}
	}

	public static boolean tryCopyClickedLine(Minecraft mc, double mouseX, double mouseY, int chatBottomY,
											  double chatScale, int lineHeight, List<GuiMessage.Line> trimmedMessages,
											  int scrollbarPos, int linesPerPage) {
		if (!isEnabled() || !MagneticModules.config().chatClickToCopy || mc == null) {
			return false;
		}
		double scaledY = (mouseY - chatBottomY) / Math.max(0.1, chatScale);
		// chatBottomY maps to bottom of lineIndex = 0; lines go upward (negative scaledY)
		int relLine = (int) Math.floor(-scaledY / Math.max(1, lineHeight));
		if (relLine < 0 || relLine >= linesPerPage) {
			return false;
		}
		int idx = relLine + scrollbarPos;
		if (idx < 0 || idx >= trimmedMessages.size()) {
			return false;
		}
		GuiMessage.Line clicked = trimmedMessages.get(idx);
		String full = stripFormatting(clicked.parent().content().getString()).trim();
		if (full.isEmpty()) {
			return false;
		}
		mc.keyboardHandler.setClipboard(full);
		lastCopyToastNanos = System.nanoTime();
		lastCopiedPreview = full.length() > 26 ? full.substring(0, 25) + "…" : full;
		return true;
	}

	public static void renderCopyToast(GuiGraphicsExtractor graphics) {
		long elapsedNs = System.nanoTime() - lastCopyToastNanos;
		if (lastCopyToastNanos == 0L || elapsedNs < 0L || elapsedNs > 1_800_000_000L) {
			return;
		}
		float elapsedMs = elapsedNs / 1_000_000.0F;
		float alpha = elapsedMs > 1400.0F ? (1.0F - (elapsedMs - 1400.0F) / 400.0F) : Math.min(1.0F, elapsedMs / 180.0F);
		if (alpha <= 0.02F) {
			return;
		}
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		String msg = "Skopiowano: " + lastCopiedPreview;
		float w = Math.min(260.0F, bold.getWidth(msg, 8.0F) + 20.0F);
		float x = (graphics.guiWidth() - w) * 0.5F;
		float y = graphics.guiHeight() - 46.0F;
		Render2D.drawRoundedPanel(graphics, x, y, w, 20.0F, 6.0F,
			Render2D.multiplyAlpha(0xC809090D, alpha), Render2D.multiplyAlpha(0x38FFFFFF, alpha));
		bold.drawString(graphics, msg, x + 10.0F, y + 6.0F, 8.0F,
			Render2D.multiplyAlpha(MagneticTheme.TEXT_PRIMARY, alpha));
	}

	private static String stripFormatting(String s) {
		if (s == null) return "";
		StringBuilder sb = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '§' && i + 1 < s.length()) {
				i++;
				continue;
			}
			sb.append(c);
		}
		return sb.toString();
	}
}
