package com.example.client.render;

import com.example.client.mixin.GuiGraphicsExtractorAccessor;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/**
 * Anti-aliased 2D rendering utilities for Magnetic Client.
 * Rounded rectangles and outlines use an analytical SDF-generated 9-slice
 * DynamicTexture rendered via RenderPipelines.GUI_TEXTURED for crisp,
 * smooth corners with zero polygon stair-stepping.
 */
public final class Render2D {
	private static final int SDF_TEX_SIZE = 96;
	private static final float SDF_TEX_RADIUS = 32.0F;
	private static final float SDF_UV_CORNER = SDF_TEX_RADIUS / SDF_TEX_SIZE;
	private static final float SDF_UV_FAR = 1.0F - SDF_UV_CORNER;

	private static final Identifier FILL_TEX_ID = Identifier.fromNamespaceAndPath("magnetic-client", "textures/gui/magnetic_sdf_fill.png");
	private static final Identifier OUTLINE_TEX_ID = Identifier.fromNamespaceAndPath("magnetic-client", "textures/gui/magnetic_sdf_outline.png");
	private static final Identifier ROUNDED_GLASS_SHADER_ID = Identifier.fromNamespaceAndPath("magnetic-client", "core/rounded_glass");

	private static final VertexFormat ROUNDED_GLASS_FORMAT = VertexFormat.builder()
		.add("Position", VertexFormatElement.POSITION)
		.add("UV0", VertexFormatElement.UV0)
		.add("Color", VertexFormatElement.COLOR)
		.add("UV1", VertexFormatElement.UV1)
		.add("UV2", VertexFormatElement.UV2)
		.build();

	private static RenderPipeline roundedGlassPipeline;

	private static RenderPipeline getRoundedGlassPipeline() {
		if (roundedGlassPipeline == null) {
			roundedGlassPipeline = RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
				.withLocation(Identifier.fromNamespaceAndPath("magnetic-client", "pipeline/rounded_glass"))
				.withVertexShader(ROUNDED_GLASS_SHADER_ID)
				.withFragmentShader(ROUNDED_GLASS_SHADER_ID)
				.withCull(false)
				.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
				.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
				.withVertexFormat(ROUNDED_GLASS_FORMAT, VertexFormat.Mode.QUADS)
				.build();
		}
		return roundedGlassPipeline;
	}

	private static DynamicTexture fillTexture;
	private static DynamicTexture outlineTexture;
	private static TextureSetup fillTexSetup;
	private static TextureSetup outlineTexSetup;
	private static final Deque<ScreenRectangle> SCISSOR_STACK = new ArrayDeque<>();

	private static final class BlackHoleCache {
		float cx, cy, radius, alpha;
		int accentColor;
		float[] coords;
		int[] colors;
		int quadCount;
		float minX, minY, maxX, maxY;
	}

	private static final BlackHoleCache[] BLACK_HOLE_CACHE = new BlackHoleCache[4];
	private static int blackHoleCacheCursor = 0;

	private Render2D() {
	}

	public static void pushScissor(GuiGraphicsExtractor graphics, float x, float y, float width, float height) {
		int guiW = Math.max(1, graphics.guiWidth());
		int guiH = Math.max(1, graphics.guiHeight());
		int x0 = Math.round(x);
		int y0 = Math.round(y);
		int w = Math.max(0, Math.round(width));
		int h = Math.max(0, Math.round(height));

		ScreenRectangle raw = new ScreenRectangle(x0, y0, w, h).transformAxisAligned(graphics.pose());
		ScreenRectangle screenClamp = new ScreenRectangle(0, 0, guiW, guiH);
		ScreenRectangle rect = raw.intersection(screenClamp);
		if (rect == null) {
			rect = new ScreenRectangle(0, 0, 0, 0);
		}
		if (!SCISSOR_STACK.isEmpty()) {
			ScreenRectangle parent = SCISSOR_STACK.peek();
			ScreenRectangle intersected = rect.intersection(parent);
			rect = intersected != null ? intersected : new ScreenRectangle(0, 0, 0, 0);
		}
		SCISSOR_STACK.push(rect);

		graphics.pose().pushMatrix();
		graphics.pose().identity();
		graphics.enableScissor(rect.left(), rect.top(), rect.right(), rect.bottom());
		graphics.pose().popMatrix();
	}

	public static void popScissor(GuiGraphicsExtractor graphics) {
		if (!SCISSOR_STACK.isEmpty()) {
			SCISSOR_STACK.pop();
		}
		graphics.disableScissor();
	}

	public static ScreenRectangle currentScissor() {
		return SCISSOR_STACK.isEmpty() ? null : SCISSOR_STACK.peek();
	}

	public static void clearScissor() {
		SCISSOR_STACK.clear();
	}

	public static float easeOutExpo(float t) {
		float clamped = Math.max(0.0F, Math.min(1.0F, t));
		return clamped >= 1.0F ? 1.0F : 1.0F - (float) Math.pow(2.0, -10.0 * clamped);
	}

	public static float easeOutQuint(float t) {
		float clamped = Math.max(0.0F, Math.min(1.0F, t));
		float inv = 1.0F - clamped;
		return 1.0F - inv * inv * inv * inv * inv;
	}

	/**
	 * Framerate-independent exponential damping factor for any monitor refresh rate.
	 */
	public static float dampFactor(float speed, float dtSeconds) {
		return 1.0F - (float) Math.exp(-speed * Math.max(0.0F, dtSeconds));
	}

	public static float lerp(float a, float b, float t) {
		return a + (b - a) * t;
	}

	public static int multiplyAlpha(int argb, float alphaFactor) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alphaFactor)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}

	/**
	 * Pre-generates and registers SDF textures on the render thread before UI batching
	 * to prevent texture-upload races with ImmediatelyFast.
	 */
	public static void warmup() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.isSameThread()) {
			ensureTextures();
		}
	}

	private static synchronized void ensureTextures() {
		if (fillTexture != null && outlineTexture != null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || !mc.isSameThread()) {
			return;
		}
		if (fillTexture == null) {
			NativeImage img = generateSdfImage(false);
			fillTexture = new DynamicTexture(() -> "magnetic_sdf_fill", img);
			mc.getTextureManager().register(FILL_TEX_ID, fillTexture);
		}
		if (outlineTexture == null) {
			NativeImage img = generateSdfImage(true);
			outlineTexture = new DynamicTexture(() -> "magnetic_sdf_outline", img);
			mc.getTextureManager().register(OUTLINE_TEX_ID, outlineTexture);
		}
	}

	/**
	 * Generates a white 96x96 9-slice mask using an analytical rounded-box SDF.
	 */
	private static NativeImage generateSdfImage(boolean outlineOnly) {
		NativeImage image = new NativeImage(SDF_TEX_SIZE, SDF_TEX_SIZE, false);
		float center = (SDF_TEX_SIZE - 1) * 0.5F;
		float halfBox = center - 1.0F;
		float r = SDF_TEX_RADIUS;

		for (int y = 0; y < SDF_TEX_SIZE; y++) {
			for (int x = 0; x < SDF_TEX_SIZE; x++) {
				float px = Math.abs(x - center) - (halfBox - r);
				float py = Math.abs(y - center) - (halfBox - r);
				float qx = Math.max(px, 0.0F);
				float qy = Math.max(py, 0.0F);
				float dist = (float) Math.hypot(qx, qy) + Math.min(Math.max(px, py), 0.0F) - r;

				float alpha;
				if (outlineOnly) {
					float halfStroke = 1.6F;
					float ringDist = Math.abs(dist + halfStroke) - halfStroke;
					alpha = 1.0F - smoothstep(-1.15F, 1.15F, ringDist);
				} else {
					alpha = 1.0F - smoothstep(-0.75F, 0.75F, dist);
				}

				int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0F)));
				image.setPixel(x, y, (a << 24) | 0x00FFFFFF);
			}
		}
		return image;
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		float t = Math.max(0.0F, Math.min(1.0F, (x - edge0) / (edge1 - edge0)));
		return t * t * (3.0F - 2.0F * t);
	}

	public static void drawRoundedRect(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int radius, int color) {
		drawRoundedRect(graphics, (float) x, (float) y, (float) width, (float) height, (float) radius, color);
	}

	public static void drawRoundedRect(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius, int color) {
		if (width <= 0.0F || height <= 0.0F || (color >>> 24) == 0) {
			return;
		}
		ensureTextures();
		if (fillTexture == null) {
			return;
		}
		submitNineSlice(graphics, fillTexture, x, y, width, height, radius, color);
	}

	public static void drawRoundedOutline(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int radius, int color) {
		drawRoundedOutline(graphics, (float) x, (float) y, (float) width, (float) height, (float) radius, 1.25F, color);
	}

	public static void drawRoundedOutline(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius, float thickness, int color) {
		if (width <= 1.0F || height <= 1.0F || thickness <= 0.0F || (color >>> 24) == 0) {
			return;
		}
		ensureTextures();
		if (outlineTexture == null) {
			return;
		}
		submitNineSlice(graphics, outlineTexture, x, y, width, height, radius, color);
	}

	public static void drawRoundedPanel(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int radius, int fillColor, int borderColor) {
		drawRoundedPanel(graphics, (float) x, (float) y, (float) width, (float) height, (float) radius, fillColor, borderColor);
	}

	public static void drawRoundedPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius, int fillColor, int borderColor) {
		if (width <= 0.0F || height <= 0.0F) {
			return;
		}
		if ((fillColor >>> 24) != 0) {
			drawRoundedRect(graphics, x, y, width, height, radius, fillColor);
		}
		if ((borderColor >>> 24) != 0) {
			drawRoundedOutline(graphics, x, y, width, height, radius, 1.25F, borderColor);
		}
	}

	/**
	 * Draws a sleek Obsidian Minimalist vertical scrollbar and returns the thumb bounds [thumbX, thumbY, thumbW, thumbH].
	 */
	public static float[] drawScrollbar(GuiGraphicsExtractor graphics, float trackX, float trackY, float trackH,
										float scrollY, float maxScroll, float viewH, int accent, boolean active) {
		if (maxScroll <= 0.5F || trackH <= 8.0F) {
			return new float[]{trackX, trackY, 0.0F, 0.0F};
		}
		float trackW = 4.0F;
		drawRoundedRect(graphics, trackX, trackY, trackW, trackH, 2.0F, 0x3809090E);
		float totalContent = Math.max(viewH + 1.0F, viewH + maxScroll);
		float thumbH = Math.max(24.0F, Math.min(trackH, trackH * (viewH / totalContent)));
		float ratio = Math.max(0.0F, Math.min(1.0F, scrollY / maxScroll));
		float thumbY = trackY + (trackH - thumbH) * ratio;
		int thumbCol = active ? withAlpha(accent, 235) : withAlpha(accent, 155);
		drawRoundedRect(graphics, trackX, thumbY, trackW, thumbH, 2.0F, thumbCol);
		return new float[]{trackX - 4.0F, thumbY, trackW + 8.0F, thumbH};
	}

	/**
	 * Draws a smoked-glass rounded panel with subtle inner frosted sheen and 1px border.
	 */
	public static void drawRoundedBlurPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius, int fillColor, int borderColor) {
		if (width <= 0.0F || height <= 0.0F) {
			return;
		}
		float r = Math.max(1.0F, Math.min(radius, Math.min(width, height) * 0.5F));
		if (((fillColor >>> 24) & 0xFF) < 0xEE && submitRoundedGlassPanel(graphics, x, y, width, height, r, fillColor, borderColor, false)) {
			return;
		}
		drawRoundedPanel(graphics, x, y, width, height, r, fillColor, borderColor);
		BlurRenderer.drawFrostedOverlay(graphics, x, y, width, height, r);
	}

	/**
	 * Draws an Obsidian Minimalist frosted glass panel using a single full quad
	 * clipped analytically via SDF in the rounded_glass fragment shader (zero corner artifacts),
	 * blending Dual-Kawase blurred backdrop with dark glass tint and a smooth 1px border.
	 */
	public static void drawFrostedGlassPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius) {
		drawFrostedGlassPanel(graphics, x, y, width, height, radius, 0xB30C0D12, 0x17FFFFFF, true);
	}

	public static void drawFrostedGlassPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius, int glassTint, int borderColor) {
		drawFrostedGlassPanel(graphics, x, y, width, height, radius, glassTint, borderColor, true);
	}

	public static boolean drawTexture(GuiGraphicsExtractor graphics,
									  net.minecraft.client.renderer.texture.AbstractTexture texture,
									  float x, float y, float width, float height, int color) {
		if (texture == null) {
			return false;
		}
		GpuTextureView view = texture.getTextureView();
		if (view == null) {
			return false;
		}
		drawTexturedRect(graphics, view, x, y, width, height, color);
		return true;
	}

	public static boolean drawTextureId(GuiGraphicsExtractor graphics, net.minecraft.client.Minecraft mc,
										net.minecraft.resources.Identifier id,
										float x, float y, float width, float height, int color) {
		if (mc == null || id == null) {
			return false;
		}
		return drawTexture(graphics, mc.getTextureManager().getTexture(id), x, y, width, height, color);
	}

	public static void drawTexturedRect(GuiGraphicsExtractor graphics, GpuTextureView textureView,
										float x, float y, float width, float height, int color) {
		drawTexturedRectUv(graphics, textureView, x, y, width, height, 0.0F, 0.0F, 1.0F, 1.0F, color);
	}

	public static void drawTexturedRectUv(GuiGraphicsExtractor graphics, GpuTextureView textureView,
										  float x, float y, float width, float height,
										  float u0, float v0, float u1, float v1, int color) {
		if (textureView == null || width <= 0.0F || height <= 0.0F || (color >>> 24) == 0) {
			return;
		}
		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(x) - 1,
			(int) Math.floor(y) - 1,
			(int) Math.ceil(width) + 2,
			(int) Math.ceil(height) + 2
		).transformMaxBounds(poseSnapshot);
		TextureSetup texSetup = TextureSetup.singleTexture(
			textureView,
			RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
		);
		float[] coords = {
			x, y,
			x, y + height,
			x + width, y + height,
			x + width, y
		};
		float[] uvs = {
			u0, v0,
			u0, v1,
			u1, v1,
			u1, v0
		};
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new TexturedNineSliceRenderState(poseSnapshot, texSetup, coords, uvs, 1, color, bounds, currentScissor())
		);
	}

	/** Unified Liquid Glass HUD widget background — see {@link com.example.client.modules.hud.HudGlass#background}. */
	public static void drawHudWidgetBackground(GuiGraphicsExtractor graphics, com.example.client.modules.MagneticModules.ModuleId id,
											   float x, float y, float width, float height, float radius, int accent) {
		com.example.client.modules.hud.HudGlass.background(graphics, id, x, y, width, height,
			Math.max(com.example.client.modules.hud.HudGlass.RADIUS_PILL, Math.min(radius + 2.0F, com.example.client.modules.hud.HudGlass.RADIUS_CARD)), accent);
	}

	public static void drawLine(GuiGraphicsExtractor graphics, float x0, float y0, float x1, float y1, float thickness, int color) {
		if ((color >>> 24) == 0 || thickness <= 0.0F) {
			return;
		}
		float dx = x1 - x0;
		float dy = y1 - y0;
		float len = (float) Math.hypot(dx, dy);
		if (len < 0.001F) {
			return;
		}
		float nx = -dy / len * (thickness * 0.5F);
		float ny = dx / len * (thickness * 0.5F);
		QuadBatch batch = new QuadBatch(1);
		batch.quad(
			x0 + nx, y0 + ny, color,
			x0 - nx, y0 - ny, color,
			x1 - nx, y1 - ny, color,
			x1 + nx, y1 + ny, color
		);
		batch.submit(graphics);
	}

	public static void drawCircleFilled(GuiGraphicsExtractor graphics, float cx, float cy, float radius, int color) {
		if (radius <= 0.25F || (color >>> 24) == 0) {
			return;
		}
		// No per-call vertex arrays: the render state generates the 24-segment disc (+1 px AA fringe)
		// from a shared sin/cos table when the GUI is built.
		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		float outer = radius + 1.0F;
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(cx - outer) - 1,
			(int) Math.floor(cy - outer) - 1,
			Math.max(1, (int) Math.ceil(outer * 2.0F) + 2),
			Math.max(1, (int) Math.ceil(outer * 2.0F) + 2)
		).transformMaxBounds(poseSnapshot);
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new DiscRenderState(poseSnapshot, cx, cy, radius, color, bounds, currentScissor())
		);
	}

	private static final int DISC_SEGMENTS = 24;
	private static final float[] DISC_COS = new float[DISC_SEGMENTS + 1];
	private static final float[] DISC_SIN = new float[DISC_SEGMENTS + 1];

	static {
		for (int i = 0; i <= DISC_SEGMENTS; i++) {
			double a = Math.PI * 2.0 * i / DISC_SEGMENTS;
			DISC_COS[i] = (float) Math.cos(a);
			DISC_SIN[i] = (float) Math.sin(a);
		}
	}

	/** Same geometry as {@link #addDisc} with a uniform colour, built lazily (zero arrays per call). */
	private record DiscRenderState(
		Matrix3x2fc pose,
		float cx,
		float cy,
		float radius,
		int color,
		ScreenRectangle bounds,
		ScreenRectangle scissorArea
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer consumer) {
			int edge = this.color;
			int transparent = edge & 0x00FFFFFF;
			float r = this.radius;
			float outerR = r + 1.0F;
			for (int i = 0; i < DISC_SEGMENTS; i++) {
				float cos0 = DISC_COS[i];
				float sin0 = DISC_SIN[i];
				float cos1 = DISC_COS[i + 1];
				float sin1 = DISC_SIN[i + 1];
				float x0 = this.cx + cos0 * r;
				float y0 = this.cy + sin0 * r;
				float x1 = this.cx + cos1 * r;
				float y1 = this.cy + sin1 * r;
				// triangle (centre, p1, p0) emitted as a degenerate quad – identical to QuadBatch.triangle
				consumer.addVertexWith2DPose(this.pose, this.cx, this.cy).setColor(edge);
				consumer.addVertexWith2DPose(this.pose, x1, y1).setColor(edge);
				consumer.addVertexWith2DPose(this.pose, x0, y0).setColor(edge);
				consumer.addVertexWith2DPose(this.pose, x0, y0).setColor(edge);
				// anti-aliasing fringe
				consumer.addVertexWith2DPose(this.pose, x1, y1).setColor(edge);
				consumer.addVertexWith2DPose(this.pose, this.cx + cos1 * outerR, this.cy + sin1 * outerR).setColor(transparent);
				consumer.addVertexWith2DPose(this.pose, this.cx + cos0 * outerR, this.cy + sin0 * outerR).setColor(transparent);
				consumer.addVertexWith2DPose(this.pose, x0, y0).setColor(edge);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI;
		}

		@Override
		public TextureSetup textureSetup() {
			return TextureSetup.noTexture();
		}
	}

	public static void drawCircleOutline(GuiGraphicsExtractor graphics, float cx, float cy, float radius, float thickness, int color) {
		if (radius <= 0.5F || thickness <= 0.1F || (color >>> 24) == 0) {
			return;
		}
		int segs = 28;
		float inner = Math.max(0.1F, radius - thickness * 0.5F);
		float outer = radius + thickness * 0.5F;
		QuadBatch batch = new QuadBatch(segs);
		addEllipseRing(batch, cx, cy, inner, outer, 1.0F, 1.0F, 0.0F, color, color, segs);
		batch.submit(graphics);
	}

	public static void drawFrostedGlassPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height, float radius, int glassTint, int borderColor, boolean strongBlur) {
		if (width <= 0.0F || height <= 0.0F) {
			return;
		}
		float r = Math.max(1.0F, Math.min(radius, Math.min(width, height) * 0.5F));
		if (submitRoundedGlassPanel(graphics, x, y, width, height, r, glassTint, borderColor, strongBlur)) {
			return;
		}
		if (glassOpacity < 0.999F) {
			glassTint = multiplyAlpha(glassTint, glassOpacity);
			borderColor = multiplyAlpha(borderColor, glassOpacity);
		}
		drawRoundedPanel(graphics, x, y, width, height, r, glassTint, borderColor);
		BlurRenderer.drawFrostedOverlay(graphics, x, y, width, height, r);
	}

	private static boolean loggedVulkanBlurDraw = false;

	private static void submitVulkanClippedBlurPanel(GuiGraphicsExtractor graphics, float x, float y,
													 float width, float height, float radius, boolean strongBlur) {
		GpuTextureView blurred = MagneticBlurRenderer.getInstance().getBlurTextureView(strongBlur);
		if (blurred == null) {
			return;
		}
		if (!loggedVulkanBlurDraw) {
			loggedVulkanBlurDraw = true;
			org.slf4j.LoggerFactory.getLogger("MagneticRender2D").info(
				"[Magnetic] submitVulkanClippedBlurPanel active (texture={}x{})",
				blurred.getWidth(0), blurred.getHeight(0)
			);
		}
		float inset = Math.min(2.5F, Math.max(1.0F, radius * 0.25F));
		float bx = x + inset;
		float by = y + inset;
		float bw = width - inset * 2.0F;
		float bh = height - inset * 2.0F;
		if (bw <= 1.0F || bh <= 1.0F) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		float sw = Math.max(1.0F, mc.getWindow().getGuiScaledWidth());
		float sh = Math.max(1.0F, mc.getWindow().getGuiScaledHeight());
		Matrix3x2f pose = new Matrix3x2f(graphics.pose());
		float sx0 = pose.m00() * bx + pose.m10() * by + pose.m20();
		float sy0 = pose.m01() * bx + pose.m11() * by + pose.m21();
		float sx1 = pose.m00() * (bx + bw) + pose.m10() * (by + bh) + pose.m20();
		float sy1 = pose.m01() * (bx + bw) + pose.m11() * (by + bh) + pose.m21();
		float u0 = Math.max(0.0F, Math.min(1.0F, sx0 / sw));
		float u1 = Math.max(0.0F, Math.min(1.0F, sx1 / sw));
		float v0 = 1.0F - Math.max(0.0F, Math.min(1.0F, sy0 / sh));
		float v1 = 1.0F - Math.max(0.0F, Math.min(1.0F, sy1 / sh));
		drawTexturedRectUv(graphics, blurred, bx, by, bw, bh, u0, v0, u1, v1, 0xFFFFFFFF);
	}

	private static float cursorPosX = -10000.0F;
	private static float cursorPosY = -10000.0F;

	public static void setCursorPos(float mx, float my) {
		cursorPosX = mx;
		cursorPosY = my;
	}

	public static void drawCursorRevealGlow(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
											float radius, float strength) {
		drawCursorRevealGlow(graphics, x, y, width, height, radius, cursorPosX, cursorPosY, strength);
	}

	public static void drawCursorRevealGlow(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
											float radius, float mouseX, float mouseY, float strength) {
		if (width <= 2.0F || height <= 2.0F || strength <= 0.01F || mouseX < -5000.0F) {
			return;
		}
		float dx = mouseX < x ? (x - mouseX) : (mouseX > x + width ? (mouseX - (x + width)) : 0.0F);
		float dy = mouseY < y ? (y - mouseY) : (mouseY > y + height ? (mouseY - (y + height)) : 0.0F);
		float edgeDist = (float) Math.hypot(dx, dy);
		if (edgeDist >= 18.0F) {
			return;
		}
		float prox = 1.0F - (edgeDist / 18.0F);
		float peak = Math.min(72.0F, 255.0F * 0.16F * strength * prox);
		if (peak <= 1.0F) {
			return;
		}
		float glowR = Math.max(26.0F, Math.min(Math.max(width, height) * 0.85F, 92.0F));
		addRoundedClippedGlow(graphics, x, y, width, height, radius, mouseX, mouseY, glowR, peak);
	}

	/**
	 * Radial glow centred on (mx, my), analytically clipped to the rounded rect (x, y, w, h, radius) – the exact
	 * bounds of the card/button background. The rect is tessellated into row bands that follow the corner arcs,
	 * and every vertex is shaded with the radial falloff × a 1.5 px inner edge fade (SDF), so the light never
	 * spills past the rounded corners and has no hard edge against the border.
	 */
	private static void addRoundedClippedGlow(GuiGraphicsExtractor graphics, float x, float y, float w, float h, float radius,
											  float mx, float my, float glowR, float peakAlpha) {
		final float inset = 1.0F;
		final float fade = 1.5F;
		final float cell = 5.0F;
		float sx0 = x + inset, sy0 = y + inset, sx1 = x + w - inset, sy1 = y + h - inset;
		float sw = sx1 - sx0, sh = sy1 - sy0;
		if (sw <= 1.0F || sh <= 1.0F) {
			return;
		}
		float rr = Math.max(0.0F, Math.min(radius - inset, Math.min(sw, sh) * 0.5F));
		float gy0 = Math.max(sy0, my - glowR), gy1 = Math.min(sy1, my + glowR);
		if (gy1 <= gy0 || mx + glowR <= sx0 || mx - glowR >= sx1) {
			return;
		}

		// Row breakpoints: dense through the corner arcs and the edge fade, coarse in the middle
		float[] ys = new float[64];
		int ny = 0;
		ys[ny++] = sy0;
		ys[ny++] = sy1;
		ys[ny++] = Math.min(sy1, sy0 + fade);
		ys[ny++] = Math.max(sy0, sy1 - fade);
		if (rr > 0.0F) {
			int steps = Math.max(1, (int) Math.ceil(rr / 1.5F));
			for (int i = 1; i <= steps && ny < ys.length - 2; i++) {
				float o = rr * i / steps;
				ys[ny++] = sy0 + o;
				ys[ny++] = sy1 - o;
			}
		}
		for (float yy = sy0 + cell; yy < sy1 && ny < ys.length; yy += cell) {
			ys[ny++] = yy;
		}
		Arrays.sort(ys, 0, ny);

		// Column breakpoints (normalised across each row's span so cells follow the arcs)
		float[] us = new float[160];
		int nu = 0;
		us[nu++] = 0.0F;
		us[nu++] = Math.min(1.0F, fade / sw);
		int cols = Math.min(150, Math.max(1, (int) Math.ceil(sw / cell)));
		for (int i = 1; i < cols; i++) {
			us[nu++] = (float) i / cols;
		}
		us[nu++] = Math.max(0.0F, 1.0F - fade / sw);
		us[nu++] = 1.0F;
		Arrays.sort(us, 0, nu);

		float cxr = (sx0 + sx1) * 0.5F, cyr = (sy0 + sy1) * 0.5F;
		float hx = sw * 0.5F, hy = sh * 0.5F;
		float invR = 1.0F / glowR;
		QuadBatch batch = new QuadBatch(256);
		float[] topX = new float[nu], botX = new float[nu];
		int[] topC = new int[nu], botC = new int[nu];
		float prevY = Float.NaN;
		for (int j = 0; j < ny; j++) {
			float yb = ys[j];
			if (j > 0 && yb - prevY < 0.2F) {
				continue;
			}
			// Shade this row of vertices
			float xl = sx0, xr = sx1;
			float cornerD = yb < sy0 + rr ? (sy0 + rr - yb) : (yb > sy1 - rr ? (yb - (sy1 - rr)) : 0.0F);
			if (cornerD > 0.0F) {
				float off = rr - (float) Math.sqrt(Math.max(0.0F, rr * rr - cornerD * cornerD));
				xl += off;
				xr -= off;
			}
			for (int i = 0; i < nu; i++) {
				float vx = xl + (xr - xl) * us[i];
				float t = (float) Math.hypot(vx - mx, yb - my) * invR;
				float a = 0.0F;
				if (t < 1.0F) {
					float qx = Math.abs(vx - cxr) - (hx - rr);
					float qy = Math.abs(yb - cyr) - (hy - rr);
					float sdf = (float) Math.hypot(Math.max(qx, 0.0F), Math.max(qy, 0.0F)) + Math.min(Math.max(qx, qy), 0.0F) - rr;
					float edge = Math.max(0.0F, Math.min(1.0F, -sdf / fade));
					float fall = 1.0F - t;
					a = peakAlpha * fall * fall * (3.0F - 2.0F * fall) * edge * edge * (3.0F - 2.0F * edge);
				}
				botX[i] = vx;
				botC[i] = (Math.max(0, Math.min(255, Math.round(a))) << 24) | 0xFFFFFF;
			}
			if (j > 0 && yb > gy0 && prevY < gy1) {
				for (int i = 0; i + 1 < nu; i++) {
					if (((topC[i] | topC[i + 1] | botC[i] | botC[i + 1]) >>> 24) == 0) {
						continue;
					}
					batch.quad(topX[i], prevY, topC[i], botX[i], yb, botC[i], botX[i + 1], yb, botC[i + 1], topX[i + 1], prevY, topC[i + 1]);
				}
			}
			float[] sx = topX; topX = botX; botX = sx;
			int[] sc = topC; topC = botC; botC = sc;
			prevY = yb;
		}
		batch.submit(graphics);
	}

	public static void fillGradientHorizontal(GuiGraphicsExtractor graphics, float x, float y, float width, float height, int leftColor, int rightColor) {
		if (width <= 0.0F || height <= 0.0F) {
			return;
		}
		QuadBatch batch = new QuadBatch(1);
		batch.quad(
			x, y, leftColor,
			x, y + height, leftColor,
			x + width, y + height, rightColor,
			x + width, y, rightColor
		);
		batch.submit(graphics);
	}

	public static void fillGradientVertical(GuiGraphicsExtractor graphics, float x, float y, float width, float height, int topColor, int bottomColor) {
		if (width <= 0.0F || height <= 0.0F) {
			return;
		}
		QuadBatch batch = new QuadBatch(1);
		batch.quad(
			x, y, topColor,
			x, y + height, bottomColor,
			x + width, y + height, bottomColor,
			x + width, y, topColor
		);
		batch.submit(graphics);
	}

	/**
	 * Draws a sleek slanted "/" separator for the Obsidian Minimalist bottom dock.
	 */
	public static void drawDiagonalDivider(GuiGraphicsExtractor graphics, float x, float y, float height, float slantPx, float thickness, int color) {
		if (height <= 0.0F || thickness <= 0.0F || ((color >>> 24) & 0xFF) == 0) {
			return;
		}
		float half = thickness * 0.5F;
		float topLeft = x + slantPx - half;
		float topRight = x + slantPx + half;
		float botLeft = x - slantPx - half;
		float botRight = x - slantPx + half;
		QuadBatch batch = new QuadBatch(1);
		batch.quad(
			topLeft, y, color,
			botLeft, y + height, color,
			botRight, y + height, color,
			topRight, y, color
		);
		batch.submit(graphics);
	}

	/**
	 * Frosted glass panel deformed along Y by per-column lift samples (positive = upward).
	 * {@code liftSamples[i]} is the lift at {@code x + width * i / (liftSamples.length - 1)}.
	 * The rounded_glass SDF is evaluated in the undeformed local space, so rounded corners and the
	 * 1px border stay pixel-perfect on the curve, while the blurred backdrop is sampled at the real
	 * (deformed) screen position. Works identically under OpenGL and VulkanMod.
	 */
	public static void drawFrostedGlassPanelWarped(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
												   float radius, int glassTint, int borderColor, float[] liftSamples) {
		if (width <= 0.0F || height <= 0.0F) {
			return;
		}
		if (liftSamples == null || liftSamples.length < 2) {
			drawFrostedGlassPanel(graphics, x, y, width, height, radius, glassTint, borderColor, true);
			return;
		}
		float minLift = Float.MAX_VALUE;
		float maxLift = -Float.MAX_VALUE;
		for (float l : liftSamples) {
			minLift = Math.min(minLift, l);
			maxLift = Math.max(maxLift, l);
		}
		if (maxLift - minLift < 0.02F) {
			drawFrostedGlassPanel(graphics, x, y - (minLift + maxLift) * 0.5F, width, height, radius, glassTint, borderColor, true);
			return;
		}
		float r = Math.max(1.0F, Math.min(radius, Math.min(width, height) * 0.5F));
		if (submitWarpedGlassPanel(graphics, x, y, width, height, r, glassTint, borderColor, liftSamples, minLift, maxLift)) {
			return;
		}
		// Fallback (no custom pipeline / blur texture): scissored vertical strips of the flat panel.
		int cols = liftSamples.length - 1;
		float colW = width / cols;
		for (int i = 0; i < cols; i++) {
			float sx0 = (float) Math.floor(x + colW * i);
			float sx1 = i == cols - 1 ? (float) Math.ceil(x + width) : (float) Math.floor(x + colW * (i + 1));
			if (sx1 <= sx0) {
				continue;
			}
			float lift = (liftSamples[i] + liftSamples[i + 1]) * 0.5F;
			pushScissor(graphics, sx0, y - maxLift - 2.0F, sx1 - sx0, height + (maxLift - minLift) + 4.0F);
			drawRoundedPanel(graphics, x, y - lift, width, height, r, glassTint, borderColor);
			BlurRenderer.drawFrostedOverlay(graphics, x, y - lift, width, height, r);
			popScissor(graphics);
		}
	}

	private static boolean submitWarpedGlassPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
												  float radius, int glassTint, int borderColor, float[] lifts,
												  float minLift, float maxLift) {
		if (getRoundedGlassPipeline() == null) {
			return false;
		}
		GpuTextureView blurred = MagneticBlurRenderer.getInstance().getBlurTextureView(true);
		if (blurred == null) {
			return false;
		}
		float halfW = width * 0.5F;
		float halfH = height * 0.5F;
		int halfW16 = Math.max(1, Math.min(32767, Math.round(halfW * 16.0F)));
		int halfH16 = Math.max(1, Math.min(32767, Math.round(halfH * 16.0F)));
		int radius16 = encodeGlassRadius(radius);
		int borderAlpha = (borderColor >>> 24) & 0xFF;
		if (com.example.client.modules.compat.OptimizationCompat.isVulkanModActive()) {
			borderAlpha += 1000;
		}

		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		float top = y - maxLift;
		float span = height + (maxLift - minLift);
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(x) - 1,
			(int) Math.floor(top) - 1,
			(int) Math.ceil(width) + 2,
			(int) Math.ceil(span) + 2
		).transformMaxBounds(poseSnapshot);

		int cols = lifts.length - 1;
		float[] coords = new float[cols * 8];
		float[] locals = new float[cols * 8];
		fillWarpedMesh(coords, locals, x, y, width, height, lifts);

		TextureSetup texSetup;
		if (blurred == cachedBlurView && cachedBlurTexSetup != null) {
			texSetup = cachedBlurTexSetup;
		} else {
			texSetup = TextureSetup.singleTexture(
				blurred,
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
			);
			cachedBlurView = blurred;
			cachedBlurTexSetup = texSetup;
		}
		BlurRegionTracker.note(bounds.left(), bounds.top(), bounds.width(), bounds.height(), true);
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new WarpedGlassRenderState(
				poseSnapshot, texSetup, coords, locals, cols * 4,
				halfW16, halfH16, radius16, borderAlpha, glassTint,
				bounds, currentScissor()
			)
		);
		return true;
	}

	/**
	 * Fills a column-strip quad mesh (TL, BL, BR, TR per column) whose vertices are lifted per sample,
	 * with normalized [-1, 1] local coordinates of the undeformed rectangle.
	 */
	private static void fillWarpedMesh(float[] coords, float[] locals, float x, float y, float width, float height, float[] lifts) {
		int cols = lifts.length - 1;
		for (int i = 0; i < cols; i++) {
			float t0 = (float) i / cols;
			float t1 = (float) (i + 1) / cols;
			float x0 = x + width * t0;
			float x1 = x + width * t1;
			float l0 = lifts[i];
			float l1 = lifts[i + 1];
			float u0 = -1.0F + 2.0F * t0;
			float u1 = -1.0F + 2.0F * t1;
			int o = i * 8;
			coords[o] = x0;          coords[o + 1] = y - l0;
			coords[o + 2] = x0;      coords[o + 3] = y + height - l0;
			coords[o + 4] = x1;      coords[o + 5] = y + height - l1;
			coords[o + 6] = x1;      coords[o + 7] = y - l1;
			locals[o] = u0;          locals[o + 1] = -1.0F;
			locals[o + 2] = u0;      locals[o + 3] = 1.0F;
			locals[o + 4] = u1;      locals[o + 5] = 1.0F;
			locals[o + 6] = u1;      locals[o + 7] = -1.0F;
		}
	}

	// ── Whole-panel glass opacity (for fade-in / fade-out of frosted glass) ──
	// Encoded in the high bits of UV2.x (radius16): radius16 + transparencyStep * 2048, 16 steps.
	private static final float[] GLASS_OPACITY_STACK = new float[16];
	private static int glassOpacityDepth = 0;
	private static float glassOpacity = 1.0F;

	/** Multiplies the opacity of every frosted glass panel drawn until the matching {@link #popGlassOpacity()}. */
	public static void pushGlassOpacity(float opacity) {
		if (glassOpacityDepth < GLASS_OPACITY_STACK.length) {
			GLASS_OPACITY_STACK[glassOpacityDepth] = glassOpacity;
		}
		glassOpacityDepth++;
		glassOpacity = Math.max(0.0F, Math.min(1.0F, glassOpacity * opacity));
	}

	public static void popGlassOpacity() {
		if (glassOpacityDepth <= 0) {
			return;
		}
		glassOpacityDepth--;
		glassOpacity = glassOpacityDepth < GLASS_OPACITY_STACK.length ? GLASS_OPACITY_STACK[glassOpacityDepth] : 1.0F;
	}

	public static float currentGlassOpacity() {
		return glassOpacity;
	}

	private static int encodeGlassRadius(float radius) {
		int r16 = Math.max(1, Math.min(2047, Math.round(radius * 16.0F)));
		int transparency = Math.round((1.0F - glassOpacity) * 15.0F);
		return r16 + Math.max(0, Math.min(15, transparency)) * 2048;
	}

	private static final float[] GLASS_CORNER_U = {-1.0F, -1.0F, 1.0F, 1.0F};
	private static final float[] GLASS_CORNER_V = {-1.0F, 1.0F, 1.0F, -1.0F};
	private static GpuTextureView cachedBlurView;
	private static TextureSetup cachedBlurTexSetup;

	private static boolean submitRoundedGlassPanel(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
												 float radius, int glassTint, int borderColor, boolean strongBlur) {
		if (getRoundedGlassPipeline() == null) {
			return false;
		}
		GpuTextureView blurred = MagneticBlurRenderer.getInstance().getBlurTextureView(strongBlur);
		if (blurred == null) {
			return false;
		}
		float halfW = width * 0.5F;
		float halfH = height * 0.5F;
		int halfW16 = Math.max(1, Math.min(32767, Math.round(halfW * 16.0F)));
		int halfH16 = Math.max(1, Math.min(32767, Math.round(halfH * 16.0F)));
		int radius16 = encodeGlassRadius(radius);
		int borderAlpha = (borderColor >>> 24) & 0xFF;
		if (com.example.client.modules.compat.OptimizationCompat.isVulkanModActive()) {
			borderAlpha += 1000;
		}

		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(x) - 1,
			(int) Math.floor(y) - 1,
			(int) Math.ceil(width) + 2,
			(int) Math.ceil(height) + 2
		).transformMaxBounds(poseSnapshot);

		float[] coords = {
			x, y,
			x, y + height,
			x + width, y + height,
			x + width, y
		};

		TextureSetup texSetup;
		if (blurred == cachedBlurView && cachedBlurTexSetup != null) {
			texSetup = cachedBlurTexSetup;
		} else {
			texSetup = TextureSetup.singleTexture(
				blurred,
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
			);
			cachedBlurView = blurred;
			cachedBlurTexSetup = texSetup;
		}
		BlurRegionTracker.note(bounds.left(), bounds.top(), bounds.width(), bounds.height(), strongBlur);
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new RoundedGlassRenderState(
				poseSnapshot, texSetup, coords,
				halfW16, halfH16, radius16, borderAlpha, glassTint,
				bounds, currentScissor()
			)
		);
		return true;
	}

	private static void submitNineSlice(GuiGraphicsExtractor graphics, DynamicTexture texture,
										float x, float y, float width, float height, float radius, int color) {
		float r = Math.max(1.0F, Math.min(radius, Math.min(width, height) * 0.5F));
		float x1 = x + r;
		float x2 = x + width - r;
		float x3 = x + width;
		float y1 = y + r;
		float y2 = y + height - r;
		float y3 = y + height;

		float[] coords = new float[9 * 8];
		float[] uvs = new float[9 * 8];
		int count = 0;

		for (int row = 0; row < 3; row++) {
			float py0 = row == 0 ? y : (row == 1 ? y1 : y2);
			float py1 = row == 0 ? y1 : (row == 1 ? y2 : y3);
			if (py1 <= py0) {
				continue;
			}
			float v0 = row == 0 ? 0.0F : (row == 1 ? SDF_UV_CORNER : SDF_UV_FAR);
			float v1 = row == 0 ? SDF_UV_CORNER : (row == 1 ? SDF_UV_FAR : 1.0F);
			for (int col = 0; col < 3; col++) {
				float px0 = col == 0 ? x : (col == 1 ? x1 : x2);
				float px1 = col == 0 ? x1 : (col == 1 ? x2 : x3);
				if (px1 <= px0) {
					continue;
				}
				float u0 = col == 0 ? 0.0F : (col == 1 ? SDF_UV_CORNER : SDF_UV_FAR);
				float u1 = col == 0 ? SDF_UV_CORNER : (col == 1 ? SDF_UV_FAR : 1.0F);

				int i = count * 8;
				coords[i] = px0;
				coords[i + 1] = py0;
				coords[i + 2] = px0;
				coords[i + 3] = py1;
				coords[i + 4] = px1;
				coords[i + 5] = py1;
				coords[i + 6] = px1;
				coords[i + 7] = py0;

				uvs[i] = u0;
				uvs[i + 1] = v0;
				uvs[i + 2] = u0;
				uvs[i + 3] = v1;
				uvs[i + 4] = u1;
				uvs[i + 5] = v1;
				uvs[i + 6] = u1;
				uvs[i + 7] = v0;
				count++;
			}
		}

		if (count == 0) {
			return;
		}
		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(x) - 1,
			(int) Math.floor(y) - 1,
			(int) Math.ceil(width) + 2,
			(int) Math.ceil(height) + 2
		).transformMaxBounds(poseSnapshot);

		TextureSetup texSetup;
		if (texture == fillTexture) {
			if (fillTexSetup == null) {
				fillTexSetup = TextureSetup.singleTexture(
					texture.getTextureView(),
					RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
				);
			}
			texSetup = fillTexSetup;
		} else if (texture == outlineTexture) {
			if (outlineTexSetup == null) {
				outlineTexSetup = TextureSetup.singleTexture(
					texture.getTextureView(),
					RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
				);
			}
			texSetup = outlineTexSetup;
		} else {
			texSetup = TextureSetup.singleTexture(
				texture.getTextureView(),
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
			);
		}
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new TexturedNineSliceRenderState(poseSnapshot, texSetup, coords, uvs, count, color, bounds, currentScissor())
		);
	}

	/**
	 * Draws a smooth radial gradient disc with anti-aliased outer edge.
	 */
	public static void addDisc(QuadBatch batch, float cx, float cy, float radius, int centerColor, int edgeColor, int segments) {
		if (radius <= 0.0F) {
			return;
		}
		int transparent = edgeColor & 0x00FFFFFF;
		float outerR = radius + 1.0F;
		float step = (float) (Math.PI * 2.0 / segments);
		for (int i = 0; i < segments; i++) {
			float a0 = i * step;
			float a1 = (i + 1) * step;
			float cos0 = (float) Math.cos(a0);
			float sin0 = (float) Math.sin(a0);
			float cos1 = (float) Math.cos(a1);
			float sin1 = (float) Math.sin(a1);

			float x0 = cx + cos0 * radius;
			float y0 = cy + sin0 * radius;
			float x1 = cx + cos1 * radius;
			float y1 = cy + sin1 * radius;

			// Screen-space front-facing winding (negative 2D cross product)
			batch.triangle(cx, cy, centerColor, x1, y1, edgeColor, x0, y0, edgeColor);
			batch.quad(
				x1, y1, edgeColor,
				cx + cos1 * outerR, cy + sin1 * outerR, transparent,
				cx + cos0 * outerR, cy + sin0 * outerR, transparent,
				x0, y0, edgeColor
			);
		}
	}

	/**
	 * Draws a smooth glowing ring (optionally elliptical via scaleX/scaleY) with rotation.
	 */
	public static void addEllipseRing(QuadBatch batch, float cx, float cy, float innerR, float outerR,
									  float scaleX, float scaleY, float rotationRad,
									  int innerColor, int outerColor, int segments) {
		float cosR = (float) Math.cos(rotationRad);
		float sinR = (float) Math.sin(rotationRad);
		float step = (float) (Math.PI * 2.0 / segments);

		for (int i = 0; i < segments; i++) {
			float a0 = i * step;
			float a1 = (i + 1) * step;
			float lx0 = (float) Math.cos(a0) * scaleX;
			float ly0 = (float) Math.sin(a0) * scaleY;
			float lx1 = (float) Math.cos(a1) * scaleX;
			float ly1 = (float) Math.sin(a1) * scaleY;

			float ix0 = cx + (lx0 * innerR * cosR - ly0 * innerR * sinR);
			float iy0 = cy + (lx0 * innerR * sinR + ly0 * innerR * cosR);
			float ox0 = cx + (lx0 * outerR * cosR - ly0 * outerR * sinR);
			float oy0 = cy + (lx0 * outerR * sinR + ly0 * outerR * cosR);

			float ix1 = cx + (lx1 * innerR * cosR - ly1 * innerR * sinR);
			float iy1 = cy + (lx1 * innerR * sinR + ly1 * innerR * cosR);
			float ox1 = cx + (lx1 * outerR * cosR - ly1 * outerR * sinR);
			float oy1 = cy + (lx1 * outerR * sinR + ly1 * outerR * cosR);

			batch.quad(ix1, iy1, innerColor, ox1, oy1, outerColor, ox0, oy0, outerColor, ix0, iy0, innerColor);
		}
	}

	/**
	 * Draws a smooth anti-aliased polyline ribbon from point arrays.
	 */
	public static void addRibbon(QuadBatch batch, float[] xs, float[] ys, int[] colors, int count, float halfWidth, float aaFeather) {
		if (count < 2) {
			return;
		}
		for (int i = 0; i < count - 1; i++) {
			float x0 = xs[i];
			float y0 = ys[i];
			float x1 = xs[i + 1];
			float y1 = ys[i + 1];

			float dx = x1 - x0;
			float dy = y1 - y0;
			float len = (float) Math.hypot(dx, dy);
			if (len < 0.001F) {
				continue;
			}
			float nx = -dy / len;
			float ny = dx / len;

			int c0 = colors[i];
			int c1 = colors[i + 1];
			int t0 = c0 & 0x00FFFFFF;
			int t1 = c1 & 0x00FFFFFF;

			float inX = nx * halfWidth;
			float inY = ny * halfWidth;
			float outX = nx * (halfWidth + aaFeather);
			float outY = ny * (halfWidth + aaFeather);

			batch.quad(
				x0 - outX, y0 - outY, t0,
				x0 - inX, y0 - inY, c0,
				x1 - inX, y1 - inY, c1,
				x1 - outX, y1 - outY, t1
			);
			batch.quad(
				x0 - inX, y0 - inY, c0,
				x0 + inX, y0 + inY, c0,
				x1 + inX, y1 + inY, c1,
				x1 - inX, y1 - inY, c1
			);
			batch.quad(
				x0 + inX, y0 + inY, c0,
				x0 + outX, y0 + outY, t0,
				x1 + outX, y1 + outY, t1,
				x1 + inX, y1 + inY, c1
			);
		}
	}

	public static int lerpColor(int colorA, int colorB, float t) {
		float clamped = Math.max(0.0F, Math.min(1.0F, t));
		int aA = (colorA >>> 24) & 0xFF;
		int rA = (colorA >>> 16) & 0xFF;
		int gA = (colorA >>> 8) & 0xFF;
		int bA = colorA & 0xFF;

		int aB = (colorB >>> 24) & 0xFF;
		int rB = (colorB >>> 16) & 0xFF;
		int gB = (colorB >>> 8) & 0xFF;
		int bB = colorB & 0xFF;

		int a = Math.round(aA + (aB - aA) * clamped);
		int r = Math.round(rA + (rB - rA) * clamped);
		int g = Math.round(gA + (gB - gA) * clamped);
		int b = Math.round(bA + (bB - bA) * clamped);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	public static int withAlpha(int rgbOrArgb, int alpha) {
		int a = Math.max(0, Math.min(255, alpha));
		return (a << 24) | (rgbOrArgb & 0x00FFFFFF);
	}

	/**
	 * Renders the minimalist Magnetic logo: a dark event-horizon core with a crisp ring, threaded by a
	 * tilted orbit whose back half sits behind the ring and front half crosses over it.
	 */
	/** Stroked elliptical arc (screen angles in degrees, 0° = +x, 90° = down) for the logo mark. */
	private static void logoArc(QuadBatch batch, float cx, float cy, float rx, float ry, float fromDeg, float toDeg,
								float halfWidth, float aa, int color, int segs) {
		float[] xs = new float[segs];
		float[] ys = new float[segs];
		int[] cols = new int[segs];
		for (int i = 0; i < segs; i++) {
			double th = Math.toRadians(fromDeg + (toDeg - fromDeg) * i / (segs - 1));
			xs[i] = cx + (float) Math.cos(th) * rx;
			ys[i] = cy + (float) Math.sin(th) * ry;
			cols[i] = color;
		}
		addRibbon(batch, xs, ys, cols, segs, halfWidth, aa);
	}

	public static void drawBlackHoleLogo(GuiGraphicsExtractor graphics, float cx, float cy, float radius, int accentColor, float alpha) {
		if (radius <= 1.0F || alpha <= 0.01F) {
			return;
		}
		BlackHoleCache hit = null;
		for (BlackHoleCache entry : BLACK_HOLE_CACHE) {
			if (entry != null && entry.accentColor == accentColor
				&& Math.abs(entry.cx - cx) < 0.01F && Math.abs(entry.cy - cy) < 0.01F
				&& Math.abs(entry.radius - radius) < 0.01F && Math.abs(entry.alpha - alpha) < 0.005F) {
				hit = entry;
				break;
			}
		}
		if (hit != null) {
			Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
			ScreenRectangle bounds = new ScreenRectangle(
				(int) Math.floor(hit.minX) - 1,
				(int) Math.floor(hit.minY) - 1,
				Math.max(1, (int) Math.ceil(hit.maxX - hit.minX) + 2),
				Math.max(1, (int) Math.ceil(hit.maxY - hit.minY) + 2)
			).transformMaxBounds(poseSnapshot);
			((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
				new QuadBatchRenderState(poseSnapshot, hit.coords, hit.colors, hit.quadCount, bounds, currentScissor())
			);
			return;
		}

		QuadBatch batch = new QuadBatch(260);
		// Magnetic black-hole mark (same 128-unit geometry as launcher magnetic-logo.svg / app icons):
		// edge-on accretion disk, lensed light arcs above & below, photon ring and the event horizon.
		float u = radius * 0.0205F; // 1 logo unit; full mark is ~124 units wide (≈ 2.5 × radius)
		int ink = multiplyAlpha(lerpColor(0xFFF4F4F5, accentColor, 0.18F), alpha);
		int coreCol = multiplyAlpha(0xFF050507, alpha);
		float aa = Math.max(0.45F, u * 0.9F);

		// Faint aura keeps the dark core legible on any background
		addDisc(batch, cx, cy, 52.0F * u, multiplyAlpha(accentColor, alpha * 0.13F), 0x00000000, 32);
		// Back half of the disk (behind the hole)
		logoArc(batch, cx, cy, 60.0F * u, 5.5F * u, 180.0F, 360.0F, 2.0F * u, aa, multiplyAlpha(ink, 0.45F), 28);
		// Lensed light: bright arc over the top, thinner dimmer arc underneath
		logoArc(batch, cx, cy, 41.0F * u, 41.0F * u, 194.0F, 346.0F, 3.5F * u, aa, ink, 30);
		logoArc(batch, cx, cy, 38.5F * u, 38.5F * u, 24.0F, 156.0F, 1.5F * u, aa, multiplyAlpha(ink, 0.7F), 26);
		// Photon ring + event horizon
		int inkClear = ink & 0x00FFFFFF;
		addEllipseRing(batch, cx, cy, 30.0F * u, 33.0F * u, 1.0F, 1.0F, 0.0F, ink, ink, 40);
		addEllipseRing(batch, cx, cy, 33.0F * u, 33.0F * u + aa, 1.0F, 1.0F, 0.0F, ink, inkClear, 40);
		addDisc(batch, cx, cy, 30.0F * u, coreCol, coreCol, 40);
		// Front half of the disk: dark knockout where it crosses the ring, then the bright arc
		logoArc(batch, cx, cy, 60.0F * u, 5.5F * u, 33.0F, 147.0F, 5.0F * u, aa * 0.5F, coreCol, 18);
		logoArc(batch, cx, cy, 60.0F * u, 5.5F * u, 0.0F, 180.0F, 2.0F * u, aa, ink, 28);

		BlackHoleCache cached = new BlackHoleCache();
		cached.cx = cx;
		cached.cy = cy;
		cached.radius = radius;
		cached.accentColor = accentColor;
		cached.alpha = alpha;
		cached.quadCount = batch.quadCount;
		cached.coords = Arrays.copyOf(batch.coords, batch.quadCount * 8);
		cached.colors = Arrays.copyOf(batch.colors, batch.quadCount * 4);
		cached.minX = batch.minX;
		cached.minY = batch.minY;
		cached.maxX = batch.maxX;
		cached.maxY = batch.maxY;
		BLACK_HOLE_CACHE[blackHoleCacheCursor] = cached;
		blackHoleCacheCursor = (blackHoleCacheCursor + 1) % BLACK_HOLE_CACHE.length;

		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(cached.minX) - 1,
			(int) Math.floor(cached.minY) - 1,
			Math.max(1, (int) Math.ceil(cached.maxX - cached.minX) + 2),
			Math.max(1, (int) Math.ceil(cached.maxY - cached.minY) + 2)
		).transformMaxBounds(poseSnapshot);
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new QuadBatchRenderState(poseSnapshot, cached.coords, cached.colors, cached.quadCount, bounds, currentScissor())
		);
	}

	/**
	 * Quad batch for untextured vector effects (black hole, waves, particles, logo).
	 */
	public static final class QuadBatch {
		private float[] coords;
		private int[] colors;
		private int quadCount;
		private float minX = Float.POSITIVE_INFINITY;
		private float minY = Float.POSITIVE_INFINITY;
		private float maxX = Float.NEGATIVE_INFINITY;
		private float maxY = Float.NEGATIVE_INFINITY;

		public QuadBatch(int initialQuadCapacity) {
			int cap = Math.max(16, initialQuadCapacity);
			this.coords = new float[cap * 8];
			this.colors = new int[cap * 4];
		}

		public void rect(float x0, float y0, float x1, float y1, int color) {
			quad(x0, y0, color, x0, y1, color, x1, y1, color, x1, y0, color);
		}

		public void triangle(float x0, float y0, int c0, float x1, float y1, int c1, float x2, float y2, int c2) {
			quad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x2, y2, c2);
		}

		public void quad(float x0, float y0, int c0, float x1, float y1, int c1,
						 float x2, float y2, int c2, float x3, float y3, int c3) {
			ensureCapacity(this.quadCount + 1);
			int ci = this.quadCount * 8;
			this.coords[ci] = x0;
			this.coords[ci + 1] = y0;
			this.coords[ci + 2] = x1;
			this.coords[ci + 3] = y1;
			this.coords[ci + 4] = x2;
			this.coords[ci + 5] = y2;
			this.coords[ci + 6] = x3;
			this.coords[ci + 7] = y3;

			int li = this.quadCount * 4;
			this.colors[li] = c0;
			this.colors[li + 1] = c1;
			this.colors[li + 2] = c2;
			this.colors[li + 3] = c3;
			this.quadCount++;

			updateBounds(x0, y0);
			updateBounds(x1, y1);
			updateBounds(x2, y2);
			updateBounds(x3, y3);
		}

		private void updateBounds(float x, float y) {
			if (x < this.minX) this.minX = x;
			if (y < this.minY) this.minY = y;
			if (x > this.maxX) this.maxX = x;
			if (y > this.maxY) this.maxY = y;
		}

		private void ensureCapacity(int needed) {
			int cap = this.colors.length / 4;
			if (needed <= cap) {
				return;
			}
			int newCap = Math.max(needed, cap * 2);
			this.coords = Arrays.copyOf(this.coords, newCap * 8);
			this.colors = Arrays.copyOf(this.colors, newCap * 4);
		}

		public void submit(GuiGraphicsExtractor graphics) {
			if (this.quadCount == 0) {
				return;
			}
			Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
			int bx = (int) Math.floor(this.minX) - 1;
			int by = (int) Math.floor(this.minY) - 1;
			int bw = (int) Math.ceil(this.maxX - this.minX) + 2;
			int bh = (int) Math.ceil(this.maxY - this.minY) + 2;
			ScreenRectangle bounds = new ScreenRectangle(bx, by, Math.max(1, bw), Math.max(1, bh))
				.transformMaxBounds(poseSnapshot);

			float[] finalCoords = (this.quadCount * 8 == this.coords.length)
				? this.coords
				: Arrays.copyOf(this.coords, this.quadCount * 8);
			int[] finalColors = (this.quadCount * 4 == this.colors.length)
				? this.colors
				: Arrays.copyOf(this.colors, this.quadCount * 4);

			((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
				new QuadBatchRenderState(poseSnapshot, finalCoords, finalColors, this.quadCount, bounds, currentScissor())
			);
		}
	}

	private record QuadBatchRenderState(
		Matrix3x2fc pose,
		float[] coords,
		int[] colors,
		int quadCount,
		ScreenRectangle bounds,
		ScreenRectangle scissorArea
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer consumer) {
			for (int i = 0; i < this.quadCount; i++) {
				int ci = i * 8;
				int li = i * 4;
				consumer.addVertexWith2DPose(this.pose, this.coords[ci], this.coords[ci + 1]).setColor(this.colors[li]);
				consumer.addVertexWith2DPose(this.pose, this.coords[ci + 2], this.coords[ci + 3]).setColor(this.colors[li + 1]);
				consumer.addVertexWith2DPose(this.pose, this.coords[ci + 4], this.coords[ci + 5]).setColor(this.colors[li + 2]);
				consumer.addVertexWith2DPose(this.pose, this.coords[ci + 6], this.coords[ci + 7]).setColor(this.colors[li + 3]);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI;
		}

		@Override
		public TextureSetup textureSetup() {
			return TextureSetup.noTexture();
		}
	}

	private record TexturedNineSliceRenderState(
		Matrix3x2fc pose,
		TextureSetup textureSetup,
		float[] coords,
		float[] uvs,
		int quadCount,
		int color,
		ScreenRectangle bounds,
		ScreenRectangle scissorArea
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer consumer) {
			for (int i = 0; i < this.quadCount; i++) {
				int ci = i * 8;
				consumer.addVertexWith2DPose(this.pose, this.coords[ci], this.coords[ci + 1])
					.setUv(this.uvs[ci], this.uvs[ci + 1]).setColor(this.color);
				consumer.addVertexWith2DPose(this.pose, this.coords[ci + 2], this.coords[ci + 3])
					.setUv(this.uvs[ci + 2], this.uvs[ci + 3]).setColor(this.color);
				consumer.addVertexWith2DPose(this.pose, this.coords[ci + 4], this.coords[ci + 5])
					.setUv(this.uvs[ci + 4], this.uvs[ci + 5]).setColor(this.color);
				consumer.addVertexWith2DPose(this.pose, this.coords[ci + 6], this.coords[ci + 7])
					.setUv(this.uvs[ci + 6], this.uvs[ci + 7]).setColor(this.color);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI_TEXTURED;
		}
	}

	private record WarpedGlassRenderState(
		Matrix3x2fc pose,
		TextureSetup textureSetup,
		float[] coords,
		float[] locals,
		int vertexCount,
		int halfW16,
		int halfH16,
		int radius16,
		int borderAlpha,
		int glassTint,
		ScreenRectangle bounds,
		ScreenRectangle scissorArea
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer consumer) {
			for (int v = 0; v < this.vertexCount; v++) {
				int ci = v * 2;
				consumer.addVertexWith2DPose(this.pose, this.coords[ci], this.coords[ci + 1])
					.setUv(this.locals[ci], this.locals[ci + 1])
					.setColor(this.glassTint)
					.setUv1(this.halfW16, this.halfH16)
					.setUv2(this.radius16, this.borderAlpha);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return getRoundedGlassPipeline();
		}
	}

	private record RoundedGlassRenderState(
		Matrix3x2fc pose,
		TextureSetup textureSetup,
		float[] coords,
		int halfW16,
		int halfH16,
		int radius16,
		int borderAlpha,
		int glassTint,
		ScreenRectangle bounds,
		ScreenRectangle scissorArea
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer consumer) {
			for (int v = 0; v < 4; v++) {
				int ci = v * 2;
				consumer.addVertexWith2DPose(this.pose, this.coords[ci], this.coords[ci + 1])
					.setUv(GLASS_CORNER_U[v], GLASS_CORNER_V[v])
					.setColor(this.glassTint)
					.setUv1(this.halfW16, this.halfH16)
					.setUv2(this.radius16, this.borderAlpha);
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return getRoundedGlassPipeline();
		}
	}
}
