package io.github.tdmandroid;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.os.SystemClock;
import android.text.InputType;
import android.util.SparseArray;
import android.view.DisplayCutout;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

/**
 * The controls drawn over the game. In the game's menus a tap is a click at that spot. In play one side of the
 * screen is a stick, the rest looks around, and Controls decides which buttons there are.
 */
final class TouchOverlay extends View {
	private static final float LOOK = 3, STICK_PART = 0.42f;		// mouse counts per unit; how much of the screen walks
	private static final int TAP = 250;

	private enum Kind { MENU, BUTTON, STICK, LOOK, PAGE, ITEM, SLIDER, ANYWHERE, NONE }
	private static final class Finger {
		Kind kind = Kind.NONE;
		int button;				// the button or the slider
		final float startX, startY;
		float x, y, far;		// far: the longest way from the start, in units
		final long since = SystemClock.uptimeMillis();
		boolean drags;			// it moved so far that it is not a tap on the button any more
		Finger(float x, float y) { startX = this.x = x; startY = this.y = y; }
		int ms() { return (int) (SystemClock.uptimeMillis() - since); }
	}

	final Controls controls;
	final PadControls pad;
	private final Game game;
	private final Prefs prefs;
	private final Painter painter;
	private final SparseArray<Finger> fingers = new SparseArray<>();
	private boolean playing, typing, field, started, own;
	private int cutLeft, cutRight;
	private long lastTouch;
	private float size;
	private int subtitlesUp;
	private int padLook;		// speed in percent for the original layout, negative when up and down are swapped
	private boolean left;

	TouchOverlay(Activity context) {
		super(context);
		setFocusable(true);
		setFocusableInTouchMode(true);
		setDefaultFocusHighlightEnabled(false);	// it would tint the whole game once a key is pressed
		game = new Game();
		prefs = new Prefs(context);
		controls = new Controls(context, game, prefs);
		controls.showKeyboard = this::showKeyboard;
		controls.updater = new Updater(context, new Updater.Screen() {
			@Override public void updateChanged() { controls.touch(); }
			@Override public boolean missionRunning() { return game.is(Game.MISSION); }
			@Override public boolean updateInSight() { return controls.actions[Controls.UPDATE] != null || controls.menu.atHome(); }
		});
		controls.menu = new PhoneMenu(context, controls);
		pad = new PadControls(controls);
		painter = new Painter(context, controls);
		tick();
	}

	// ------------------------------------------------------------ once per frame

	private void tick() {
		boolean pictures = game.loading;
		game.loading = false;
		boolean changed = controls.update() || pictures;
		controls.menu.update();
		pad.update();
		if (game.is(Game.PLAY) != playing) {		// the engine opened or closed a menu
			releaseAll();
			playing = !playing;
			if (playing) {
				hideKeyboard();
				((MainActivity) getContext()).takeAudioFocus();		// another app may have taken the sound for good
			}
		}
		if (game.is(Game.TYPING) != field) {		// the name of a save was tapped
			field = !field;
			if (field) showKeyboard();
			else hideKeyboard();
		}
		boolean wanted = !(controls.padUsed && prefs.padOriginal);
		int look = wanted ? 0 : Math.round(prefs.padLook * 100) * (prefs.padInvert ? -1 : 1);
		if (game.flags != 0 && (!started || own != wanted || left != prefs.left || look != padLook)) {
			started = true;
			own = wanted;
			if (!own) controls.closeAll();
			padLook = look;
			Native.act(Game.DO_LAYOUT, !own ? 0 : prefs.left ? 2 : 1, look);
			changed = true;
		}
		if (size != prefs.size || left != prefs.left) place();
		int up = own ? painter.subtitlesUp() : 0;
		if (started && up != subtitlesUp) Native.act(Game.DO_SUBTITLES, subtitlesUp = up, 0);
		float idle = fingers.size() > 0 || controls.bagOpen || controls.padUsed ? 0 : Math.max(0, Math.min(1, (SystemClock.uptimeMillis() - lastTouch - 3000) / 800f));
		if (idle != painter.idle) {
			painter.idle = idle;
			changed = true;
		}
		if (changed) invalidate();
		if (playing) postOnAnimation(this::tick);
		else postDelayed(this::tick, controls.guide || controls.padUsed || fingers.size() > 0 ? 16 : 100);
	}

	@Override
	protected void onDraw(Canvas canvas) { if (painter.draw(canvas, controls.padUsed, own)) postInvalidateOnAnimation(); }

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
		size = prefs.size;
		left = prefs.left;
		painter.place(getWidth(), getHeight(), cutLeft, cutRight);
		controls.menu.place(cutLeft, cutRight);
		invalidate();
	}

	// ------------------------------------------------------------ fingers

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		int i = e.getActionIndex(), id = e.getPointerId(i);
		lastTouch = SystemClock.uptimeMillis();
		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN: {
				if (controls.padUsed) {
					controls.padUsed = false;
					pad.releaseAll();
					controls.touch();
					if (!onGameMenu(e.getX(i), e.getY(i))) break;		// the first touch only brings the buttons back
				}
				up(id, true);
				Finger f = new Finger(e.getX(i), e.getY(i));
				fingers.put(id, f);
				down(f);
				break;
			}
			case MotionEvent.ACTION_MOVE:
				for (int p = 0; p < e.getPointerCount(); p++) {
					Finger f = fingers.get(e.getPointerId(p));
					if (f != null) move(f, e.getX(p), e.getY(p));
				}
				break;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP: up(id, false); break;
			case MotionEvent.ACTION_CANCEL: releaseAll(); break;
		}
		invalidate();
		return true;
	}

	/** The game's own menu looks the same for the gamepad and for a finger; the app's buttons and card do not. */
	private boolean onGameMenu(float x, float y) { return !playing && !controls.guide && painter.hit(x, y) < 0; }

	private boolean taken(Kind kind) {
		for (int i = 0; i < fingers.size(); i++) if (fingers.valueAt(i).kind == kind) return true;
		return false;
	}

	private void down(Finger f) {
		float x = f.x, y = f.y;
		controls.update();
		int button = painter.hit(x, y);
		if (button >= 0 && controls.held[button] == null) {
			f.kind = Kind.BUTTON;
			f.button = button;
			controls.press(button);
		} else if (controls.guide) downOnGuide(f);
		else if (!playing) {
			if (taken(Kind.MENU)) return;
			f.kind = Kind.MENU;
			Native.menuCursor(x / getWidth(), y / getHeight());
			Native.mouseButton(0, true);
		} else if (controls.anywhere()) {
			f.kind = Kind.ANYWHERE;
			Native.hold(Game.HOLD_ATTACK, true);
		} else if (controls.reading()) f.kind = Kind.PAGE;
		else if (controls.bagOpen) downOnBag(f);
		else if (game.is(Game.PAUSED | Game.CINEMATIC)) return;
		else if ((prefs.left ? x > getWidth() * (1 - STICK_PART) : x < getWidth() * STICK_PART) && !taken(Kind.STICK)) startStick(f);
		else f.kind = Kind.LOOK;
	}

	private void downOnGuide(Finger f) {
		for (int i = 0; i < painter.tabs.length; i++) if (painter.tabs[i].contains(f.x, f.y)) controls.turnGuide(i);
		if (controls.guidePage != 2) return;
		for (int i = 0; i < Prefs.COUNT; i++) {
			if (!painter.rows[i].contains(f.x, f.y)) continue;
			if (i >= Prefs.SLIDERS) controls.set(i, 1 - prefs.get(i));
			else if (f.x > painter.trackLeft - 20 * painter.u) {
				f.kind = Kind.SLIDER;
				f.button = i;
				slide(f);
			}
		}
	}
	private void slide(Finger f) {
		prefs.setPart(f.button, Math.max(0, Math.min(1, (f.x - painter.trackLeft) / (painter.trackRight - painter.trackLeft))));
		controls.touch();
	}

	private void downOnBag(Finger f) {
		Game.Item item = painter.bagAt(f.x, f.y);
		if (item != null) {
			f.kind = Kind.ITEM;
			controls.selected = item.key;
			painter.dragged = null;
			controls.touch();
		} else if (painter.useButton.contains(f.x, f.y)) controls.use(controls.selectedItem());
		else if (painter.dropButton.contains(f.x, f.y)) controls.dropSelected();
		else if (!painter.sheet.contains(f.x, f.y)) controls.toggleBag();
	}

	private void startStick(Finger f) {
		f.kind = Kind.STICK;
		painter.stick = true;
		painter.stickX = f.startX;
		painter.stickY = f.startY;
		steer(f);
	}

	private void steer(Finger f) {
		float u = painter.u, dx = f.x - f.startX, dy = f.y - f.startY, way = (float) Math.hypot(dx, dy), k = Math.min(1, 60 * u / Math.max(way, 1));
		boolean still = way < 6 * u;
		painter.thumbX = f.startX + (still ? 0 : dx * k);
		painter.thumbY = f.startY + (still ? 0 : dy * k);
		painter.gait = still || way < 27 * u ? 0 : way < 76 * u ? 1 : 2;		// past the ring to run
		Native.move(still ? 0 : dx / way, still ? 0 : dy / way, painter.gait);
	}

	private void move(Finger f, float x, float y) {
		float u = painter.u, dx = x - f.x, dy = y - f.y, tx = (x - f.startX) / u, ty = (y - f.startY) / u;
		if (dx == 0 && dy == 0) return;
		f.x = x;
		f.y = y;
		f.far = Math.max(f.far, (float) Math.hypot(tx, ty));
		switch (f.kind) {
			case MENU: Native.menuCursor(x / getWidth(), y / getHeight()); break;
			case SLIDER: slide(f); break;
			case STICK: steer(f); break;
			case LOOK: if (f.far > 5) look(dx, dy, 1); break;
			case ITEM:
				if (f.far < 7) break;
				painter.dragged = controls.selectedItem();
				painter.dragX = x;
				painter.dragY = y;
				painter.dropPlace = painter.slotAt(x, y);
				break;
			case BUTTON: moveOnButton(f, dx, dy, tx, ty); break;
			default:
		}
	}

	private void look(float dx, float dy, float speed) {
		speed *= LOOK * prefs.look / painter.u;
		Native.mouseMove(dx * speed, dy * speed);
	}

	private void moveOnButton(Finger f, float dx, float dy, float tx, float ty) {
		int id = f.button;
		Controls.Held h = controls.held[id];
		if (h == null) return;
		if (!playing || game.is(Game.PAUSED | Game.CINEMATIC) || controls.reading() || controls.bagOpen) {
			if (f.far > 14 && h.action.down == null) h.cancel = true;		// a finger that slides off changes its mind
			return;
		}
		if (id == Controls.LEAN) {
			if (f.far > 14 && !h.done) controls.lean(Math.abs(tx) > -ty ? tx < 0 ? Controls.LEFT : Controls.RIGHT : Controls.FORWARD);
			return;
		}
		if (id == Controls.WEAPON && !h.wheel && f.far > 14) controls.openWheel(h);
		if (h.wheel) {
			controls.aimWheel(tx, ty, 16);
			return;
		}
		if (f.far > 6) h.moves = true;
		if (f.far < 10) return;
		if (!f.drags) {
			f.drags = true;
			if (id != Controls.ATTACK && (h.action.down == null || h.waits) && !h.done) h.cancel = true;		// a swipe that began on a button is not a tap on it
			boolean slot = id >= Controls.SLOT && id <= Controls.BAG, walks = prefs.left ? f.startX > getWidth() * (1 - STICK_PART) : f.startX < getWidth() * STICK_PART;
			if (slot && walks && !taken(Kind.STICK)) {
				controls.release(id, true);
				startStick(f);
				return;
			}
		}
		if (id == Controls.ATTACK && h.action.cancellable) {
			int c = Controls.BLOCK;
			boolean off = Math.hypot(f.x - painter.x[c], f.y - painter.y[c]) < painter.r[c] * 1.4f;
			if (off != h.cancel) controls.touch();
			h.cancel = off;
			if (off) return;
		}
		look(dx, dy, id == Controls.ATTACK ? 0.5f * prefs.aim : 1);
	}

	private void up(int id, boolean cancelled) {
		Finger f = fingers.get(id);
		if (f == null) return;
		fingers.remove(id);
		switch (f.kind) {
			case MENU: Native.mouseButton(0, false); break;
			case ANYWHERE: Native.hold(Game.HOLD_ATTACK, false); break;
			case SLIDER: prefs.save(); break;
			case BUTTON: controls.release(f.button, cancelled); break;
			case STICK:
				painter.stick = false;
				Native.move(0, 0, painter.gait);
			case LOOK:
				if (!cancelled && prefs.tapToUse && f.far < 5 && f.ms() < TAP && onTarget(f)) tapUse();
				break;
			case PAGE: {
				float dx = (f.x - f.startX) / painter.u, dy = (f.y - f.startY) / painter.u;
				float way = Math.abs(dx) > Math.abs(dy) ? dx : dy;
				if (!cancelled && Math.abs(way) > 30) controls.page(way < 0 ? 1 : -1);
				break;
			}
			case ITEM:
				if (painter.dragged != null && painter.dropPlace >= 0 && !cancelled) controls.pin(painter.dragged, painter.dropPlace);
				painter.dragged = null;
				painter.dropPlace = -1;
				break;
			default:
		}
	}

	private boolean onTarget(Finger f) {
		if (controls.frob() == Game.NONE || controls.actions[Controls.USE] == null || !controls.playing() || controls.bagOpen) return false;
		float x = f.x / getWidth(), y = f.y / getHeight();
		float[] at = game.frobRect;
		return f.kind == Kind.LOOK && Math.hypot(f.x - getWidth() / 2f, f.y - getHeight() / 2f) < getHeight() * 0.28f || x > at[0] && x < at[2] && y > at[1] && y < at[3];
	}
	private void tapUse() {
		if (controls.held[Controls.USE] != null) return;
		controls.press(Controls.USE);
		postDelayed(() -> controls.release(Controls.USE, false), 80);
	}

	private void releaseAll() {
		while (fingers.size() > 0) up(fingers.keyAt(0), true);
		controls.releaseAll();
	}

	/** The window lost focus. */
	void pause() {
		releaseAll();
		hideKeyboard();
		Native.act(Game.DO_AWAY, 0, 0);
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
