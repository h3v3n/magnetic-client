package com.example.client.compat;

import com.example.client.ui.SingleLineTextField;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.Panorama;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.component.ResolvableProfile;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Version-specific Minecraft API bridge for MC 26.1.2.
 */
public final class McCompat {
	private McCompat() {
	}

	public static InputConstants.Type keyType() {
		return InputConstants.Type.KEYSYM;
	}

	public static boolean isKeyDown(Minecraft mc, int keyCode) {
		if (mc == null || mc.getWindow() == null) {
			return false;
		}
		return InputConstants.isKeyDown(mc.getWindow(), keyCode);
	}

	public static @Nullable Screen screen(Minecraft mc) {
		return mc.screen;
	}

	public static void setScreen(Minecraft mc, @Nullable Screen screen) {
		mc.setScreen(screen);
	}

	public static boolean isHudHidden(Minecraft mc) {
		return mc.options.hideGui;
	}

	public static void toggleHudHidden(Minecraft mc) {
		mc.options.hideGui = !mc.options.hideGui;
	}

	public static ChatComponent getChat(Minecraft mc) {
		return mc.gui.getChat();
	}

	public static void addChatMessage(Minecraft mc, Component message) {
		mc.gui.getChat().addClientSystemMessage(message);
	}

	public static float getMonitorRefreshHz(Window window) {
		VideoMode mode = window.getPreferredFullscreenVideoMode().orElse(null);
		if (mode == null) {
			Monitor monitor = window.findBestMonitor();
			if (monitor != null) {
				mode = monitor.getCurrentMode();
			}
		}
		if (mode != null && mode.getRefreshRate() >= 24.0F && mode.getRefreshRate() <= 1000.0F) {
			return mode.getRefreshRate();
		}
		return 0.0F;
	}

	public static Identifier getMobEffectSprite(Holder<MobEffect> effect) {
		return Gui.getMobEffectSprite(effect);
	}

	public static @Nullable String getEntityStatistics(Minecraft mc) {
		return mc.levelRenderer != null ? mc.levelRenderer.getEntityStatistics() : null;
	}

	/** First-person arm swing progress (0..1), a.k.a. swingProgress / attackAnim. */
	public static float swingProgress(net.minecraft.world.entity.LivingEntity entity, float partialTicks) {
		return entity.getAttackAnim(partialTicks);
	}

	/**
	 * Singleplayer "share" screen from the pause menu: Open to LAN (26.1.2) / World Options (26.3).
	 * Returns {@code null} when unavailable (multiplayer, already published...).
	 */
	public static @Nullable Screen createWorldShareScreen(Minecraft mc, Screen parent) {
		if (mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null && !mc.getSingleplayerServer().isPublished()) {
			return new net.minecraft.client.gui.screens.ShareToLanScreen(parent);
		}
		return null;
	}

	public static String worldShareLabel() {
		return com.example.client.ui.MagneticI18n.tr("Open to LAN", "Udostępnij w LAN");
	}

	public static float worldPartialTicks(Minecraft mc, LevelRenderContext ctx) {
		return mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
	}

	/** Version-neutral {@code submitModel} (26.1.2 has an extra crumbling-overlay argument). */
	public static <S> void submitModel(OrderedSubmitNodeCollector collector, net.minecraft.client.model.Model<? super S> model, S state,
									   PoseStack poseStack, RenderType renderType, int light, int overlay, int color) {
		collector.submitModel(model, state, poseStack, renderType, light, overlay, color,
			(net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay) null);
	}

	public static void submitModelPart(OrderedSubmitNodeCollector collector, ModelPart part, PoseStack poseStack,
									   RenderType renderType, int light, int overlay, int color) {
		collector.submitModelPart(part, poseStack, renderType, light, overlay, null, color, null);
	}

	public static Screen createOptionsScreen(Screen parent, Minecraft mc) {
		return new OptionsScreen(parent, mc.options, true);
	}

	public static void onTextInputFocusChange(Minecraft mc, SingleLineTextField field, boolean focused) {
		mc.textInputManager().onTextInputFocusChange(focused);
	}

	public static void extractPlayerFace(Minecraft mc, GuiGraphicsExtractor graphics,
										  ResolvableProfile profile, int x, int y, int size) {
		PlayerSkin skin = DefaultPlayerSkin.get(profile.partialProfile());
		if (mc.getSkinManager() != null) {
			PlayerSkin lookedUp = mc.getSkinManager().createLookup(profile.partialProfile(), true).get();
			if (lookedUp != null) {
				skin = lookedUp;
			}
		}
		PlayerFaceExtractor.extractRenderState(graphics, skin, x, y, size);
	}

	public static void renderPanorama(Panorama panorama, GuiGraphicsExtractor graphics, int width, int height) {
		panorama.extractRenderState(graphics, width, height, true);
	}

	public static boolean isForeignKeyCode(int code) {
		return (code >= 4 && code <= 43) || (code >= 224 && code <= 231);
	}

	public static int normalizeKeyCode(int code, int defaultCode) {
		if (code <= 0) {
			return defaultCode;
		}
		if (code >= 4 && code <= 29) {
			return 'A' + (code - 4);
		}
		if (code >= 30 && code <= 38) {
			return '1' + (code - 30);
		}
		return switch (code) {
			case 39 -> '0';
			case 40 -> InputConstants.KEY_RETURN;
			case 41 -> InputConstants.KEY_ESCAPE;
			case 42 -> InputConstants.KEY_BACKSPACE;
			case 43 -> InputConstants.KEY_TAB;
			case 224 -> InputConstants.KEY_LCONTROL;
			case 225 -> InputConstants.KEY_LSHIFT;
			case 226 -> InputConstants.KEY_LALT;
			case 228 -> InputConstants.KEY_RCONTROL;
			case 229 -> InputConstants.KEY_RSHIFT;
			case 230 -> InputConstants.KEY_RALT;
			default -> isForeignKeyCode(code) ? defaultCode : code;
		};
	}

	public static int resolveKeyNameOrCode(@Nullable String keyName, int legacyCode, int defaultCode) {
		if (keyName != null && !keyName.isBlank()) {
			try {
				InputConstants.Key k = InputConstants.getKey(keyName);
				if (k != null && k.getType() == keyType() && k.getValue() > 0 && !isForeignKeyCode(k.getValue())) {
					return k.getValue();
				}
			} catch (Throwable ignored) {
			}
		}
		return normalizeKeyCode(legacyCode, defaultCode);
	}

	public static String keyCodeToName(int code, String fallbackName) {
		if (code <= 0) {
			return fallbackName;
		}
		try {
			return keyType().getOrCreate(code).getName();
		} catch (Throwable ignored) {
			return fallbackName;
		}
	}

	public static void openPath(java.nio.file.Path path) {
		net.minecraft.util.Util.getPlatform().openFile(path.toFile());
	}

	public static @Nullable Identifier loadPackIcon(Pack pack, Minecraft mc) {
		try (PackResources res = pack.open()) {
			net.minecraft.server.packs.resources.IoSupplier<java.io.InputStream> sup = res.getRootResource("pack.png");
			if (sup == null) {
				return null;
			}
			try (java.io.InputStream in = sup.get()) {
				com.mojang.blaze3d.platform.NativeImage img = com.mojang.blaze3d.platform.NativeImage.read(in);
				String safe = pack.getId().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
				Identifier iconId = Identifier.fromNamespaceAndPath("magnetic-client", "textures/pack_icon/" + safe + ".png");
				mc.getTextureManager().register(iconId, new net.minecraft.client.renderer.texture.DynamicTexture(() -> "pack_" + safe, img));
				return iconId;
			}
		} catch (Throwable ignored) {
			return null;
		}
	}

	public static int[] getIntRangeBounds(OptionInstance<Integer> opt) {
		try {
			Object values = opt.values();
			var mMin = values.getClass().getMethod("minInclusive");
			var mMax = values.getClass().getMethod("maxInclusive");
			mMin.setAccessible(true);
			mMax.setAccessible(true);
			return new int[]{((Number) mMin.invoke(values)).intValue(), ((Number) mMax.invoke(values)).intValue()};
		} catch (Throwable ignored) {
		}
		return new int[]{0, 100};
	}

	@SuppressWarnings("unchecked")
	public static <T> List<T> getCycleableValues(OptionInstance<T> opt) {
		List<T> vals = new ArrayList<>();
		try {
			Object values = opt.values();
			var mSup = values.getClass().getMethod("valueListSupplier");
			mSup.setAccessible(true);
			Object sup = mSup.invoke(values);
			var mSel = sup.getClass().getMethod("getSelectedList");
			mSel.setAccessible(true);
			Object list = mSel.invoke(sup);
			if (list instanceof List<?> l) {
				vals.addAll((List<T>) l);
			}
		} catch (Throwable ignored) {
		}
		return vals;
	}
}
