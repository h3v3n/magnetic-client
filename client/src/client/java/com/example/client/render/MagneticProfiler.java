package com.example.client.render;

import com.example.client.modules.MagneticModules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;

/**
 * Lightweight built-in profiler for Magnetic's own per-frame work.
 *
 * <p>CPU time is measured with {@link System#nanoTime()} around each section; GPU time uses the
 * version specific {@link GpuSectionTimer} (GL timer queries on 26.1.2, timestamp query pools on 26.3)
 * when the backend supports it. Values are averaged per frame over a 0.5 s window and shown by
 * {@link #renderOverlay}. Everything is a no-op while the overlay is disabled.</p>
 */
public final class MagneticProfiler {
	public enum Section {
		HUD("HUD extract", false),
		HUD_BLUR("HUD blur", true),
		MENU_BLUR("Menu blur", true),
		HAND_GLOW("Hand Glow", true),
		SATURATION("Saturation", true);

		public final String label;
		public final boolean gpu;

		Section(String label, boolean gpu) {
			this.label = label;
			this.gpu = gpu;
		}
	}

	public static final int SECTION_COUNT = Section.values().length;
	private static final Section[] SECTIONS = Section.values();
	private static final long WINDOW_NS = 500_000_000L;

	// Live accumulation (current window)
	private static final long[] cpuStart = new long[SECTION_COUNT];
	private static final long[] cpuAccumNs = new long[SECTION_COUNT];
	private static final int[] runsAccum = new int[SECTION_COUNT];
	private static final double[] gpuAccumMs = new double[SECTION_COUNT];
	private static final int[] gpuSamples = new int[SECTION_COUNT];
	private static double coverageAccum = 0.0;
	private static int coverageSamples = 0;
	private static long windowStartNs = 0L;
	private static long lastFrameNs = 0L;
	private static int windowFrames = 0;
	private static long windowFrameNs = 0L;
	private static boolean wasActive = false;

	// Published (last full window)
	private static final float[] cpuMs = new float[SECTION_COUNT];
	private static final float[] gpuMs = new float[SECTION_COUNT];
	private static final boolean[] gpuValid = new boolean[SECTION_COUNT];
	private static final String[] cpuText = new String[SECTION_COUNT];
	private static final String[] gpuText = new String[SECTION_COUNT];
	private static String frameText = "";
	private static String footerText = "";
	private static float coverage = -1.0F;

	private MagneticProfiler() {
	}

	public static boolean active() {
		return MagneticModules.config().perfProfilerOverlay;
	}

	public static void begin(Section s) {
		if (!active()) {
			return;
		}
		int i = s.ordinal();
		cpuStart[i] = System.nanoTime();
		if (s.gpu) {
			GpuSectionTimer.begin(i);
		}
	}

	/** Always safe to call (closes a running GPU query even if the profiler was switched off mid-section). */
	public static void end(Section s) {
		int i = s.ordinal();
		if (s.gpu) {
			GpuSectionTimer.end(i);
		}
		long start = cpuStart[i];
		if (start == 0L) {
			return;
		}
		cpuStart[i] = 0L;
		cpuAccumNs[i] += System.nanoTime() - start;
		runsAccum[i]++;
	}

	/** Called by {@link GpuSectionTimer} when a query result becomes available. */
	public static void reportGpu(int section, double ms) {
		if (section < 0 || section >= SECTION_COUNT || ms < 0.0 || ms > 1000.0) {
			return;
		}
		gpuAccumMs[section] += ms;
		gpuSamples[section]++;
	}

	/** Fraction (0..1) of the screen the HUD blur actually processed this frame. */
	public static void reportHudBlurCoverage(float fraction) {
		if (!active()) {
			return;
		}
		coverageAccum += fraction;
		coverageSamples++;
	}

	/** Called once per rendered frame (GameRenderer.render, before the GUI is drawn). */
	public static void onFrame() {
		boolean on = active();
		if (!on) {
			if (wasActive) {
				GpuSectionTimer.reset();
				resetWindow(System.nanoTime());
				lastFrameNs = 0L;
			}
			wasActive = false;
			return;
		}
		long now = System.nanoTime();
		if (!wasActive) {
			wasActive = true;
			resetWindow(now);
			lastFrameNs = now;
			return;
		}
		GpuSectionTimer.poll();
		if (lastFrameNs != 0L) {
			windowFrameNs += now - lastFrameNs;
			windowFrames++;
		}
		lastFrameNs = now;
		if (now - windowStartNs >= WINDOW_NS && windowFrames > 0) {
			publish();
			resetWindow(now);
		}
	}

	private static void resetWindow(long now) {
		windowStartNs = now;
		windowFrames = 0;
		windowFrameNs = 0L;
		coverageAccum = 0.0;
		coverageSamples = 0;
		for (int i = 0; i < SECTION_COUNT; i++) {
			cpuAccumNs[i] = 0L;
			runsAccum[i] = 0;
			gpuAccumMs[i] = 0.0;
			gpuSamples[i] = 0;
		}
	}

	private static void publish() {
		float frames = windowFrames;
		for (int i = 0; i < SECTION_COUNT; i++) {
			cpuMs[i] = (float) (cpuAccumNs[i] / 1_000_000.0 / frames);
			cpuText[i] = runsAccum[i] == 0 ? "–" : fmt(cpuMs[i]);
			Section s = SECTIONS[i];
			if (!s.gpu) {
				gpuValid[i] = false;
				gpuText[i] = "";
			} else if (runsAccum[i] == 0) {
				gpuValid[i] = true;
				gpuMs[i] = 0.0F;
				gpuText[i] = "–";
			} else if (gpuSamples[i] > 0) {
				// mean GPU time per execution × executions per frame
				double perRun = gpuAccumMs[i] / gpuSamples[i];
				gpuMs[i] = (float) (perRun * runsAccum[i] / frames);
				gpuValid[i] = true;
				gpuText[i] = fmt(gpuMs[i]);
			} else {
				gpuValid[i] = false;
				gpuText[i] = GpuSectionTimer.isSupported() ? "…" : "n/a";
			}
		}
		float frameMs = (float) (windowFrameNs / 1_000_000.0 / frames);
		float fps = frameMs > 0.0F ? 1000.0F / frameMs : 0.0F;
		frameText = String.format(Locale.ROOT, "%.2f ms  ·  %d FPS", frameMs, Math.round(fps));
		coverage = coverageSamples > 0 ? (float) (coverageAccum / coverageSamples) : -1.0F;
		boolean legacy = MagneticModules.config().perfLegacyRenderPaths;
		footerText = (legacy ? "Legacy paths" : "Optimized paths")
			+ (coverage >= 0.0F ? String.format(Locale.ROOT, "  ·  blur area %.0f%%", coverage * 100.0F) : "");
	}

	private static String fmt(float ms) {
		return ms < 0.01F ? "<0.01" : String.format(Locale.ROOT, "%.2f", ms);
	}

	// ───────────────────────── Overlay ─────────────────────────

	public static void renderOverlay(Minecraft mc, GuiGraphicsExtractor graphics) {
		if (!active() || frameText.isEmpty()) {
			return;
		}
		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();
		float size = 6.8F;
		float lineH = 10.0F;
		float w = 176.0F;
		float h = 30.0F + SECTION_COUNT * lineH + 24.0F;
		float x = graphics.guiWidth() - w - 10.0F;
		float y = 10.0F;
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 9.0F, 0xE608090D, 0x24FFFFFF);
		bold.drawString(graphics, "MAGNETIC PROFILER", x + 9.0F, y + 7.0F, 6.8F, 0xFFF4F4F5);
		float colCpu = x + w - 64.0F;
		float colGpu = x + w - 10.0F;
		drawRight(regular, graphics, "CPU", colCpu, y + 18.0F, 6.0F, 0xFF71717A);
		drawRight(regular, graphics, "GPU", colGpu, y + 18.0F, 6.0F, 0xFF71717A);
		float ly = y + 29.0F;
		for (int i = 0; i < SECTION_COUNT; i++) {
			regular.drawString(graphics, SECTIONS[i].label, x + 9.0F, ly, size, 0xFFA1A1AA);
			String c = cpuText[i] != null ? cpuText[i] : "–";
			drawRight(bold, graphics, c, colCpu, ly, size, heat(cpuMs[i]));
			String g = gpuText[i] != null ? gpuText[i] : "";
			if (!g.isEmpty()) {
				drawRight(bold, graphics, g, colGpu, ly, size, gpuValid[i] ? heat(gpuMs[i]) : 0xFF71717A);
			}
			ly += lineH;
		}
		Render2D.drawRoundedRect(graphics, x + 9.0F, ly + 1.0F, w - 18.0F, 0.75F, 0.0F, 0x1CFFFFFF);
		regular.drawString(graphics, frameText, x + 9.0F, ly + 5.0F, 6.2F, 0xFFD4D4D8);
		regular.drawString(graphics, footerText, x + 9.0F, ly + 14.0F, 5.8F, 0xFF71717A);
	}

	private static void drawRight(SmoothFontRenderer font, GuiGraphicsExtractor g, String s, float right, float y, float size, int color) {
		font.drawString(g, s, right - font.getWidth(s, size), y, size, color);
	}

	private static int heat(float ms) {
		if (ms < 0.25F) {
			return 0xFF4ADE80;
		}
		if (ms < 1.0F) {
			return 0xFFFACC15;
		}
		return 0xFFF87171;
	}
}
