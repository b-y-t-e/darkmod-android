package io.github.tdmandroid;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One language for the game and the app. The engine keeps it in sys_lang, the app remembers it for the time before the engine runs. */
final class Language {
	/** As the engine calls them, their own names, and their codes. */
	static final List<String> ALL = Arrays.asList("english", "polish", "german", "french", "spanish", "italian", "portuguese", "czech", "slovak", "hungarian", "romanian", "russian", "dutch", "danish", "swedish", "turkish", "catalan");
	static final String[] NAMES = { "English", "Polski", "Deutsch", "Fran\u00e7ais", "Espa\u00f1ol", "Italiano", "Portugu\u00eas", "\u010ce\u0161tina", "Sloven\u010dina", "Magyar", "Rom\u00e2n\u0103", "\u0420\u0443\u0441\u0441\u043a\u0438\u0439", "Nederlands", "Dansk", "Svenska", "T\u00fcrk\u00e7e", "Catal\u00e0" };
	private static final List<String> CODES = Arrays.asList("en", "pl", "de", "fr", "es", "it", "pt", "cs", "sk", "hu", "ro", "ru", "nl", "da", "sv", "tr", "ca");
	private static final String KEY = "language";

	private Language() {}

	@SuppressWarnings("deprecation")
	private static SharedPreferences store(Context c) { return c.getSharedPreferences(KEY, Context.MODE_MULTI_PROCESS); }		// SetupActivity has a process of its own
	/** Null until the game was started for the first time. */
	static String saved(Context c) { return store(c).getString(KEY, null); }
	static void save(Context c, String language) { store(c).edit().putString(KEY, language).apply(); }

	/** The app itself speaks English and Polish. */
	private static boolean spoken(String language) { return language.equals("english") || language.equals("polish"); }
	private static Locale phone() { return Resources.getSystem().getConfiguration().getLocales().get(0); }

	/** Before the first start: the phone's language, unless another one was already chosen in the game. */
	static void first(Context c, File config) {
		if (saved(c) != null) return;
		int i = CODES.indexOf(new Locale(phone().getLanguage()).getLanguage());
		String wanted = i < 0 ? "english" : ALL.get(i);
		if (config.exists()) {
			String was = "english";
			try {
				Matcher m = Pattern.compile("(?m)^\\s*seta?\\s+sys_lang\\s+\"(\\w+)\"").matcher(new String(Files.readAllBytes(config.toPath()), StandardCharsets.ISO_8859_1));
				if (m.find()) was = m.group(1);
			} catch (IOException e) { android.util.Log.w("tdm", "cannot read the language", e); }
			if (!was.equals("english") || !spoken(wanted)) wanted = was;		// the menu stays as it was
		}
		save(c, wanted);
	}

	/** The same context, with the words in the chosen language. */
	static Context of(Context c) {
		String language = saved(c);
		if (language == null) return c;
		Configuration now = new Configuration();
		now.setLocale(locale(language));
		return c.createConfigurationContext(now);
	}
	private static Locale locale(String language) {
		String code = language.equals("polish") ? "pl" : "en";
		return phone().getLanguage().equals(code) ? phone() : new Locale(code);		// the phone's also knows how its owner writes dates
	}

	/** A screen in that language, whatever the phone's is. */
	abstract static class Screen extends Activity {
		private Resources words;

		@Override public Resources getResources() { return words != null ? words : super.getResources(); }

		void speak() {
			String language = saved(this);
			if (language == null) return;
			words = of(getBaseContext()).getResources();
			Locale.setDefault(locale(language));		// dates
		}

		@Override
		protected void onCreate(Bundle state) {
			speak();
			super.onCreate(state);
		}

		@Override
		public void onConfigurationChanged(Configuration now) {
			speak();
			super.onConfigurationChanged(now);
		}
	}
}
