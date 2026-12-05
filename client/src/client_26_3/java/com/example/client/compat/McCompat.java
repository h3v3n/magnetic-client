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
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.Panorama;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.component.ResolvableProfile;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Version-specific Minecraft API bridge for MC 26.3.
 */
public final class McCompat {
	private McCompat() {
	}

	public static InputConstants.Type keyType() {
		return InputConstants.Type.KEYBOARD;
	}

	public static boolean isKeyDown(Minecraft mc, int keyCode) {
		return InputConstants.isKeyDown(keyCode);
	}

	public static @Nullable Screen screen(Minecraft mc) {
		return mc.gui.screen();
	}

	public static void setScreen(Minecraft mc, @Nullable Screen screen) {
		mc.gui.setScreen(screen);
	}

	public static boolean isHudHidden(Minecraft mc) {
		return mc.gui.hud.isHidden();
	}

	public static void toggleHudHidden(Minecraft mc) {
		mc.gui.hud.toggle();
	}

	public static ChatComponent getChat(Minecraft mc) {
		return mc.gui.hud.getChat();
	}

	public static void addChatMessage(Minecraft mc, Component message) {
		mc.gui.hud.getChat().addClientSystemMessage(message);
	}

	public static float getMonitorRefreshHz(Window window) {
		VideoMode mode = window.getActiveVideoMode();
		if (mode == null) {
			Monitor monitor = window.findBestMonitor();
			if (monitor != null) {
				mode = monitor.currentMode();
			}
		}
		if (mode != null && mode.getRefreshRate() >= 24.0F && mode.getRefreshRate() <= 1000.0F) {
			return mode.getRefreshRate();
		}
		return 0.0F;
	}

	public static Identifier getMobEffectSprite(Holder<MobEffect> effect) {
		return Hud.getMobEffectSprite(effect);
	}

	public static @Nullable String getEntityStatistics(Minecraft mc) {
		return mc.levelExtractor != null ? mc.levelExtractor.entityStatistics() : null;
	}

	/** First-person arm swing progress (0..1), a.k.a. swingProgress / attackAnim. */
	public static float swingProgress(net.minecraft.world.entity.LivingEntity entity, float partialTicks) {
		return entity.getSwingAnimation(partialTicks);
	}

	/**
	 * Singleplayer "share" screen from the pause menu: Open to LAN (26.1.2) / World Options (26.3).
	 * Returns {@code null} when unavailable (multiplayer, already published...).
	 */
	public static @Nullable Screen createWorldShareScreen(Minecraft mc, Screen parent) {
		if (mc.getSingleplayerServer() != null && mc.level != null) {
			return new net.minecraft.client.gui.screens.WorldOptionsScreen(parent, mc.level);
		}
		return null;
	}

	public static String worldShareLabel() {
		return com.example.client.ui.MagneticI18n.tr("World Options", "Opcje świata");
	}

	public static float worldPartialTicks(Minecraft mc, LevelRenderContext ctx) {
		return ctx.levelState().worldPartialTicks;
	}

	/** Version-neutral {@code submitModel} (26.1.2 has an extra crumbling-overlay argument). */
	public static <S> void submitModel(OrderedSubmitNodeCollector collector, net.minecraft.client.model.Model<? super S> model, S state,
									   PoseStack poseStack, RenderType renderType, int light, int overlay, int color) {
		collector.submitModel(model, state, poseStack, renderType, light, overlay, color);
	}

	public static void submitModelPart(OrderedSubmitNodeCollector collector, ModelPart part, PoseStack poseStack,
									   RenderType renderType, int light, int overlay, int color) {
		collector.submitModelPart(part, poseStack, renderType, light, overlay, null, color, 0);
	}

	public static Screen createOptionsScreen(Screen parent, Minecraft mc) {
		return new OptionsScreen(parent, mc.options);
	}

	public static void onTextInputFocusChange(Minecraft mc, SingleLineTextField field, boolean focused) {
		mc.textInputManager().onTextInputFocusChange(field, focused);
	}

	public static void extractPlayerFace(Minecraft mc, GuiGraphicsExtractor graphics,
										  ResolvableProfile profile, int x, int y, int size) {
		PlayerFaceExtractor.extractRenderState(graphics, profile, x, y, size);
	}

	public static void renderPanorama(Panorama panorama, GuiGraphicsExtractor graphics, int width, int height) {
		panorama.extractRenderState(graphics, width, height);
	}

	public static boolean isForeignKeyCode(int code) {
		return code >= 340 && code <= 348;
	}

	public static int normalizeKeyCode(int code, int defaultCode) {
		if (code <= 0) {
			return defaultCode;
		}
		return switch (code) {
			case 340 -> InputConstants.KEY_LSHIFT;
			case 341 -> InputConstants.KEY_LCONTROL;
			case 342 -> InputConstants.KEY_LALT;
			case 344 -> InputConstants.KEY_RSHIFT;
			case 345 -> InputConstants.KEY_RCONTROL;
			case 346 -> InputConstants.KEY_RALT;
			default -> code;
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
		com.mojang.blaze3d.Blaze3D.openPath(path);
	}

	public static @Nullable Identifier loadPackIcon(Pack pack, Minecraft mc) {
		try (var res = pack.openMetadata()) {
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
		if (opt.values() instanceof OptionInstance.IntRangeBase ir) {
			return new int[]{ir.minInclusive(), ir.maxInclusive()};
		}
		return new int[]{0, 100};
	}

	public static <T> List<T> getCycleableValues(OptionInstance<T> opt) {
		List<T> vals = new ArrayList<>();
		if (opt.values() instanceof OptionInstance.CycleableValueSet<?> cvs) {
			@SuppressWarnings("unchecked")
			List<T> all = (List<T>) cvs.valueListSupplier().getSelectedList();
			vals.addAll(all);
		}
		return vals;
	}
}
