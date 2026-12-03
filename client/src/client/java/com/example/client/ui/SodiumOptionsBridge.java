package com.example.client.ui;

import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Soft-reflection bridge to Sodium 0.9.x's ConfigManager/OptionPage/StatefulOption API.
 * Extracts all Sodium Video pages (General, Quality, Performance, Advanced, Iris/Shaders if present)
 * and applies changes immediately via Config.applyAllOptions() without requiring Sodium at compile time.
 */
public final class SodiumOptionsBridge {
	private static final Logger LOGGER = LoggerFactory.getLogger("MagneticSodiumBridge");

	public enum OptionKind {
		BOOLEAN,
		INTEGER,
		ENUM
	}

	public static final class BridgedOption {
		public final String pageTitle;
		public final String groupTitle;
		public final String name;
		public final String tooltip;
		public final OptionKind kind;
		public final Object rawOption;
		public final int min;
		public final int max;
		public final int step;
		public final List<EnumChoice> enumChoices;

		BridgedOption(String pageTitle, String groupTitle, String name, String tooltip,
					  OptionKind kind, Object rawOption, int min, int max, int step,
					  List<EnumChoice> enumChoices) {
			this.pageTitle = pageTitle;
			this.groupTitle = groupTitle;
			this.name = name;
			this.tooltip = tooltip;
			this.kind = kind;
			this.rawOption = rawOption;
			this.min = min;
			this.max = max;
			this.step = step;
			this.enumChoices = enumChoices;
		}

		public boolean isEnabled() {
			try {
				Method m = this.rawOption.getClass().getMethod("isEnabled");
				return Boolean.TRUE.equals(m.invoke(this.rawOption));
			} catch (Throwable t) {
				return true;
			}
		}

		public @Nullable Object getValue() {
			try {
				Method m = this.rawOption.getClass().getMethod("getValidatedValue");
				return m.invoke(this.rawOption);
			} catch (Throwable t) {
				return null;
			}
		}

		public String formatValue(@Nullable Object val) {
			if (val == null) return "-";
			if (this.kind == OptionKind.BOOLEAN) {
				return Boolean.TRUE.equals(val) ? MagneticI18n.tr("ON", "WŁ.") : MagneticI18n.tr("OFF", "WYŁ.");
			}
			if (this.kind == OptionKind.INTEGER && val instanceof Integer iv) {
				try {
					Method m = this.rawOption.getClass().getMethod("formatValue", int.class);
					Object comp = m.invoke(this.rawOption, iv);
					if (comp instanceof Component c) {
						return c.getString();
					}
				} catch (Throwable ignored) {
				}
				return String.valueOf(iv);
			}
			if (this.kind == OptionKind.ENUM) {
				for (EnumChoice ch : this.enumChoices) {
					if (ch.value.equals(val)) {
						return ch.label;
					}
				}
			}
			return String.valueOf(val);
		}

		public void setAndApply(Object newValue) {
			try {
				Method modify = findMethod(this.rawOption.getClass(), "modifyValue", 1);
				if (modify != null) {
					modify.invoke(this.rawOption, newValue);
					applyAll();
				}
			} catch (Throwable t) {
				LOGGER.warn("Failed to apply Sodium option '{}'", this.name, t);
			}
		}

		public void resetAndApply() {
			try {
				Method reset = this.rawOption.getClass().getMethod("resetToDefault");
				reset.invoke(this.rawOption);
				applyAll();
			} catch (Throwable t) {
				LOGGER.warn("Failed to reset Sodium option '{}'", this.name, t);
			}
		}
	}

	public record EnumChoice(Object value, String label) {
	}

	public static final class BridgedPage {
		public final String title;
		public final List<BridgedOption> options = new ArrayList<>();

		BridgedPage(String title) {
			this.title = title;
		}
	}

	private SodiumOptionsBridge() {
	}

	private static @Nullable Object getConfigInstance() {
		try {
			Class<?> cm = Class.forName("net.caffeinemc.mods.sodium.client.config.ConfigManager");
			Field f = cm.getField("CONFIG");
			return f.get(null);
		} catch (Throwable t) {
			return null;
		}
	}

	public static boolean isSodiumAvailable() {
		return getConfigInstance() != null;
	}

	public static void applyAll() {
		Object cfg = getConfigInstance();
		if (cfg == null) return;
		try {
			Method apply = cfg.getClass().getMethod("applyAllOptions");
			apply.invoke(cfg);
			try {
				Class<?> scm = Class.forName("net.caffeinemc.mods.sodium.client.SodiumClientMod");
				Object opts = scm.getMethod("options").invoke(null);
				if (opts != null) {
					opts.getClass().getMethod("writeChanges").invoke(opts);
				}
			} catch (Throwable ignored) {
			}
		} catch (Throwable t) {
			LOGGER.warn("Failed to invoke Sodium Config.applyAllOptions()", t);
		}
	}

	public static List<BridgedPage> extractPages() {
		List<BridgedPage> result = new ArrayList<>();
		Object cfg = getConfigInstance();
		if (cfg == null) {
			return result;
		}

		try {
			Class<?> optionPageClass = Class.forName("net.caffeinemc.mods.sodium.client.config.structure.OptionPage");
			Class<?> boolOptClass = Class.forName("net.caffeinemc.mods.sodium.client.config.structure.BooleanOption");
			Class<?> intOptClass = Class.forName("net.caffeinemc.mods.sodium.client.config.structure.IntegerOption");
			Class<?> enumOptClass = Class.forName("net.caffeinemc.mods.sodium.client.config.structure.EnumOption");

			Method getModOptions = cfg.getClass().getMethod("getModOptions");
			List<?> modOpts = (List<?>) getModOptions.invoke(cfg);
			if (modOpts == null) return result;

			for (Object modOpt : modOpts) {
				String modName = String.valueOf(modOpt.getClass().getMethod("name").invoke(modOpt));
				List<?> pages = (List<?>) modOpt.getClass().getMethod("pages").invoke(modOpt);
				if (pages == null) continue;

				for (Object page : pages) {
					if (!optionPageClass.isInstance(page)) continue;
					Component pageComp = (Component) page.getClass().getMethod("name").invoke(page);
					String pageTitle = pageComp != null ? pageComp.getString() : modName;
					if (!"Sodium".equalsIgnoreCase(modName) && !pageTitle.toLowerCase().contains(modName.toLowerCase())) {
						pageTitle = modName + ": " + pageTitle;
					}
					BridgedPage bridgedPage = new BridgedPage(pageTitle);

					List<?> groups = (List<?>) page.getClass().getMethod("groups").invoke(page);
					if (groups == null) continue;

					int groupIdx = 0;
					for (Object group : groups) {
						groupIdx++;
						String groupTitle = "Grupa " + groupIdx;
						try {
							Object gName = group.getClass().getMethod("name").invoke(group);
							if (gName instanceof Component gc && !gc.getString().isBlank()) {
								groupTitle = gc.getString();
							}
						} catch (Throwable ignored) {
						}

						List<?> opts = (List<?>) group.getClass().getMethod("options").invoke(group);
						if (opts == null) continue;

						for (Object opt : opts) {
							BridgedOption bo = convertOption(pageTitle, groupTitle, opt, boolOptClass, intOptClass, enumOptClass);
							if (bo != null) {
								bridgedPage.options.add(bo);
							}
						}
					}

					if (!bridgedPage.options.isEmpty()) {
						result.add(bridgedPage);
					}
				}
			}
		} catch (Throwable t) {
			LOGGER.warn("Failed to extract Sodium config pages", t);
		}
		return result;
	}

	private static @Nullable BridgedOption convertOption(String pageTitle, String groupTitle, Object opt,
														 Class<?> boolOptClass, Class<?> intOptClass, Class<?> enumOptClass) {
		try {
			Component nameComp = (Component) opt.getClass().getMethod("getName").invoke(opt);
			Component tipComp = (Component) opt.getClass().getMethod("getTooltip").invoke(opt);
			String name = nameComp != null ? nameComp.getString() : "Opcja";
			String tooltip = tipComp != null ? tipComp.getString() : "";

			if (boolOptClass.isInstance(opt)) {
				return new BridgedOption(pageTitle, groupTitle, name, tooltip, OptionKind.BOOLEAN, opt, 0, 1, 1, List.of());
			}
			if (intOptClass.isInstance(opt)) {
				Object validator = opt.getClass().getMethod("getSteppedValidator").invoke(opt);
				int min = (int) validator.getClass().getMethod("min").invoke(validator);
				int max = (int) validator.getClass().getMethod("max").invoke(validator);
				int step = Math.max(1, (int) validator.getClass().getMethod("step").invoke(validator));
				return new BridgedOption(pageTitle, groupTitle, name, tooltip, OptionKind.INTEGER, opt, min, max, step, List.of());
			}
			if (enumOptClass.isInstance(opt)) {
				Class<?> enumCls = (Class<?>) opt.getClass().getMethod("getEnumClass").invoke(opt);
				Object[] constants = enumCls.getEnumConstants();
				List<EnumChoice> choices = new ArrayList<>();
				if (constants != null) {
					Method isAllowed = findMethod(opt.getClass(), "isValueAllowed", 1);
					Method elemName = findMethod(opt.getClass(), "getElementName", 1);
					for (Object c : constants) {
						boolean allowed = isAllowed == null || Boolean.TRUE.equals(isAllowed.invoke(opt, c));
						if (!allowed) continue;
						String label = c.toString();
						if (elemName != null) {
							Object lc = elemName.invoke(opt, c);
							if (lc instanceof Component comp) {
								label = comp.getString();
							}
						}
						choices.add(new EnumChoice(c, label));
					}
				}
				if (!choices.isEmpty()) {
					return new BridgedOption(pageTitle, groupTitle, name, tooltip, OptionKind.ENUM, opt, 0, 0, 1, choices);
				}
			}
		} catch (Throwable t) {
			LOGGER.debug("Skipping unsupported Sodium option", t);
		}
		return null;
	}

	private static @Nullable Method findMethod(Class<?> cls, String name, int paramCount) {
		for (Method m : cls.getMethods()) {
			if (m.getName().equals(name) && m.getParameterCount() == paramCount) {
				m.setAccessible(true);
				return m;
			}
		}
		return null;
	}
}
