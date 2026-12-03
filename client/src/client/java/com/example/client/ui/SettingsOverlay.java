package com.example.client.ui;

import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.util.ArrayList;
import java.util.List;

/**
 * Comprehensive Settings overlay bound directly to Minecraft 26.3 Options
 * with smooth sliders, ON/OFF toggles, custom scrollbar, and category-to-tab morphing.
 */
public class SettingsOverlay implements OverlayView {
	private static final float OPTION_ROW_H = 54.0F;
	private static final float OPTION_GAP = 8.0F;

	private enum Category {
		GENERAL("GENERAL", "OGÓLNE"),
		GRAPHICS("GRAPHICS", "GRAFIKA"),
		CONTROLS("CONTROLS", "STEROWANIE"),
		SOUND("SOUND", "DŹWIĘK"),
		MISC("MISC", "INNE");

		final String enLabel;
		final String plLabel;
		Category(String enLabel, String plLabel) {
			this.enLabel = enLabel;
			this.plLabel = plLabel;
		}
		String label() {
			return MagneticI18n.tr(this.enLabel, this.plLabel);
		}
	}

	private MagneticTitleScreen parent;
	private Category activeCategory = Category.GENERAL;
	private Category outgoingCategory = null;
	private float categoryAnimProgress = 1.0F;

	private float scrollOffset = 0.0F;
	private float targetScroll = 0.0F;
	private float maxScroll = 0.0F;
	private boolean draggingScrollbar = false;
	private SettingItem draggingSlider = null;
	private float listX, listY, listW, listH;

	private final List<MagneticButton> categoryButtons = new ArrayList<>();
	private MagneticButton vanillaBtn;

	@Override
	public void onOpen(MagneticTitleScreen parent) {
		this.parent = parent;
		this.activeCategory = Category.GENERAL;
		this.outgoingCategory = null;
		this.categoryAnimProgress = 1.0F;
		this.scrollOffset = 0.0F;
		this.targetScroll = 0.0F;
		this.draggingSlider = null;

		this.categoryButtons.clear();
		for (Category cat : Category.values()) {
			MagneticButton btn = new MagneticButton(0, 0, 120, 42, cat.label(), 8.0F, 13.5F, () -> switchCategory(cat));
			btn.setActive(cat == this.activeCategory);
			this.categoryButtons.add(btn);
		}

		Minecraft mc = Minecraft.getInstance();
		this.vanillaBtn = new MagneticButton(0, 0, 120, 42, "VANILLA", 8.0F, 13.5F,
			() -> com.example.client.compat.McCompat.setScreen(mc, com.example.client.compat.McCompat.createOptionsScreen(this.parent, mc)));
	}

	private void switchCategory(Category next) {
		if (next == this.activeCategory) {
			return;
		}
		this.outgoingCategory = this.activeCategory;
		this.activeCategory = next;
		this.categoryAnimProgress = 0.0F;
		this.scrollOffset = 0.0F;
		this.targetScroll = 0.0F;
		this.draggingSlider = null;

		for (int i = 0; i < Category.values().length; i++) {
			this.categoryButtons.get(i).setActive(Category.values()[i] == next);
		}
	}

	@Override
	public void render(GuiGraphicsExtractor graphics, float vMouseX, float vMouseY, float dtSeconds, float animStep,
					   float morphProgress, float centerX, float centerY, float centerW, float centerH, int accentColor) {
		float subT = Math.max(0.0F, Math.min(1.0F, (morphProgress - 0.55F) / 0.45F));

		// Bottom horizontal category bar (5 categories + VANILLA)
		int totalTabs = this.categoryButtons.size() + 1;
		float tabGap = 9.0F;
		float tabW = (centerW - tabGap * (totalTabs - 1)) / totalTabs;
		float tabH = 42.0F;
		float baseTabY = centerY + centerH + 14.0F;

		float btnStep = Render2D.dampFactor(22.0F, dtSeconds);
		for (int i = 0; i < this.categoryButtons.size(); i++) {
			float delay = i * 0.05F;
			float localT = Math.max(0.0F, Math.min(1.0F, (subT - delay) / Math.max(0.1F, 1.0F - delay)));
			float ease = Render2D.easeOutQuint(localT);
			MagneticButton btn = this.categoryButtons.get(i);
			btn.setAccentBorderColor(accentColor);
			btn.setAlpha(ease);
			btn.setBounds(centerX + i * (tabW + tabGap), baseTabY + (1.0F - ease) * 24.0F, tabW, tabH);
			btn.render(graphics, vMouseX, vMouseY, btnStep);
		}

		float vLocalT = Math.max(0.0F, Math.min(1.0F, (subT - 0.25F) / 0.75F));
		float vEase = Render2D.easeOutQuint(vLocalT);
		this.vanillaBtn.setAccentBorderColor(accentColor);
		this.vanillaBtn.setAlpha(vEase);
		this.vanillaBtn.setBounds(centerX + (totalTabs - 1) * (tabW + tabGap), baseTabY + (1.0F - vEase) * 24.0F, tabW, tabH);
		this.vanillaBtn.render(graphics, vMouseX, vMouseY, btnStep);

		// Advance category morph animation smoothly at monitor Hz (180ms)
		if (this.categoryAnimProgress < 1.0F) {
			this.categoryAnimProgress = Math.min(1.0F, this.categoryAnimProgress + dtSeconds / MotionEngine.DURATION_SEC);
		}
		float catEase = Render2D.easeOutExpo(this.categoryAnimProgress);

		// Outgoing category panel shrinking toward its category button on the bottom bar
		if (this.outgoingCategory != null && this.categoryAnimProgress < 0.99F) {
			MagneticButton oldBtn = this.categoryButtons.get(this.outgoingCategory.ordinal());
			float ox = Render2D.lerp(centerX, oldBtn.getX(), catEase);
			float oy = Render2D.lerp(centerY, oldBtn.getY(), catEase);
			float ow = Render2D.lerp(centerW, oldBtn.getWidth(), catEase);
			float oh = Render2D.lerp(centerH, oldBtn.getHeight(), catEase);
			float oldAlpha = (1.0F - catEase) * Math.min(1.0F, morphProgress * 1.4F);
			if (oldAlpha > 0.02F) {
				Render2D.drawRoundedBlurPanel(graphics, ox, oy, ow, oh, 12.0F,
					Render2D.multiplyAlpha(0x62121218, oldAlpha), Render2D.multiplyAlpha(0x2EFFFFFF, oldAlpha));
			}
		}

		// Incoming / active category panel launching from its category button to center
		float ix = centerX;
		float iy = centerY;
		float iw = centerW;
		float ih = centerH;
		float inAlpha = Math.min(1.0F, morphProgress * 1.4F);

		if (this.outgoingCategory != null && this.categoryAnimProgress < 1.0F) {
			MagneticButton newBtn = this.categoryButtons.get(this.activeCategory.ordinal());
			ix = Render2D.lerp(newBtn.getX(), centerX, catEase);
			iy = Render2D.lerp(newBtn.getY(), centerY, catEase);
			iw = Render2D.lerp(newBtn.getWidth(), centerW, catEase);
			ih = Render2D.lerp(newBtn.getHeight(), centerH, catEase);
			inAlpha *= catEase;
		}

		Render2D.drawRoundedBlurPanel(graphics, ix, iy, iw, ih, 12.0F,
			Render2D.multiplyAlpha(0x62121218, inAlpha), Render2D.multiplyAlpha(0x2EFFFFFF, inAlpha));

		if (morphProgress > 0.35F && inAlpha > 0.15F) {
			float contentAlpha = inAlpha * Math.min(1.0F, (morphProgress - 0.35F) / 0.45F);
			renderOptionsContent(graphics, vMouseX, vMouseY, dtSeconds, ix, iy, iw, ih, contentAlpha, accentColor);
		}
	}

	private void renderOptionsContent(GuiGraphicsExtractor graphics, float vMouseX, float vMouseY, float dtSeconds,
									  float px, float py, float pw, float ph, float alpha, int accentColor) {
		SmoothFontRenderer regular = SmoothFontRenderer.regular();
		SmoothFontRenderer bold = SmoothFontRenderer.bold();

		bold.drawString(graphics, MagneticI18n.tr("SETTINGS  •  ", "USTAWIENIA  •  ") + this.activeCategory.label(),
			px + 20.0F, py + 16.0F, 16.5F, Render2D.multiplyAlpha(0xFFF2F4FC, alpha));

		this.listX = px + 16.0F;
		this.listY = py + 48.0F;
		this.listW = pw - 32.0F;
		this.listH = ph - 62.0F;

		List<SettingItem> items = buildItemsForCategory(this.activeCategory);
		float contentH = items.size() * (OPTION_ROW_H + OPTION_GAP) - (items.isEmpty() ? 0.0F : OPTION_GAP);
		this.maxScroll = Math.max(0.0F, contentH - this.listH);
		this.targetScroll = Math.max(0.0F, Math.min(this.maxScroll, this.targetScroll));
		this.scrollOffset += (this.targetScroll - this.scrollOffset) * Render2D.dampFactor(16.0F, dtSeconds);

		Render2D.pushScissor(graphics, this.listX, this.listY, this.listW, this.listH);
		float curY = this.listY - this.scrollOffset;
		float itemW = this.maxScroll > 0.5F ? this.listW - 14.0F : this.listW;

		for (SettingItem item : items) {
			if (curY + OPTION_ROW_H >= this.listY && curY <= this.listY + this.listH) {
				boolean hovered = vMouseX >= this.listX && vMouseX < this.listX + itemW
					&& vMouseY >= Math.max(this.listY, curY) && vMouseY < Math.min(this.listY + this.listH, curY + OPTION_ROW_H);

				Render2D.drawRoundedPanel(graphics, this.listX, curY, itemW, OPTION_ROW_H, 9.0F,
					Render2D.multiplyAlpha(hovered ? 0x62181A22 : 0x4C101016, alpha),
					Render2D.multiplyAlpha(hovered ? 0x33FFFFFF : 0x1EFFFFFF, alpha));
				regular.drawString(graphics, item.label, this.listX + 16.0F,
					curY + (OPTION_ROW_H - regular.getLineHeight(14.5F)) * 0.5F,
					14.5F, Render2D.multiplyAlpha(0xFFE4E6F0, alpha));

				if (item.isAction) {
					float btnW = 140.0F;
					float btnH = 30.0F;
					float bx = this.listX + itemW - btnW - 14.0F;
					float by = curY + (OPTION_ROW_H - btnH) * 0.5F;
					Render2D.drawRoundedPanel(graphics, bx, by, btnW, btnH, 7.0F,
						Render2D.multiplyAlpha(hovered ? 0x88242838 : 0x66181A24, alpha),
						Render2D.multiplyAlpha(accentColor, alpha));
					SmoothFontRenderer.bold().drawCenteredString(graphics, MagneticI18n.tr("OPEN", "OTWÓRZ"), bx + btnW * 0.5F,
						by + (btnH - SmoothFontRenderer.bold().getLineHeight(12.5F)) * 0.5F,
						12.5F, Render2D.multiplyAlpha(0xFFF2F4FC, alpha));
				} else if (item.isToggle) {
					boolean on = item.getBool();
					float sw = 54.0F;
					float sh = 26.0F;
					float sx = this.listX + itemW - sw - 16.0F;
					float sy = curY + (OPTION_ROW_H - sh) * 0.5F;
					int trackCol = on ? Render2D.multiplyAlpha(accentColor, alpha) : Render2D.multiplyAlpha(0x44FFFFFF, alpha);
					Render2D.drawRoundedPanel(graphics, sx, sy, sw, sh, 13.0F, trackCol, Render2D.multiplyAlpha(0x33FFFFFF, alpha));
					float knobX = on ? sx + sw - 22.0F : sx + 4.0F;
					Render2D.drawRoundedRect(graphics, knobX, sy + 4.0F, 18.0F, 18.0F, 9.0F, Render2D.multiplyAlpha(0xFFFFFFFF, alpha));
				} else {
					float norm = item.getNormalized();
					float sliderW = 200.0F;
					float sliderX = this.listX + itemW - sliderW - 18.0F;
					float sliderY = curY + OPTION_ROW_H * 0.5F - 3.0F;

					String valText = item.formatValue();
					regular.drawString(graphics, valText, sliderX - regular.getWidth(valText, 13.5F) - 14.0F,
						curY + (OPTION_ROW_H - regular.getLineHeight(13.5F)) * 0.5F,
						13.5F, Render2D.multiplyAlpha(0xFFA0A4B8, alpha));

					Render2D.drawRoundedRect(graphics, sliderX, sliderY, sliderW, 6.0F, 3.0F,
						Render2D.multiplyAlpha(0x33FFFFFF, alpha));
					Render2D.drawRoundedRect(graphics, sliderX, sliderY, Math.max(6.0F, sliderW * norm), 6.0F, 3.0F,
						Render2D.multiplyAlpha(accentColor, alpha));
					float thumbX = sliderX + sliderW * norm - 7.0F;
					Render2D.drawRoundedRect(graphics, thumbX, sliderY - 4.0F, 14.0F, 14.0F, 7.0F,
						Render2D.multiplyAlpha(0xFFFFFFFF, alpha));
				}
			}
			curY += OPTION_ROW_H + OPTION_GAP;
		}
		Render2D.popScissor(graphics);

		if (this.maxScroll > 0.5F) {
			Render2D.drawRoundedRect(graphics, this.listX + this.listW - 6.0F, this.listY, 5.0F, this.listH, 2.5F,
				Render2D.multiplyAlpha(0x33FFFFFF, alpha));
			float thumbH = Math.max(28.0F, this.listH * (this.listH / Math.max(this.listH, contentH)));
			float thumbY = this.listY + (this.listH - thumbH) * (this.scrollOffset / this.maxScroll);
			Render2D.drawRoundedRect(graphics, this.listX + this.listW - 6.0F, thumbY, 5.0F, thumbH, 2.5F,
				Render2D.multiplyAlpha(accentColor, alpha));
		}
	}

	private List<SettingItem> buildItemsForCategory(Category cat) {
		Options opts = Minecraft.getInstance().options;
		List<SettingItem> list = new ArrayList<>();
		switch (cat) {
			case GENERAL -> {
				list.add(SettingItem.intSlider(MagneticI18n.tr("Field of View (FOV)", "Pole widzenia (FOV)"), opts.fov(), 30, 110, v -> v + "°"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("FOV Effects Scale", "Skala efektów FOV"), opts.fovEffectScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Distortion Effects", "Skala efektów ekranu"), opts.screenEffectScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Darkness Pulsing", "Skala ciemności"), opts.darknessEffectScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Glint Speed", "Prędkość połysku (Glint)"), opts.glintSpeed(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Glint Strength", "Siła połysku (Glint)"), opts.glintStrength(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Damage Tilt", "Przechylenie obrażeń"), opts.damageTiltStrength(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.toggle(MagneticI18n.tr("View Bobbing", "Kołysanie kamery (View Bobbing)"), opts.bobView()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Autosave Indicator", "Wskaźnik autozapisu"), opts.showAutosaveIndicator()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Hide Splash Texts", "Ukryj teksty splash"), opts.hideSplashTexts()));
			}
			case GRAPHICS -> {
				if (FabricLoader.getInstance().isModLoaded("sodium")) {
					list.add(SettingItem.action(MagneticI18n.tr("SODIUM VIDEO SETTINGS", "USTAWIENIA SODIUM (WIDEO)"), () -> {
						Minecraft mc = Minecraft.getInstance();
						com.example.client.compat.McCompat.setScreen(mc, new VideoSettingsScreen(this.parent, mc, mc.options));
					}));
				}
				if (FabricLoader.getInstance().isModLoaded("iris")) {
					list.add(SettingItem.action(MagneticI18n.tr("SHADER PACKS (IRIS)", "USTAWIENIA SHADERÓW (IRIS)"), this::openIrisShaderScreen));
				}
				list.add(SettingItem.intSlider(MagneticI18n.tr("Max Framerate", "Limit FPS"), opts.framerateLimit(), 10, 260, v -> v >= 260 ? MagneticI18n.tr("Unlimited", "Bez limitu") : v + " FPS"));
				list.add(SettingItem.toggle(MagneticI18n.tr("Use VSync", "Synchronizacja pionowa (VSync)"), opts.enableVsync()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Fullscreen", "Pełny ekran (Fullscreen)"), opts.fullscreen()));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Render Distance", "Zasięg renderowania"), opts.renderDistance(), 2, 32, v -> v + " ch"));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Simulation Distance", "Zasięg symulacji"), opts.simulationDistance(), 5, 32, v -> v + " ch"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Entity Distance", "Dystans renderowania encji"), opts.entityDistanceScaling(), 0.5, 5.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Brightness (Gamma)", "Jasność (Gamma)"), opts.gamma(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.intSlider(MagneticI18n.tr("GUI Scale", "Skala GUI"), opts.guiScale(), 0, 4, v -> v == 0 ? "Auto" : v + "x"));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Menu Background Blur", "Rozmycie tła menu"), opts.menuBackgroundBlurriness(), 0, 10, v -> v == 0 ? MagneticI18n.tr("Off", "Wył.") : String.valueOf(v)));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Biome Blend", "Mieszanie biomów"), opts.biomeBlendRadius(), 0, 7, v -> (v * 2 + 1) + "x" + (v * 2 + 1)));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Mipmap Levels", "Poziomy Mipmap"), opts.mipmapLevels(), 0, 4, v -> v + "x"));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Cloud Distance", "Zasięg chmur"), opts.cloudRange(), 2, 128, v -> v + " ch"));
				list.add(SettingItem.toggle(MagneticI18n.tr("Entity Shadows", "Cienie encji"), opts.entityShadows()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Smooth Lighting (AO)", "Gładkie oświetlenie (AO)"), opts.ambientOcclusion()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Vignette", "Winieta"), opts.vignette()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Cutout Leaves", "Przezroczyste liście (Cutout)"), opts.cutoutLeaves()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Improved Transparency", "Ulepszona przezroczystość"), opts.improvedTransparency()));
			}
			case CONTROLS -> {
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Mouse Sensitivity", "Czułość myszy"), opts.sensitivity(), 0.0, 1.0, v -> Math.round(v * 200) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Scroll Sensitivity", "Czułość kółka myszy"), opts.mouseWheelSensitivity(), 0.01, 10.0, v -> String.format("%.2fx", v)));
				list.add(SettingItem.toggle(MagneticI18n.tr("Invert Mouse Y", "Odwróć oś Y myszy"), opts.invertMouseY()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Invert Mouse X", "Odwróć oś X myszy"), opts.invertMouseX()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Discrete Scrolling", "Dyskretne przewijanie"), opts.discreteMouseScroll()));
				list.add(SettingItem.toggle("Auto-Jump", opts.autoJump()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Sneak (Toggle)", "Przełączanie skradania (Toggle Crouch)"), opts.toggleCrouch()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Sprint (Toggle)", "Przełączanie sprintu (Toggle Sprint)"), opts.toggleSprint()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Attack (Toggle)", "Przełączanie ataku (Toggle Attack)"), opts.toggleAttack()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Use Item (Toggle)", "Przełączanie użycia (Toggle Use)"), opts.toggleUse()));
				list.add(SettingItem.intSlider(MagneticI18n.tr("Sprint Window", "Okno podwójnego sprintu"), opts.sprintWindow(), 0, 10, v -> v + " t"));
			}
			case SOUND -> {
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Master Volume", "Głośność ogólna"), opts.getSoundSourceOptionInstance(SoundSource.MASTER), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Music", "Muzyka"), opts.getSoundSourceOptionInstance(SoundSource.MUSIC), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Jukebox / Note Blocks", "Płyty / Bloki dźwiękowe"), opts.getSoundSourceOptionInstance(SoundSource.RECORDS), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Weather", "Pogoda"), opts.getSoundSourceOptionInstance(SoundSource.WEATHER), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Blocks", "Bloki"), opts.getSoundSourceOptionInstance(SoundSource.BLOCKS), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Hostile Creatures", "Wrogie moby"), opts.getSoundSourceOptionInstance(SoundSource.HOSTILE), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Friendly Creatures", "Przyjazne moby"), opts.getSoundSourceOptionInstance(SoundSource.NEUTRAL), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Players", "Gracze"), opts.getSoundSourceOptionInstance(SoundSource.PLAYERS), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Ambient / Environment", "Otoczenie"), opts.getSoundSourceOptionInstance(SoundSource.AMBIENT), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Voice / Speech", "Głosy / UI"), opts.getSoundSourceOptionInstance(SoundSource.VOICE), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.toggle(MagneticI18n.tr("Show Subtitles", "Napisy (Subtitles)"), opts.showSubtitles()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Directional Audio (HRTF)", "Dźwięk kierunkowy (HRTF)"), opts.directionalAudio()));
			}
			case MISC -> {
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Chat Text Opacity", "Przezroczystość czatu"), opts.chatOpacity(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Chat Scale", "Skala czatu"), opts.chatScale(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Chat Width", "Szerokość czatu"), opts.chatWidth(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Line Spacing", "Odstęp linii czatu"), opts.chatLineSpacing(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.doubleSlider(MagneticI18n.tr("Text Background Opacity", "Tło tekstu"), opts.textBackgroundOpacity(), 0.0, 1.0, v -> Math.round(v * 100) + "%"));
				list.add(SettingItem.toggle(MagneticI18n.tr("Chat Colors", "Kolory na czacie"), opts.chatColors()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Web Links", "Linki na czacie"), opts.chatLinks()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Auto Command Suggestions", "Auto-podpowiedzi komend"), opts.autoSuggestions()));
				list.add(SettingItem.toggle(MagneticI18n.tr("High Contrast UI", "Wysoki kontrast UI"), opts.highContrast()));
				list.add(SettingItem.toggle(MagneticI18n.tr("High Contrast Block Outline", "Kontrastowy obrys bloku"), opts.highContrastBlockOutline()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Hide Lightning Flashes", "Ukryj błyski piorunów"), opts.hideLightningFlash()));
				list.add(SettingItem.toggle(MagneticI18n.tr("Reduced Debug Info (F3)", "Zredukowany ekran debug (F3)"), opts.reducedDebugInfo()));
			}
		}
		return list;
	}

	@Override
	public boolean mouseClicked(float vMouseX, float vMouseY, int button) {
		for (MagneticButton btn : this.categoryButtons) {
			if (btn.mouseClicked(vMouseX, vMouseY, button)) return true;
		}
		if (this.vanillaBtn.mouseClicked(vMouseX, vMouseY, button)) return true;

		if (button == 1 && vMouseX >= this.listX && vMouseX < this.listX + this.listW
			&& vMouseY >= this.listY && vMouseY < this.listY + this.listH) {
			if (this.maxScroll > 0.5F && vMouseX >= this.listX + this.listW - 12.0F) {
				this.draggingScrollbar = true;
				return true;
			}
			List<SettingItem> items = buildItemsForCategory(this.activeCategory);
			int idx = (int) ((vMouseY - this.listY + this.scrollOffset) / (OPTION_ROW_H + OPTION_GAP));
			if (idx >= 0 && idx < items.size()) {
				SettingItem item = items.get(idx);
				float itemW = this.maxScroll > 0.5F ? this.listW - 14.0F : this.listW;
				if (item.isAction) {
					Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
					item.runAction();
				} else if (item.isToggle) {
					item.toggle();
					Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
					Minecraft.getInstance().options.save();
				} else {
					float sliderW = 200.0F;
					float sliderX = this.listX + itemW - sliderW - 18.0F;
					if (vMouseX >= sliderX - 10.0F && vMouseX <= sliderX + sliderW + 10.0F) {
						this.draggingSlider = item;
						item.setFromNormalized((vMouseX - sliderX) / sliderW);
						Minecraft.getInstance().options.save();
					}
				}
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean mouseReleased(float vMouseX, float vMouseY, int button) {
		this.draggingScrollbar = false;
		if (this.draggingSlider != null) {
			Minecraft.getInstance().options.save();
			this.draggingSlider = null;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(float vMouseX, float vMouseY, int button, double dx, double dy) {
		if (this.draggingScrollbar && this.maxScroll > 0.5F) {
			float ratio = Math.max(0.0F, Math.min(1.0F, (vMouseY - this.listY) / Math.max(1.0F, this.listH)));
			this.targetScroll = ratio * this.maxScroll;
			this.scrollOffset = this.targetScroll;
			return true;
		}
		if (this.draggingSlider != null) {
			float itemW = this.maxScroll > 0.5F ? this.listW - 14.0F : this.listW;
			float sliderW = 200.0F;
			float sliderX = this.listX + itemW - sliderW - 18.0F;
			this.draggingSlider.setFromNormalized((vMouseX - sliderX) / sliderW);
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseScrolled(float vMouseX, float vMouseY, double horizontal, double vertical) {
		if (vMouseX >= this.listX && vMouseX < this.listX + this.listW
			&& vMouseY >= this.listY && vMouseY < this.listY + this.listH) {
			this.targetScroll = Math.max(0.0F, Math.min(this.maxScroll, this.targetScroll - (float) vertical * 44.0F));
			return true;
		}
		return false;
	}

	private void openIrisShaderScreen() {
		Minecraft mc = Minecraft.getInstance();
		try {
			Class<?> cls = Class.forName("net.irisshaders.iris.gui.screen.ShaderPackScreen");
			Screen screen = (Screen) cls.getConstructor(Screen.class).newInstance(this.parent);
			com.example.client.compat.McCompat.setScreen(mc, screen);
			return;
		} catch (Throwable ignored) {
		}
		com.example.client.compat.McCompat.setScreen(mc, new VideoSettingsScreen(this.parent, mc, mc.options));
	}

	private interface IntFormatter {
		String format(int value);
	}

	private interface DoubleFormatter {
		String format(double value);
	}

	private static final class SettingItem {
		final String label;
		final boolean isToggle;
		final boolean isAction;
		private final Runnable action;
		private final OptionInstance<Boolean> boolOpt;
		private final OptionInstance<Integer> intOpt;
		private final OptionInstance<Double> doubleOpt;
		private final double min, max;
		private final IntFormatter intFmt;
		private final DoubleFormatter doubleFmt;

		private SettingItem(String label, boolean isToggle, boolean isAction, Runnable action,
							OptionInstance<Boolean> boolOpt, OptionInstance<Integer> intOpt,
							OptionInstance<Double> doubleOpt, double min, double max,
							IntFormatter intFmt, DoubleFormatter doubleFmt) {
			this.label = label;
			this.isToggle = isToggle;
			this.isAction = isAction;
			this.action = action;
			this.boolOpt = boolOpt;
			this.intOpt = intOpt;
			this.doubleOpt = doubleOpt;
			this.min = min;
			this.max = max;
			this.intFmt = intFmt;
			this.doubleFmt = doubleFmt;
		}

		static SettingItem action(String label, Runnable action) {
			return new SettingItem(label, false, true, action, null, null, null, 0, 1, null, null);
		}

		static SettingItem toggle(String label, OptionInstance<Boolean> opt) {
			return new SettingItem(label, true, false, null, opt, null, null, 0, 1, null, null);
		}

		static SettingItem intSlider(String label, OptionInstance<Integer> opt, int min, int max, IntFormatter fmt) {
			return new SettingItem(label, false, false, null, null, opt, null, min, max, fmt, null);
		}

		static SettingItem doubleSlider(String label, OptionInstance<Double> opt, double min, double max, DoubleFormatter fmt) {
			return new SettingItem(label, false, false, null, null, null, opt, min, max, null, fmt);
		}

		void runAction() {
			if (this.action != null) {
				this.action.run();
			}
		}

		boolean getBool() {
			return this.boolOpt != null && Boolean.TRUE.equals(this.boolOpt.get());
		}

		void toggle() {
			if (this.boolOpt != null) {
				this.boolOpt.set(!getBool());
			}
		}

		float getNormalized() {
			if (this.intOpt != null) {
				return (float) ((this.intOpt.get() - this.min) / Math.max(1.0, this.max - this.min));
			}
			if (this.doubleOpt != null) {
				return (float) ((this.doubleOpt.get() - this.min) / Math.max(0.0001, this.max - this.min));
			}
			return 0.0F;
		}

		void setFromNormalized(float t) {
			float clamped = Math.max(0.0F, Math.min(1.0F, t));
			if (this.intOpt != null) {
				int val = (int) Math.round(this.min + clamped * (this.max - this.min));
				this.intOpt.set(val);
			} else if (this.doubleOpt != null) {
				double val = this.min + clamped * (this.max - this.min);
				this.doubleOpt.set(val);
			}
		}

		String formatValue() {
			if (this.intOpt != null && this.intFmt != null) {
				return this.intFmt.format(this.intOpt.get());
			}
			if (this.doubleOpt != null && this.doubleFmt != null) {
				return this.doubleFmt.format(this.doubleOpt.get());
			}
			return "";
		}
	}
}
