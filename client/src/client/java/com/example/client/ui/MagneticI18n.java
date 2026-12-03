package com.example.client.ui;

import com.example.client.modules.MagneticModules;

/**
 * Runtime localization helper for Magnetic Client UI.
 * Defaults to en_US and allows live toggling to pl_PL in Client Settings.
 */
public final class MagneticI18n {
	public static final String EN_US = "en_US";
	public static final String PL_PL = "pl_PL";

	private MagneticI18n() {
	}

	public static boolean isPolish() {
		try {
			return PL_PL.equalsIgnoreCase(MagneticModules.config().uiLanguage);
		} catch (Throwable ignored) {
			return false;
		}
	}

	public static String currentLanguage() {
		return isPolish() ? PL_PL : EN_US;
	}

	public static void setLanguage(String lang) {
		MagneticModules.config().uiLanguage =
			(PL_PL.equalsIgnoreCase(lang) || "pl".equalsIgnoreCase(lang)) ? PL_PL : EN_US;
		MagneticModules.save();
	}

	public static void toggleLanguage() {
		setLanguage(isPolish() ? EN_US : PL_PL);
	}

	/**
	 * Returns English (en_US) by default, or Polish (pl_PL) when selected in Client Settings.
	 */
	public static String tr(String en, String pl) {
		return isPolish() ? pl : en;
	}
}
