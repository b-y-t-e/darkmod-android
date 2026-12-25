package io.github.tdmandroid;

import android.os.SystemClock;

/**
 * What the gamepad's buttons do. The engine gets them as they are in cut-scenes and when the player
 * prefers the original layout; in its menus, which only know a mouse, the pad moves the cursor and clicks.
 */
final class PadControls {
	static final int A = 0, B = 1, X = 2, Y = 3, LB = 4, RB = 5, BACK = 6, START = 7, L3 = 9, R3 = 10, UP = 11, RIGHT = 12, DOWN = 13, LEFT = 14, LT = 15, RT = 16, COUNT = 17;
	private static final int[] MEANING = new int[COUNT];		// the control each button stands for in play
	static {
		java.util.Arrays.fill(MEANING, -1);
		MEANING[RT] = Controls.ATTACK; MEANING[RB] = Controls.USE; MEANING[LT] = Controls.BLOCK; MEANING[LB] = Controls.LEAN; MEANING[A] = Controls.JUMP;
		MEANING[B] = Controls.CROUCH; MEANING[X] = Controls.BAG; MEANING[Y] = Controls.WEAPON; MEANING[START] = Controls.PAUSE;
		MEANING[LEFT] = Controls.SLOT; MEANING[UP] = Controls.SLOT + 1; MEANING[DOWN] = Controls.SLOT + 2; MEANING[RIGHT] = Controls.SLOT + 3;
	}
	static final String[] NAMES = { "A", "B", "X", "Y", "LB", "RB", "Back", "Start", null, "LS", "RS", null, null, null, null, "LT", "RT" };
	static final int[] CARD = { LT, LB, L3, RT, RB, Y, B, A, X, R3, BACK };		// those whose work can be changed, as they stand on the card
	private static final float YAW = 210, PITCH = 140;		// degrees per second with the stick pushed all the way
	private static final int SAVE_AFTER = 600, REPEAT_AFTER = 350, REPEAT = 110;

	private final Controls c;
	private final Game game;
	private final Prefs prefs;
	private final boolean[] raw = new boolean[COUNT], down = new boolean[COUNT];		// who got the press: the engine or this class
	private final int[] work = new int[COUNT];		// what a button that is down does, in terms of the usual layout
	private final float[] axes = new float[6];
	private boolean wasRaw = true, running, stepped, centred, leaning, starting, clicking;
	private long backSince, menuTime, nextStep, nextScroll;
	private float sentX, sentY, sentYaw, sentPitch;
	private int sentGait;

	PadControls(Controls controls) {
		c = controls;
		game = controls.game;
		prefs = controls.prefs;
	}

	private boolean toEngine() { return !c.guide && game.is(Game.PLAY) && !game.is(Game.PAUSED) && (prefs.padOriginal || game.is(Game.CINEMATIC)); }
	private boolean inMenu() { return !c.guide && !game.is(Game.PLAY); }

	private void used() {
		if (c.padUsed) return;
		c.padUsed = true;
		c.touch();		// the touch buttons give way to the gamepad's prompts
	}

	void button(int b, boolean press) {
		if (press && (raw[b] || down[b])) return;		// Android repeats a button that is held
		if (press) used();
		if (press ? toEngine() && !(prefs.padOriginal && b == START && game.is(Game.PLAY)) : raw[b]) {
			raw[b] = press;
			Native.padButton(b, press);
		} else if (press) {
			down[b] = true;
			pressed(b);
		} else if (down[b]) {
			down[b] = false;
			released(b, false);
		}
	}

	void axis(int a, float value) {
		axes[a] = value;
		if (Math.abs(value) > 0.25f) used();
		if (a >= 4) {
			int b = a == 4 ? LT : RT;
			if (value > 0.4f && !down[b] && !toEngine()) button(b, true);
			else if (value < 0.25f && down[b]) button(b, false);
		}
		if (wasRaw) Native.padAxis(a, value);
	}

	/** Not the player's decision, so nothing is shot or thrown. */
	void releaseAll() {
		backSince = 0;
		for (int b = 0; b < COUNT; b++) {
			if (down[b]) {
				down[b] = false;
				released(b, true);
			}
			if (raw[b]) { raw[b] = false; if (b < LT) Native.padButton(b, false); }
		}
		java.util.Arrays.fill(axes, 0);
		for (int a = 0; a < 6 && wasRaw; a++) Native.padAxis(a, 0);
		move(0, 0, 0);
		look(0, 0);
	}

	/** Its battery has run out, for example: the game waits and the buttons come back to the screen. */
	void lost() {
		if (!c.padUsed) return;
		c.padUsed = false;
		c.touch();
		Native.act(Game.DO_AWAY, 0, 0);
	}

	private void pressed(int b) {
		final int does = work[b] = prefs.does[b];
		if (c.menu.shown()) {
			c.menu.pad(b);
			nextStep = SystemClock.uptimeMillis() + REPEAT_AFTER;
		} else if (c.guide) {
			boolean settings = c.guidePage == 2;
			if (onPadPage() && c.padAsks) answer(b);
			else if (onPadPage() && (b == UP || b == DOWN)) chooseKey(b == UP ? -1 : 1);
			else if (onPadPage() && b == A) c.padAsks = true;
			else if (onPadPage() && b == X) { prefs.usualPad(); prefs.save(); }
			else if (b == LB || b == LEFT && !settings) c.turnGuide(c.guidePage - 1);
			else if (b == RB || b == RIGHT && !settings) c.turnGuide(c.guidePage + 1);
			else if (b == B || b == START) c.openGuide(false);
			else if (settings) guideStep(b == LEFT ? -1 : b == RIGHT || b == A ? 1 : 0, b == UP ? -1 : b == DOWN ? 1 : 0);
			c.touch();
		} else if (inMenu()) {
			if (b == A || b == RT) Native.mouseButton(0, clicking = true);
			else if (b == B || b == START) { if (!c.menu.lead(b == B)) c.escape(); }
			else if (b == Y) c.openGuide(true);
			else if (b == X) { c.press(Controls.UPDATE); c.release(Controls.UPDATE, false); }
			else if (step(b)) nextStep = SystemClock.uptimeMillis() + REPEAT_AFTER;
		} else if (game.is(Game.PAUSED)) {		// its menu is about to appear
			if (b == B || b == START) Native.act(Game.DO_PAUSE, 0, 0);
		} else if (c.anywhere()) {
			if (b == A || b == RT || b == RB || b == START) Native.hold(Game.HOLD_ATTACK, starting = true);
		} else if (c.reading()) {
			if (b == B || does == RB || b == A || b == START || does == BACK) Native.act(Game.DO_CLOSE, 0, 0);
			else if (b == LEFT || b == UP || b == LT) c.page(-1);
			else if (b == RIGHT || b == DOWN || b == RT) c.page(1);
		} else if (c.bagOpen) {
			final int k = bagKey(b), place = b == LEFT ? 0 : b == UP ? 1 : b == DOWN ? 2 : b == RIGHT ? 3 : -1;
			if (c.pinning && place >= 0) c.pin(c.selectedItem(), place);
			else if (place >= 0) c.select(place == 0 ? -1 : place == 3 ? 1 : 0, place == 1 ? -1 : place == 2 ? 1 : 0);
			else if (k == Y) { c.pinning = !c.pinning; c.touch(); }
			else if (k == LT) c.dropSelected();
			else if (k == A) c.use(c.selectedItem());
			else if (k == B || k == X) c.toggleBag();
			else if (k == START) c.press(Controls.PAUSE);
		} else if (c.wheel && b == B && does != Y) {
			c.wheel = false;
			c.touch();
		} else if (does == L3) running = !running;
		else if (does == R3) c.useSpyglass();
		else if (does == BACK) backSince = SystemClock.uptimeMillis();
		else if (MEANING[does] >= 0) {
			if (does == LB) centred = leaning = false;
			c.press(MEANING[does]);
			if (does == LB && c.listening()) {		// at a closed door there is only one way to lean
				leaning = true;
				c.lean(Controls.FORWARD);
			}
			if (does == Y) centred = false;
		}
	}

	/** The button that opened the bag also closes it, and X takes over what that one would do there. */
	private int bagKey(int b) {
		int opens = prefs.buttonFor(X);
		return b == opens ? X : b == X ? opens : b;
	}
	static String bagKeyName(Prefs prefs, int b) { return NAMES[prefs.buttonFor(X) == b ? X : b]; }

	// ------------------------------------------------------------ the player's own layout, set on the card

	private boolean onPadPage() { return c.guide && c.guidePage == 0 && !prefs.padOriginal; }
	private void chooseKey(int step) {
		c.padKey = (c.padKey + step + CARD.length) % CARD.length;
		c.touch();
	}
	private void answer(int b) {
		c.padAsks = false;
		for (int i = 0; i < CARD.length; i++) {
			if (CARD[i] != b) continue;		// Start and the D-pad only call it off
			prefs.swapPad(CARD[c.padKey], b);
			c.padKey = i;
			return;
		}
	}

	private boolean working(int does) {
		for (int b = 0; b < COUNT; b++) if (down[b] && work[b] == does) return true;
		return false;
	}

	/** Moves the cursor of a menu to the next button. */
	private boolean step(int b) {
		if (b < UP || b > LEFT) return false;
		Native.act(Game.DO_MENU_STEP, b == LEFT ? -1 : b == RIGHT ? 1 : 0, b == UP ? -1 : b == DOWN ? 1 : 0);
		return true;
	}

	private void menu() {
		final long now = SystemClock.uptimeMillis();
		final float time = Math.min(50, now - menuTime) / 1000f, x = axes[0], y = axes[1], tilt = (float) Math.hypot(x, y);
		menuTime = now;
		if (tilt > 0.15f) {
			float push = Math.min(1, (tilt - 0.15f) / 0.8f), way = 1.4e5f * push * push * time / tilt;		// screen heights, as in controls.cpp
			Native.act(Game.DO_MENU_MOVE, Math.round(x * way), Math.round(y * way));
		}
		if (now > nextStep) for (int b = UP; b <= LEFT; b++) if (down[b] && step(b)) nextStep = now + REPEAT;
		if (Math.abs(axes[3]) > 0.4f && now > nextScroll) {
			Native.act(Game.DO_MENU_SCROLL, axes[3] < 0 ? -1 : 1, 0);
			nextScroll = now + (Math.abs(axes[3]) > 0.8f ? 45 : 130);
		}
	}

	private void released(int b, boolean cancelled) {
		final int does = work[b];
		if (clicking && (b == A || b == RT)) Native.mouseButton(0, clicking = false);
		if (starting) Native.hold(Game.HOLD_ATTACK, starting = false);
		if (does == BACK && backSince != 0) {
			backSince = 0;
			if (c.playing() && !cancelled) Native.act(Game.DO_OBJECTIVES, 0, 0);
		}
		if (MEANING[does] < 0) return;
		if (does == LB && down(Controls.LEAN)) {		// leaning lasts as long as the button is held
			if (!leaning && !cancelled && game.lean == 0) c.say(c.text(R.string.say_lean_pad));
			c.held[Controls.LEAN].done = true;
			c.release(Controls.LEAN, true);
		}
		if (does == LB) {
			if (leaning || game.lean != 0) Native.act(Game.DO_LEAN, 0, 0);
			leaning = false;
		}
		else c.release(MEANING[does], cancelled);
	}

	private void guideStep(int change, int row) {
		if (change != 0) c.changeSetting(change);
		if (row != 0) c.chooseSetting(row);
	}

	private boolean down(int control) { return c.held[control] != null; }

	/** The app's own menu: the left stick works like the D-pad, the right one scrolls. */
	private void phoneMenu() {
		final long now = SystemClock.uptimeMillis();
		float x = axes[0], y = axes[1];
		boolean far = Math.hypot(x, y) > 0.55f, side = Math.abs(x) > Math.abs(y);
		int way = !far ? -1 : side ? x < 0 ? LEFT : RIGHT : y < 0 ? UP : DOWN;
		for (int b = UP; b <= LEFT; b++) if (down[b]) way = b;
		if (far && !stepped || way >= 0 && now > nextStep) {
			c.menu.pad(way);
			nextStep = now + (far && !stepped ? REPEAT_AFTER : REPEAT);
		}
		stepped = far;
		if (Math.abs(axes[3]) > 0.2f) c.menu.scroll(axes[3]);
	}

	/** Once per frame: the sticks. */
	void update() {
		boolean rawNow = toEngine();
		if (rawNow != wasRaw) {
			wasRaw = rawNow;
			for (int a = 0; a < 6; a++) Native.padAxis(a, rawNow ? axes[a] : 0);
			move(0, 0, 0);
			look(0, 0);
		}
		if (rawNow || !c.padUsed) return;
		if (c.menu.shown()) {
			move(0, 0, 0);
			look(0, 0);
			phoneMenu();
			return;
		}
		if (inMenu()) {
			move(0, 0, 0);
			look(0, 0);
			menu();
			return;
		}
		if (backSince != 0 && SystemClock.uptimeMillis() - backSince > SAVE_AFTER) {
			backSince = 0;
			c.save();
		}
		float x = axes[0], y = axes[1], tilt = (float) Math.hypot(x, y);
		if (tilt < 0.3f) centred = true;
		boolean free = c.playing() && !c.bagOpen && !c.reading();
		if (c.wheel) {
			float rx = axes[2], ry = axes[3];
			boolean right = tilt < 0.3f && Math.hypot(rx, ry) > 0.5f;
			if (centred && (tilt > 0.5f || right)) c.aimWheel(right ? rx : x, right ? ry : y, 0.5f);		// a stick still tilted from walking chooses nothing
			move(0, 0, 0);
		} else if (working(LB) && !leaning && free) {
			move(0, 0, 0);
			if (centred && tilt > 0.5f) {
				leaning = true;
				centred = false;
				c.lean(Math.abs(x) >= Math.abs(y) ? x < 0 ? Controls.LEFT : Controls.RIGHT : Controls.FORWARD);
			}
		} else if (free) {
			if (tilt < 0.18f) running = false;
			if (working(LB) && !centred) tilt = 0;		// the push that leaned the player does not also walk
			move(tilt < 0.18f ? 0 : x / tilt, tilt < 0.18f ? 0 : y / tilt, running ? 2 : tilt < 0.55f ? 0 : 1);
		} else {
			move(0, 0, 0);
			boolean far = tilt > 0.5f;
			if (far && !stepped) {
				boolean side = Math.abs(x) > Math.abs(y);
				if (c.guide && c.guidePage == 2) guideStep(side ? x < 0 ? -1 : 1 : 0, side ? 0 : y < 0 ? -1 : 1);
				else if (onPadPage() && !side && !c.padAsks) chooseKey(y < 0 ? -1 : 1);
				else if (c.guide) { if (side && !c.padAsks) c.turnGuide(c.guidePage + (x < 0 ? -1 : 1)); }
				else if (c.bagOpen) c.select(side ? x < 0 ? -1 : 1 : 0, side ? 0 : y < 0 ? -1 : 1);
			}
			stepped = far;
		}
		float rx = axes[2], ry = axes[3], push = (float) Math.hypot(rx, ry);
		if (push < 0.12f || !free || c.wheel) look(0, 0);
		else {
			float speed = Math.min(1, (push - 0.12f) / 0.83f);
			speed *= speed * prefs.padLook / push;
			if (game.is(Game.SPYGLASS) || down(Controls.ATTACK) && c.held[Controls.ATTACK].action.cancellable) speed *= 0.45f * prefs.aim;
			look(rx * speed * YAW, ry * speed * PITCH * (prefs.padInvert ? -1 : 1));
		}
	}

	private void move(float x, float y, int gait) {
		if (x == 0 && y == 0) gait = sentGait;
		if (x == sentX && y == sentY && gait == sentGait) return;
		Native.move(sentX = x, sentY = y, sentGait = gait);
	}

	private void look(float yaw, float pitch) {
		if (yaw == sentYaw && pitch == sentPitch) return;
		Native.look(sentYaw = yaw, sentPitch = pitch);
	}
}
