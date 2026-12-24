package io.github.tdmandroid;

import android.view.KeyEvent;

/** Android key codes to GLFW ones. */
final class Keys {
	static final int SPACE = 32, ESCAPE = 256, ENTER = 257, BACKSPACE = 259, F5 = 294, F9 = 298, SHIFT = 340, CTRL = 341;
	static final int PAD_UP = 11, PAD_RIGHT = 12, PAD_DOWN = 13, PAD_LEFT = 14;

	private Keys() {}

	static int glfw(int k) {
		if (k >= KeyEvent.KEYCODE_A && k <= KeyEvent.KEYCODE_Z) return 'A' + k - KeyEvent.KEYCODE_A;
		if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) return '0' + k - KeyEvent.KEYCODE_0;
		if (k >= KeyEvent.KEYCODE_F1 && k <= KeyEvent.KEYCODE_F12) return 290 + k - KeyEvent.KEYCODE_F1;
		if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9) return 320 + k - KeyEvent.KEYCODE_NUMPAD_0;
		switch (k) {
			case KeyEvent.KEYCODE_NUMPAD_DOT: return 330;
			case KeyEvent.KEYCODE_NUMPAD_DIVIDE: return 331;
			case KeyEvent.KEYCODE_NUMPAD_MULTIPLY: return 332;
			case KeyEvent.KEYCODE_NUMPAD_SUBTRACT: return 333;
			case KeyEvent.KEYCODE_NUMPAD_ADD: return 334;
			case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: return ESCAPE;
			case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: return ENTER;
			case KeyEvent.KEYCODE_TAB: return 258;
			case KeyEvent.KEYCODE_DEL: return BACKSPACE;
			case KeyEvent.KEYCODE_INSERT: return 260;
			case KeyEvent.KEYCODE_FORWARD_DEL: return 261;
			case KeyEvent.KEYCODE_DPAD_RIGHT: return 262;
			case KeyEvent.KEYCODE_DPAD_LEFT: return 263;
			case KeyEvent.KEYCODE_DPAD_DOWN: return 264;
			case KeyEvent.KEYCODE_DPAD_UP: return 265;
			case KeyEvent.KEYCODE_PAGE_UP: return 266;
			case KeyEvent.KEYCODE_PAGE_DOWN: return 267;
			case KeyEvent.KEYCODE_MOVE_HOME: return 268;
			case KeyEvent.KEYCODE_MOVE_END: return 269;
			case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: return SHIFT;
			case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_CTRL_RIGHT: return CTRL;
			case KeyEvent.KEYCODE_ALT_LEFT: return 342;
			case KeyEvent.KEYCODE_ALT_RIGHT: return 346;
			case KeyEvent.KEYCODE_SPACE: return SPACE;
			case KeyEvent.KEYCODE_APOSTROPHE: return '\'';
			case KeyEvent.KEYCODE_COMMA: return ',';
			case KeyEvent.KEYCODE_MINUS: return '-';
			case KeyEvent.KEYCODE_PERIOD: return '.';
			case KeyEvent.KEYCODE_SLASH: return '/';
			case KeyEvent.KEYCODE_SEMICOLON: return ';';
			case KeyEvent.KEYCODE_EQUALS: return '=';
			case KeyEvent.KEYCODE_LEFT_BRACKET: return '[';
			case KeyEvent.KEYCODE_BACKSLASH: return '\\';
			case KeyEvent.KEYCODE_RIGHT_BRACKET: return ']';
			case KeyEvent.KEYCODE_GRAVE: return '`';
			default: return 0;
		}
	}

	static int padButton(int k) {
		switch (k) {
			case KeyEvent.KEYCODE_BUTTON_A: return 0;
			case KeyEvent.KEYCODE_BUTTON_B: return 1;
			case KeyEvent.KEYCODE_BUTTON_X: return 2;
			case KeyEvent.KEYCODE_BUTTON_Y: return 3;
			case KeyEvent.KEYCODE_BUTTON_L1: return 4;
			case KeyEvent.KEYCODE_BUTTON_R1: return 5;
			case KeyEvent.KEYCODE_BUTTON_SELECT: return 6;
			case KeyEvent.KEYCODE_BUTTON_START: return 7;
			case KeyEvent.KEYCODE_BUTTON_MODE: return 8;
			case KeyEvent.KEYCODE_BUTTON_THUMBL: return 9;
			case KeyEvent.KEYCODE_BUTTON_THUMBR: return 10;
			case KeyEvent.KEYCODE_DPAD_UP: return PAD_UP;
			case KeyEvent.KEYCODE_DPAD_RIGHT: return PAD_RIGHT;
			case KeyEvent.KEYCODE_DPAD_DOWN: return PAD_DOWN;
			case KeyEvent.KEYCODE_DPAD_LEFT: return PAD_LEFT;
			default: return -1;
		}
	}
}
