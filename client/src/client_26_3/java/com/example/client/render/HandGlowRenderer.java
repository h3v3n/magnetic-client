package com.example.client.render;

import com.example.client.modules.visual.HandGlowState;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.joml.Vector4f;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Hand Glow (MC 26.3): screen-space contour glow + motion smoke around the first-person hand.
 *
 * <p>Runs right after the level (and first-person hand) has been rendered, before the depth buffer
 * is cleared for the GUI. Vanilla clears depth to 0.0 (reverse-Z) immediately before drawing the hand, so the
 * main depth texture is an exact, animation-accurate silhouette mask of hand + held item — no
 * second hand render is needed.</p>
 *
 * <p>Passes (all half resolution except the final composite):
 * mask H-blur (depth → maskTarget) → V-blur (→ glowTarget) → smoke feedback (ping-pong)
 * → additive composite onto the main colour target outside the silhouette only.</p>
 */
public final class HandGlowRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticHandGlow");
	private static final float CLEAR_DEPTH = 0.0F;
	private static final long IDLE_RELEASE_NS = 3_000_000_000L;
	private static final int UBO_SIZE = 64;

	private static @Nullable RenderPipeline maskPipeline;
	private static @Nullable RenderPipeline blurPipeline;
	private static @Nullable RenderPipeline smokePipeline;
	private static @Nullable RenderPipeline compositePipeline;

	private static @Nullable TextureTarget maskTarget;
	private static @Nullable TextureTarget glowTarget;
	private static @Nullable TextureTarget smokeA;
	private static @Nullable TextureTarget smokeB;
	private static boolean smokeAIsCurrent = true;
	private static boolean smokeNeedsClear = true;
	private static int targetW = -1;
	private static int targetH = -1;
	private static int targetDiv = -1;
	// Smoke feedback runs every 2nd frame; per-frame dt-based terms are accumulated in between
	private static long frameCounter = 0L;
	private static float accEmit = 0.0F;
	private static float accDecay = 1.0F;
	private static float accShiftX = 0.0F;
	private static float accShiftY = 0.0F;
	private static boolean smokeValid = false;
	private static long lastUsedNs = 0L;
	private static boolean failed = false;

	private static final MappableRingBuffer[] UBOS = new MappableRingBuffer[4];

	private HandGlowRenderer() {
	}

	private static RenderPipeline buildPipeline(String name, ColorTargetState colorTarget, String... samplers) {
		BindGroupLayout.Builder layout = BindGroupLayout.builder();
		for (String s : samplers) {
			layout = layout.withUniform(s, UniformType.COMBINED_IMAGE_SAMPLER);
		}
		layout = layout.withUniform("HandGlowConfig", UniformType.UNIFORM_BUFFER);
		return RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("magnetic-client", "pipeline/" + name))
			.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
			.withFragmentShader(Identifier.fromNamespaceAndPath("magnetic-client", "post/" + name))
			.withBindGroupLayout(layout.build())
			.withColorTargetState(colorTarget)
			.build();
	}

	private static void ensurePipelines() {
		if (maskPipeline == null) {
			maskPipeline = buildPipeline("hand_glow_mask", ColorTargetState.DEFAULT, "DepthSampler");
			blurPipeline = buildPipeline("hand_glow_blur", ColorTargetState.DEFAULT, "InSampler");
			smokePipeline = buildPipeline("hand_glow_smoke", ColorTargetState.DEFAULT, "PrevSampler", "GlowSampler", "DepthSampler");
			compositePipeline = buildPipeline("hand_glow_composite", new ColorTargetState(BlendFunction.ADDITIVE),
				"GlowSampler", "SmokeSampler", "DepthSampler");
		}
		for (int i = 0; i < UBOS.length; i++) {
			if (UBOS[i] == null) {
				final int idx = i;
				UBOS[i] = new MappableRingBuffer(() -> "Magnetic HandGlow UBO " + idx, 130, UBO_SIZE);
			}
		}
	}

	private static void ensureTargets(RenderTarget main, int div) {
		if (maskTarget != null && targetW == main.width && targetH == main.height && targetDiv == div) {
			return;
		}
		releaseTargets();
		int hw = Math.max(1, main.width / div);
		int hh = Math.max(1, main.height / div);
		var format = main.getColorTexture().getFormat();
		maskTarget = new TextureTarget("Magnetic-HandGlow-Mask", hw, hh, format, null);
		glowTarget = new TextureTarget("Magnetic-HandGlow-Glow", hw, hh, format, null);
		smokeA = new TextureTarget("Magnetic-HandGlow-SmokeA", hw, hh, format, null);
		smokeB = new TextureTarget("Magnetic-HandGlow-SmokeB", hw, hh, format, null);
		targetW = main.width;
		targetH = main.height;
		targetDiv = div;
		smokeNeedsClear = true;
	}

	private static void releaseTargets() {
		if (maskTarget != null) maskTarget.destroyBuffers();
		if (glowTarget != null) glowTarget.destroyBuffers();
		if (smokeA != null) smokeA.destroyBuffers();
		if (smokeB != null) smokeB.destroyBuffers();
		maskTarget = glowTarget = smokeA = smokeB = null;
		targetW = targetH = targetDiv = -1;
		smokeValid = false;
	}

	/** Called once per frame from GameRenderer.render, after the level & hand, before the GUI depth clear. */
	public static void render(Minecraft mc, @Nullable RenderTarget main) {
		long now = System.nanoTime();
		if (main == null || main.getColorTexture() == null || main.getDepthTextureView() == null) {
			return;
		}
		HandGlowState.Frame f = HandGlowState.compute(mc, main.height);
		if (f == null || failed) {
			// Free the FBOs when the effect has been idle for a while (no VRAM kept for a disabled module)
			if (maskTarget != null && now - lastUsedNs > IDLE_RELEASE_NS) {
				releaseTargets();
			}
			smokeNeedsClear = true;
			accEmit = 0.0F;
			accDecay = 1.0F;
			accShiftX = accShiftY = 0.0F;
			return;
		}
		lastUsedNs = now;
		boolean legacy = com.example.client.modules.MagneticModules.config().perfLegacyRenderPaths;
		// Accumulate the dt-dependent smoke terms so a half-rate smoke update looks identical
		accEmit = Math.min(0.9F, accEmit + f.emit);
		accDecay *= f.decay;
		accShiftX += f.shiftX;
		accShiftY += f.shiftY;
		frameCounter++;
		boolean runSmoke = legacy || !smokeValid || (frameCounter & 1L) == 0L;
		MagneticProfiler.begin(MagneticProfiler.Section.HAND_GLOW);
		try {
			ensurePipelines();
			ensureTargets(main, legacy ? 2 : 4);
			CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
			if (smokeNeedsClear) {
				encoder.clearColorTexture(smokeA.getColorTexture(), new Vector4f(0.0F));
				encoder.clearColorTexture(smokeB.getColorTexture(), new Vector4f(0.0F));
				smokeNeedsClear = false;
				smokeValid = false;
				runSmoke = true;
			}
			TextureTarget smokePrev = smokeAIsCurrent ? smokeA : smokeB;
			TextureTarget smokeNext = smokeAIsCurrent ? smokeB : smokeA;
			GpuTextureView depth = main.getDepthTextureView();
			var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
			var linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
			float hw = maskTarget.width;
			float hh = maskTarget.height;
			float resRatio = hw / main.width; // 0.5 (legacy) or 0.25

			// 1. Horizontal blur of the depth silhouette (full-res taps)
			writeUbo(encoder, 0, f, 1.0F / main.width, 1.0F / main.height, 1.0F, 0.0F, f.radiusPx);
			try (RenderPass pass = encoder.createRenderPass(() -> "Magnetic HandGlow Mask",
				maskTarget.getColorTextureView(), Optional.of(new Vector4f(0.0F)), null, OptionalDouble.empty())) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(maskPipeline));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform("HandGlowConfig", UBOS[0].currentBuffer());
				pass.setUniform("DepthSampler", depth, nearest);
				pass.draw(3, 1, 0, 0);
			}
			// 2. Vertical blur → dilated glow field
			writeUbo(encoder, 1, f, 1.0F / hw, 1.0F / hh, 0.0F, 1.0F, f.radiusPx * resRatio);
			try (RenderPass pass = encoder.createRenderPass(() -> "Magnetic HandGlow Blur",
				glowTarget.getColorTextureView(), Optional.of(new Vector4f(0.0F)), null, OptionalDouble.empty())) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(blurPipeline));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform("HandGlowConfig", UBOS[1].currentBuffer());
				pass.setUniform("InSampler", maskTarget.getColorTextureView(), linear);
				pass.draw(3, 1, 0, 0);
			}
			// 3. Smoke feedback (prev → next), every 2nd frame with the accumulated dt terms
			if (runSmoke) {
				float emit = f.emit, decay = f.decay, shiftX = f.shiftX, shiftY = f.shiftY;
				f.emit = accEmit;
				f.decay = accDecay;
				f.shiftX = accShiftX;
				f.shiftY = accShiftY;
				writeUbo(encoder, 2, f, 1.0F / hw, 1.0F / hh, 0.0F, 0.0F, f.radiusPx);
				f.emit = emit;
				f.decay = decay;
				f.shiftX = shiftX;
				f.shiftY = shiftY;
				accEmit = 0.0F;
				accDecay = 1.0F;
				accShiftX = 0.0F;
				accShiftY = 0.0F;
				try (RenderPass pass = encoder.createRenderPass(() -> "Magnetic HandGlow Smoke",
					smokeNext.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
					pass.setPipeline(RenderSystem.getCompiledPipeline(smokePipeline));
					RenderSystem.bindDefaultUniforms(pass);
					pass.setUniform("HandGlowConfig", UBOS[2].currentBuffer());
					pass.setUniform("PrevSampler", smokePrev.getColorTextureView(), linear);
					pass.setUniform("GlowSampler", glowTarget.getColorTextureView(), linear);
					pass.setUniform("DepthSampler", depth, nearest);
					pass.draw(3, 1, 0, 0);
				}
				smokeAIsCurrent = !smokeAIsCurrent;
				smokeValid = true;
			}
			TextureTarget smokeLatest = smokeAIsCurrent ? smokeA : smokeB;
			// 4. Additive composite outside the silhouette
			writeUbo(encoder, 3, f, 1.0F / main.width, 1.0F / main.height, 0.0F, 0.0F, f.radiusPx);
			try (RenderPass pass = encoder.createRenderPass(() -> "Magnetic HandGlow Composite",
				main.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty())) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(compositePipeline));
				RenderSystem.bindDefaultUniforms(pass);
				pass.setUniform("HandGlowConfig", UBOS[3].currentBuffer());
				pass.setUniform("GlowSampler", glowTarget.getColorTextureView(), linear);
				pass.setUniform("SmokeSampler", smokeLatest.getColorTextureView(), linear);
				pass.setUniform("DepthSampler", depth, nearest);
				pass.draw(3, 1, 0, 0);
			}
			for (MappableRingBuffer ubo : UBOS) {
				ubo.rotate();
			}
		} catch (Throwable t) {
			failed = true;
			releaseTargets();
			LOGGER.warn("[Magnetic] Hand Glow disabled for this session due to a GPU error", t);
		} finally {
			MagneticProfiler.end(MagneticProfiler.Section.HAND_GLOW);
		}
	}

	private static void writeUbo(CommandEncoder encoder, int index, HandGlowState.Frame f,
								 float texelX, float texelY, float dirX, float dirY, float radius) {
		try (GpuBufferSlice.MappedView view = UBOS[index].currentBuffer().map(false, true)) {
			Std140Builder b = Std140Builder.intoBuffer(view.data());
			b.putVec4(f.r, f.g, f.b, 1.0F);
			b.putVec2(texelX, texelY);
			b.putVec2(dirX, dirY);
			b.putVec2(f.shiftX, f.shiftY);
			b.putFloat(CLEAR_DEPTH);
			b.putFloat(radius);
			b.putFloat(f.intensity);
			b.putFloat(f.emit);
			b.putFloat(f.decay);
			b.putFloat(f.time);
		}
	}
}
