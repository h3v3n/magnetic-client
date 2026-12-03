package com.example.client.modules.hud;

import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.visual.WaypointManager;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders all 24+ Obsidian Minimalist HUD widgets with 240 Hz MotionEngine curves,
 * per-widget scale/background/real-time blur/accent support.
 */
public final class CombatAndWorldHudWidgets {
	private static final DateTimeFormatter SHORT_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
	private static final Map<Identifier, Integer> EFFECT_MAX_DURATION = new HashMap<>();

	private static float smoothedSpeed = 0.0F;
	private static float mouseCursorX = 0.0F;
	private static float mouseCursorY = 0.0F;
	private static long lastMouseMoveMs = 0L;

	private CombatAndWorldHudWidgets() {
	}

	public static void recordMouseDelta(double dx, double dy) {
		float sens = MagneticModules.config().mouseStrokesSensitivity;
		mouseCursorX = Mth.clamp(mouseCursorX + (float) (dx * 0.25 * sens), -18.0F, 18.0F);
		mouseCursorY = Mth.clamp(mouseCursorY + (float) (dy * 0.25 * sens), -14.0F, 14.0F);
		lastMouseMoveMs = System.currentTimeMillis();
	}

	public static float[] beginWidget(GuiGraphicsExtractor graphics, ModuleId id, float baseW, float baseH, float sw, float sh) {
		MagneticModules.ModuleState st = MagneticModules.state(id);
		float scale = MagneticModules.hudScale(id);
		float wx = Mth.clamp(st.hudX, 4.0F, Math.max(4.0F, sw - baseW * scale - 4.0F));
		float wy = Mth.clamp(st.hudY, 4.0F, Math.max(4.0F, sh - baseH * scale - 4.0F));
		graphics.pose().pushMatrix();
		graphics.pose().translate(wx, wy);
		graphics.pose().scale(scale, scale);
		return new float[]{baseW, baseH};
	}

	public static void renderArmorStatus(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		Player player = mc.player;
		if (player == null) return;
		List<ItemStack> items = new ArrayList<>();
		for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
			ItemStack stack = player.getItemBySlot(slot);
			if (!stack.isEmpty()) items.add(stack);
		}
		if (MagneticModules.config().armorShowHand) {
			if (!player.getMainHandItem().isEmpty()) items.add(player.getMainHandItem());
			if (!player.getOffhandItem().isEmpty()) items.add(player.getOffhandItem());
		}
		if (items.isEmpty()) {
			return;
		}
		String mode = MagneticModules.config().armorMode;
		float w = "BAR".equals(mode) ? 62.0F : 96.0F;
		float h = 8.0F + items.size() * 19.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.ARMOR_STATUS, globalAccent);
		beginWidget(graphics, ModuleId.ARMOR_STATUS, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.ARMOR_STATUS, 0.0F, 0.0F, w, h, 8.0F, accent);

		float y = 5.0F;
		for (ItemStack st : items) {
			graphics.fakeItem(st, 6, Math.round(y));
			if (st.isDamageableItem()) {
				int max = Math.max(1, st.getMaxDamage());
				int rem = Math.max(0, max - st.getDamageValue());
				float frac = Mth.clamp((float) rem / max, 0.0F, 1.0F);
				int col = frac > 0.5F ? 0xFF4ADE80 : (frac > 0.22F ? 0xFFFACC15 : 0xFFEF4444);
				if ("BAR".equals(mode) || "BOTH".equals(mode)) {
					float barX = 26.0F;
					float barW = w - 33.0F;
					float barY = "BOTH".equals(mode) ? y + 11.0F : y + 6.5F;
					Render2D.drawRoundedRect(graphics, barX, barY, barW, 3.0F, 1.5F, 0x36FFFFFF);
					Render2D.drawRoundedRect(graphics, barX, barY, Math.max(2.0F, barW * frac), 3.0F, 1.5F, col);
				}
				if (!"BAR".equals(mode)) {
					String txt = "VALUE".equals(mode) ? String.valueOf(rem) : Math.round(frac * 100.0F) + "%";
					bold.drawString(graphics, txt, 26.0F, "BOTH".equals(mode) ? y + 1.5F : y + 4.5F, 7.5F, col);
				}
			} else if (st.getCount() > 1) {
				regular.drawString(graphics, "x" + st.getCount(), 26.0F, y + 4.5F, 7.5F, MagneticTheme.TEXT_SECONDARY);
			}
			y += 19.0F;
		}
		graphics.pose().popMatrix();
	}

	public static void renderPotionEffects(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										   float sw, float sh, int globalAccent) {
		Player player = mc.player;
		if (player == null) return;
		Collection<MobEffectInstance> active = player.getActiveEffects();
		if (active.isEmpty()) return;

		boolean compact = "COMPACT".equals(MagneticModules.config().potionMode);
		boolean drawBars = MagneticModules.isEnabled(ModuleId.STATUS_EFFECT_BARS);
		int count = Math.min(8, active.size());
		float w = compact ? 76.0F : 138.0F;
		float rowH = drawBars ? 24.0F : 20.0F;
		float h = 8.0F + count * rowH;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.POTION_EFFECTS, globalAccent);
		beginWidget(graphics, ModuleId.POTION_EFFECTS, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.POTION_EFFECTS, 0.0F, 0.0F, w, h, 8.0F, accent);

		float y = 5.0F;
		int idx = 0;
		for (MobEffectInstance inst : active) {
			if (idx++ >= count) break;
			Holder<MobEffect> eff = inst.getEffect();
			Identifier effId = eff.unwrapKey().map(k -> k.identifier()).orElse(Identifier.withDefaultNamespace("speed"));
			int curDur = Math.max(1, inst.getDuration());
			int maxDur = EFFECT_MAX_DURATION.merge(effId, curDur, Math::max);
			if (curDur > maxDur) maxDur = curDur;

			graphics.blitSprite(RenderPipelines.GUI_TEXTURED, McCompat.getMobEffectSprite(eff), 6, Math.round(y + 1), 16, 16);
			String durStr = inst.isInfiniteDuration() ? "∞" : formatTicks(inst.getDuration());
			String amp = inst.getAmplifier() > 0 ? " " + roman(inst.getAmplifier() + 1) : "";
			if (compact) {
				bold.drawString(graphics, durStr, 26.0F, y + 5.0F, 7.5F, MagneticTheme.TEXT_PRIMARY);
			} else {
				String title = Component.translatable(eff.value().getDescriptionId()).getString() + amp;
				if (title.length() > 16) title = title.substring(0, 15) + "…";
				bold.drawString(graphics, title, 26.0F, y + 1.5F, 7.5F, MagneticTheme.TEXT_PRIMARY);
				regular.drawString(graphics, durStr, 26.0F, y + 10.5F, 7.0F, accent);
			}
			if (drawBars) {
				float frac = inst.isInfiniteDuration() ? 1.0F : Mth.clamp((float) curDur / Math.max(1, maxDur), 0.0F, 1.0F);
				int barCol = eff.value().isBeneficial() ? accent : 0xFFEF4444;
				Render2D.drawRoundedRect(graphics, 26.0F, y + rowH - 4.5F, w - 34.0F, 2.5F, 1.25F, 0x2EFFFFFF);
				Render2D.drawRoundedRect(graphics, 26.0F, y + rowH - 4.5F, Math.max(2.0F, (w - 34.0F) * frac), 2.5F, 1.25F, barCol);
			}
			y += rowH;
		}
		graphics.pose().popMatrix();
	}

	private static int cachedPosX = Integer.MIN_VALUE, cachedPosY = Integer.MIN_VALUE, cachedPosZ = Integer.MIN_VALUE;
	private static boolean cachedPosNether = false;
	private static String cachedPosStr = "XYZ  0  0  0";
	private static String cachedNetherStr = "Nether  0 / 0";

	private static Holder<Biome> cachedBiomeHolder = null;
	private static String cachedBiomeStr = "";
	private static float cachedBiomeWidth = -1.0F;

	private static int cachedBlockAboveTick = -1;
	private static String cachedBlockAboveStr = "";
	private static float cachedBlockAboveWidth = -1.0F;
	private static final BlockPos.MutableBlockPos BLOCK_ABOVE_CURSOR = new BlockPos.MutableBlockPos();

	public static void renderPositionHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		Player p = mc.player;
		if (p == null || mc.level == null) return;
		var cfg = MagneticModules.config();
		float h = cfg.positionShowNether ? 44.0F : 30.0F;
		float w = 136.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.POSITION_HUD, globalAccent);
		beginWidget(graphics, ModuleId.POSITION_HUD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.POSITION_HUD, 0.0F, 0.0F, w, h, 8.0F, accent);

		int bx = Mth.floor(p.getX());
		int by = Mth.floor(p.getY());
		int bz = Mth.floor(p.getZ());
		boolean isNether = mc.level.dimension().identifier().getPath().contains("nether");
		if (bx != cachedPosX || by != cachedPosY || bz != cachedPosZ || isNether != cachedPosNether) {
			cachedPosX = bx;
			cachedPosY = by;
			cachedPosZ = bz;
			cachedPosNether = isNether;
			cachedPosStr = "XYZ  " + bx + "  " + by + "  " + bz;
			int nx = isNether ? bx * 8 : Math.floorDiv(bx, 8);
			int nz = isNether ? bz * 8 : Math.floorDiv(bz, 8);
			cachedNetherStr = isNether ? ("OW  " + nx + " / " + nz) : ("Nether  " + nx + " / " + nz);
		}
		bold.drawString(graphics, cachedPosStr, 8.0F, 7.5F, 8.0F, MagneticTheme.TEXT_PRIMARY);
		if (cfg.positionShowDirection) {
			String dir = shortFacing(p.getYRot());
			regular.drawString(graphics, dir, w - regular.getWidth(dir, 7.5F) - 8.0F, 7.5F, 7.5F, accent);
		}
		if (cfg.positionShowNether) {
			regular.drawString(graphics, cachedNetherStr, 8.0F, 24.0F, 7.2F, MagneticTheme.TEXT_SECONDARY);
		}
		graphics.pose().popMatrix();
	}

	public static void renderBiomeHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									  float sw, float sh, int globalAccent) {
		if (mc.player == null || mc.level == null) return;
		Holder<Biome> holder = mc.level.getBiome(mc.player.blockPosition());
		if (holder != cachedBiomeHolder || cachedBiomeWidth < 0.0F) {
			cachedBiomeHolder = holder;
			cachedBiomeStr = holder.unwrap()
				.map(k -> Component.translatable("biome." + k.identifier().getNamespace() + "." + k.identifier().getPath()).getString(),
					b -> "Nieznany");
			cachedBiomeWidth = regular.getWidth(cachedBiomeStr, 8.0F);
		}
		float w = Math.max(96.0F, Math.min(180.0F, cachedBiomeWidth + 46.0F));
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.BIOME_HUD, globalAccent);
		beginWidget(graphics, ModuleId.BIOME_HUD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.BIOME_HUD, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, "Biom:", 8.0F, 7.5F, 7.5F, accent);
		regular.drawString(graphics, cachedBiomeStr, 36.0F, 7.5F, 8.0F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderBlockAbove(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		if (mc.player == null || mc.level == null) return;
		int tick = mc.player.tickCount;
		if (tick != cachedBlockAboveTick || cachedBlockAboveWidth < 0.0F) {
			cachedBlockAboveTick = tick;
			int px = mc.player.getBlockX();
			int startY = mc.player.getBlockY() + 2;
			int pz = mc.player.getBlockZ();
			int maxY = mc.level.getMaxY();
			int limitY = Math.min(maxY, startY + 96);
			int foundY = -9999;
			BlockState foundState = null;
			for (int yy = startY; yy <= limitY; yy++) {
				BLOCK_ABOVE_CURSOR.set(px, yy, pz);
				BlockState bs = mc.level.getBlockState(BLOCK_ABOVE_CURSOR);
				if (!bs.isAir()) {
					foundY = yy;
					foundState = bs;
					break;
				}
			}
			String label = foundState != null
				? (foundState.getBlock().getName().getString() + " (Y " + foundY + ", +" + (foundY - mc.player.getBlockY()) + "m)")
				: com.example.client.ui.MagneticI18n.tr("Open sky (Y " + maxY + ")", "Otwarte niebo (Y " + maxY + ")");
			if (label.length() > 28) label = label.substring(0, 27) + "…";
			cachedBlockAboveStr = label;
			cachedBlockAboveWidth = bold.getWidth(label, 7.5F);
		}
		float w = Math.max(118.0F, cachedBlockAboveWidth + 28.0F);
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.BLOCK_ABOVE, globalAccent);
		beginWidget(graphics, ModuleId.BLOCK_ABOVE, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.BLOCK_ABOVE, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, "↑", 8.0F, 7.0F, 8.5F, accent);
		regular.drawString(graphics, cachedBlockAboveStr, 20.0F, 7.5F, 7.5F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderComboCounter(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, float sw, float sh, int globalAccent) {
		int combo = MagneticModules.getComboCount();
		String txt = combo > 0 ? (combo + " Combo") : "0 Combo";
		float w = 88.0F;
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.COMBO_COUNTER, globalAccent);
		beginWidget(graphics, ModuleId.COMBO_COUNTER, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.COMBO_COUNTER, 0.0F, 0.0F, w, h, 7.0F, accent);
		float tw = bold.getWidth(txt, 8.5F);
		bold.drawString(graphics, txt, (w - tw) * 0.5F, 7.5F, 8.5F, combo > 0 ? accent : MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderCpsWidget(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float sw, float sh, int globalAccent) {
		boolean showChart = MagneticModules.config().cpsShowChart;
		float w = 96.0F;
		float h = showChart ? 40.0F : 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CPS, globalAccent);
		beginWidget(graphics, ModuleId.CPS, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.CPS, 0.0F, 0.0F, w, h, 7.0F, accent);
		String txt = MagneticModules.getLeftCps() + " | " + MagneticModules.getRightCps() + " CPS";
		float tw = bold.getWidth(txt, 8.5F);
		bold.drawString(graphics, txt, (w - tw) * 0.5F, showChart ? 6.5F : 7.5F, 8.5F, MagneticTheme.TEXT_PRIMARY);

		if (showChart) {
			int[] bars = MagneticModules.getCpsHistogramBars();
			int max = 1;
			for (int b : bars) max = Math.max(max, b);
			float bx = 8.0F;
			float bw = (w - 16.0F) / bars.length - 1.5F;
			for (int i = 0; i < bars.length; i++) {
				float barH = Math.max(2.0F, 14.0F * ((float) bars[i] / max));
				int col = bars[i] > 0 ? accent : 0x36FFFFFF;
				Render2D.drawRoundedRect(graphics, bx + i * (bw + 1.5F), h - 4.5F - barH, bw, barH, 1.0F, col);
			}
		}
		graphics.pose().popMatrix();
	}

	public static void renderCustomImage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, float sw, float sh, int globalAccent) {
		var cfg = MagneticModules.config();
		CustomImageManager.LoadedImage img = CustomImageManager.resolve(cfg.customImageFile);
		float imgW = Mth.clamp(cfg.customImageWidth, 32.0F, 240.0F);
		float aspect = (float) img.height() / Math.max(1, img.width());
		float imgH = Mth.clamp(imgW * aspect, 24.0F, 180.0F);
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CUSTOM_IMAGE, globalAccent);

		beginWidget(graphics, ModuleId.CUSTOM_IMAGE, imgW, imgH, sw, sh);
		if (img.texture() != null) {
			int a = Math.round(Mth.clamp(cfg.customImageOpacity, 0.1F, 1.0F) * 255.0F);
			Render2D.drawTexture(graphics, img.texture(), 0.0F, 0.0F, imgW, imgH, (a << 24) | 0x00FFFFFF);
		} else {
			Render2D.drawHudWidgetBackground(graphics, ModuleId.CUSTOM_IMAGE, 0.0F, 0.0F, 96.0F, 36.0F, 8.0F, accent);
			regular.drawString(graphics, com.example.client.ui.MagneticI18n.tr("No PNG", "Brak PNG"), 10.0F, 8.0F, 7.5F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, "hud-images/", 10.0F, 19.0F, 7.0F, MagneticTheme.TEXT_MUTED);
		}
		graphics.pose().popMatrix();
	}

	public static void renderCustomText(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		String raw = MagneticModules.config().customTextFormat;
		if (raw == null || raw.isBlank()) raw = "Magnetic Client";
		String expanded = expandVariables(mc, raw);
		float w = Math.max(92.0F, bold.getWidth(expanded, 8.2F) + 18.0F);
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CUSTOM_TEXT, globalAccent);
		beginWidget(graphics, ModuleId.CUSTOM_TEXT, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.CUSTOM_TEXT, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, expanded, 9.0F, 7.5F, 8.2F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderDayCounter(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		long days = mc.level != null ? Math.max(0L, mc.level.getDefaultClockTime() / 24000L) : 0L;
		String txt = com.example.client.ui.MagneticI18n.tr("Day ", "Dzień ") + days;
		float w = 82.0F;
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.DAY_COUNTER, globalAccent);
		beginWidget(graphics, ModuleId.DAY_COUNTER, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.DAY_COUNTER, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, txt, (w - bold.getWidth(txt, 8.2F)) * 0.5F, 7.5F, 8.2F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderDirectionCompass(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											  float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float w = 220.0F;
		float h = 28.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.DIRECTION_HUD, globalAccent);
		beginWidget(graphics, ModuleId.DIRECTION_HUD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.DIRECTION_HUD, 0.0F, 0.0F, w, h, 8.0F, accent);

		float yaw = Mth.wrapDegrees(mc.player.getYRot());
		float pxPerDeg = 1.65F;
		float cx = w * 0.5F;
		Render2D.drawRoundedRect(graphics, cx - 0.5F, 2.0F, 1.0F, 6.0F, 0.5F, accent);

		String[] dirs = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
		for (int i = 0; i < dirs.length; i++) {
			float angle = i * 45.0F;
			if (angle > 180.0F) angle -= 360.0F;
			float delta = Mth.wrapDegrees(angle - yaw);
			float x = cx + delta * pxPerDeg;
			if (x >= 10.0F && x <= w - 10.0F) {
				boolean major = (i % 2 == 0);
				String lbl = dirs[i];
				float lw = (major ? bold : regular).getWidth(lbl, major ? 8.5F : 7.0F);
				(major ? bold : regular).drawString(graphics, lbl, x - lw * 0.5F, major ? 11.0F : 12.0F,
					major ? 8.5F : 7.0F, major ? MagneticTheme.TEXT_PRIMARY : MagneticTheme.TEXT_SECONDARY);
			}
		}

		// Waypoint markers projected onto compass bar
		if (MagneticModules.isEnabled(ModuleId.WAYPOINTS) && MagneticModules.config().directionShowWaypoints) {
			for (MagneticModules.WaypointEntry wp : WaypointManager.getActiveWaypoints(mc)) {
				double dx = (wp.x + 0.5) - mc.player.getX();
				double dz = (wp.z + 0.5) - mc.player.getZ();
				float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
				float delta = Mth.wrapDegrees(targetYaw - yaw);
				float wx = cx + delta * pxPerDeg;
				if (wx >= 10.0F && wx <= w - 10.0F) {
					Render2D.drawCircleFilled(graphics, wx, 6.5F, 3.0F, 0xFF000000 | wp.color);
				}
			}
		}

		graphics.pose().popMatrix();
	}

	public static void renderFacingHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
									   float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float yaw = Mth.wrapDegrees(mc.player.getYRot());
		String txt = MagneticModules.config().facingShowAxis ? detailedFacing(yaw) : shortFacing(yaw);
		float w = Math.max(76.0F, bold.getWidth(txt, 8.0F) + 18.0F);
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.FACING_HUD, globalAccent);
		beginWidget(graphics, ModuleId.FACING_HUD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.FACING_HUD, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, txt, (w - bold.getWidth(txt, 8.0F)) * 0.5F, 7.5F, 8.0F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderEntityCounter(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										   float sw, float sh, int globalAccent) {
		int loaded = 0;
		if (mc.level != null) {
			for (var e : mc.level.entitiesForRendering()) loaded++;
		}
		String rendered = "E: " + loaded;
		String stats = McCompat.getEntityStatistics(mc);
		if (stats != null && stats.startsWith("E:")) {
			rendered = stats.trim();
		}
		float w = Math.max(88.0F, bold.getWidth(rendered, 8.0F) + 16.0F);
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.ENTITY_COUNTER, globalAccent);
		beginWidget(graphics, ModuleId.ENTITY_COUNTER, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.ENTITY_COUNTER, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, rendered, (w - bold.getWidth(rendered, 8.0F)) * 0.5F, 7.5F, 8.0F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderTntCountdownHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
											 float sw, float sh, int globalAccent) {
		TntCountdownHelper.TntInfo tnt = TntCountdownHelper.getNearest(mc);
		String txt = tnt == null ? "TNT: --" : String.format(Locale.US, "TNT: %.2fs", tnt.secondsLeft());
		int col = tnt == null ? MagneticTheme.TEXT_MUTED : TntCountdownHelper.colorForFuse(tnt.secondsLeft());
		float w = 96.0F;
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.TNT_COUNTDOWN, globalAccent);
		beginWidget(graphics, ModuleId.TNT_COUNTDOWN, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.TNT_COUNTDOWN, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, txt, (w - bold.getWidth(txt, 8.2F)) * 0.5F, 7.5F, 8.2F, col);
		graphics.pose().popMatrix();
	}

	public static void renderWeatherHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		String weather = com.example.client.ui.MagneticI18n.tr("Clear", "Czysto");
		int col = 0xFFFACC15;
		if (MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER) && !"VANILLA".equals(MagneticModules.config().weatherOverride)) {
			String ov = MagneticModules.config().weatherOverride;
			if ("THUNDER".equals(ov)) { weather = com.example.client.ui.MagneticI18n.tr("Thunder", "Burza"); col = 0xFFC084FC; }
			else if ("RAIN".equals(ov)) { weather = com.example.client.ui.MagneticI18n.tr("Rain", "Deszcz"); col = 0xFF38BDF8; }
		} else if (mc.level != null) {
			if (mc.level.isThundering()) { weather = com.example.client.ui.MagneticI18n.tr("Thunder", "Burza"); col = 0xFFC084FC; }
			else if (mc.level.isRaining()) {
				weather = (mc.player != null && mc.level.getBiome(mc.player.blockPosition()).value().coldEnoughToSnow(mc.player.blockPosition(), mc.level.getSeaLevel()))
					? com.example.client.ui.MagneticI18n.tr("Snow", "Śnieg")
					: com.example.client.ui.MagneticI18n.tr("Rain", "Deszcz");
				col = 0xFF38BDF8;
			}
		}
		float w = 88.0F;
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.WEATHER_HUD, globalAccent);
		beginWidget(graphics, ModuleId.WEATHER_HUD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.WEATHER_HUD, 0.0F, 0.0F, w, h, 7.0F, accent);
		String lbl = com.example.client.ui.MagneticI18n.tr("Weather: ", "Pogoda: ") + weather;
		bold.drawString(graphics, lbl, (w - bold.getWidth(lbl, 7.8F)) * 0.5F, 7.5F, 7.8F, col);
		graphics.pose().popMatrix();
	}

	public static void renderSpeedometer(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		Player p = mc.player;
		if (p != null) {
			double dx = p.getX() - p.xo;
			double dy = p.getY() - p.yo;
			double dz = p.getZ() - p.zo;
			float raw = "TOTAL_3D".equals(MagneticModules.config().speedometerMode)
				? (float) (Math.sqrt(dx * dx + dy * dy + dz * dz) * 20.0)
				: (float) (Math.hypot(dx, dz) * 20.0);
			smoothedSpeed = smoothedSpeed + (raw - smoothedSpeed) * 0.25F;
		}
		String txt = String.format(Locale.US, "%.2f m/s", smoothedSpeed);
		float w = 94.0F;
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SPEEDOMETER, globalAccent);
		beginWidget(graphics, ModuleId.SPEEDOMETER, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.SPEEDOMETER, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, txt, (w - bold.getWidth(txt, 8.2F)) * 0.5F, 7.5F, 8.2F, MagneticTheme.TEXT_PRIMARY);
		graphics.pose().popMatrix();
	}

	public static void renderSaturationHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										   float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float sat = mc.player.getFoodData().getSaturationLevel();
		boolean showEx = MagneticModules.config().saturationShowExhaustion;
		float w = 96.0F;
		float h = showEx ? 30.0F : 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SATURATION_HUD, globalAccent);
		beginWidget(graphics, ModuleId.SATURATION_HUD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.SATURATION_HUD, 0.0F, 0.0F, w, h, 7.0F, accent);

		String txt = String.format(Locale.US, "Sat: %.1f", sat);
		bold.drawString(graphics, txt, 8.0F, 5.5F, 7.8F, 0xFFFACC15);
		Render2D.drawRoundedRect(graphics, 8.0F, 16.5F, w - 16.0F, 3.0F, 1.5F, 0x2EFFFFFF);
		float frac = Mth.clamp(sat / 20.0F, 0.0F, 1.0F);
		Render2D.drawRoundedRect(graphics, 8.0F, 16.5F, Math.max(2.0F, (w - 16.0F) * frac), 3.0F, 1.5F, 0xFFFACC15);
		if (showEx) {
			float hungerFrac = Mth.clamp(mc.player.getFoodData().getFoodLevel() / 20.0F, 0.0F, 1.0F);
			Render2D.drawRoundedRect(graphics, 8.0F, 22.0F, Math.max(2.0F, (w - 16.0F) * hungerFrac), 2.0F, 1.0F, 0xFFFB923C);
		}
		graphics.pose().popMatrix();
	}

	public static void renderServerAddress(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											 float sw, float sh, int globalAccent) {
		var cfg = MagneticModules.config();
		String ip = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "Singleplayer";
		if (cfg.serverAddressStreamerHide && mc.getCurrentServer() != null) {
			ip = "Serwer (Ukryty)";
		}
		int ping = resolvePing(mc);
		String full = cfg.serverAddressShowPing && ping >= 0 ? (ip + "  •  " + ping + "ms") : ip;
		float w = Math.max(106.0F, bold.getWidth(full, 7.8F) + 18.0F);
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SERVER_ADDRESS, globalAccent);
		beginWidget(graphics, ModuleId.SERVER_ADDRESS, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.SERVER_ADDRESS, 0.0F, 0.0F, w, h, 7.0F, accent);
		bold.drawString(graphics, ip, 9.0F, 7.5F, 7.8F, MagneticTheme.TEXT_PRIMARY);
		if (cfg.serverAddressShowPing && ping >= 0) {
			String ps = ping + "ms";
			regular.drawString(graphics, ps, w - regular.getWidth(ps, 7.5F) - 9.0F, 7.5F, 7.5F,
				ping < 70 ? 0xFF4ADE80 : (ping < 140 ? 0xFFFACC15 : 0xFFEF4444));
		}
		graphics.pose().popMatrix();
	}

	public static void renderPlayerHead(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		boolean showName = MagneticModules.config().playerHeadShowName;
		String name = mc.player.getName().getString();
		float w = showName ? Math.max(82.0F, 34.0F + bold.getWidth(name, 8.2F)) : 28.0F;
		float h = 28.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.PLAYER_HEAD, globalAccent);
		beginWidget(graphics, ModuleId.PLAYER_HEAD, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.PLAYER_HEAD, 0.0F, 0.0F, w, h, 7.0F, accent);
		PlayerFaceExtractor.extractRenderState(graphics, mc.player.getSkin(), 5, 5, 18);
		if (showName) {
			bold.drawString(graphics, name, 28.0F, 9.5F, 8.2F, MagneticTheme.TEXT_PRIMARY);
		}
		graphics.pose().popMatrix();
	}

	public static void renderPlayerSkinPreview(Minecraft mc, GuiGraphicsExtractor graphics, float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float w = 52.0F;
		float h = 68.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.PLAYER_SKIN_PREVIEW, globalAccent);
		beginWidget(graphics, ModuleId.PLAYER_SKIN_PREVIEW, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.PLAYER_SKIN_PREVIEW, 0.0F, 0.0F, w, h, 9.0F, accent);
		float lookX = Mth.clamp(mc.player.getYRot(), -30.0F, 30.0F);
		float lookY = Mth.clamp(mc.player.getXRot(), -25.0F, 25.0F);
		InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, 2, 4, 50, 66, 26, 0.0625F, 26.0F - lookX, 24.0F - lookY, mc.player);
		graphics.pose().popMatrix();
	}

	public static void renderMouseStrokes(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										  float sw, float sh, int globalAccent) {
		float w = 84.0F;
		float h = 64.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.MOUSE_STROKES, globalAccent);
		long elapsed = System.currentTimeMillis() - lastMouseMoveMs;
		if (elapsed > 60L) {
			float decay = (float) Math.pow(0.84, Math.min(20.0, elapsed / 16.0));
			mouseCursorX *= decay;
			mouseCursorY *= decay;
		}
		beginWidget(graphics, ModuleId.MOUSE_STROKES, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.MOUSE_STROKES, 0.0F, 0.0F, w, h, 8.0F, accent);

		boolean lmb = mc.mouseHandler.isLeftPressed();
		boolean rmb = mc.mouseHandler.isRightPressed();
		Render2D.drawRoundedPanel(graphics, 5.0F, 5.0F, 35.0F, 16.0F, 4.0F,
			lmb ? Render2D.withAlpha(accent, 190) : 0x22FFFFFF, lmb ? accent : 0x18FFFFFF);
		bold.drawString(graphics, "LPM", 13.5F, 9.0F, 7.0F, lmb ? MagneticTheme.contrastTextOn(accent) : MagneticTheme.TEXT_PRIMARY);
		Render2D.drawRoundedPanel(graphics, 44.0F, 5.0F, 35.0F, 16.0F, 4.0F,
			rmb ? Render2D.withAlpha(accent, 190) : 0x22FFFFFF, rmb ? accent : 0x18FFFFFF);
		bold.drawString(graphics, "PPM", 52.5F, 9.0F, 7.0F, rmb ? MagneticTheme.contrastTextOn(accent) : MagneticTheme.TEXT_PRIMARY);

		float padX = 5.0F;
		float padY = 24.0F;
		float padW = w - 10.0F;
		float padH = 34.0F;
		Render2D.drawRoundedPanel(graphics, padX, padY, padW, padH, 5.0F, 0x3A09090D, 0x16FFFFFF);
		float cx = padX + padW * 0.5F;
		float cy = padY + padH * 0.5F;
		Render2D.drawLine(graphics, cx, cy, cx + mouseCursorX, cy + mouseCursorY, 1.5F, Render2D.withAlpha(accent, 140));
		Render2D.drawCircleFilled(graphics, cx + mouseCursorX, cy + mouseCursorY, 3.2F, accent);

		graphics.pose().popMatrix();
	}

	public static void renderShieldStatusHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
											 float sw, float sh, int globalAccent) {
		if (!MagneticModules.config().shieldShowHud || mc.player == null) return;
		boolean hasShield = mc.player.getMainHandItem().is(Items.SHIELD) || mc.player.getOffhandItem().is(Items.SHIELD);
		float cooldown = mc.player.getCooldowns().getCooldownPercent(new ItemStack(Items.SHIELD), 0.0F);
		if (!hasShield && cooldown <= 0.0F) return;

		float w = 88.0F;
		float h = 24.0F;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SHIELD_STATUS, globalAccent);
		beginWidget(graphics, ModuleId.SHIELD_STATUS, w, h, sw, sh);
		Render2D.drawHudWidgetBackground(graphics, ModuleId.SHIELD_STATUS, 0.0F, 0.0F, w, h, 7.0F, accent);
		boolean blocked = cooldown > 0.0F;
		String label = blocked ? String.format(Locale.US, "Tarcza %.1fs", cooldown * 5.0F)
			: (mc.player.isBlocking() ? "Tarcza AKTYWNA" : "Tarcza Gotowa");
		int col = blocked ? 0xFFEF4444 : (mc.player.isBlocking() ? accent : 0xFF4ADE80);
		bold.drawString(graphics, label, 8.0F, 6.0F, 7.5F, col);
		Render2D.drawRoundedRect(graphics, 8.0F, 17.5F, w - 16.0F, 2.5F, 1.25F, 0x2EFFFFFF);
		Render2D.drawRoundedRect(graphics, 8.0F, 17.5F, Math.max(2.0F, (w - 16.0F) * (1.0F - cooldown)), 2.5F, 1.25F, col);
		graphics.pose().popMatrix();
	}

	public static String expandVariables(Minecraft mc, String template) {
		String out = template;
		out = out.replace("{fps}", String.valueOf(mc.getFps()));
		int ping = resolvePing(mc);
		out = out.replace("{ping}", ping >= 0 ? String.valueOf(ping) : "0");
		out = out.replace("{time}", LocalTime.now().format(SHORT_TIME_FMT));
		out = out.replace("{speed}", String.format(Locale.US, "%.1f", smoothedSpeed));
		if (mc.player != null) {
			out = out.replace("{x}", String.valueOf(mc.player.getBlockX()));
			out = out.replace("{y}", String.valueOf(mc.player.getBlockY()));
			out = out.replace("{z}", String.valueOf(mc.player.getBlockZ()));
		}
		out = out.replace("{biome}", resolveBiomeName(mc));
		return out;
	}

	public static String resolveBiomeName(Minecraft mc) {
		if (mc.level == null || mc.player == null) return com.example.client.ui.MagneticI18n.tr("Plains", "Równiny");
		Holder<Biome> holder = mc.level.getBiome(mc.player.blockPosition());
		return holder.unwrap()
			.map(k -> Component.translatable("biome." + k.identifier().getNamespace() + "." + k.identifier().getPath()).getString(),
				b -> com.example.client.ui.MagneticI18n.tr("Unknown", "Nieznany"));
	}

	public static int resolvePing(Minecraft mc) {
		if (mc.getConnection() != null && mc.player != null) {
			PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
			if (info != null) {
				return info.getLatency();
			}
		}
		return -1;
	}

	private static String shortFacing(float rawYaw) {
		int idx = Math.floorMod(Math.round(Mth.wrapDegrees(rawYaw) / 45.0F), 8);
		return switch (idx) {
			case 0 -> "S";
			case 1 -> "SW";
			case 2 -> "W";
			case 3 -> "NW";
			case 4 -> "N";
			case 5 -> "NE";
			case 6 -> "E";
			default -> "SE";
		};
	}

	private static String detailedFacing(float rawYaw) {
		int idx = Math.floorMod(Math.round(Mth.wrapDegrees(rawYaw) / 45.0F), 8);
		return switch (idx) {
			case 0 -> "S (+Z)";
			case 1 -> "SW (-X +Z)";
			case 2 -> "W (-X)";
			case 3 -> "NW (-X -Z)";
			case 4 -> "N (-Z)";
			case 5 -> "NE (+X -Z)";
			case 6 -> "E (+X)";
			default -> "SE (+X +Z)";
		};
	}

	private static String formatTicks(int ticks) {
		int sec = Math.max(0, ticks / 20);
		int min = sec / 60;
		return String.format("%d:%02d", min, sec % 60);
	}

	private static String roman(int n) {
		return switch (n) {
			case 2 -> "II";
			case 3 -> "III";
			case 4 -> "IV";
			case 5 -> "V";
			default -> String.valueOf(n);
		};
	}
}
