package com.example.client.render;

import com.example.client.modules.MagneticModules;
import com.example.client.modules.compat.OptimizationCompat;
import com.example.client.ui.MagneticClickGuiScreen;
import com.example.client.ui.MagneticOptionsScreen;
import com.example.client.ui.MagneticTitleScreen;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.lwjgl.system.MemoryStack;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Custom Dual-Kawase Frosted Glass Blur & Color Saturation Renderer for Minecraft 26.3.
 * Produces real-time subtle & strong Dual-Kawase blurred world targets for HUD/menus
 * without blurring fonts, with automatic Iris Shader compatibility guards.
 */
public final class MagneticBlurRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticBlurRenderer");
	private static final Identifier KAWASE_SUBTLE_ID = Identifier.fromNamespaceAndPath("magnetic-client", "magnetic_dual_kawase_subtle");
	private static final Identifier KAWASE_STRONG_ID = Identifier.fromNamespaceAndPath("magnetic-client", "magnetic_dual_kawase_strong");
	private static final Identifier VANILLA_BLUR_ID = Identifier.withDefaultNamespace("blur");
	private static final Identifier SATURATION_SHADER_ID = Identifier.fromNamespaceAndPath("magnetic-client", "post/saturation");
	private static final Identifier KAWASE_DOWN_SHADER_ID = Identifier.fromNamespaceAndPath("magnetic-client", "post/kawase_down");

	private static final RenderPipeline SATURATION_PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath("magnetic-client", "pipeline/color_saturation"))
		.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
		.withFragmentShader(SATURATION_SHADER_ID)
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("SamplerInfo", UniformType.UNIFORM_BUFFER)
			.withUniform("SaturationConfig", UniformType.UNIFORM_BUFFER)
			.build())
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private static final RenderPipeline KAWASE_DOWN_PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath("magnetic-client", "pipeline/kawase_downsample"))
		.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
		.withFragmentShader(KAWASE_DOWN_SHADER_ID)
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("SamplerInfo", UniformType.UNIFORM_BUFFER)
			.withUniform("KawaseConfig", UniformType.UNIFORM_BUFFER)
			.build())
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private static final Identifier KAWASE_UP_SHADER_ID = Identifier.fromNamespaceAndPath("magnetic-client", "post/kawase_up");

	private static final RenderPipeline KAWASE_UP_PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath("magnetic-client", "pipeline/kawase_upsample"))
		.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
		.withFragmentShader(KAWASE_UP_SHADER_ID)
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("SamplerInfo", UniformType.UNIFORM_BUFFER)
			.withUniform("KawaseConfig", UniformType.UNIFORM_BUFFER)
			.build())
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private static final MagneticBlurRenderer INSTANCE = new MagneticBlurRenderer();

	private @Nullable TextureTarget subtleTarget;
	private @Nullable TextureTarget strongTarget;
	private @Nullable TextureTarget satSourceTarget;
	private @Nullable MappableRingBuffer satInfoUbo;
	private @Nullable MappableRingBuffer satConfigUbo;
	private @Nullable MappableRingBuffer downInfoUbo;
	private @Nullable MappableRingBuffer downOffsetUbo;
	private static final long HUD_BLUR_MIN_INTERVAL_NS = 16_666_667L; // 60 Hz cap for HUD blur FBO passes
	private int targetWidth = -1;
	private int targetHeight = -1;
	private long lastHudBlurCaptureNs = 0L;
	private boolean warnedBlur = false;
	private boolean warnedSat = false;

	// ── In-game HUD blur: quarter resolution, scissored to the glass widgets actually on screen ──
	/** Main → quarter downsample offset (in full-res half-pixels; ±1.5 px taps + bilinear ≈ 4×4 footprint). */
	private static final float HUD_BASE_OFFSET = 3.0F;
	/** Subtle chain at 1/4 res: the old 1/2-res offsets halved → same blur radius in screen space. */
	private static final float[] HUD_SUBTLE_OFFSETS = {1.1F, 1.6F, 1.4F, 0.9F};
	private static final boolean[] HUD_SUBTLE_UP = {false, false, true, true};
	/** Strong chain (was already 1/4 res). */
	private static final float[] HUD_STRONG_OFFSETS = {2.6F, 4.2F, 5.8F, 5.2F, 3.4F, 2.0F};
	private static final boolean[] HUD_STRONG_UP = {false, false, false, true, true, true};
	/** Safety margin around every widget, in GUI pixels (covers 1-frame motion + Kawase edge darkening). */
	private static final float HUD_MARGIN_GUI_PX = 20.0F;

	private @Nullable TextureTarget hudBase;
	private @Nullable TextureTarget hudPing;
	private @Nullable TextureTarget hudPong;
	private @Nullable TextureTarget hudSubtle;
	private @Nullable TextureTarget hudStrong;
	private int hudW = -1;
	private int hudH = -1;
	private boolean hudFresh = true;
	/** True while the in-game scissored HUD targets are the ones widgets should sample. */
	private boolean hudScissoredActive = false;
	private boolean hudScissoredBroken = false;
	private @Nullable GpuBuffer hudInfoBase;
	private @Nullable GpuBuffer hudInfoQuarter;
	private final Map<Float, GpuBuffer> offsetUbos = new HashMap<>();
	private GpuBuffer @Nullable [] subtleOffsetUbos;
	private GpuBuffer @Nullable [] strongOffsetUbos;
	private @Nullable GpuBuffer baseOffsetUbo;
	private final int[] subtleRects = new int[BlurRegionTracker.MAX_RECTS * 4];
	private final int[] strongRects = new int[BlurRegionTracker.MAX_RECTS * 4];

	private MagneticBlurRenderer() {
	}

	public static MagneticBlurRenderer getInstance() {
		return INSTANCE;
	}

	public @Nullable GpuTextureView getBlurTextureView(boolean strong) {
		if (this.hudScissoredActive) {
			TextureTarget hud = strong ? this.hudStrong : this.hudSubtle;
			if (hud != null) {
				return hud.getColorTextureView();
			}
		}
		TextureTarget target = strong ? this.strongTarget : this.subtleTarget;
		return target != null ? target.getColorTextureView() : null;
	}

	private void ensureHudTargets(RenderTarget main) {
		int qw = Math.max(1, main.width / 4);
		int qh = Math.max(1, main.height / 4);
		if (this.hudBase != null && this.hudW == qw && this.hudH == qh) {
			return;
		}
		releaseHudTargets();
		var format = main.getColorTexture().getFormat();
		this.hudBase = new TextureTarget("Magnetic-HudBlur-Base", qw, qh, format, null);
		this.hudPing = new TextureTarget("Magnetic-HudBlur-Ping", qw, qh, format, null);
		this.hudPong = new TextureTarget("Magnetic-HudBlur-Pong", qw, qh, format, null);
		this.hudSubtle = new TextureTarget("Magnetic-HudBlur-Subtle", qw, qh, format, null);
		this.hudStrong = new TextureTarget("Magnetic-HudBlur-Strong", qw, qh, format, null);
		this.hudW = qw;
		this.hudH = qh;
		this.hudFresh = true;
		closeQuietly(this.hudInfoBase);
		closeQuietly(this.hudInfoQuarter);
		this.hudInfoBase = samplerInfoUbo("Magnetic HUD Blur Info (base)", qw, qh, main.width, main.height);
		this.hudInfoQuarter = samplerInfoUbo("Magnetic HUD Blur Info (quarter)", qw, qh, qw, qh);
	}

	private void releaseHudTargets() {
		if (this.hudBase != null) this.hudBase.destroyBuffers();
		if (this.hudPing != null) this.hudPing.destroyBuffers();
		if (this.hudPong != null) this.hudPong.destroyBuffers();
		if (this.hudSubtle != null) this.hudSubtle.destroyBuffers();
		if (this.hudStrong != null) this.hudStrong.destroyBuffers();
		this.hudBase = this.hudPing = this.hudPong = this.hudSubtle = this.hudStrong = null;
		this.hudW = this.hudH = -1;
		this.hudScissoredActive = false;
	}

	private static void closeQuietly(@Nullable GpuBuffer buffer) {
		if (buffer != null) {
			try {
				buffer.close();
			} catch (Throwable ignored) {
			}
		}
	}

	/** Immutable 16-byte std140 UBO (written once, never mapped per frame). */
	private static GpuBuffer samplerInfoUbo(String label, int outW, int outH, int inW, int inH) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Std140Builder b = Std140Builder.onStack(stack, 16);
			b.putVec2(outW, outH);
			b.putVec2(inW, inH);
			return RenderSystem.getDevice().createBuffer(() -> label, GpuBuffer.USAGE_UNIFORM, b.get());
		}
	}

	private GpuBuffer offsetUbo(float offset) {
		GpuBuffer existing = this.offsetUbos.get(offset);
		if (existing != null) {
			return existing;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Std140Builder b = Std140Builder.onStack(stack, 16);
			b.putFloat(offset);
			b.putFloat(0.0F);
			b.putFloat(0.0F);
			b.putFloat(0.0F);
			GpuBuffer buf = RenderSystem.getDevice().createBuffer(() -> "Magnetic Kawase Offset " + offset, GpuBuffer.USAGE_UNIFORM, b.get());
			this.offsetUbos.put(offset, buf);
			return buf;
		}
	}

	/** Sampling reach of one Kawase pass in input texels (+1 for the bilinear footprint). */
	private static int passReach(float offset, boolean up) {
		return (int) Math.ceil(up ? offset : offset * 0.5F) + 1;
	}

	private static int chainReach(float[] offsets, boolean[] up, int fromPass) {
		int r = 0;
		for (int i = fromPass; i < offsets.length; i++) {
			r += passReach(offsets[i], up[i]);
		}
		return r;
	}

	/**
	 * One Kawase pass restricted to the given rectangles (target texels, top-left origin) expanded by
	 * {@code margin}. {@code rects == null} → full target.
	 * @return processed texel area
	 */
	private long kawasePass(CommandEncoder encoder, RenderPipeline pipeline, GpuTextureView src, TextureTarget dst,
							GpuBuffer info, GpuBuffer cfg, int @Nullable [] rects, int rectCount, int margin,
							int @Nullable [] rects2, int rectCount2, int margin2) {
		var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		long area = 0L;
		try (RenderPass pass = encoder.createRenderPass(() -> "Magnetic HUD Kawase", dst.getColorTextureView(),
			Optional.empty(), null, OptionalDouble.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("SamplerInfo", info);
			pass.setUniform("KawaseConfig", cfg);
			pass.setUniform("InSampler", src, sampler);
			if (rects == null && rects2 == null) {
				pass.draw(3, 1, 0, 0);
				return (long) dst.width * dst.height;
			}
			area += scissoredDraws(pass, dst, rects, rectCount, margin);
			area += scissoredDraws(pass, dst, rects2, rectCount2, margin2);
			pass.disableScissor();
		}
		return area;
	}

	private static long scissoredDraws(RenderPass pass, TextureTarget dst, int @Nullable [] rects, int count, int margin) {
		if (rects == null) {
			return 0L;
		}
		long area = 0L;
		for (int i = 0; i < count; i++) {
			int o = i * 4;
			int x0 = Math.max(0, rects[o] - margin);
			int y0 = Math.max(0, rects[o + 1] - margin);
			int x1 = Math.min(dst.width, rects[o + 2] + margin);
			int y1 = Math.min(dst.height, rects[o + 3] + margin);
			int w = x1 - x0;
			int h = y1 - y0;
			if (w <= 0 || h <= 0) {
				continue;
			}
			// Scissor uses a bottom-left origin (same convention as vanilla GuiRenderer)
			pass.enableScissor(x0, dst.height - y1, w, h);
			pass.draw(3, 1, 0, 0);
			area += (long) w * h;
		}
		return area;
	}

	/** Static per-pass offset UBOs (created once; avoids per-frame map lookups / boxing). */
	private GpuBuffer[] offsetUbos(float[] offsets) {
		GpuBuffer[] out = new GpuBuffer[offsets.length];
		for (int i = 0; i < offsets.length; i++) {
			out[i] = offsetUbo(offsets[i]);
		}
		return out;
	}

	/** Runs a Kawase chain from hudBase into {@code out}, ping-ponging through the scratch targets. */
	private void runHudChain(CommandEncoder encoder, float[] offsets, boolean[] up, GpuBuffer[] cfgs, TextureTarget out,
							 int @Nullable [] rects, int count, int finalMargin) {
		TextureTarget src = this.hudBase;
		for (int i = 0; i < offsets.length; i++) {
			boolean last = i == offsets.length - 1;
			TextureTarget dst = last ? out : (i % 2 == 0 ? this.hudPing : this.hudPong);
			int margin = finalMargin + chainReach(offsets, up, i + 1);
			kawasePass(encoder, up[i] ? KAWASE_UP_PIPELINE : KAWASE_DOWN_PIPELINE, src.getColorTextureView(), dst,
				this.hudInfoQuarter, cfgs[i], rects, count, margin, null, 0, 0);
			src = dst;
		}
	}

	/**
	 * Optimized in-game HUD blur: everything at 1/4 resolution and only around visible glass widgets.
	 * @return false if the scissored path is unavailable (caller falls back to the legacy path)
	 */
	private boolean captureHudScissored(Minecraft mc, RenderTarget main, boolean needSubtle, boolean needStrong) {
		if (this.hudScissoredBroken
			|| RenderSystem.getCompiledPipelineNullable(KAWASE_DOWN_PIPELINE) == null
			|| RenderSystem.getCompiledPipelineNullable(KAWASE_UP_PIPELINE) == null) {
			return false;
		}
		ensureHudTargets(main);
		float guiScale = Math.max(1, mc.getWindow().getGuiScale());
		float texelPerFb = this.hudW / (float) main.width;
		float guiToTexel = guiScale * texelPerFb;
		int finalMargin = (int) Math.ceil(HUD_MARGIN_GUI_PX * guiToTexel);
		int subtleReach = chainReach(HUD_SUBTLE_OFFSETS, HUD_SUBTLE_UP, 0);
		int strongReach = chainReach(HUD_STRONG_OFFSETS, HUD_STRONG_UP, 0);

		boolean full = this.hudFresh;
		int[] sRects = null;
		int sCount = 0;
		int[] tRects = null;
		int tCount = 0;
		if (!full) {
			if (needSubtle) {
				if (BlurRegionTracker.overflow(false)) {
					full = true;
				} else {
					sCount = BlurRegionTracker.export(false, guiToTexel, finalMargin + subtleReach, this.subtleRects);
					sRects = this.subtleRects;
				}
			}
			if (needStrong) {
				if (BlurRegionTracker.overflow(true)) {
					full = true;
				} else {
					tCount = BlurRegionTracker.export(true, guiToTexel, finalMargin + strongReach, this.strongRects);
					tRects = this.strongRects;
				}
			}
		}
		BlurRegionTracker.clear();
		if (full) {
			sRects = tRects = null;
		} else if (sCount == 0 && tCount == 0) {
			// No glass widget on screen → nothing to blur this frame
			this.hudScissoredActive = true;
			MagneticProfiler.reportHudBlurCoverage(0.0F);
			return true;
		}

		if (this.baseOffsetUbo == null) {
			this.baseOffsetUbo = offsetUbo(HUD_BASE_OFFSET);
			this.subtleOffsetUbos = offsetUbos(HUD_SUBTLE_OFFSETS);
			this.strongOffsetUbos = offsetUbos(HUD_STRONG_OFFSETS);
		}
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		int baseMarginS = finalMargin + subtleReach + 1;
		int baseMarginT = finalMargin + strongReach + 1;
		long area = kawasePass(encoder, KAWASE_DOWN_PIPELINE, main.getColorTextureView(), this.hudBase,
			this.hudInfoBase, this.baseOffsetUbo,
			full ? null : (sCount > 0 ? sRects : null), sCount, baseMarginS,
			full ? null : (tCount > 0 ? tRects : null), tCount, baseMarginT);
		if (needSubtle && (full || sCount > 0)) {
			runHudChain(encoder, HUD_SUBTLE_OFFSETS, HUD_SUBTLE_UP, this.subtleOffsetUbos, this.hudSubtle, full ? null : sRects, sCount, finalMargin);
		}
		if (needStrong && (full || tCount > 0)) {
			runHudChain(encoder, HUD_STRONG_OFFSETS, HUD_STRONG_UP, this.strongOffsetUbos, this.hudStrong, full ? null : tRects, tCount, finalMargin);
		}
		this.hudFresh = false;
		this.hudScissoredActive = true;
		MagneticProfiler.reportHudBlurCoverage(Math.min(1.0F, area / (float) ((long) this.hudW * this.hudH)));
		return true;
	}

	private void ensureTargets(RenderTarget main) {
		if (this.subtleTarget != null && this.strongTarget != null && this.satSourceTarget != null
			&& this.targetWidth == main.width && this.targetHeight == main.height) {
			return;
		}
		if (this.subtleTarget != null) {
			this.subtleTarget.destroyBuffers();
		}
		this.lastHudBlurCaptureNs = 0L;
		if (this.strongTarget != null) {
			this.strongTarget.destroyBuffers();
		}
		if (this.satSourceTarget != null) {
			this.satSourceTarget.destroyBuffers();
		}
		var format = main.getColorTexture().getFormat();
		int halfW = Math.max(1, main.width / 2);
		int halfH = Math.max(1, main.height / 2);
		int quarterW = Math.max(1, main.width / 4);
		int quarterH = Math.max(1, main.height / 4);
		this.subtleTarget = new TextureTarget("Magnetic-Kawase-Subtle", halfW, halfH, format, null);
		this.strongTarget = new TextureTarget("Magnetic-Kawase-Strong", quarterW, quarterH, format, null);
		this.satSourceTarget = new TextureTarget("Magnetic-Color-Saturation", main.width, main.height, format, null);
		this.targetWidth = main.width;
		this.targetHeight = main.height;
	}

	private void ensureSaturationUbos() {
		if (this.satInfoUbo == null) {
			this.satInfoUbo = new MappableRingBuffer(() -> "Magnetic Sat SamplerInfo", 130, 16);
		}
		if (this.satConfigUbo == null) {
			this.satConfigUbo = new MappableRingBuffer(() -> "Magnetic Sat Config", 130, 16);
		}
	}

	private void ensureDownsampleUbos() {
		if (this.downInfoUbo == null) {
			this.downInfoUbo = new MappableRingBuffer(() -> "Magnetic Down SamplerInfo", 130, 16);
		}
		if (this.downOffsetUbo == null) {
			this.downOffsetUbo = new MappableRingBuffer(() -> "Magnetic Down Offset", 130, 16);
		}
	}

	private boolean downsampleBlit(RenderTarget src, RenderTarget dst, float offset) {
		if (RenderSystem.getCompiledPipelineNullable(KAWASE_DOWN_PIPELINE) == null) {
			return false;
		}
		GpuTextureView srcView = src.getColorTextureView();
		GpuTextureView dstView = dst.getColorTextureView();
		if (srcView == null || dstView == null) {
			return false;
		}
		ensureDownsampleUbos();
		try (GpuBufferSlice.MappedView infoView = this.downInfoUbo.currentBuffer().map(false, true)) {
			Std140Builder b = Std140Builder.intoBuffer(infoView.data());
			b.putVec2(dst.width, dst.height);
			b.putVec2(src.width, src.height);
		}
		try (GpuBufferSlice.MappedView offView = this.downOffsetUbo.currentBuffer().map(false, true)) {
			Std140Builder b = Std140Builder.intoBuffer(offView.data());
			b.putFloat(offset);
		}
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		try (RenderPass pass = encoder.createRenderPass(
			() -> "Magnetic Downsample Blit",
			dstView,
			Optional.empty(),
			null,
			OptionalDouble.empty()
		)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(KAWASE_DOWN_PIPELINE));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("SamplerInfo", this.downInfoUbo.currentBuffer());
			pass.setUniform("KawaseConfig", this.downOffsetUbo.currentBuffer());
			pass.setUniform("InSampler", srcView, sampler);
			pass.draw(3, 1, 0, 0);
		}
		this.downInfoUbo.rotate();
		this.downOffsetUbo.rotate();
		return true;
	}

	private static @Nullable PostChain resolveChain(Minecraft mc, Identifier preferred) {
		PostChain chain = mc.getShaderManager().getPostChain(preferred, LevelTargetBundle.MAIN_TARGETS);
		if (chain == null) {
			chain = mc.getShaderManager().getPostChain(VANILLA_BLUR_ID, LevelTargetBundle.MAIN_TARGETS);
		}
		return chain;
	}

	/**
	 * Applies GPU color saturation (0% - 200%) & captures real-time Dual-Kawase world targets
	 * before GuiRenderer draws the HUD/screen layer.
	 */
	public void captureWorldForHud(Minecraft mc, RenderTarget main, CrossFrameResourcePool resourcePool) {
		if (mc == null || main == null || resourcePool == null || main.getColorTexture() == null) {
			return;
		}
		if (mc.level == null) {
			return;
		}
		boolean irisActive = OptimizationCompat.isIrisShaderActive();
		var cfg = MagneticModules.config();

		if (!irisActive && MagneticModules.isEnabled(MagneticModules.ModuleId.COLOR_SATURATION)
			&& Math.abs(cfg.colorSaturation - 1.0F) > 0.01F) {
			MagneticProfiler.begin(MagneticProfiler.Section.SATURATION);
			try {
				applyColorSaturation(main, cfg.colorSaturation);
			} finally {
				MagneticProfiler.end(MagneticProfiler.Section.SATURATION);
			}
		}

		// When a full screen GUI is open, handleGuiBlurPass owns blur generation if needed.
		// Allow live HUD capture both with no screen open and while ChatScreen is open.
		var screen = mc.gui.screen();
		boolean chatOpen = screen instanceof ChatScreen;
		if (screen != null && !chatOpen) {
			return;
		}
		boolean needSubtle = MagneticModules.shouldCaptureRealtimeHudBlur(chatOpen);
		boolean needStrong = MagneticModules.shouldCaptureStrongHudBlur(chatOpen);
		if (irisActive || (!needSubtle && !needStrong)) {
			BlurRegionTracker.clear();
			return;
		}

		long nowNs = System.nanoTime();
		if (this.lastHudBlurCaptureNs != 0L && (nowNs - this.lastHudBlurCaptureNs) < HUD_BLUR_MIN_INTERVAL_NS) {
			return; // keep collecting rectangles until the next capture
		}
		this.lastHudBlurCaptureNs = nowNs;
		MagneticProfiler.begin(MagneticProfiler.Section.HUD_BLUR);
		try {
			if (!cfg.perfLegacyRenderPaths) {
				try {
					if (captureHudScissored(mc, main, needSubtle, needStrong)) {
						return;
					}
				} catch (Throwable t) {
					this.hudScissoredBroken = true;
					releaseHudTargets();
					LOGGER.warn("[Magnetic] Scissored HUD blur failed, falling back to the full-screen path", t);
				}
			}
			// Legacy path: full screen, 1/2 resolution, vanilla PostChain
			this.hudScissoredActive = false;
			BlurRegionTracker.clear();
			ensureTargets(main);
			MagneticProfiler.reportHudBlurCoverage(1.0F);
			if (needSubtle) {
				if (downsampleBlit(main, this.subtleTarget, 1.5F)) {
					PostChain subtle = resolveChain(mc, KAWASE_SUBTLE_ID);
					if (subtle != null) {
						subtle.process(this.subtleTarget, resourcePool);
					}
				}
			}
			// Populate quarter-res strongTarget only when blurred chat / scoreboard / widgets actually need it
			if (needStrong) {
				RenderTarget strongSrc = needSubtle ? this.subtleTarget : main;
				if (downsampleBlit(strongSrc, this.strongTarget, 2.0F)) {
					PostChain strong = resolveChain(mc, KAWASE_STRONG_ID);
					if (strong != null) {
						strong.process(this.strongTarget, resourcePool);
					}
				}
			}
		} catch (Throwable t) {
			if (!this.warnedBlur) {
				this.warnedBlur = true;
				LOGGER.warn("Failed to capture real-time HUD Kawase blur", t);
			}
		} finally {
			MagneticProfiler.end(MagneticProfiler.Section.HUD_BLUR);
		}
	}

	private void applyColorSaturation(RenderTarget main, float saturation) {
		try {
			if (RenderSystem.getCompiledPipelineNullable(SATURATION_PIPELINE) == null) {
				return;
			}
			ensureTargets(main);
			ensureSaturationUbos();
			this.satSourceTarget.copyColorFrom(main);

			GpuTextureView srcView = this.satSourceTarget.getColorTextureView();
			GpuTextureView dstView = main.getColorTextureView();
			if (srcView == null || dstView == null) {
				return;
			}

			try (GpuBufferSlice.MappedView infoView = this.satInfoUbo.currentBuffer().map(false, true)) {
				Std140Builder b = Std140Builder.intoBuffer(infoView.data());
				b.putVec2(main.width, main.height);
				b.putVec2(this.satSourceTarget.width, this.satSourceTarget.height);
			}
			try (GpuBufferSlice.MappedView cfgView = this.satConfigUbo.currentBuffer().map(false, true)) {
				Std140Builder b = Std140Builder.intoBuffer(cfgView.data());
				b.putFloat(Math.max(0.0F, Math.min(2.0F, saturation)));
			}

			CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
			var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
			try (RenderPass pass = encoder.createRenderPass(
				() -> "Magnetic Color Saturation",
				dstView,
				Optional.empty(),
				null,
				OptionalDouble.empty()
			)) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(SATURATION_PIPELINE));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform("SamplerInfo", this.satInfoUbo.currentBuffer());
				pass.setUniform("SaturationConfig", this.satConfigUbo.currentBuffer());
				pass.setUniform("InSampler", srcView, sampler);
				pass.draw(3, 1, 0, 0);
			}
			this.satInfoUbo.rotate();
			this.satConfigUbo.rotate();
		} catch (Throwable t) {
			if (!this.warnedSat) {
				this.warnedSat = true;
				LOGGER.warn("Color Saturation pass disabled due to GPU error", t);
			}
		}
	}

	/**
	 * Intercepts GameRenderer.processBlurEffect() during Magnetic screens.
	 */
	public boolean handleGuiBlurPass(Minecraft mc, RenderTarget main, CrossFrameResourcePool resourcePool) {
		if (mc == null || main == null || resourcePool == null || main.getColorTexture() == null) {
			return false;
		}
		var screen = mc.gui.screen();
		boolean isModernInv = (screen instanceof InventoryScreen) && MagneticModules.isModernInventoryEnabled();
		if (!(screen instanceof MagneticTitleScreen)
			&& !(screen instanceof MagneticOptionsScreen)
			&& !(screen instanceof com.example.client.ui.MagneticPauseScreen)
			&& !(screen instanceof com.example.client.ui.MagneticOnboardingScreen)
			&& !(screen instanceof MagneticClickGuiScreen)
			&& !isModernInv) {
			return false;
		}
		if (OptimizationCompat.isIrisShaderActive() && screen instanceof InventoryScreen) {
			return false;
		}
		// Full-screen menus sample the 1/2-res menu targets, not the scissored HUD ones
		this.hudScissoredActive = false;
		BlurRegionTracker.clear();
		MagneticProfiler.begin(MagneticProfiler.Section.MENU_BLUR);
		try {
			ensureTargets(main);
			if (downsampleBlit(main, this.subtleTarget, 1.5F)) {
				PostChain subtle = resolveChain(mc, KAWASE_SUBTLE_ID);
				if (subtle != null) {
					subtle.process(this.subtleTarget, resourcePool);
				}
			}

			PostChain strong = resolveChain(mc, KAWASE_STRONG_ID);
			if (downsampleBlit(this.subtleTarget, this.strongTarget, 2.0F)) {
				if (strong != null) {
					strong.process(this.strongTarget, resourcePool);
				}
			}

			if (isModernInv) {
				if (strong != null) {
					strong.process(main, resourcePool);
				}
			}
			return true;
		} catch (Throwable t) {
			if (!this.warnedBlur) {
				this.warnedBlur = true;
				LOGGER.warn("Failed to run Dual-Kawase GUI blur", t);
			}
			return false;
		} finally {
			MagneticProfiler.end(MagneticProfiler.Section.MENU_BLUR);
		}
	}
}
