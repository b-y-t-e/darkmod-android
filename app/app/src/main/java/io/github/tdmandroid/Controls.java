package io.github.tdmandroid;

import android.content.Context;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The buttons: which ones make sense now, what they say and what they do. Fingers and the gamepad share them. */
final class Controls {
	static final int USE = 0, ATTACK = 1, BLOCK = 2, WEAPON = 3, CROUCH = 4, JUMP = 5, LEAN = 6, PAUSE = 7,
		MENU = 8, GOALS = 9, LOAD = 10, SAVE = 11, GUIDE = 12, SLOT = 13, BAG = 17, ESC = 18, KEYBOARD = 19, HELP = 20, UPDATE = 21, COUNT = 22;	// SLOT to SLOT + 3 are the belt; the last four are shown in the game's menus
	static final int LEFT = 1, RIGHT = 2, FORWARD = 3;		// leaning
	static final int CLIMB = 250, REST = 120, TAP = 300, WHEEL_AFTER = 220, USE_AFTER = 450, STICKY = 150, WALL_STICKY = 500;

	interface Up { void run(int ms, boolean cancelled); }

	static final class Action {
		int image;				// one of the app's own drawings
		String picture;			// or one from the game's files
		String inside;			// or just a word
		String label, hint;
		int count = -1;
		boolean hot, lit, soft;
		int fill;				// how long the ring around a held button takes to fill, ms
		boolean cancellable;	// the shot can be called off
		boolean waits;			// for a finger: works once the finger rests or lets go, because it may be a swipe that looks around
		Runnable down, again;	// again: repeated while the button is held
		Up up;
	}

	static final class Held {
		final Action action;
		final long since = SystemClock.uptimeMillis();
		boolean wheel, done, cancel;	// it opened the wheel; it has already done its work; let go without doing anything
		boolean wrong;			// a lockpick that does not fit
		boolean waits, moves;	// it has not worked yet; the finger may be starting a swipe
		long next = since + 350;
		Held(Action action) { this.action = action; }
		int ms() { return (int) (SystemClock.uptimeMillis() - since); }
	}

	/** The directions on the weapon wheel: every weapon keeps its place. */
	static final class Sector {
		final String key;
		final int angle, width;		// degrees clockwise from the top
		Sector(String key, int angle, int width) { this.key = key; this.angle = angle; this.width = width; }
	}
	static final Sector[] WHEEL = {
		new Sector("noisemaker", -105, 30), new Sector("mossarrow", -75, 30), new Sector("ropearrow", -45, 30), new Sector("waterarrow", -15, 30),
		new Sector("broadhead", 15, 30), new Sector("firearrow", 45, 30), new Sector("gasarrow", 75, 30), new Sector("vinearrow", 105, 30),
		new Sector("shortsword", 150, 60), new Sector("blackjack", 210, 60) };

	static final class Cell {
		Game.Item item;
		float x, y;
	}

	final Game game;
	final Prefs prefs;
	Runnable showKeyboard;
	Updater updater;
	boolean padUsed;			// the gamepad was used last, not the screen
	final Action[] actions = new Action[COUNT];
	final Held[] held = new Held[COUNT];
	final Game.Item[] belt = new Game.Item[4];
	private final Context context;
	boolean wheel, bagOpen, pinning, guide;
	int padKey;					// the button chosen on the card, in PadControls.CARD
	boolean padAsks;			// the next gamepad button will swap its work with that one
	int guidePage, setting;		// the page of the controls card and, on the last one, the setting chosen with the gamepad
	Sector chosen;				// on the wheel
	String selected = "";		// in the bag
	final List<Cell> cells = new ArrayList<>();		// where things lie in the bag, filled by Painter
	int armed;					// the mine or bomb in the hand, thrown with the attack button
	int pauseChoice = SAVE;		// for the gamepad
	String message = "";
	long messageUntil;
	private int lastWeapon, frob, frobItem, frobTarget, wall;
	private long frobUntil, wallUntil;
	private boolean slow, pagesTold, dirty = true;

	Controls(Context context, Game game, Prefs prefs) {
		this.context = context;
		this.game = game;
		this.prefs = prefs;
	}

	String text(int id) { return context.getString(id); }

	void say(String s) {
		message = s;
		messageUntil = SystemClock.uptimeMillis() + 1800;
	}

	boolean playing() { return game.is(Game.PLAY) && !game.is(Game.PAUSED); }
	/** A book, a map or the objectives fill the screen. */
	boolean reading() { return playing() && game.is(Game.READABLE | Game.MAP | Game.OBJECTIVES); }
	/** Only one thing can be done: start the mission, or leave it after death. */
	boolean anywhere() { return playing() && game.is(Game.WAITING | Game.DEAD); }
	boolean beltHidden() {
		return !game.is(Game.PLAY) || game.is(Game.PAUSED | Game.CINEMATIC | Game.SPYGLASS | Game.WAITING | Game.DEAD | Game.NO_HUD) || reading() || (game.held != 0 && !bagOpen);
	}
	/** What the use button would do; also for a tap on the highlighted thing. */
	int frob() { return frob; }

	/** Once per frame. Returns true when something has to be drawn again. */
	boolean update() {
		final long now = SystemClock.uptimeMillis();
		boolean changed = game.refresh() || dirty;
		dirty = false;

		// a target lost for a moment, because the hand shook, keeps its button
		if (game.frob != Game.NONE) {
			frobUntil = now + STICKY;
			if (frob != game.frob || frobItem != game.frobItem) changed = true;
			frob = game.frob;
			frobItem = game.frobItem;
			frobTarget = game.frobTarget;
		} else if (frob != Game.NONE && (now > frobUntil || game.held != 0)) {
			frob = Game.NONE;
			changed = true;
		}
		if (game.wall != 0) {
			wall = game.wall;
			wallUntil = now + WALL_STICKY;
		} else if (wall != 0 && now > wallUntil) {
			wall = 0;
			changed = true;
		}
		if (!playing() || game.is(Game.DEAD | Game.CINEMATIC)) closeAll();
		else if (guide) openGuide(false);		// opened while the mission was loading
		if (armed != 0 && game.item(armed) == null) armed = 0;
		if (game.weapon != 0) lastWeapon = game.weapon;

		for (int id = 0; id < COUNT; id++) {
			Held h = held[id];
			if (h == null) continue;
			if (h.waits && !h.cancel && h.ms() > (h.moves ? TAP : REST)) {
				h.waits = false;
				h.action.down.run();
			}
			if (id == WEAPON && !h.wheel && !h.done && !h.cancel && h.ms() > WHEEL_AFTER) openWheel(h);
			if (id >= SLOT && id < BAG && !h.done && !h.cancel && h.action.fill > 0 && h.ms() > USE_AFTER) {
				h.done = true;
				use(belt[id - SLOT]);
			}
			if (h.action.again != null && !h.cancel && now > h.next) {
				h.next = now + 110;
				h.action.again.run();
			}
			if (game.pick == 2 && h.action.hint != null && !h.wrong) h.wrong = changed = true;
			changed |= h.action.fill > 0;		// its ring grows
		}
		setSlow(prefs.slow && playing() && (wheel || bagOpen));
		if (!message.isEmpty() && now > messageUntil) {
			message = "";
			changed = true;
		}
		if (reading() && game.is(Game.PAGES)) {
			if (!pagesTold && !padUsed) say(text(R.string.say_pages));
			changed |= !pagesTold;
			pagesTold = true;
		} else pagesTold = false;
		if (changed) decide();
		return changed;
	}

	/** Something the engine does not know about has changed. */
	void touch() { dirty = true; }

	void closeAll() {
		if (wheel || bagOpen || pinning) dirty = true;
		wheel = bagOpen = pinning = false;
		if (!game.is(Game.PAUSED) && !game.is(Game.MENU)) guide = false;
	}

	private void setSlow(boolean on) {
		if (slow == on) return;
		slow = on;
		Native.act(Game.DO_SLOW, on ? 10 : 100, 0);
	}

	// ------------------------------------------------------------ what makes sense now

	private static Action image(int image, String label) {
		Action a = new Action();
		a.image = image;
		a.label = label;
		return a;
	}
	private static Action picture(String picture, String label) {
		Action a = image(0, label);
		a.picture = picture;
		return a;
	}
	private static Action hold(Action a, int what) {
		a.down = () -> Native.hold(what, true);
		a.up = (ms, cancelled) -> Native.hold(what, false);
		return a;
	}
	private static void later(int ms, Runnable work) { new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(work, ms); }
	private static Action tap(Action a, Runnable work) {
		a.up = (ms, cancelled) -> { if (!cancelled) work.run(); };
		return a;
	}
	private static Action tap(Action a, int what, int arg) { return tap(a, () -> Native.act(what, arg, 0)); }
	private static Action held(Action a, int item) {
		a.down = () -> Native.act(Game.DO_ITEM_DOWN, item, 0);
		a.up = (ms, cancelled) -> Native.act(Game.DO_ITEM_UP, item, 0);
		return a;
	}

	private void decide() {
		fillBelt();
		Arrays.fill(actions, null);
		if (!game.is(Game.PLAY)) decideMenu();
		if (game.is(Game.PLAY) && (game.is(Game.PAUSED) || !game.is(Game.WAITING | Game.DEAD))) {		// the app may be left while the thief is dying
			if (game.is(Game.PAUSED)) decidePause();
			else if (game.is(Game.CINEMATIC)) actions[PAUSE] = tap(image(R.drawable.g_skip, text(R.string.skip)), this::escape);
			else if (reading()) actions[PAUSE] = tap(image(R.drawable.g_x, text(R.string.close)), Game.DO_CLOSE, 0);
			else if (bagOpen) actions[PAUSE] = tap(image(R.drawable.g_x, null), this::toggleBag);
			else decidePlay();
			for (int i = 0; i < 4; i++) if (belt[i] != null && !beltHidden()) actions[SLOT + i] = slot(belt[i]);
			if (!beltHidden()) {
				actions[BAG] = tap(image(R.drawable.fig_bag, null), this::toggleBag);
				actions[BAG].lit = bagOpen;
				actions[BAG].soft = !bagOpen;
			}
		}
		for (int id = 0; id < COUNT; id++) {		// a button never changes its meaning under the finger
			if (held[id] == null) continue;
			Action a = held[id].action, next = actions[id];
			if (next != null && a.picture != null && a.picture.equals(next.picture)) { a.hot = next.hot; a.label = next.label; a.hint = next.hint; }		// but it may say "Let go!"
			actions[id] = a;
		}
	}

	void escape() {
		Native.key(Keys.ESCAPE, true);
		Native.key(Keys.ESCAPE, false);
	}

	private void decideMenu() {
		if (guide) {
			actions[PAUSE] = tap(image(R.drawable.g_x, null), () -> openGuide(false));
			return;
		}
		actions[ESC] = tap(word("Esc"), this::escape);
		actions[KEYBOARD] = tap(word("Abc"), showKeyboard);
		actions[HELP] = tap(image(R.drawable.g_pad, null), () -> openGuide(true));
		if (updater.available()) actions[UPDATE] = tap(updateNews(), updater::offer);
	}
	private Action updateNews() {
		Action a = image(R.drawable.g_down, updater.title());
		a.hot = true;
		a.hint = updater.hint(!padUsed);
		return a;
	}
	private static Action word(String s) {
		Action a = image(0, null);
		a.inside = s;
		return a;
	}

	private void decidePause() {
		actions[PAUSE] = guide ? tap(image(R.drawable.g_x, null), () -> openGuide(false)) : tap(image(R.drawable.g_x, null), Game.DO_PAUSE, 0);
		if (guide) return;
		actions[MENU] = tap(image(R.drawable.g_menu, text(R.string.game_menu)), () -> {
			Native.act(Game.DO_PAUSE, 0, 0);
			escape();
		});
		actions[GOALS] = tap(image(R.drawable.g_goals, text(R.string.goals)), Game.DO_OBJECTIVES, 0);
		actions[LOAD] = tap(image(R.drawable.g_load, text(R.string.quick_load)), Game.DO_LOAD, 0);
		actions[SAVE] = tap(image(R.drawable.g_save, text(R.string.quick_save)), this::save);
		actions[GUIDE] = tap(image(R.drawable.g_pad, text(R.string.controls)), () -> openGuide(true));
	}

	/** Before a mission starts, and in some missions also later, the engine would refuse without a word. */
	void save() {
		if (game.is(Game.NO_SAVE)) say(text(R.string.say_no_save));
		else Native.act(Game.DO_SAVE, 0, 0);
	}

	/** The card with the map of the controls: the gamepad, the gestures, the settings. */
	void openGuide(boolean open) {
		guide = open;
		guidePage = 0;
		padAsks = false;
		dirty = true;
	}
	void turnGuide(int page) {
		guidePage = Math.max(0, Math.min(2, page));
		dirty = true;
	}
	void set(int i, float value) {
		prefs.set(i, value);
		prefs.save();
		dirty = true;
	}
	/** From the gamepad: which setting, and how to change it. */
	void chooseSetting(int step) {
		setting = Math.max(0, Math.min(Prefs.COUNT - 1, setting + step));
		dirty = true;
	}
	void changeSetting(int step) { set(setting, setting < Prefs.SLIDERS ? prefs.get(setting) + step * 0.1f : 1 - prefs.get(setting)); }

	private void decidePlay() {
		actions[PAUSE] = tap(image(R.drawable.g_pause, null), Game.DO_PAUSE, 1);
		actions[PAUSE].soft = true;
		decideMoves();
		if (game.is(Game.SPYGLASS)) {
			actions[ATTACK] = tap(image(R.drawable.g_plus, text(R.string.zoom_in)), Game.DO_PAGE, -1);
			actions[USE] = tap(image(R.drawable.g_minus, text(R.string.zoom_out)), Game.DO_PAGE, 1);
			Game.Item glass = spyglass();
			actions[WEAPON] = tap(image(R.drawable.g_x, text(R.string.put_away)), () -> use(glass));
			if (glass != null) actions[WEAPON].picture = glass.icon;
			return;
		}
		if (game.held == Game.HELD_BODY) {
			actions[WEAPON] = tap(image(R.drawable.fig_lay, text(R.string.lay_down)), Game.DO_DROP, 0);
			decideUse();
			decideLean();
			return;
		}
		if (game.held != 0) decideHands();
		else {
			decideWeapon();
			decideUse();
		}
		decideLean();
		if (held[ATTACK] != null && held[ATTACK].action.cancellable) {
			actions[BLOCK] = image(R.drawable.g_x, text(R.string.cancel));
			actions[BLOCK].hot = held[ATTACK].cancel;
		}
	}

	private void decideMoves() {
		Action jump = hold(image(R.drawable.fig_jump, null), Game.HOLD_JUMP), crouch;
		jump.soft = true;
		if (game.is(Game.SWIMMING)) {
			jump = hold(image(R.drawable.g_up, text(R.string.swim_up)), Game.HOLD_JUMP);
			crouch = image(R.drawable.g_down, text(R.string.swim_down));
			crouch.down = () -> Native.act(Game.DO_DIVE, 1, 0);
			crouch.up = (ms, cancelled) -> Native.act(Game.DO_DIVE, 0, 0);
		} else if (game.is(Game.CLIMBING)) {
			jump.label = text(R.string.jump_off);
			crouch = game.is(Game.ROPE) ? letGoOfRope() : slideDownLadder();
		} else {
			if (game.is(Game.CLIMBABLE)) {
				jump.image = R.drawable.fig_climb;
				jump.label = text(R.string.climb);
				jump.hot = true;
				jump.soft = false;
				jump.up = (ms, cancelled) -> later(CLIMB, () -> Native.hold(Game.HOLD_JUMP, false));		// a shorter press only jumps
			}
			crouch = image(R.drawable.fig_crouch, null);
			if (padUsed) crouch.down = () -> Native.act(Game.DO_CROUCH, 0, 0);
			else tap(crouch, Game.DO_CROUCH, 0);
			crouch.lit = game.is(Game.CROUCHED);
			crouch.soft = !crouch.lit;
		}
		jump.waits = true;
		crouch.waits = game.is(Game.CLIMBING | Game.SWIMMING);
		actions[JUMP] = jump;
		actions[CROUCH] = crouch;
	}

	private Action slideDownLadder() {
		Action a = hold(image(R.drawable.g_down, text(R.string.slide)), Game.HOLD_CROUCH);
		a.hint = text(R.string.hold);		// let go, he catches on again
		return a;
	}

	/** A tap drops him; while the button is held he slides down, as in the original game, and then catches on again. */
	private Action letGoOfRope() {
		Action a = hold(image(R.drawable.g_down, text(R.string.let_go)), Game.HOLD_CROUCH);
		a.up = (ms, cancelled) -> {
			if (!cancelled && ms <= TAP) Native.act(Game.DO_LET_GO, 0, 0);
			Native.hold(Game.HOLD_CROUCH, false);
		};
		return a;
	}

	private void decideWeapon() {
		Game.Item now = game.weapon(game.weapon);
		if (armed != 0) {
			Game.Item item = game.item(armed);
			Action a = picture(item.icon, text(R.string.throw_it));
			a.hint = text(R.string.hold_farther);
			a.count = item.count;
			a.fill = 1200;
			a.cancellable = true;
			final int id = armed;
			a.up = (ms, cancelled) -> {
				if (cancelled) return;
				Native.act(Game.DO_THROW, id, ms);
				armed = 0;
				dirty = true;
			};
			actions[ATTACK] = a;
			actions[WEAPON] = tap(picture(item.icon, text(R.string.put_away)), () -> { armed = 0; dirty = true; });
			actions[WEAPON].lit = true;
			return;
		}
		if (game.is(Game.GUI)) actions[ATTACK] = hold(image(R.drawable.fig_hand, text(R.string.press)), Game.HOLD_ATTACK);
		if (game.is(Game.NO_WEAPONS)) return;
		if (now == null) {
			Game.Item next = nextWeapon();
			if (next == null) return;
			actions[WEAPON] = tap(picture(next.icon, null), () -> { Game.Item w = nextWeapon(); if (w != null) Native.act(Game.DO_WEAPON, w.id, 0); });
			actions[WEAPON].count = next.count;
			actions[WEAPON].soft = true;
			return;
		}
		boolean sword = now.key.equals("shortsword"), bow = now.count >= 0;
		actions[WEAPON] = tap(image(sword ? R.drawable.fig_scab : bow ? R.drawable.fig_quiv : R.drawable.fig_loop, text(R.string.put_away)), Game.DO_WEAPON, 0);
		actions[WEAPON].lit = true;
		if (actions[ATTACK] != null || game.is(Game.NO_ATTACK)) return;
		Action a = picture(now.icon, null);
		a.count = now.count;
		if (game.is(Game.KNOCKOUT)) {
			a.label = text(R.string.knock_out);
			a.hot = true;
		}
		if (bow) {
			a.fill = 2500;
			a.cancellable = true;
			a.down = () -> Native.hold(Game.HOLD_ATTACK, true);
			a.up = (ms, cancelled) -> { if (cancelled) callOff(); else Native.hold(Game.HOLD_ATTACK, false); };
		} else hold(a, Game.HOLD_ATTACK);
		actions[ATTACK] = a;
		if (sword) actions[BLOCK] = hold(image(R.drawable.fig_block, text(R.string.block)), Game.HOLD_BLOCK);
	}

	private void callOff() {
		say(text(R.string.say_shot_off));
		Native.act(Game.DO_CALL_OFF, 0, 0);
	}

	/** The weapon the button takes out: the last one, or the first that can be used. */
	Game.Item nextWeapon() {
		Game.Item last = game.weapon(lastWeapon);
		if (last != null && last.count != 0) return last;
		for (String key : new String[] { "blackjack", "broadhead", "waterarrow", "shortsword" })
			for (Game.Item w : game.weapons) if (w.key.equals(key) && w.count != 0) return w;
		for (Game.Item w : game.weapons) if (w.count != 0) return w;
		return null;
	}

	private void decideUse() {
		Action a;
		switch (frob) {
			case Game.OPEN: a = image(R.drawable.fig_hand, text(R.string.open)); break;
			case Game.CLOSE: a = image(R.drawable.fig_hand, text(R.string.close)); break;
			case Game.LOCKED: a = image(R.drawable.fig_hand, text(R.string.locked)); break;
			case Game.CLOSER: a = image(R.drawable.fig_hand, text(R.string.come_closer)); break;
			case Game.READ: a = image(R.drawable.fig_hand, text(R.string.read)); break;
			case Game.TAKE: a = image(R.drawable.fig_hand, text(R.string.take)); break;
			case Game.LIGHT: a = image(R.drawable.fig_hand, text(R.string.light)); break;
			case Game.SNUFF: a = image(R.drawable.fig_hand, text(R.string.snuff)); break;
			case Game.PULL: a = image(R.drawable.fig_hand, text(R.string.pull)); break;
			case Game.PRESS: a = image(R.drawable.fig_hand, text(R.string.press)); break;
			case Game.USE: a = image(R.drawable.fig_hand, text(R.string.use)); break;
			case Game.BODY:
				a = image(R.drawable.fig_carry, text(R.string.carry));
				a.hint = text(R.string.hold_drag);
				break;
			case Game.KEY: case Game.ITEM: {
				Game.Item item = game.item(frobItem);
				if (item == null) return;
				actions[USE] = useItemOnTarget(picture(item.icon, text(frob == Game.KEY ? R.string.open_with_key : R.string.use)), item.id, frobTarget);
				return;
			}
			case Game.PICK:
				decidePicks();
				return;
			default: return;
		}
		actions[USE] = useTarget(a, frobTarget);
	}

	/** By the time a waiting button works another thing may be highlighted, or none; then the game does nothing. */
	private static Action useTarget(Action a, int target) {
		hold(a, Game.HOLD_FROB);
		a.down = () -> Native.act(Game.DO_FROB, target, 0);
		a.waits = true;
		return a;
	}
	private static Action useItemOnTarget(Action a, int item, int target) {
		held(a, item);
		a.down = () -> Native.act(Game.DO_ITEM_DOWN, item, target);
		a.waits = true;
		return a;
	}

	private void decidePicks() {
		for (Game.Item i : game.items) {
			if (!i.is(Game.Item.LOCKPICK)) continue;
			boolean snake = i.is(Game.Item.SNAKE);
			int id = snake ? BLOCK : USE;
			if (actions[id] != null && !snake) continue;		// a second pick of the same kind
			boolean now = game.pick == 1 && held[id] != null;
			Action a = held(picture(i.icon, text(now ? R.string.let_go_now : snake ? R.string.pick_snake : R.string.pick_triangle)), i.id);
			if (now) a.hot = true;
			else a.hint = text(R.string.hold);
			final int pick = i.id;
			if (held[id] != null && held[id].wrong) {
				a.label = text(R.string.wrong_pick);
				a.hint = null;
			}
			a.up = (ms, cancelled) -> {
				Native.act(Game.DO_ITEM_UP, pick, 0);
				if (ms < 400) say(text(R.string.say_pick));
			};
			actions[id] = a;
		}
	}

	private void decideHands() {
		if (game.held == Game.HELD_EQUIPPED) {
			actions[WEAPON] = tap(image(R.drawable.fig_hand, text(R.string.put_away)), Game.DO_EQUIP, 0);
			actions[WEAPON].picture = game.heldIcon;
			return;
		}
		Action a = hold(image(R.drawable.fig_throw, text(R.string.throw_it)), Game.HOLD_ATTACK);
		a.hint = text(R.string.hold_harder);
		a.fill = 1200;
		a.up = (ms, cancelled) -> {
			if (cancelled) Native.act(Game.DO_KEEP, 0, 0);
			Native.hold(Game.HOLD_ATTACK, false);
		};
		actions[ATTACK] = a;
		actions[USE] = tap(image(R.drawable.fig_down, text(R.string.put_down)), () -> {		// a longer press would eat the apple or put out the candle
			Native.hold(Game.HOLD_FROB, true);
			later(100, () -> Native.hold(Game.HOLD_FROB, false));
		});
		if (!game.is(Game.NO_TURN)) actions[BLOCK] = hold(image(R.drawable.g_rotate, text(R.string.turn)), Game.HOLD_BLOCK);
		actions[SLOT + 1] = distance(R.drawable.g_plus, R.string.farther, 1);		// the belt has nothing to do now
		actions[SLOT + 2] = distance(R.drawable.g_minus, R.string.nearer, -1);
		if (game.held == Game.HELD_OBJECT) return;
		actions[WEAPON] = tap(image(R.drawable.fig_hand, text(game.held == Game.HELD_FOOD ? R.string.eat : game.held == Game.HELD_LIGHT ? R.string.snuff : game.held == Game.HELD_UNLIT ? R.string.light : R.string.use)), Game.DO_EQUIP, 0);
		actions[WEAPON].picture = game.heldIcon;
	}

	private Action distance(int image, int label, int step) {
		Action a = image(image, text(label));
		a.again = a.down = () -> Native.act(Game.DO_DISTANCE, step, 0);
		a.waits = true;
		a.soft = true;
		return a;
	}

	boolean listening() { return actions[LEAN] != null && wall == 2 && game.lean == 0; }

	private void decideLean() {
		if (game.lean == 0 && wall == 0 && !prefs.leanAlways || game.is(Game.SWIMMING | Game.CLIMBING)) return;
		Action a;
		if (game.lean != 0) {
			a = tap(image(R.drawable.fig_lean, text(R.string.straighten)), Game.DO_LEAN, 0);
			a.lit = true;
		} else if (wall == 2) a = tap(image(R.drawable.fig_listen, text(R.string.listen)), Game.DO_LEAN, FORWARD);
		else a = tap(image(R.drawable.fig_lean, text(R.string.lean)), () -> say(text(R.string.say_lean)));
		actions[LEAN] = a;
	}

	void lean(int side) {
		if (held[LEAN] != null) held[LEAN].done = true;
		if (side != game.lean) Native.act(Game.DO_LEAN, side, 0);
	}

	// ------------------------------------------------------------ pressing

	void press(int id) {
		Action a = actions[id];
		if (a == null || held[id] != null) return;
		held[id] = new Held(a);
		if (a.waits && !padUsed) held[id].waits = true;
		else if (a.down != null) a.down.run();
		if (id == BLOCK && a.down == null && a.up == null) {		// "Cancel" for the gamepad; a finger slides there instead
			Held attack = held[ATTACK];
			if (attack != null && !attack.done) {
				attack.cancel = true;
				release(ATTACK, true);
			}
		}
		dirty = true;
	}

	void release(int id, boolean cancelled) {
		Held h = held[id];
		if (h == null) return;
		held[id] = null;
		dirty = true;
		if (h.waits) {
			if (cancelled || h.cancel) return;
			final int ms = h.ms();
			h.action.down.run();
			if (h.action.up != null) later(100, () -> h.action.up.run(ms, false));
		} else if (h.wheel) {
			Sector s = chosen;
			boolean take = wheel && s != null && !cancelled;
			wheel = false;
			chosen = null;
			if (take) takeWeapon(s);
		} else if (h.action.up != null && !h.done) h.action.up.run(h.ms(), cancelled || h.cancel);
	}

	void releaseAll() { for (int id = 0; id < COUNT; id++) release(id, true); }

	// ------------------------------------------------------------ the weapon wheel

	boolean canChooseWeapon() { return playing() && !reading() && !game.is(Game.NO_WEAPONS | Game.SPYGLASS) && game.held == 0 && armed == 0 && !game.weapons.isEmpty(); }

	void openWheel(Held h) {
		if (!canChooseWeapon()) return;
		h.wheel = wheel = true;
		chosen = null;
		dirty = true;
	}

	/** Point at a weapon: the way from the centre, up is negative y. */
	void aimWheel(float x, float y, float least) {
		Sector was = chosen;
		chosen = null;
		if (Math.hypot(x, y) >= least) {
			double angle = Math.toDegrees(Math.atan2(x, -y));
			for (Sector s : WHEEL) {
				Game.Item w = onWheel(s);
				if (w != null && w.count != 0 && Math.abs((angle - s.angle + 900) % 360 - 180) <= s.width / 2f) chosen = s;
			}
		}
		if (chosen != was) dirty = true;
	}

	Game.Item onWheel(Sector s) {
		for (Game.Item w : game.weapons) if (w.key.equals(s.key)) return w;
		return null;
	}

	private void takeWeapon(Sector s) {
		Game.Item w = onWheel(s);
		if (w == null) return;
		lastWeapon = w.id;
		if (w.id != game.weapon) Native.act(Game.DO_WEAPON, w.id, 0);		// the same one again would put it away
	}

	// ------------------------------------------------------------ the belt and the bag

	private Game.Item byKey(String key) {
		for (Game.Item i : game.items) if (i.key.equals(key)) return i;
		return null;
	}

	private Game.Item spyglass() {
		for (Game.Item i : game.items) if (i.is(Game.Item.SPYGLASS)) return i;
		return null;
	}
	void useSpyglass() { use(spyglass()); }

	/** Pinned things keep their places; a free place shows something else worth having at hand. */
	private void fillBelt() {
		Game.Item[] was = belt.clone();
		List<Game.Item> spare = new ArrayList<>();
		for (Game.Item i : game.items) if (i.group <= 1 && !i.is(Game.Item.LOCKPICK)) spare.add(i);
		for (int s = 0; s < 4; s++) {
			belt[s] = byKey(prefs.pins[s]);
			spare.remove(belt[s]);
		}
		for (int s = 0; s < 4; s++) {
			if (belt[s] != null || was[s] == null) continue;
			Game.Item same = byKey(was[s].key);
			if (spare.remove(same)) belt[s] = same;
		}
		for (int s = 0; s < 4; s++) if (belt[s] == null && !spare.isEmpty()) belt[s] = spare.remove(0);
	}

	private Action slot(Game.Item item) {
		Action a = picture(item.icon, null);
		a.count = item.count;
		a.lit = item.is(Game.Item.ON) || item.id == armed;
		a.soft = !a.lit && !bagOpen;
		if (bagOpen) return tap(a, () -> { selected = item.key; dirty = true; });
		if (item.group == 1) {		// a potion is not drunk by accident
			a.fill = USE_AFTER;
			return tap(a, () -> say(context.getString(R.string.say_hold, item.name)));
		}
		return tap(a, () -> use(item));
	}

	void use(Game.Item item) {
		if (item == null) return;
		bagOpen = pinning = false;
		dirty = true;
		if (item.is(Game.Item.THROWN)) armed = armed == item.id ? 0 : item.id;
		else Native.act(Game.DO_USE, item.id, 0);
	}

	void toggleBag() {
		bagOpen = !bagOpen;
		pinning = false;
		if (bagOpen && byKey(selected) == null) selected = game.items.isEmpty() ? "" : bagOrder().get(0).key;
		dirty = true;
	}

	/** As the bag shows them: tools, potions, keys, papers. */
	List<Game.Item> bagOrder() {
		List<Game.Item> all = new ArrayList<>();
		for (int g = 0; g < 4; g++) for (Game.Item i : game.items) if (i.group == g) all.add(i);
		return all;
	}

	Game.Item selectedItem() {
		Game.Item i = byKey(selected);
		return i != null || game.items.isEmpty() ? i : bagOrder().get(0);
	}

	/** The nearest thing in that direction. */
	void select(int dx, int dy) {
		Game.Item now = selectedItem();
		Cell from = null, best = null;
		for (Cell c : cells) if (c.item == now) from = c;
		if (from == null) return;
		float least = Float.MAX_VALUE;
		for (Cell c : cells) {
			float along = (c.x - from.x) * dx + (c.y - from.y) * dy, aside = Math.abs((c.x - from.x) * dy) + Math.abs((c.y - from.y) * dx);
			if (along < 1 || along + 3 * aside >= least) continue;
			least = along + 3 * aside;
			best = c;
		}
		if (best != null) selected = best.item.key;
		dirty = true;
	}

	void dropSelected() {
		Game.Item i = selectedItem();
		if (i == null || !i.is(Game.Item.DROPPABLE)) return;
		bagOpen = pinning = false;
		dirty = true;
		Native.act(Game.DO_DROP_ITEM, i.id, 0);
	}

	void pin(Game.Item item, int place) {
		if (item == null) return;
		for (int s = 0; s < 4; s++) if (belt[s] != null && belt[s].key.equals(item.key)) prefs.pins[s] = belt[place] == null ? "" : belt[place].key;
		prefs.pins[place] = item.key;
		prefs.save();
		pinning = false;
		dirty = true;
		say(context.getString(R.string.say_pinned, item.name));
	}

	// ------------------------------------------------------------ the rest

	void page(int step) { Native.act(Game.DO_PAGE, step, 0); }

	/** Android's "back". Returns false when the game's menu should get it. */
	boolean back() {
		if (guide) openGuide(false);
		else if (!game.is(Game.PLAY) || game.is(Game.CINEMATIC)) return false;
		else if (wheel) { wheel = false; dirty = true; }
		else if (bagOpen) toggleBag();
		else if (reading()) Native.act(Game.DO_CLOSE, 0, 0);
		else Native.act(Game.DO_PAUSE, game.is(Game.PAUSED) ? 0 : 1, 0);
		return true;
	}
}
