package com.example.client.modules.hud;

import com.example.client.compat.McCompat;
import com.example.client.modules.MagneticModules;
import com.example.client.modules.MagneticModules.ModuleId;
import com.example.client.modules.visual.WaypointManager;
import com.example.client.render.MotionEngine;
import com.example.client.render.Render2D;
import com.example.client.render.SmoothFontRenderer;
import com.example.client.ui.MagneticI18n;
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
import org.joml.Vector2f;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Obsidian Minimalist Liquid Glass HUD widgets. Every widget goes through {@link HudGlass} for its glass
 * surface, typography (muted label + bright value), fades and editor size reporting; formatted strings
 * are cached in {@link HudGlass.CachedText} so the HUD produces practically no garbage per frame.
 */
public final class CombatAndWorldHudWidgets {
	private static final DateTimeFormatter SHORT_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
	private static final String[] PERCENT = new String[101];
	private static final ItemStack SHIELD_STACK = new ItemStack(Items.SHIELD);

	static {
		for (int i = 0; i <= 100; i++) {
			PERCENT[i] = i + "%";
		}
	}

	private static float smoothedSpeed = 0.0F;
	private static float mouseCursorX = 0.0F;
	private static float mouseCursorY = 0.0F;
	private static long lastMouseMoveMs = 0L;

	private CombatAndWorldHudWidgets() {
	}

	private static String tr(String en, String pl) {
		return MagneticI18n.tr(en, pl);
	}

	private static long langBit() {
		return MagneticI18n.isPolish() ? 1L << 62 : 0L;
	}

	public static void recordMouseDelta(double dx, double dy) {
		float sens = MagneticModules.config().mouseStrokesSensitivity;
		mouseCursorX = Mth.clamp(mouseCursorX + (float) (dx * 0.25 * sens), -18.0F, 18.0F);
		mouseCursorY = Mth.clamp(mouseCursorY + (float) (dy * 0.25 * sens), -14.0F, 14.0F);
		lastMouseMoveMs = System.currentTimeMillis();
	}

	/** Legacy entry point (always visible widget); pair with {@code graphics.pose().popMatrix()} or {@link HudGlass#end}. */
	public static void beginWidget(GuiGraphicsExtractor graphics, ModuleId id, float baseW, float baseH, float sw, float sh) {
		HudGlass.begin(graphics, id, baseW, baseH, sw, sh, 1.0F);
	}

	// ───────────────────────── Stat pill helper ─────────────────────────

	/** Standard "LABEL  value" glass pill used by the simple stat widgets. */
	private static void statPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
								 ModuleId id, float sw, float sh, int globalAccent, float presence, float minW,
								 String label, HudGlass.CachedText value, int valueColor) {
		float labelW = regular.getWidth(label, HudGlass.LABEL_SIZE);
		float w = Math.max(minW, HudGlass.statWidth(labelW, value.width));
		float h = HudGlass.PILL_H;
		if (!HudGlass.begin(graphics, id, w, h, sw, sh, presence)) {
			return;
		}
		int accent = MagneticModules.resolveWidgetAccent(id, globalAccent);
		HudGlass.background(graphics, id, 0.0F, 0.0F, w, h, HudGlass.RADIUS_PILL, accent);
		HudGlass.stat(graphics, regular, bold, w, h, label, labelW, value.text, value.width, valueColor);
		HudGlass.end(graphics);
	}

	// ───────────────────────── Armor ─────────────────────────

	private static final List<ItemStack> ARMOR_ITEMS = new ArrayList<>(6);
	private static final EquipmentSlot[] ARMOR_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
	private static final HudGlass.CachedText[] ARMOR_TEXT = new HudGlass.CachedText[6];

	static {
		for (int i = 0; i < ARMOR_TEXT.length; i++) {
			ARMOR_TEXT[i] = new HudGlass.CachedText();
		}
	}

	public static void renderArmorStatus(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		Player player = mc.player;
		if (player == null) return;
		ARMOR_ITEMS.clear();
		for (EquipmentSlot slot : ARMOR_SLOTS) {
			ItemStack stack = player.getItemBySlot(slot);
			if (!stack.isEmpty()) ARMOR_ITEMS.add(stack);
		}
		if (MagneticModules.config().armorShowHand) {
			if (!player.getMainHandItem().isEmpty()) ARMOR_ITEMS.add(player.getMainHandItem());
			if (!player.getOffhandItem().isEmpty()) ARMOR_ITEMS.add(player.getOffhandItem());
		}
		int n = ARMOR_ITEMS.size();
		float presence = HudGlass.presence(ModuleId.ARMOR_STATUS, n > 0);
		String mode = MagneticModules.config().armorMode;
		boolean barOnly = "BAR".equals(mode);
		boolean both = "BOTH".equals(mode);
		float w = barOnly ? 76.0F : (both ? 104.0F : 84.0F);
		float rowH = 20.0F;
		float gap = 3.0F;
		float pad = 5.0F;
		float h = pad * 2.0F + Math.max(1, n) * (rowH + gap) - gap;
		if (n == 0 || !HudGlass.begin(graphics, ModuleId.ARMOR_STATUS, w, h, sw, sh, presence)) {
			HudGlass.reportSize(ModuleId.ARMOR_STATUS, w, h);
			return;
		}
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.ARMOR_STATUS, globalAccent);
		HudGlass.background(graphics, ModuleId.ARMOR_STATUS, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD, accent);

		float y = pad;
		float infoX = pad + rowH + 6.0F;
		float infoW = w - infoX - 7.0F;
		for (int i = 0; i < n; i++) {
			ItemStack st = ARMOR_ITEMS.get(i);
			// Glass slot
			Render2D.drawRoundedPanel(graphics, pad, y, rowH, rowH, 6.0F, HudGlass.a(0x14FFFFFF), HudGlass.a(0x14FFFFFF));
			if (HudGlass.alpha() > 0.45F) {
				graphics.fakeItem(st, Math.round(pad + 2.0F), Math.round(y + 2.0F));
			}
			if (st.isDamageableItem()) {
				int max = Math.max(1, st.getMaxDamage());
				int rem = Math.max(0, max - st.getDamageValue());
				float frac = Mth.clamp((float) rem / max, 0.0F, 1.0F);
				int col = HudGlass.durabilityColor(frac);
				HudGlass.CachedText ct = ARMOR_TEXT[Math.min(i, ARMOR_TEXT.length - 1)];
				if (!barOnly) {
					boolean value = "VALUE".equals(mode);
					long key = value ? rem : Math.round(frac * 100.0F) | (1L << 40);
					if (ct.stale(key, 0L)) {
						String txt = value ? Integer.toString(rem) : PERCENT[Mth.clamp(Math.round(frac * 100.0F), 0, 100)];
						ct.set(txt, bold.getWidth(txt, 7.6F));
					}
				}
				if (barOnly) {
					HudGlass.bar(graphics, infoX, y + rowH * 0.5F - 1.25F, infoW, 2.5F, frac, col);
				} else if (both) {
					bold.drawString(graphics, ct.text, infoX, y + 2.5F, 7.6F, HudGlass.a(MagneticTheme.TEXT_PRIMARY));
					HudGlass.bar(graphics, infoX, y + 13.5F, infoW, 2.5F, frac, col);
				} else {
					bold.drawString(graphics, ct.text, infoX, y + HudGlass.textY(rowH, 7.6F), 7.6F, HudGlass.a(col));
				}
			} else if (st.getCount() > 1) {
				HudGlass.CachedText ct = ARMOR_TEXT[Math.min(i, ARMOR_TEXT.length - 1)];
				if (ct.stale(st.getCount() | (2L << 40), 0L)) {
					String txt = "×" + st.getCount();
					ct.set(txt, regular.getWidth(txt, 7.4F));
				}
				regular.drawString(graphics, ct.text, infoX, y + HudGlass.textY(rowH, 7.4F), 7.4F, HudGlass.a(MagneticTheme.TEXT_SECONDARY));
			}
			y += rowH + gap;
		}
		HudGlass.end(graphics);
	}

	// ───────────────────────── Potion effects (glass pills) ─────────────────────────

	private static final class PotionRow {
		Holder<MobEffect> effect;
		Identifier sprite;
		String title = "";
		float titleW;
		int amplifier = -1;
		boolean beneficial;
		boolean infinite;
		int duration;
		int maxDuration = 1;
		float barFrac = 1.0F;
		float presence = 0.0F;
		boolean alive;
		final HudGlass.CachedText time = new HudGlass.CachedText();
	}

	private static final Map<Holder<MobEffect>, PotionRow> POTION_ROWS = new LinkedHashMap<>();

	public static void renderPotionEffects(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										   float sw, float sh, int globalAccent) {
		Player player = mc.player;
		if (player == null) return;
		boolean compact = "COMPACT".equals(MagneticModules.config().potionMode);
		boolean drawBars = MagneticModules.isEnabled(ModuleId.STATUS_EFFECT_BARS);
		float pillW = compact ? 80.0F : 142.0F;
		float pillH = compact ? 22.0F : 24.0F;
		float gap = 3.0F;

		// Sync rows with the active effects (allocation only when a new effect appears)
		for (PotionRow row : POTION_ROWS.values()) row.alive = false;
		Collection<MobEffectInstance> active = player.getActiveEffects();
		int shown = 0;
		for (MobEffectInstance inst : active) {
			if (shown++ >= 8) break;
			Holder<MobEffect> eff = inst.getEffect();
			PotionRow row = POTION_ROWS.get(eff);
			if (row == null) {
				row = new PotionRow();
				row.effect = eff;
				row.sprite = McCompat.getMobEffectSprite(eff);
				row.beneficial = eff.value().isBeneficial();
				POTION_ROWS.put(eff, row);
			}
			row.alive = true;
			row.infinite = inst.isInfiniteDuration();
			row.duration = Math.max(0, inst.getDuration());
			if (row.duration > row.maxDuration) row.maxDuration = row.duration;
			if (row.amplifier != inst.getAmplifier() || row.title.isEmpty()) {
				row.amplifier = inst.getAmplifier();
				String title = Component.translatable(eff.value().getDescriptionId()).getString()
					+ (row.amplifier > 0 ? " " + roman(row.amplifier + 1) : "");
				if (title.length() > 17) title = title.substring(0, 16) + "…";
				row.title = title;
				row.titleW = bold.getWidth(title, 7.2F);
			}
		}

		float totalH = 0.0F;
		Iterator<PotionRow> it = POTION_ROWS.values().iterator();
		while (it.hasNext()) {
			PotionRow row = it.next();
			float target = row.alive ? 1.0F : 0.0F;
			row.presence += (target - row.presence) * MotionEngine.smoothFactor(row.alive ? 15.0F : 10.0F);
			if (Math.abs(target - row.presence) < 0.004F) row.presence = target;
			if (!row.alive && row.presence <= 0.0F) {
				it.remove();
				continue;
			}
			totalH += (pillH + gap) * MotionEngine.easeHyprland(row.presence);
		}
		totalH = Math.max(pillH, totalH - gap);
		if (POTION_ROWS.isEmpty() || !HudGlass.begin(graphics, ModuleId.POTION_EFFECTS, pillW, totalH, sw, sh, 1.0F)) {
			HudGlass.reportSize(ModuleId.POTION_EFFECTS, pillW, pillH * 2.0F + gap);
			return;
		}
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.POTION_EFFECTS, globalAccent);
		float seconds = (System.nanoTime() % 60_000_000_000L) / 1_000_000_000.0F;
		float y = 0.0F;
		for (PotionRow row : POTION_ROWS.values()) {
			float e = MotionEngine.easeHyprland(row.presence);
			float prevAlpha = HudGlass.beginFade(row.presence);
			graphics.pose().pushMatrix();
			graphics.pose().translate((1.0F - e) * -10.0F, y);
			drawPotionPill(graphics, regular, bold, row, pillW, pillH, compact, drawBars, accent, seconds);
			graphics.pose().popMatrix();
			HudGlass.endFade(prevAlpha);
			y += (pillH + gap) * e;
		}
		HudGlass.end(graphics);
	}

	private static void drawPotionPill(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   PotionRow row, float w, float h, boolean compact, boolean drawBars, int accent, float seconds) {
		HudGlass.background(graphics, ModuleId.POTION_EFFECTS, 0.0F, 0.0F, w, h, HudGlass.RADIUS_PILL, accent);
		int alpha8 = Math.round(255.0F * HudGlass.alpha());
		int iconSize = 14;
		graphics.blitSprite(RenderPipelines.GUI_TEXTURED, row.sprite, 5, Math.round((h - iconSize) * 0.5F) - (drawBars ? 1 : 0),
			iconSize, iconSize, (alpha8 << 24) | 0x00FFFFFF);

		int secondsLeft = row.duration / 20;
		if (row.time.stale(row.infinite ? -1L : secondsLeft, 0L)) {
			String t = row.infinite ? "∞" : String.format(Locale.ROOT, "%d:%02d", secondsLeft / 60, secondsLeft % 60);
			row.time.set(t, bold.getWidth(t, 7.4F));
		}
		boolean expiring = !row.infinite && row.duration < 200;
		float pulse = expiring ? 0.55F + 0.45F * (0.5F + 0.5F * Mth.cos(seconds * Mth.TWO_PI * 1.6F)) : 1.0F;
		int timeCol = expiring ? MagneticTheme.lerpArgb(0xFFFCA5A5, MagneticTheme.TEXT_PRIMARY, pulse) : MagneticTheme.TEXT_PRIMARY;
		float textSize = 7.4F;
		float ty = HudGlass.textY(h, textSize) - (drawBars ? 1.25F : 0.0F);
		if (!compact) {
			regular.drawString(graphics, row.title, 24.0F, ty + 0.2F, 7.2F, HudGlass.a(MagneticTheme.TEXT_SECONDARY));
		}
		bold.drawString(graphics, row.time.text, w - HudGlass.PAD_X - row.time.width, ty, textSize,
			HudGlass.a(Render2D.multiplyAlpha(timeCol, expiring ? 0.6F + 0.4F * pulse : 1.0F)));

		if (drawBars) {
			float target = row.infinite ? 1.0F : Mth.clamp((float) row.duration / Math.max(1, row.maxDuration), 0.0F, 1.0F);
			row.barFrac += (target - row.barFrac) * MotionEngine.smoothFactor(8.0F);
			int barCol = row.beneficial ? accent : 0xFFEF4444;
			if (expiring) barCol = Render2D.multiplyAlpha(barCol, 0.5F + 0.5F * pulse);
			HudGlass.bar(graphics, 24.0F, h - 5.0F, w - 24.0F - HudGlass.PAD_X, 2.0F, row.barFrac, barCol);
		}
	}

	// ───────────────────────── Position ─────────────────────────

	private static int cachedPosX = Integer.MIN_VALUE, cachedPosY = Integer.MIN_VALUE, cachedPosZ = Integer.MIN_VALUE;
	private static boolean cachedPosNether = false;
	private static final String[] POS_VALUES = {"0", "0", "0"};
	private static final float[] POS_WIDTHS = new float[3];
	private static String cachedNetherValue = "0 / 0";
	private static float cachedNetherValueW = 0.0F;
	private static final String[] POS_AXES = {"X", "Y", "Z"};

	public static void renderPositionHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										 float sw, float sh, int globalAccent) {
		Player p = mc.player;
		if (p == null || mc.level == null) return;
		var cfg = MagneticModules.config();
		int bx = Mth.floor(p.getX());
		int by = Mth.floor(p.getY());
		int bz = Mth.floor(p.getZ());
		boolean isNether = mc.level.dimension().identifier().getPath().contains("nether");
		if (bx != cachedPosX || by != cachedPosY || bz != cachedPosZ || isNether != cachedPosNether) {
			cachedPosX = bx;
			cachedPosY = by;
			cachedPosZ = bz;
			cachedPosNether = isNether;
			POS_VALUES[0] = Integer.toString(bx);
			POS_VALUES[1] = Integer.toString(by);
			POS_VALUES[2] = Integer.toString(bz);
			for (int i = 0; i < 3; i++) POS_WIDTHS[i] = bold.getWidth(POS_VALUES[i], HudGlass.VALUE_SIZE);
			int nx = isNether ? bx * 8 : Math.floorDiv(bx, 8);
			int nz = isNether ? bz * 8 : Math.floorDiv(bz, 8);
			cachedNetherValue = nx + " / " + nz;
			cachedNetherValueW = bold.getWidth(cachedNetherValue, 7.4F);
		}
		float axisW = regular.getWidth("X", HudGlass.LABEL_SIZE) + 3.0F;
		float contentW = 0.0F;
		for (int i = 0; i < 3; i++) contentW += axisW + POS_WIDTHS[i] + (i < 2 ? 8.0F : 0.0F);
		String dir = cfg.positionShowDirection ? shortFacing(p.getYRot()) : null;
		float dirW = dir != null ? bold.getWidth(dir, 7.6F) + 10.0F : 0.0F;
		float w = Math.max(120.0F, HudGlass.PAD_X * 2.0F + contentW + dirW);
		float h = cfg.positionShowNether ? 36.0F : HudGlass.PILL_H;
		if (!HudGlass.begin(graphics, ModuleId.POSITION_HUD, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.POSITION_HUD, globalAccent);
		HudGlass.background(graphics, ModuleId.POSITION_HUD, 0.0F, 0.0F, w, h,
			cfg.positionShowNether ? HudGlass.RADIUS_CARD - 1.0F : HudGlass.RADIUS_PILL, accent);

		float rowY = cfg.positionShowNether ? 5.5F : HudGlass.textY(h, HudGlass.VALUE_SIZE);
		float x = HudGlass.PAD_X;
		for (int i = 0; i < 3; i++) {
			regular.drawString(graphics, POS_AXES[i], x, rowY + 1.2F, HudGlass.LABEL_SIZE, HudGlass.a(HudGlass.LABEL));
			x += axisW;
			bold.drawString(graphics, POS_VALUES[i], x, rowY, HudGlass.VALUE_SIZE, HudGlass.a(HudGlass.VALUE));
			x += POS_WIDTHS[i] + 8.0F;
		}
		if (dir != null) {
			bold.drawString(graphics, dir, w - HudGlass.PAD_X - (dirW - 10.0F), rowY + 0.3F, 7.6F, HudGlass.a(accent));
		}
		if (cfg.positionShowNether) {
			String lbl = isNether ? "OVERWORLD" : "NETHER";
			regular.drawString(graphics, lbl, HudGlass.PAD_X, 22.5F, HudGlass.LABEL_SIZE, HudGlass.a(HudGlass.LABEL));
			bold.drawString(graphics, cachedNetherValue, w - HudGlass.PAD_X - cachedNetherValueW, 21.5F, 7.4F,
				HudGlass.a(MagneticTheme.TEXT_SECONDARY));
		}
		HudGlass.end(graphics);
	}

	// ───────────────────────── Biome / Block above ─────────────────────────

	private static final HudGlass.CachedText BIOME_TEXT = new HudGlass.CachedText();

	public static void renderBiomeHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									  float sw, float sh, int globalAccent) {
		if (mc.player == null || mc.level == null) return;
		Holder<Biome> holder = mc.level.getBiome(mc.player.blockPosition());
		if (BIOME_TEXT.stale(langBit() ^ System.identityHashCode(holder), 0L)) {
			String name = holder.unwrap()
				.map(k -> Component.translatable("biome." + k.identifier().getNamespace() + "." + k.identifier().getPath()).getString(),
					b -> tr("Unknown", "Nieznany"));
			BIOME_TEXT.set(name, bold.getWidth(name, HudGlass.VALUE_SIZE));
		}
		statPill(graphics, regular, bold, ModuleId.BIOME_HUD, sw, sh, globalAccent, 1.0F, 96.0F,
			tr("BIOME", "BIOM"), BIOME_TEXT, HudGlass.VALUE);
	}

	private static int cachedBlockAboveTick = -1;
	private static final HudGlass.CachedText BLOCK_ABOVE_TEXT = new HudGlass.CachedText();
	private static final BlockPos.MutableBlockPos BLOCK_ABOVE_CURSOR = new BlockPos.MutableBlockPos();

	public static void renderBlockAbove(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		if (mc.player == null || mc.level == null) return;
		int tick = mc.player.tickCount;
		if (tick != cachedBlockAboveTick) {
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
			long key = foundState == null ? (langBit() | 1L << 50) : (((long) System.identityHashCode(foundState.getBlock()) << 16) ^ (foundY - mc.player.getBlockY()) ^ langBit());
			if (BLOCK_ABOVE_TEXT.stale(key, 0L)) {
				String label = foundState != null
					? foundState.getBlock().getName().getString() + "  +" + (foundY - mc.player.getBlockY()) + "m"
					: tr("Open sky", "Otwarte niebo");
				if (label.length() > 28) label = label.substring(0, 27) + "…";
				BLOCK_ABOVE_TEXT.set(label, bold.getWidth(label, HudGlass.VALUE_SIZE));
			}
		}
		statPill(graphics, regular, bold, ModuleId.BLOCK_ABOVE, sw, sh, globalAccent, 1.0F, 110.0F,
			tr("ABOVE", "NAD"), BLOCK_ABOVE_TEXT, HudGlass.VALUE);
	}

	// ───────────────────────── Combo / CPS ─────────────────────────

	private static final HudGlass.CachedText COMBO_TEXT = new HudGlass.CachedText();

	public static void renderComboCounter(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float sw, float sh, int globalAccent) {
		int combo = MagneticModules.getComboCount();
		// Keep the last non-zero value while the widget fades out
		if (combo > 0 && COMBO_TEXT.stale(combo, 0L)) {
			String t = Integer.toString(combo);
			COMBO_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		} else if (COMBO_TEXT.text.isEmpty()) {
			COMBO_TEXT.set("0", bold.getWidth("0", HudGlass.VALUE_SIZE));
		}
		float presence = HudGlass.presence(ModuleId.COMBO_COUNTER, combo > 0);
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.COMBO_COUNTER, globalAccent);
		statPill(graphics, regular, bold, ModuleId.COMBO_COUNTER, sw, sh, globalAccent, presence, 76.0F,
			"COMBO", COMBO_TEXT, combo > 0 ? accent : HudGlass.VALUE);
	}

	private static final HudGlass.CachedText REACH_TEXT = new HudGlass.CachedText();

	public static void renderReachDisplay(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										  float sw, float sh, int globalAccent) {
		var cfg = MagneticModules.config();
		double reach = MagneticModules.getReach();
		boolean preview = reach < 0.0 && HudGlass.isEditorPreview();
		int decimals = Mth.clamp(cfg.reachDecimals, 0, 3);
		long key = preview ? -2L : (reach < 0.0 ? -1L : Math.round(reach * 1000.0)) * 8L + decimals
			+ ("DASH".equals(cfg.reachResetMode) ? 4L : 0L);
		if (REACH_TEXT.stale(key, 0L)) {
			String t;
			if (preview) {
				t = "2.87 " + tr("blocks", "bloku");
			} else if (reach < 0.0) {
				t = "DASH".equals(cfg.reachResetMode) ? "-" : String.format(java.util.Locale.ROOT, "%." + decimals + "f", 0.0) + " " + tr("blocks", "bloku");
			} else {
				t = String.format(java.util.Locale.ROOT, "%." + decimals + "f", reach) + " " + tr("blocks", "bloku");
			}
			REACH_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.REACH_DISPLAY, globalAccent);
		statPill(graphics, regular, bold, ModuleId.REACH_DISPLAY, sw, sh, globalAccent, 1.0F, 104.0F,
			tr("REACH", "ZASIĘG"), REACH_TEXT, reach >= 0.0 || preview ? accent : HudGlass.VALUE);
	}

	private static final HudGlass.CachedText CPS_TEXT = new HudGlass.CachedText();

	public static void renderCpsWidget(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float sw, float sh, int globalAccent) {
		boolean showChart = MagneticModules.config().cpsShowChart;
		int l = MagneticModules.getLeftCps();
		int r = MagneticModules.getRightCps();
		if (CPS_TEXT.stale((long) l * 10_000L + r, 0L)) {
			String t = l + " · " + r;
			CPS_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		String label = "CPS";
		float labelW = regular.getWidth(label, HudGlass.LABEL_SIZE);
		float w = Math.max(92.0F, HudGlass.statWidth(labelW, CPS_TEXT.width));
		float h = showChart ? 38.0F : HudGlass.PILL_H;
		if (!HudGlass.begin(graphics, ModuleId.CPS, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CPS, globalAccent);
		HudGlass.background(graphics, ModuleId.CPS, 0.0F, 0.0F, w, h, showChart ? HudGlass.RADIUS_CARD - 1.0F : HudGlass.RADIUS_PILL, accent);
		HudGlass.stat(graphics, regular, bold, w, HudGlass.PILL_H, label, labelW, CPS_TEXT.text, CPS_TEXT.width, HudGlass.VALUE);
		if (showChart) {
			int[] bars = MagneticModules.getCpsHistogramBars();
			int max = 1;
			for (int b : bars) max = Math.max(max, b);
			float bx = HudGlass.PAD_X;
			float bw = (w - HudGlass.PAD_X * 2.0F) / bars.length - 1.5F;
			for (int i = 0; i < bars.length; i++) {
				float barH = Math.max(1.5F, 11.0F * ((float) bars[i] / max));
				int col = bars[i] > 0 ? Render2D.withAlpha(accent, 210) : HudGlass.TRACK;
				Render2D.drawRoundedRect(graphics, bx + i * (bw + 1.5F), h - 5.0F - barH, bw, barH, Math.min(1.0F, bw * 0.5F), HudGlass.a(col));
			}
		}
		HudGlass.end(graphics);
	}

	// ───────────────────────── Custom image / text ─────────────────────────

	public static void renderCustomImage(GuiGraphicsExtractor graphics, SmoothFontRenderer regular, float sw, float sh, int globalAccent) {
		var cfg = MagneticModules.config();
		CustomImageManager.LoadedImage img = CustomImageManager.resolve(cfg.customImageFile);
		float imgW = Mth.clamp(cfg.customImageWidth, 32.0F, 240.0F);
		float aspect = (float) img.height() / Math.max(1, img.width());
		float imgH = Mth.clamp(imgW * aspect, 24.0F, 180.0F);
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CUSTOM_IMAGE, globalAccent);

		if (!HudGlass.begin(graphics, ModuleId.CUSTOM_IMAGE, imgW, imgH, sw, sh, 1.0F)) return;
		if (img.texture() != null) {
			int a = Math.round(Mth.clamp(cfg.customImageOpacity, 0.1F, 1.0F) * 255.0F);
			Render2D.drawTexture(graphics, img.texture(), 0.0F, 0.0F, imgW, imgH, (a << 24) | 0x00FFFFFF);
		} else {
			HudGlass.background(graphics, ModuleId.CUSTOM_IMAGE, 0.0F, 0.0F, 96.0F, 36.0F, HudGlass.RADIUS_CARD - 1.0F, accent);
			regular.drawString(graphics, tr("No PNG", "Brak PNG"), 10.0F, 8.0F, 7.5F, MagneticTheme.TEXT_PRIMARY);
			regular.drawString(graphics, "hud-images/", 10.0F, 19.0F, 7.0F, HudGlass.LABEL);
		}
		HudGlass.end(graphics);
	}

	private static final HudGlass.CachedText CUSTOM_TEXT = new HudGlass.CachedText();

	public static void renderCustomText(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		String raw = MagneticModules.config().customTextFormat;
		if (raw == null || raw.isBlank()) raw = "Magnetic Client";
		// Variables ({fps}, {x}, {time}...) are re-expanded at most every 100 ms
		if (CUSTOM_TEXT.stale((System.currentTimeMillis() / 100L) ^ ((long) raw.hashCode() << 32), 0L)) {
			String expanded = expandVariables(mc, raw);
			CUSTOM_TEXT.set(expanded, bold.getWidth(expanded, HudGlass.VALUE_SIZE));
		}
		float w = Math.max(80.0F, CUSTOM_TEXT.width + HudGlass.PAD_X * 2.0F);
		float h = HudGlass.PILL_H;
		if (!HudGlass.begin(graphics, ModuleId.CUSTOM_TEXT, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.CUSTOM_TEXT, globalAccent);
		HudGlass.background(graphics, ModuleId.CUSTOM_TEXT, 0.0F, 0.0F, w, h, HudGlass.RADIUS_PILL, accent);
		bold.drawString(graphics, CUSTOM_TEXT.text, HudGlass.PAD_X, HudGlass.textY(h, HudGlass.VALUE_SIZE), HudGlass.VALUE_SIZE, HudGlass.VALUE);
		HudGlass.end(graphics);
	}

	// ───────────────────────── Simple stats ─────────────────────────

	private static final HudGlass.CachedText DAY_TEXT = new HudGlass.CachedText();

	public static void renderDayCounter(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		long days = mc.level != null ? Math.max(0L, mc.level.getDefaultClockTime() / 24000L) : 0L;
		if (DAY_TEXT.stale(days, 0L)) {
			String t = Long.toString(days);
			DAY_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		statPill(graphics, regular, bold, ModuleId.DAY_COUNTER, sw, sh, globalAccent, 1.0F, 70.0F,
			tr("DAY", "DZIEŃ"), DAY_TEXT, HudGlass.VALUE);
	}

	public static void renderDirectionCompass(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											  float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float w = 220.0F;
		float h = 26.0F;
		if (!HudGlass.begin(graphics, ModuleId.DIRECTION_HUD, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.DIRECTION_HUD, globalAccent);
		HudGlass.background(graphics, ModuleId.DIRECTION_HUD, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD - 1.0F, accent);

		float yaw = Mth.wrapDegrees(mc.player.getYRot());
		float pxPerDeg = 1.65F;
		float cx = w * 0.5F;
		// Centre marker with soft glow
		Render2D.drawRoundedRect(graphics, cx - 2.0F, 2.0F, 4.0F, 7.0F, 2.0F, Render2D.withAlpha(accent, 50));
		Render2D.drawRoundedRect(graphics, cx - 0.75F, 2.5F, 1.5F, 6.0F, 0.75F, accent);

		String[] dirs = COMPASS_DIRS;
		for (int i = 0; i < dirs.length; i++) {
			float angle = i * 45.0F;
			if (angle > 180.0F) angle -= 360.0F;
			float delta = Mth.wrapDegrees(angle - yaw);
			float x = cx + delta * pxPerDeg;
			if (x >= 12.0F && x <= w - 12.0F) {
				boolean major = (i % 2 == 0);
				// Fade labels towards the edges of the glass strip
				float edge = Mth.clamp(Math.min(x - 12.0F, w - 12.0F - x) / 34.0F, 0.0F, 1.0F);
				String lbl = dirs[i];
				SmoothFontRenderer f = major ? bold : regular;
				float size = major ? 8.4F : 6.8F;
				float lw = f.getWidth(lbl, size);
				int col = major ? HudGlass.VALUE : HudGlass.LABEL;
				f.drawString(graphics, lbl, x - lw * 0.5F, major ? 11.0F : 12.0F, size, Render2D.multiplyAlpha(col, edge));
			}
		}
		// Minor tick marks every 15°
		for (int deg = -180; deg < 180; deg += 15) {
			if (deg % 45 == 0) continue;
			float x = cx + Mth.wrapDegrees(deg - yaw) * pxPerDeg;
			if (x >= 14.0F && x <= w - 14.0F) {
				float edge = Mth.clamp(Math.min(x - 14.0F, w - 14.0F - x) / 34.0F, 0.0F, 1.0F);
				Render2D.drawRoundedRect(graphics, x - 0.5F, h - 7.0F, 1.0F, 3.0F, 0.5F, Render2D.multiplyAlpha(0x40FFFFFF, edge));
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
					Render2D.drawCircleFilled(graphics, wx, 6.0F, 4.2F, Render2D.withAlpha(wp.color, 60));
					Render2D.drawCircleFilled(graphics, wx, 6.0F, 2.6F, 0xFF000000 | wp.color);
				}
			}
		}
		HudGlass.end(graphics);
	}

	private static final String[] COMPASS_DIRS = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
	private static final HudGlass.CachedText FACING_TEXT = new HudGlass.CachedText();

	public static void renderFacingHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
									   float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float yaw = Mth.wrapDegrees(mc.player.getYRot());
		boolean axis = MagneticModules.config().facingShowAxis;
		int idx = Math.floorMod(Math.round(yaw / 45.0F), 8);
		if (FACING_TEXT.stale(idx | (axis ? 16 : 0), 0L)) {
			String t = axis ? detailedFacing(yaw) : shortFacing(yaw);
			FACING_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		statPill(graphics, regular, bold, ModuleId.FACING_HUD, sw, sh, globalAccent, 1.0F, 76.0F,
			tr("FACING", "KIERUNEK"), FACING_TEXT, HudGlass.VALUE);
	}

	private static final HudGlass.CachedText ENTITY_TEXT = new HudGlass.CachedText();
	private static long lastEntityCountMs = 0L;

	public static void renderEntityCounter(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										   float sw, float sh, int globalAccent) {
		long now = System.currentTimeMillis();
		if (now - lastEntityCountMs >= 250L || ENTITY_TEXT.text.isEmpty()) {
			lastEntityCountMs = now;
			String stats = McCompat.getEntityStatistics(mc);
			String value;
			if (stats != null && stats.startsWith("E:")) {
				value = stats.substring(2).trim();
				int comma = value.indexOf(',');
				if (comma > 0) value = value.substring(0, comma).trim();
			} else {
				int loaded = 0;
				if (mc.level != null) {
					for (var ignored : mc.level.entitiesForRendering()) loaded++;
				}
				value = Integer.toString(loaded);
			}
			if (ENTITY_TEXT.stale(value.hashCode(), 0L)) {
				ENTITY_TEXT.set(value, bold.getWidth(value, HudGlass.VALUE_SIZE));
			}
		}
		statPill(graphics, regular, bold, ModuleId.ENTITY_COUNTER, sw, sh, globalAccent, 1.0F, 84.0F,
			tr("ENTITIES", "BYTY"), ENTITY_TEXT, HudGlass.VALUE);
	}

	private static final HudGlass.CachedText TNT_TEXT = new HudGlass.CachedText();
	private static int lastTntColor = MagneticTheme.TEXT_PRIMARY;

	public static void renderTntCountdownHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											 float sw, float sh, int globalAccent) {
		TntCountdownHelper.TntInfo tnt = TntCountdownHelper.getNearest(mc);
		if (tnt != null) {
			if (TNT_TEXT.stale(Math.round(tnt.secondsLeft() * 100.0F), 100L) || TNT_TEXT.text.isEmpty()) {
				String t = String.format(Locale.ROOT, "%.2fs", tnt.secondsLeft());
				TNT_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
			}
			lastTntColor = TntCountdownHelper.colorForFuse(tnt.secondsLeft());
		} else if (TNT_TEXT.text.isEmpty()) {
			TNT_TEXT.set("--", bold.getWidth("--", HudGlass.VALUE_SIZE));
		}
		float presence = HudGlass.presence(ModuleId.TNT_COUNTDOWN, tnt != null);
		statPill(graphics, regular, bold, ModuleId.TNT_COUNTDOWN, sw, sh, globalAccent, presence, 80.0F,
			"TNT", TNT_TEXT, lastTntColor);
	}

	private static final HudGlass.CachedText WEATHER_TEXT = new HudGlass.CachedText();

	public static void renderWeatherHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		int kind = 0; // 0 clear, 1 rain, 2 snow, 3 thunder
		if (MagneticModules.isEnabled(ModuleId.TIME_WEATHER_CHANGER) && !"VANILLA".equals(MagneticModules.config().weatherOverride)) {
			String ov = MagneticModules.config().weatherOverride;
			if ("THUNDER".equals(ov)) kind = 3;
			else if ("RAIN".equals(ov)) kind = 1;
		} else if (mc.level != null) {
			if (mc.level.isThundering()) kind = 3;
			else if (mc.level.isRaining()) {
				kind = (mc.player != null && mc.level.getBiome(mc.player.blockPosition()).value()
					.coldEnoughToSnow(mc.player.blockPosition(), mc.level.getSeaLevel())) ? 2 : 1;
			}
		}
		if (WEATHER_TEXT.stale(kind | langBit(), 0L)) {
			String t = switch (kind) {
				case 1 -> tr("Rain", "Deszcz");
				case 2 -> tr("Snow", "Śnieg");
				case 3 -> tr("Thunder", "Burza");
				default -> tr("Clear", "Czysto");
			};
			WEATHER_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		int col = switch (kind) {
			case 1, 2 -> 0xFF7DD3FC;
			case 3 -> 0xFFC4B5FD;
			default -> 0xFFFDE68A;
		};
		statPill(graphics, regular, bold, ModuleId.WEATHER_HUD, sw, sh, globalAccent, 1.0F, 86.0F,
			tr("WEATHER", "POGODA"), WEATHER_TEXT, col);
	}

	private static final HudGlass.CachedText SPEED_TEXT = new HudGlass.CachedText();

	public static void renderSpeedometer(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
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
		if (SPEED_TEXT.stale(Math.round(smoothedSpeed * 100.0F), 100L) || SPEED_TEXT.text.isEmpty()) {
			String t = String.format(Locale.ROOT, "%.2f m/s", smoothedSpeed);
			SPEED_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		statPill(graphics, regular, bold, ModuleId.SPEEDOMETER, sw, sh, globalAccent, 1.0F, 96.0F,
			tr("SPEED", "PRĘDKOŚĆ"), SPEED_TEXT, HudGlass.VALUE);
	}

	private static final HudGlass.CachedText SAT_TEXT = new HudGlass.CachedText();

	public static void renderSaturationHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
										   float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float sat = mc.player.getFoodData().getSaturationLevel();
		boolean showEx = MagneticModules.config().saturationShowExhaustion;
		if (SAT_TEXT.stale(Math.round(sat * 10.0F), 0L)) {
			String t = String.format(Locale.ROOT, "%.1f", sat);
			SAT_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		String label = tr("SATURATION", "NASYCENIE");
		float labelW = regular.getWidth(label, HudGlass.LABEL_SIZE);
		float w = Math.max(100.0F, HudGlass.statWidth(labelW, SAT_TEXT.width));
		float h = showEx ? 32.0F : 28.0F;
		if (!HudGlass.begin(graphics, ModuleId.SATURATION_HUD, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SATURATION_HUD, globalAccent);
		HudGlass.background(graphics, ModuleId.SATURATION_HUD, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD - 1.0F, accent);
		HudGlass.stat(graphics, regular, bold, w, 20.0F, label, labelW, SAT_TEXT.text, SAT_TEXT.width, 0xFFFDE68A);
		HudGlass.bar(graphics, HudGlass.PAD_X, 19.5F, w - HudGlass.PAD_X * 2.0F, 2.5F, sat / 20.0F, 0xFFFACC15);
		if (showEx) {
			float hungerFrac = Mth.clamp(mc.player.getFoodData().getFoodLevel() / 20.0F, 0.0F, 1.0F);
			HudGlass.bar(graphics, HudGlass.PAD_X, 25.0F, w - HudGlass.PAD_X * 2.0F, 2.0F, hungerFrac, 0xFFFB923C);
		}
		HudGlass.end(graphics);
	}

	// ───────────────────────── Server address ─────────────────────────

	private static final HudGlass.CachedText SERVER_TEXT = new HudGlass.CachedText();
	private static final HudGlass.CachedText PING_TEXT = new HudGlass.CachedText();

	public static void renderServerAddress(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											 float sw, float sh, int globalAccent) {
		var cfg = MagneticModules.config();
		boolean remote = mc.getCurrentServer() != null;
		String ip = remote ? mc.getCurrentServer().ip : null;
		boolean hidden = cfg.serverAddressStreamerHide && remote;
		long key = (remote ? ip.hashCode() : 1L << 40) ^ (hidden ? 1L << 41 : 0L) ^ langBit();
		if (SERVER_TEXT.stale(key, 0L)) {
			String t = !remote ? "Singleplayer" : (hidden ? tr("Server (hidden)", "Serwer (ukryty)") : ip);
			SERVER_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
		}
		int ping = resolvePing(mc);
		boolean showPing = cfg.serverAddressShowPing && ping >= 0;
		if (showPing && PING_TEXT.stale(ping, 0L)) {
			String t = ping + " ms";
			PING_TEXT.set(t, regular.getWidth(t, 7.0F));
		}
		float dotSpace = 9.0F;
		float w = Math.max(100.0F, HudGlass.PAD_X + dotSpace + SERVER_TEXT.width + (showPing ? 10.0F + PING_TEXT.width : 0.0F) + HudGlass.PAD_X);
		float h = HudGlass.PILL_H;
		if (!HudGlass.begin(graphics, ModuleId.SERVER_ADDRESS, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SERVER_ADDRESS, globalAccent);
		HudGlass.background(graphics, ModuleId.SERVER_ADDRESS, 0.0F, 0.0F, w, h, HudGlass.RADIUS_PILL, accent);
		int pingCol = !showPing ? accent : (ping < 70 ? 0xFF4ADE80 : (ping < 140 ? 0xFFFACC15 : 0xFFEF4444));
		Render2D.drawCircleFilled(graphics, HudGlass.PAD_X + 2.5F, h * 0.5F, 4.2F, Render2D.withAlpha(pingCol, 50));
		Render2D.drawCircleFilled(graphics, HudGlass.PAD_X + 2.5F, h * 0.5F, 2.4F, pingCol);
		bold.drawString(graphics, SERVER_TEXT.text, HudGlass.PAD_X + dotSpace, HudGlass.textY(h, HudGlass.VALUE_SIZE), HudGlass.VALUE_SIZE, HudGlass.VALUE);
		if (showPing) {
			regular.drawString(graphics, PING_TEXT.text, w - HudGlass.PAD_X - PING_TEXT.width, HudGlass.textY(h, 7.0F) + 0.4F, 7.0F, HudGlass.LABEL);
		}
		HudGlass.end(graphics);
	}

	// ───────────────────────── Player head / skin preview ─────────────────────────

	private static final HudGlass.CachedText HEAD_NAME = new HudGlass.CachedText();

	public static void renderPlayerHead(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		boolean showName = MagneticModules.config().playerHeadShowName;
		String name = mc.player.getName().getString();
		if (HEAD_NAME.stale(name.hashCode(), 0L)) {
			HEAD_NAME.set(name, bold.getWidth(name, HudGlass.VALUE_SIZE));
		}
		float h = 28.0F;
		float w = showName ? Math.max(80.0F, 32.0F + HEAD_NAME.width + HudGlass.PAD_X) : h;
		if (!HudGlass.begin(graphics, ModuleId.PLAYER_HEAD, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.PLAYER_HEAD, globalAccent);
		HudGlass.background(graphics, ModuleId.PLAYER_HEAD, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD - 1.0F, accent);
		Render2D.drawRoundedPanel(graphics, 4.0F, 4.0F, 20.0F, 20.0F, 5.0F, 0x14FFFFFF, Render2D.withAlpha(accent, 70));
		PlayerFaceExtractor.extractRenderState(graphics, mc.player.getSkin(), 5, 5, 18);
		if (showName) {
			bold.drawString(graphics, HEAD_NAME.text, 31.0F, HudGlass.textY(h, HudGlass.VALUE_SIZE), HudGlass.VALUE_SIZE, HudGlass.VALUE);
		}
		HudGlass.end(graphics);
	}

	private static final Vector2f SKIN_P0 = new Vector2f();
	private static final Vector2f SKIN_P1 = new Vector2f();

	/**
	 * 3D paperdoll. {@code GuiGraphicsExtractor.entity(...)} (used by
	 * {@link InventoryScreen#extractEntityInInventoryFollowsMouse}) submits a picture-in-picture state with
	 * ABSOLUTE GUI coordinates and ignores the pose stack — passing widget-local coordinates (as before) drew the
	 * model near the screen corner while the glass card sat at the widget position. The card's inner rectangle is
	 * therefore transformed through the current pose (position, HUD scale) into absolute GUI pixels here; the
	 * entity size is scaled by the same factor, so the model stays centred and enclosed at any position / scale.
	 */
	public static void renderPlayerSkinPreview(Minecraft mc, GuiGraphicsExtractor graphics, float sw, float sh, int globalAccent) {
		if (mc.player == null) return;
		float w = 56.0F;
		float h = 76.0F;
		if (!HudGlass.begin(graphics, ModuleId.PLAYER_SKIN_PREVIEW, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.PLAYER_SKIN_PREVIEW, globalAccent);
		HudGlass.background(graphics, ModuleId.PLAYER_SKIN_PREVIEW, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD, accent);
		// Soft contact shadow + accent floor glow under the feet
		Render2D.drawRoundedRect(graphics, w * 0.5F - 15.0F, h - 9.5F, 30.0F, 4.0F, 2.0F, 0x38000000);
		Render2D.drawRoundedRect(graphics, w * 0.5F - 10.0F, h - 8.5F, 20.0F, 2.0F, 1.0F, Render2D.withAlpha(accent, 40));

		float inset = 3.0F;
		float lx0 = inset;
		float ly0 = inset + 1.0F;
		float lx1 = w - inset;
		float ly1 = h - inset;
		graphics.pose().transformPosition(lx0, ly0, SKIN_P0);
		graphics.pose().transformPosition(lx1, ly1, SKIN_P1);
		int x0 = Math.round(Math.min(SKIN_P0.x, SKIN_P1.x));
		int y0 = Math.round(Math.min(SKIN_P0.y, SKIN_P1.y));
		int x1 = Math.round(Math.max(SKIN_P0.x, SKIN_P1.x));
		int y1 = Math.round(Math.max(SKIN_P0.y, SKIN_P1.y));
		float pixelScale = (y1 - y0) / Math.max(1.0F, ly1 - ly0);
		int size = Math.max(4, Math.round(29.0F * pixelScale));
		if (x1 - x0 >= 8 && y1 - y0 >= 8) {
			// Slight 3/4 view; the head follows the player's pitch
			float cx = (x0 + x1) * 0.5F;
			float cy = (y0 + y1) * 0.5F;
			float pitch = Mth.clamp(mc.player.getXRot(), -40.0F, 40.0F);
			float fakeMouseX = cx - 16.0F * pixelScale;
			float fakeMouseY = cy - 12.0F * pixelScale + pitch * 0.6F * pixelScale;
			InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, x0, y0, x1, y1, size, 0.0625F, fakeMouseX, fakeMouseY, mc.player);
		}
		HudGlass.end(graphics);
	}

	// ───────────────────────── Mouse strokes / shield ─────────────────────────

	public static void renderMouseStrokes(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer bold,
										  float sw, float sh, int globalAccent) {
		float w = 84.0F;
		float h = 64.0F;
		long elapsed = System.currentTimeMillis() - lastMouseMoveMs;
		if (elapsed > 60L) {
			float decay = (float) Math.pow(0.84, Math.min(20.0, elapsed / 16.0));
			mouseCursorX *= decay;
			mouseCursorY *= decay;
		}
		if (!HudGlass.begin(graphics, ModuleId.MOUSE_STROKES, w, h, sw, sh, 1.0F)) return;
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.MOUSE_STROKES, globalAccent);
		HudGlass.background(graphics, ModuleId.MOUSE_STROKES, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD, accent);

		boolean lmb = mc.mouseHandler.isLeftPressed();
		boolean rmb = mc.mouseHandler.isRightPressed();
		String l = tr("LMB", "LPM");
		String r = tr("RMB", "PPM");
		drawMiniKey(graphics, bold, 5.0F, 5.0F, 35.0F, 16.0F, l, lmb, accent);
		drawMiniKey(graphics, bold, 44.0F, 5.0F, 35.0F, 16.0F, r, rmb, accent);

		float padX = 5.0F;
		float padY = 24.0F;
		float padW = w - 10.0F;
		float padH = 35.0F;
		Render2D.drawRoundedPanel(graphics, padX, padY, padW, padH, 7.0F, 0x1A000000, 0x12FFFFFF);
		float cx = padX + padW * 0.5F;
		float cy = padY + padH * 0.5F;
		Render2D.drawRoundedRect(graphics, cx - 0.5F, padY + 4.0F, 1.0F, padH - 8.0F, 0.5F, 0x10FFFFFF);
		Render2D.drawRoundedRect(graphics, padX + 4.0F, cy - 0.5F, padW - 8.0F, 1.0F, 0.5F, 0x10FFFFFF);
		Render2D.drawLine(graphics, cx, cy, cx + mouseCursorX, cy + mouseCursorY, 1.5F, Render2D.withAlpha(accent, 140));
		Render2D.drawCircleFilled(graphics, cx + mouseCursorX, cy + mouseCursorY, 5.0F, Render2D.withAlpha(accent, 50));
		Render2D.drawCircleFilled(graphics, cx + mouseCursorX, cy + mouseCursorY, 3.0F, accent);
		HudGlass.end(graphics);
	}

	private static void drawMiniKey(GuiGraphicsExtractor graphics, SmoothFontRenderer bold, float x, float y, float w, float h,
									String label, boolean down, int accent) {
		Render2D.drawRoundedPanel(graphics, x, y, w, h, 6.0F,
			down ? Render2D.withAlpha(accent, 190) : 0x14FFFFFF, down ? Render2D.withAlpha(accent, 240) : 0x14FFFFFF);
		float tw = bold.getWidth(label, 7.0F);
		bold.drawString(graphics, label, x + (w - tw) * 0.5F, y + HudGlass.textY(h, 7.0F), 7.0F,
			down ? MagneticTheme.contrastTextOn(accent) : MagneticTheme.TEXT_PRIMARY);
	}

	private static final HudGlass.CachedText SHIELD_TEXT = new HudGlass.CachedText();
	private static int lastShieldColor = 0xFF4ADE80;
	private static float lastShieldFrac = 1.0F;

	public static void renderShieldStatusHud(Minecraft mc, GuiGraphicsExtractor graphics, SmoothFontRenderer regular, SmoothFontRenderer bold,
											 float sw, float sh, int globalAccent) {
		if (!MagneticModules.config().shieldShowHud || mc.player == null) return;
		boolean hasShield = mc.player.getMainHandItem().is(Items.SHIELD) || mc.player.getOffhandItem().is(Items.SHIELD);
		float cooldown = mc.player.getCooldowns().getCooldownPercent(SHIELD_STACK, 0.0F);
		boolean visible = hasShield || cooldown > 0.0F;
		float presence = HudGlass.presence(ModuleId.SHIELD_STATUS, visible);
		int accent = MagneticModules.resolveWidgetAccent(ModuleId.SHIELD_STATUS, globalAccent);
		if (visible) {
			boolean blocked = cooldown > 0.0F;
			boolean blocking = mc.player.isBlocking();
			long key = blocked ? Math.round(cooldown * 50.0F) : (blocking ? -2L : -3L);
			if (SHIELD_TEXT.stale(key ^ langBit(), 0L)) {
				String t = blocked ? String.format(Locale.ROOT, "%.1fs", cooldown * 5.0F)
					: (blocking ? tr("Active", "Aktywna") : tr("Ready", "Gotowa"));
				SHIELD_TEXT.set(t, bold.getWidth(t, HudGlass.VALUE_SIZE));
			}
			lastShieldColor = blocked ? 0xFFEF4444 : (blocking ? accent : 0xFF4ADE80);
			lastShieldFrac = 1.0F - cooldown;
		}
		String label = tr("SHIELD", "TARCZA");
		float labelW = regular.getWidth(label, HudGlass.LABEL_SIZE);
		float w = Math.max(92.0F, HudGlass.statWidth(labelW, SHIELD_TEXT.width));
		float h = 28.0F;
		if (!HudGlass.begin(graphics, ModuleId.SHIELD_STATUS, w, h, sw, sh, presence)) return;
		HudGlass.background(graphics, ModuleId.SHIELD_STATUS, 0.0F, 0.0F, w, h, HudGlass.RADIUS_CARD - 1.0F, accent);
		HudGlass.stat(graphics, regular, bold, w, 20.0F, label, labelW, SHIELD_TEXT.text, SHIELD_TEXT.width, lastShieldColor);
		HudGlass.bar(graphics, HudGlass.PAD_X, 19.5F, w - HudGlass.PAD_X * 2.0F, 2.5F, lastShieldFrac, lastShieldColor);
		HudGlass.end(graphics);
	}

	// ───────────────────────── Helpers ─────────────────────────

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
		if (mc.level == null || mc.player == null) return tr("Plains", "Równiny");
		Holder<Biome> holder = mc.level.getBiome(mc.player.blockPosition());
		return holder.unwrap()
			.map(k -> Component.translatable("biome." + k.identifier().getNamespace() + "." + k.identifier().getPath()).getString(),
				b -> tr("Unknown", "Nieznany"));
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
		return COMPASS_DIRS[idx];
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
