package com.example.client.render;

import com.example.client.mixin.GuiGraphicsExtractorAccessor;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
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

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Vector-baked smooth font renderer using java.awt.Font with anti-aliasing
 * and fractional metrics, supporting ASCII and full Polish diacritics.
 */
public final class SmoothFontRenderer {
	private static final int ATLAS_WIDTH = 2048;
	private static final int ATLAS_HEIGHT = 1024;
	private static final float BASE_FONT_SIZE = 48.0F;
	private static final int GLYPH_PADDING = 8;

	private static final String EXTRA_CHARS = "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ•—–…€°§←→↑↓<>✓✕★";

	private static SmoothFontRenderer regularInstance;
	private static SmoothFontRenderer boldInstance;

	private static final int TEXT_CACHE_SIZE = 256;

	private record CachedText(String sanitized, float baseWidth) {
	}

	private final Map<Character, Glyph> glyphs = new HashMap<>();
	private final Map<String, CachedText> textCache = new LinkedHashMap<>(TEXT_CACHE_SIZE, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, CachedText> eldest) {
			return size() > TEXT_CACHE_SIZE;
		}
	};
	private final StringBuilder sanitizeScratch = new StringBuilder(64);
	private final DynamicTexture atlasTexture;
	private final float baseLineHeight;
	private final float ascent;

	private SmoothFontRenderer(int fontStyle, String textureName) {
		Font awtFont = resolveSystemFont(fontStyle, BASE_FONT_SIZE);
		BufferedImage atlasImage = new BufferedImage(ATLAS_WIDTH, ATLAS_HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2d = atlasImage.createGraphics();
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g2d.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g2d.setFont(awtFont);
		g2d.setColor(Color.WHITE);

		FontMetrics metrics = g2d.getFontMetrics();
		this.ascent = metrics.getAscent();
		this.baseLineHeight = metrics.getHeight();

		StringBuilder chars = new StringBuilder();
		for (char c = 32; c <= 126; c++) {
			chars.append(c);
		}
		chars.append(EXTRA_CHARS);

		int curX = GLYPH_PADDING;
		int curY = GLYPH_PADDING;
		int rowHeight = (int) Math.ceil(this.baseLineHeight) + GLYPH_PADDING * 2;

		for (int i = 0; i < chars.length(); i++) {
			char ch = chars.charAt(i);
			if (this.glyphs.containsKey(ch)) {
				continue;
			}
			int advance = Math.max(1, metrics.charWidth(ch));
			int cellW = advance + GLYPH_PADDING * 2;

			if (curX + cellW >= ATLAS_WIDTH) {
				curX = GLYPH_PADDING;
				curY += rowHeight;
			}
			if (curY + rowHeight >= ATLAS_HEIGHT) {
				break;
			}

			if (ch != ' ') {
				g2d.drawString(String.valueOf(ch), curX + GLYPH_PADDING, curY + metrics.getAscent());
			}

			float u0 = (float) (curX + GLYPH_PADDING - 1) / ATLAS_WIDTH;
			float v0 = (float) curY / ATLAS_HEIGHT;
			float u1 = (float) (curX + GLYPH_PADDING + advance + 1) / ATLAS_WIDTH;
			float v1 = (float) (curY + this.baseLineHeight) / ATLAS_HEIGHT;

			this.glyphs.put(ch, new Glyph(u0, v0, u1, v1, advance + 2.0F, this.baseLineHeight, advance));
			curX += cellW;
		}
		g2d.dispose();

		NativeImage nativeImage = new NativeImage(ATLAS_WIDTH, ATLAS_HEIGHT, false);
		for (int y = 0; y < ATLAS_HEIGHT; y++) {
			for (int x = 0; x < ATLAS_WIDTH; x++) {
				nativeImage.setPixel(x, y, atlasImage.getRGB(x, y));
			}
		}

		this.atlasTexture = new DynamicTexture(() -> textureName, nativeImage);
		Identifier texId = Identifier.fromNamespaceAndPath("modid", "textures/font/" + textureName + ".png");
		Minecraft.getInstance().getTextureManager().register(texId, this.atlasTexture);
	}

	/**
	 * Pre-generates font atlases on the render thread before GUI rendering starts
	 * to avoid mid-frame DynamicTexture registration races with ImmediatelyFast.
	 */
	public static void warmup() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.isSameThread()) {
			regular();
			bold();
		}
	}

	public static synchronized SmoothFontRenderer regular() {
		if (regularInstance == null) {
			regularInstance = new SmoothFontRenderer(Font.PLAIN, "magnetic_smooth_regular");
		}
		return regularInstance;
	}

	public static synchronized SmoothFontRenderer bold() {
		if (boldInstance == null) {
			boldInstance = new SmoothFontRenderer(Font.BOLD, "magnetic_smooth_bold");
		}
		return boldInstance;
	}

	private static Font resolveSystemFont(int style, float size) {
		String[] preferred = {"Inter", "Segoe UI", "Noto Sans", "Ubuntu", "Roboto", "DejaVu Sans"};
		try {
			String[] available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
			for (String candidate : preferred) {
				for (String family : available) {
					if (family.equalsIgnoreCase(candidate)) {
						return new Font(family, style, Math.round(size)).deriveFont(size);
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return new Font(Font.SANS_SERIF, style, Math.round(size)).deriveFont(size);
	}

	private CachedText resolveCached(String raw) {
		if (raw == null || raw.isEmpty()) {
			return new CachedText("", 0.0F);
		}
		CachedText cached = this.textCache.get(raw);
		if (cached != null) {
			return cached;
		}
		StringBuilder sb = this.sanitizeScratch;
		sb.setLength(0);
		int len = raw.length();
		float baseW = 0.0F;
		boolean prevSpace = false;
		for (int i = 0; i < len; i++) {
			char ch = raw.charAt(i);
			if (ch == '§') {
				if (i + 1 < len) {
					i++;
				}
				continue;
			}
			if (Character.isSurrogate(ch) || ch == '\uFE0F' || ch == '\uFE0E' || ch == '\u200B' || ch == '\u200D') {
				continue;
			}
			if (ch == '–' || ch == '—' || ch == '−') {
				ch = '-';
			} else if (ch == '’' || ch == '‘') {
				ch = '\'';
			} else if (ch == '“' || ch == '”') {
				ch = '"';
			} else if (ch == '×') {
				ch = 'x';
			} else if (ch == '…') {
				Glyph dotG = this.glyphs.get('.');
				for (int d = 0; d < 3; d++) {
					if (dotG != null) {
						sb.append('.');
						baseW += dotG.advance;
					}
				}
				prevSpace = false;
				continue;
			}
			if (ch == ' ') {
				if (prevSpace) {
					continue;
				}
				prevSpace = true;
			} else {
				prevSpace = false;
			}
			Glyph g = this.glyphs.get(ch);
			if (g != null) {
				sb.append(ch);
				baseW += g.advance;
			}
		}
		String sanitized = sb.toString();
		CachedText entry = new CachedText(sanitized, baseW);
		this.textCache.put(raw, entry);
		return entry;
	}

	public String sanitize(String raw) {
		return resolveCached(raw).sanitized();
	}

	public float getWidth(String text, float fontSize) {
		CachedText entry = resolveCached(text);
		if (entry.baseWidth() <= 0.0F) {
			return 0.0F;
		}
		return entry.baseWidth() * (fontSize / BASE_FONT_SIZE);
	}

	public float getLineHeight(float fontSize) {
		return this.baseLineHeight * (fontSize / BASE_FONT_SIZE);
	}

	public void drawString(GuiGraphicsExtractor graphics, String rawText, float x, float y, float fontSize, int color) {
		String text = resolveCached(rawText).sanitized();
		if (text.isEmpty() || (color >>> 24) == 0) {
			return;
		}
		float scale = fontSize / BASE_FONT_SIZE;
		float cursorX = x;

		float[] coords = new float[text.length() * 8];
		float[] uvs = new float[text.length() * 8];
		int quadCount = 0;

		float minX = x;
		float minY = y;
		float maxX = x;
		float maxY = y + this.baseLineHeight * scale;

		for (int i = 0; i < text.length(); i++) {
			char ch = text.charAt(i);
			Glyph g = this.glyphs.getOrDefault(ch, this.glyphs.get('?'));
			if (g == null) {
				continue;
			}
			if (ch != ' ') {
				float gx0 = cursorX - 1.0F * scale;
				float gy0 = y;
				float gx1 = gx0 + g.width * scale;
				float gy1 = gy0 + g.height * scale;

				int ci = quadCount * 8;
				coords[ci] = gx0;
				coords[ci + 1] = gy0;
				coords[ci + 2] = gx0;
				coords[ci + 3] = gy1;
				coords[ci + 4] = gx1;
				coords[ci + 5] = gy1;
				coords[ci + 6] = gx1;
				coords[ci + 7] = gy0;

				uvs[ci] = g.u0;
				uvs[ci + 1] = g.v0;
				uvs[ci + 2] = g.u0;
				uvs[ci + 3] = g.v1;
				uvs[ci + 4] = g.u1;
				uvs[ci + 5] = g.v1;
				uvs[ci + 6] = g.u1;
				uvs[ci + 7] = g.v0;
				quadCount++;

				if (gx1 > maxX) {
					maxX = gx1;
				}
			}
			cursorX += g.advance * scale;
		}

		if (quadCount == 0) {
			return;
		}

		Matrix3x2f poseSnapshot = new Matrix3x2f(graphics.pose());
		ScreenRectangle bounds = new ScreenRectangle(
			(int) Math.floor(minX) - 1,
			(int) Math.floor(minY) - 1,
			Math.max(1, (int) Math.ceil(maxX - minX) + 2),
			Math.max(1, (int) Math.ceil(maxY - minY) + 2)
		).transformMaxBounds(poseSnapshot);

		TextureSetup texSetup = TextureSetup.singleTexture(
			this.atlasTexture.getTextureView(),
			RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
		);
		((GuiGraphicsExtractorAccessor) graphics).magnetic$getGuiRenderState().addGuiElement(
			new GlyphBatchRenderState(
				poseSnapshot,
				texSetup,
				Arrays.copyOf(coords, quadCount * 8),
				Arrays.copyOf(uvs, quadCount * 8),
				quadCount,
				color,
				bounds,
				Render2D.currentScissor()
			)
		);
	}

	public void drawCenteredString(GuiGraphicsExtractor graphics, String text, float centerX, float y, float fontSize, int color) {
		float w = getWidth(text, fontSize);
		drawString(graphics, text, centerX - w * 0.5F, y, fontSize, color);
	}

	private record Glyph(float u0, float v0, float u1, float v1, float width, float height, float advance) {
	}

	private record GlyphBatchRenderState(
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
}
