package io.github.tdmandroid;

import android.content.Context;
import android.content.SharedPreferences;

/** How the player likes the controls. */
final class Prefs {
	private static final String[] DEFAULT_PINS = { "str_02395", "str_02396", "str_02398", "str_02202" };	// lantern, spyglass, health potion, mine
	static final int COUNT = 10, SLIDERS = 4;		// on the settings page, sliders first
	static final int[] NAMES = { R.string.set_size, R.string.set_look, R.string.set_aim, R.string.set_pad_look,
		R.string.set_left, R.string.set_tap, R.string.set_lean, R.string.set_slow, R.string.set_invert, R.string.set_pad };
	private static final float[] LEAST = { 0.8f, 0.4f, 0.4f, 0.4f }, MOST = { 1.3f, 2.5f, 2, 2 };
	private final SharedPreferences store;
	float size, look, aim, padLook;
	boolean left, tapToUse, leanAlways, slow, padOriginal, padInvert;
	final String[] pins = new String[4];		// what the player wants on the belt
	final int[] does = new int[PadControls.COUNT];		// every gamepad button does the usual work of this one

	Prefs(Context context) {
		store = context.getSharedPreferences("controls", Context.MODE_PRIVATE);
		size = store.getFloat("size", 1);
		look = store.getFloat("look", 1);
		aim = store.getFloat("aim", 1);
		padLook = store.getFloat("padLook", 1);
		left = store.getBoolean("left", false);
		tapToUse = store.getBoolean("tapToUse", true);
		leanAlways = store.getBoolean("leanAlways", false);
		slow = store.getBoolean("slow", true);
		padOriginal = store.getBoolean("padOriginal", false);
		padInvert = store.getBoolean("padInvert", false);
		for (int i = 0; i < 4; i++) pins[i] = store.getString("pin" + i, DEFAULT_PINS[i]);
		usualPad();
		for (String pair : store.getString("padButtons", "").split(" ")) {		// button:work; swapping keeps every work on some button
			String[] p = pair.split(":");
			if (p.length != 2) continue;
			int b = Integer.parseInt(p[0]), other = buttonFor(Integer.parseInt(p[1])), was = does[b];
			does[b] = does[other];
			does[other] = was;
		}
	}

	void usualPad() { for (int i = 0; i < does.length; i++) does[i] = i; }
	boolean padChanged() {
		for (int i = 0; i < does.length; i++) if (does[i] != i) return true;
		return false;
	}
	/** The button that does the usual work of this one. */
	int buttonFor(int work) {
		for (int i = 0; i < does.length; i++) if (does[i] == work) return i;
		return work;
	}
	void swapPad(int a, int b) {
		int was = does[a];
		does[a] = does[b];
		does[b] = was;
		save();
	}

	float get(int i) {
		switch (i) {
			case 0: return size;
			case 1: return look;
			case 2: return aim;
			case 3: return padLook;
			case 4: return left ? 1 : 0;
			case 5: return tapToUse ? 1 : 0;
			case 6: return leanAlways ? 1 : 0;
			case 7: return slow ? 1 : 0;
			case 8: return padInvert ? 1 : 0;
			default: return padOriginal ? 1 : 0;
		}
	}

	void set(int i, float value) {
		boolean on = value > 0.5f;
		if (i < SLIDERS) value = Math.max(LEAST[i], Math.min(MOST[i], Math.round(value * 20) / 20f));
		switch (i) {
			case 0: size = value; break;
			case 1: look = value; break;
			case 2: aim = value; break;
			case 3: padLook = value; break;
			case 4: left = on; break;
			case 5: tapToUse = on; break;
			case 6: leanAlways = on; break;
			case 7: slow = on; break;
			case 8: padInvert = on; break;
			default: padOriginal = on;
		}
	}

	/** The slider's place, 0 to 1. */
	float part(int i) { return (get(i) - LEAST[i]) / (MOST[i] - LEAST[i]); }
	void setPart(int i, float part) { set(i, LEAST[i] + part * (MOST[i] - LEAST[i])); }

	void save() {
		SharedPreferences.Editor e = store.edit().putFloat("size", size).putFloat("look", look).putFloat("aim", aim).putFloat("padLook", padLook)
			.putBoolean("left", left).putBoolean("tapToUse", tapToUse).putBoolean("leanAlways", leanAlways).putBoolean("slow", slow)
			.putBoolean("padOriginal", padOriginal).putBoolean("padInvert", padInvert);
		for (int i = 0; i < 4; i++) e.putString("pin" + i, pins[i]);
		StringBuilder pad = new StringBuilder();
		for (int i = 0; i < does.length; i++) if (does[i] != i) pad.append(i).append(':').append(does[i]).append(' ');
		e.putString("padButtons", pad.toString());
		e.apply();
	}
}
