package io.github.tdmandroid;

import android.content.Context;
import android.content.Intent;
import android.view.Surface;
import java.text.Normalizer;

/** Calls into the engine library (port/src/jni_main.cpp). */
final class Native {
	static { System.loadLibrary("thedarkmod"); }

	private Native() {}

	static native void run(Context context, String dataDir, String[] args);

	/** Called just before the engine exits because of an error; the screen it opens is in another process. */
	static void fatalError(Context context, String message) {
		context.startActivity(new Intent(context, SetupActivity.class).putExtra(SetupActivity.ERROR, message).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
	}

	static native void setSurface(Surface surface);
	static native void setAudioFocus(boolean have);

	// the app's own controls, see Game
	static native void state(int[] out);
	static native byte[] bag();
	static native int[] picture(String name);
	/** What the game's menu shows, see MenuState, and what the player chose in the app's one. */
	static native byte[] menu();
	static native void choose(byte[] what, byte[] with);
	static native void hold(int what, boolean down);
	static native void act(int what, int a, int b);
	static native void move(float x, float y, int gait);
	static native void look(float yaw, float pitch);

	static native void key(int glfwKey, boolean down);
	static native void character(int codePoint);

	/** Text typed by the player. The engine knows only Latin-1, so other letters lose their marks. */
	static void type(int ch) {
		if (ch == 0x142) ch = 'l';
		if (ch == 0x141) ch = 'L';
		if (ch > 255) ch = Normalizer.normalize(new String(Character.toChars(ch)), Normalizer.Form.NFD).codePointAt(0);
		if (ch >= 32 && ch < 256) character(ch);
	}

	static native void mouseMove(float dx, float dy);
	static native void menuCursor(float x, float y);
	static native void mouseButton(int button, boolean down);
	static native void scroll(float dy);
	static native void padButton(int button, boolean down);
	static native void padAxis(int axis, float value);
}
