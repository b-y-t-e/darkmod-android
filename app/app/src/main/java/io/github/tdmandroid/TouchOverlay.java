package io.github.tdmandroid;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.text.InputType;
import android.view.DisplayCutout;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import java.util.ArrayList;
import java.util.List;

/**
 * Touch controls drawn over the game. In menus a tap is a click at that spot.
 * In play the left side is a movement stick, the rest looks around, and the
 * buttons press the game's default keys.
 */
final class TouchOverlay extends View {
	private static final int MOUSE = 1000;		// key codes from here on are mouse buttons
	private static final int KEYBOARD = -1, WHEEL_UP = -2, WHEEL_DOWN = -3;
	private static final float LOOK_SPEED = 4.2f;		// mouse counts per dp

	private static final class Button {
		final String label;
		final int key;
		final float right, bottom, size;		// position from the right/bottom edge (negative: from the left/top), in dp
		final boolean menu;
		float x, y, r;
		int pointer = -1;

		Button(String label, int key, float right, float bottom, float size, boolean menu) {
			this.label = label; this.key = key; this.right = right; this.bottom = bottom; this.size = size; this.menu = menu;
		}
	}

	private final List<Button> buttons = new ArrayList<>();
	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final float dp;
	private boolean menu = true, typing, padInUse;
	private int stickPointer = -1, lookPointer = -1, menuPointer = -1;
	private boolean lookFromButton, lookStarted;
	private int cutLeft, cutRight;
	private float stickX, stickY, thumbX, thumbY, lookX, lookY;
	private final boolean[] held = new boolean[5];
	private static final int[] MOVE_KEYS = { 'W', 'S', 'A', 'D', Keys.SHIFT };

	TouchOverlay(Context context) {
		super(context);
		dp = getResources().getDisplayMetrics().density;
		setFocusable(true);
		setFocusableInTouchMode(true);
		setDefaultFocusHighlightEnabled(false);	// it would tint the whole game once a key is pressed
		fill.setColor(0x30FFFFFF);
		line.setColor(0x70FFFFFF);
		line.setStyle(Paint.Style.STROKE);
		line.setStrokeWidth(1.5f * dp);
		text.setColor(0xB0FFFFFF);
		text.setTextAlign(Paint.Align.CENTER);
		add("ATTACK", MOUSE, 70, 150, 36);
		add("USE", MOUSE + 1, 150, 105, 34);
		add("BLOCK", MOUSE + 2, 40, 225, 24);			// with a held object: turn it
		add("JUMP", Keys.SPACE, 60, 60, 28);
		add("CROUCH", 'X', 130, 40, 28);
		add("USE ITEM", 'U', 225, 60, 26);
		add("DROP", 'R', 225, 120, 20);
		add("ITEM \u25C0", '[', 265, 175, 20);
		add("ITEM \u25B6", ']', 215, 175, 20);
		add("WPN \u25C0", WHEEL_UP, 285, 225, 20);		// also turns pages of books
		add("WPN \u25B6", WHEEL_DOWN, 235, 225, 20);
		add("LEAN L", 'Q', 175, 225, 20);
		add("LEAN R", 'E', 115, 225, 20);
		for (int i = 0; i < 9; i++) add(String.valueOf(i + 1), '1' + i, 420 - i * 42, -25, 16);
		add("SAVE", Keys.F5, -110, -25, 18);
		add("LOAD", Keys.F9, -160, -25, 18);
		buttons.add(new Button("ESC", Keys.ESCAPE, -40, -25, 18, true));
		buttons.add(new Button("ABC", KEYBOARD, -90, -25, 18, true));
		post(this::watchMenu);
	}

	private void add(String label, int key, float right, float bottom, float size) {
		buttons.add(new Button(label, key, right, bottom, size, false));
	}

	private boolean visible(Button b) { return !padInUse && (b.key == Keys.ESCAPE || b.menu == menu); }

	/** Hides the buttons until the screen is touched again. */
	void padUsed() {
		if (padInUse) return;
		releaseAll();
		padInUse = true;
		invalidate();
	}

	/** Switch layout when the engine opens or closes a menu. */
	private void watchMenu() {
		boolean now = Native.inMenu();
		if (now != menu) {
			releaseAll();
			menu = now;
			if (!menu) {
				hideKeyboard();
				((MainActivity) getContext()).takeAudioFocus();		// another app may have taken the sound for good
			}
			invalidate();
		}
		postDelayed(this::watchMenu, 100);
	}

	@Override
	protected void onSizeChanged(int w, int h, int oldW, int oldH) { place(); }

	@Override
	public WindowInsets onApplyWindowInsets(WindowInsets insets) {
		DisplayCutout cutout = Build.VERSION.SDK_INT >= 28 ? insets.getDisplayCutout() : null;
		cutLeft = cutout == null ? 0 : cutout.getSafeInsetLeft();
		cutRight = cutout == null ? 0 : cutout.getSafeInsetRight();
		place();
		return super.onApplyWindowInsets(insets);
	}

	private void place() {
		int w = getWidth(), h = getHeight();
		float scale = Math.min(dp, Math.min(h / 360f, (w - cutLeft - cutRight) / 640f));	// designed for 640 x 360 dp
		text.setTextSize(10 * scale);
		for (Button b : buttons) {
			b.x = b.right < 0 ? cutLeft - b.right * scale : w - cutRight - b.right * scale;
			b.y = b.bottom < 0 ? -b.bottom * scale : h - b.bottom * scale;
			b.r = b.size * scale;
		}
		invalidate();
	}

	@Override
	protected void onDraw(Canvas canvas) {
		for (Button b : buttons) {
			if (!visible(b)) continue;
			fill.setAlpha(b.pointer >= 0 ? 0x70 : 0x28);
			canvas.drawCircle(b.x, b.y, b.r, fill);
			canvas.drawCircle(b.x, b.y, b.r, line);
			canvas.drawText(b.label, b.x, b.y + text.getTextSize() * 0.35f, text);
		}
		if (stickPointer >= 0) {
			canvas.drawCircle(stickX, stickY, 60 * dp, line);
			fill.setAlpha(0x60);
			canvas.drawCircle(thumbX, thumbY, 26 * dp, fill);
		}
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		int i = e.getActionIndex(), id = e.getPointerId(i);
		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN:
				if (padInUse) {
					padInUse = false;
					if (!menu) break;		// the first touch only brings the buttons back
				}
			case MotionEvent.ACTION_POINTER_DOWN: down(id, e.getX(i), e.getY(i)); break;
			case MotionEvent.ACTION_MOVE:
				for (int p = 0; p < e.getPointerCount(); p++) move(e.getPointerId(p), e.getX(p), e.getY(p));
				break;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP: up(id); break;
			case MotionEvent.ACTION_CANCEL: releaseAll(); break;
		}
		invalidate();
		return true;
	}

	private void down(int id, float x, float y) {
		for (Button b : buttons)
			if (visible(b) && Math.hypot(x - b.x, y - b.y) < b.r * 1.2f) {
				if (b.key == KEYBOARD) { showKeyboard(); return; }
				b.pointer = id;
				send(b.key, true);
				// drag from ATTACK, USE or BLOCK to aim, choose the direction of a blow or turn a held object
				if (b.key >= MOUSE && lookPointer < 0) startLook(id, x, y, true);
				return;
			}
		if (menu) {
			if (menuPointer >= 0) return;
			menuPointer = id;
			Native.menuCursor(x / getWidth(), y / getHeight());
			Native.mouseButton(0, true);
		} else if (x < getWidth() * 0.4f && stickPointer < 0) {
			stickPointer = id;
			stickX = thumbX = x;
			stickY = thumbY = y;
		} else if (lookPointer < 0 || lookFromButton) startLook(id, x, y, false);
	}

	private void startLook(int id, float x, float y, boolean fromButton) {
		lookPointer = id;
		lookX = x;
		lookY = y;
		lookFromButton = fromButton;
		lookStarted = !fromButton;
	}

	private void move(int id, float x, float y) {
		if (id == menuPointer) Native.menuCursor(x / getWidth(), y / getHeight());
		if (id == lookPointer && !lookStarted && Math.hypot(x - lookX, y - lookY) > 8 * dp) {	// a finger rolling on a button is not a drag
			lookStarted = true;
			lookX = x;
			lookY = y;
		}
		if (id == lookPointer && lookStarted) {
			Native.mouseMove((x - lookX) * LOOK_SPEED / dp, (y - lookY) * LOOK_SPEED / dp);
			lookX = x;
			lookY = y;
		}
		if (id == stickPointer) {
			float dx = x - stickX, dy = y - stickY, len = (float) Math.hypot(dx, dy), max = 60 * dp;
			float k = len > max ? max / len : 1;
			thumbX = stickX + dx * k;
			thumbY = stickY + dy * k;
			float nx = dx * k / max, ny = dy * k / max;
			hold(0, ny < -0.35f);
			hold(1, ny > 0.35f);
			hold(2, nx < -0.35f);
			hold(3, nx > 0.35f);
			hold(4, len > max * 1.25f);		// push past the ring to run
		}
	}

	private void up(int id) {
		for (Button b : buttons)
			if (b.pointer == id) { b.pointer = -1; send(b.key, false); }
		if (id == menuPointer) { menuPointer = -1; Native.mouseButton(0, false); }
		if (id == lookPointer) lookPointer = -1;
		if (id == stickPointer) {
			stickPointer = -1;
			for (int k = 0; k < held.length; k++) hold(k, false);
		}
	}

	private void releaseAll() {
		for (Button b : buttons) if (b.pointer >= 0) up(b.pointer);
		if (menuPointer >= 0) up(menuPointer);
		if (stickPointer >= 0) up(stickPointer);
		lookPointer = -1;
	}

	private void hold(int k, boolean down) {
		if (held[k] == down) return;
		held[k] = down;
		Native.key(MOVE_KEYS[k], down);
	}

	private static void send(int key, boolean down) {
		if (key == WHEEL_UP || key == WHEEL_DOWN) { if (down) Native.scroll(key == WHEEL_UP ? 1 : -1); }
		else if (key >= MOUSE) Native.mouseButton(key - MOUSE, down);
		else Native.key(key, down);
	}

	// ------------------------------------------------------------ soft keyboard, for save names and the console

	private void showKeyboard() {
		typing = true;
		requestFocus();
		InputMethodManager ime = getContext().getSystemService(InputMethodManager.class);
		ime.restartInput(this);
		ime.showSoftInput(this, 0);
		lift(0.45f);
	}

	/** Android 8-10 does not tell how high the keyboard is, so there the picture goes up by a fixed part. */
	private void lift(float part) {
		if (Build.VERSION.SDK_INT >= 30) return;
		((View) getParent()).setTranslationY(-getHeight() * part);
		if (part == 0) postDelayed(((MainActivity) getContext())::hideSystemBars, 500);	// the keyboard brings them back
	}

	@Override
	public boolean onKeyPreIme(int code, KeyEvent e) {
		if (typing && code == KeyEvent.KEYCODE_BACK) lift(0);		// "back" closes the keyboard
		return false;
	}

	void hideKeyboard() {
		if (!typing) return;
		typing = false;
		lift(0);
		InputMethodManager ime = getContext().getSystemService(InputMethodManager.class);
		ime.hideSoftInputFromWindow(getWindowToken(), 0);
		ime.restartInput(this);
	}

	// a text field only while asked for, otherwise keys of a real keyboard bring up the soft one during play
	@Override public boolean onCheckIsTextEditor() { return typing; }

	@Override
	public InputConnection onCreateInputConnection(EditorInfo info) {
		if (!typing) return null;
		info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
		info.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
		return new BaseInputConnection(this, false) {
			@Override
			public boolean commitText(CharSequence s, int cursor) {
				s.codePoints().forEach(Native::type);
				return true;
			}

			@Override
			public boolean deleteSurroundingText(int before, int after) {
				for (int i = 0; i < before; i++) { Native.key(Keys.BACKSPACE, true); Native.key(Keys.BACKSPACE, false); }
				return true;
			}
		};
	}
}
