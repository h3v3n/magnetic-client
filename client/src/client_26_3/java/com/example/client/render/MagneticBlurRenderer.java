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

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Custom Dual-Kawase Frosted Glass Blur & Color Saturation Renderer for Minecraft 26.3.
 * Produces real-time subtle & strong Dual-Kawase blurred world targets for HUD/menus
 * without blurring fonts, with automatic Iris Shader compatibility guards.
 */
public final class MagneticBlurRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticBlurRenderer");
	private static final Identifier KAWASE_SUBTLE_ID = Identifier.fromNamespaceAndPath("modid", "magnetic_dual_kawase_subtle");
	private static final Identifier KAWASE_STRONG_ID = Identifier.fromNamespaceAndPath("modid", "magnetic_dual_kawase_strong");
	private static final Identifier VANILLA_BLUR_ID = Identifier.withDefaultNamespace("blur");
	private static final Identifier SATURATION_SHADER_ID = Identifier.fromNamespaceAndPath("modid", "post/saturation");
	private static final Identifier KAWASE_DOWN_SHADER_ID = Identifier.fromNamespaceAndPath("modid", "post/kawase_down");

	private static final RenderPipeline SATURATION_PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath("modid", "pipeline/color_saturation"))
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
		.withLocation(Identifier.fromNamespaceAndPath("modid", "pipeline/kawase_downsample"))
		.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
		.withFragmentShader(KAWASE_DOWN_SHADER_ID)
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
	private int targetWidth = -1;
	private int targetHeight = -1;
	private boolean warnedBlur = false;
	private boolean warnedSat = false;

	private MagneticBlurRenderer() {
	}

	public static MagneticBlurRenderer getInstance() {
		return INSTANCE;
	}

	public @Nullable GpuTextureView getBlurTextureView(boolean strong) {
		TextureTarget target = strong ? this.strongTarget : this.subtleTarget;
		return target != null ? target.getColorTextureView() : null;
	}

	private void ensureTargets(RenderTarget main) {
		if (this.subtleTarget != null && this.strongTarget != null && this.satSourceTarget != null
			&& this.targetWidth == main.width && this.targetHeight == main.height) {
			return;
		}
		if (this.subtleTarget != null) {
			this.subtleTarget.destroyBuffers();
		}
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
			applyColorSaturation(main, cfg.colorSaturation);
		}

		// When a full screen GUI is open, handleGuiBlurPass owns blur generation if needed.
		// Allow live HUD capture both with no screen open and while ChatScreen is open.
		var screen = mc.gui.screen();
		if (screen != null && !(screen instanceof ChatScreen)) {
			return;
		}
		boolean needSubtle = MagneticModules.shouldCaptureRealtimeHudBlur();
		boolean needStrong = MagneticModules.shouldCaptureStrongHudBlur();
		if (irisActive || (!needSubtle && !needStrong)) {
			return;
		}

		try {
			ensureTargets(main);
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
			&& !(screen instanceof MagneticClickGuiScreen)
			&& !isModernInv) {
			return false;
		}
		if (OptimizationCompat.isIrisShaderActive() && screen instanceof InventoryScreen) {
			return false;
		}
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
		}
	}
}
