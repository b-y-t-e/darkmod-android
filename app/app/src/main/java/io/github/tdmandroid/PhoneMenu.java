package io.github.tdmandroid;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The menu for a phone, as in design/menu.html, drawn over the game's own one. The engine says which of its screens is open and does
 * what is chosen here. Sizes are in units of 1/360 of the screen's height. A gold frame shows what the gamepad has chosen.
 */
final class PhoneMenu extends FrameLayout {
	// the first five are the engine's, see port/src/phonemenu.cpp
	private static final int GAMES_OWN = 0, MAIN = 1, PAUSE = 2, FAILED = 3, START = 4, MISSIONS = 5, DOWNLOADS = 6, SETTINGS = 7, SAVES = 8, GOALS = 9, NOTES = 10;
	private static final int INK = 0xFF24160C, BRASS = 0xFFF0B24A, CREAM = 0xFFF6E3B4, LEATHER = 0xFF3A1A0E, CHOSEN = 0xFF7A3416, EDGE = 0xFFB9802F, FRAME = 0xFFFFE39A;
	private static final int[] TABS = { R.string.tab_game, R.string.tab_difficulty, R.string.tab_sound, R.string.tab_picture, R.string.tab_controls };

	private final Activity activity;
	private final Controls controls;
	private final MenuState state = new MenuState();
	private final Typeface bold, medium;
	private final ExecutorService loader = Executors.newSingleThreadExecutor();
	private final LruCache<String, Bitmap> pictures = new LruCache<>(40);
	private final FrameLayout page;			// the screen
	private final FrameLayout front;		// a question over it
	private final TextView note;			// a short message at the bottom
	final FrameLayout ways;					// buttons over the screens that are the game's own
	private int way;

	private float u = 1;
	private int cutLeft, cutRight, version = -1, root, screen, tab;
	private String built = "";				// what the screen was made from
	private int sent = -1, awaited;			// commands given to the engine; the last one that has to be finished before the next
	private long awaitedSince, noteUntil;
	private Runnable after;					// when that one is finished
	private boolean saving, byName, frame;	// frame: the gamepad or a keyboard is used, so show what is chosen
	private String mission = "", search = "";
	private View chosen, prefer, under;		// under: what was chosen before the question
	private ScrollView scroller;
	private Runnable cancel;				// what "back" does to the question
	private boolean deleting;				// files, on the other thread
	private boolean asking, filled;			// filled: the screen had its contents, not only a promise of them
	private final Map<String, TextView> transfers = new HashMap<>();

	PhoneMenu(Activity activity, Controls controls) {
		super(activity);
		this.activity = activity;
		this.controls = controls;
		bold = getResources().getFont(R.font.bold);
		medium = getResources().getFont(R.font.medium);
		page = new FrameLayout(activity);
		front = new FrameLayout(activity);
		front.setBackgroundColor(0xB0000000);
		front.setClickable(true);
		front.setVisibility(GONE);
		note = new TextView(activity);
		note.setTypeface(bold);
		note.setTextColor(CREAM);
		note.setVisibility(GONE);
		addView(page);
		addView(front);
		addView(note, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
		ways = new FrameLayout(activity);
		ways.setVisibility(GONE);
		setClickable(true);			// nothing here reaches the game's menu below
		setVisibility(INVISIBLE);			// not GONE, which would leave it without a size
	}

	boolean shown() { return getVisibility() == VISIBLE; }
	/** On the first screen, where the news about updates are. */
	boolean atHome() { return shown() && screen == MAIN; }

	void place(int left, int right) {
		if (left == cutLeft && right == cutRight) return;		// also the soft keyboard leads here, and the search must stay
		cutLeft = left;
		cutRight = right;
		built = "";
		way = -1;
	}

	@Override
	protected void onSizeChanged(int w, int h, int oldW, int oldH) {
		u = Math.min(h / 360f, w / 620f);
		built = "";
		post(this::update);
	}

	/** Another language, for example: the words change, so everything is made again. */
	@Override
	protected void onConfigurationChanged(android.content.res.Configuration now) {
		super.onConfigurationChanged(now);
		built = "";
		way = -1;
	}

	// ------------------------------------------------------------ the engine

	/** Tell the engine to do something. */
	private void send(String what, String with) {
		sent++;
		Native.choose(what.getBytes(StandardCharsets.ISO_8859_1), with.getBytes(StandardCharsets.ISO_8859_1));
	}
	/** The same, and take no other orders until it is done. */
	private void order(String what, String with, Runnable then) {
		if (waiting()) return;
		send(what, with);
		awaited = sent;
		awaitedSince = SystemClock.uptimeMillis();
		after = then;
	}
	private void order(String what, String with) { order(what, with, null); }
	private boolean waiting() { return deleting || awaited > state.done; }

	/** Once per frame. Is anything of the app's menu on the screen? */
	void update() {
		Game game = controls.game;
		if (game.menu != version) {
			version = game.menu;
			state.read(Native.menu());
			if (sent < 0) sent = awaited = state.done;		// this screen was closed and opened again, the engine went on
			if (!state.language.isEmpty() && !state.language.equals(Language.saved(activity))) {
				Language.save(activity, state.language);
				((Language.Screen) activity).speak();
				way = -1;
				controls.touch();
			}
		}
		int now = game.is(Game.LOADING) ? GAMES_OWN : state.screen;
		if (now == GAMES_OWN && waiting() && state.way != MenuState.WAY_ANSWER && game.is(Game.MENU) && !game.is(Game.LOADING)) now = root;		// it is on its way to somewhere else
		if (now != root) {
			root = screen = now;
			saving = false;
			close();
			built = "";
			if (now != GAMES_OWN) send("watch", "");
		}
		if (screen == DOWNLOADS && state.list == MenuState.LIST_NONE) order("online", "");
		if (!waiting() && after != null) {
			Runnable work = after;
			after = null;
			work.run();
		}
		boolean show = root != GAMES_OWN && !controls.guide;
		int lead = root == GAMES_OWN && !controls.guide && game.is(Game.MENU) && !game.is(Game.LOADING) && state.way != MenuState.WAY_ANSWER ? state.way : MenuState.WAY_NONE;
		if (lead != way && getWidth() > 0) showWays(lead);
		if (show != shown()) {
			setVisibility(show ? VISIBLE : INVISIBLE);
			built = "";
			controls.touch();
			if (!show) hideKeyboard();
		}
		if (!show || getWidth() == 0) return;
		frame = controls.padUsed || frame && !isInTouchMode();
		String key = key();
		if (!key.equals(built)) {
			boolean same = built.startsWith(screen + "\t");
			build(same);
			built = key;
		}
		if (screen == DOWNLOADS) for (MenuState.Online o : state.online) {
			TextView t = transfers.get(o.id);
			if (t != null) showTransfer(t, o);
		}
		if (state.box != null && !asking) showBox(state.box);
		long time = SystemClock.uptimeMillis();
		if (waiting() && time - awaitedSince > 300) say(text(R.string.menu_wait), 200);
		if (note.getVisibility() == VISIBLE && time > noteUntil) note.setVisibility(GONE);
		mark();
	}

	/** Big ones instead of the small words of the game. Missions make these screens in their own style, so the rest of them stays. */
	private void showWays(int now) {
		way = now;
		ways.removeAllViews();
		ways.setVisibility(now == MenuState.WAY_NONE ? GONE : VISIBLE);
		controls.touch();
		if (leadsBack()) addWay(text(R.string.back), "back", Gravity.LEFT);
		if (leadsOn()) addWay(text(now == MenuState.WAY_SKIP ? R.string.skip : now == MenuState.WAY_SHOP ? R.string.menu_begin : R.string.menu_next), "on", Gravity.RIGHT);
	}
	private void addWay(String name, String where, int side) {
		TextView t = button(name, false, () -> order("way", where));
		LayoutParams p = new LayoutParams(OWN, px(46), Gravity.BOTTOM | side);
		t.setMinWidth(px(110));
		p.setMargins(Math.max(cutLeft, 0) + px(16), 0, Math.max(cutRight, 0) + px(16), px(10));
		ways.addView(t, p);
	}
	boolean leading() { return way > MenuState.WAY_NONE; }
	private boolean leadsBack() { return way == MenuState.WAY_BOTH || way == MenuState.WAY_BACK || way == MenuState.WAY_SHOP; }
	private boolean leadsOn() { return leading() && way != MenuState.WAY_BACK; }
	/** For Android's "back" and the gamepad. Returns false when there is no such way. */
	boolean lead(boolean back) {
		if (back ? !leadsBack() : !leadsOn()) return false;
		order("way", back ? "back" : "on");
		return true;
	}

	private String key() {
		Updater news = controls.updater;
		String s = screen + "\t" + tab + saving + byName + mission + controls.game.is(Game.PLAY) + controls.padUsed + state.language;
		switch (screen) {
			case MAIN: return s + state.missionLines.length() + state.saveLines + state.list + state.online.size() + (news.available() ? news.title() + news.hint(!controls.padUsed) : "");
			case START: return s + state.goalLines + state.difficulty + state.shop + String.join(",", state.difficulties);
			case MISSIONS: return s + state.missionLines;
			case DOWNLOADS: return s + state.list + state.online.size();
			case SAVES: case FAILED: return s + state.saveLines;
			case GOALS: return s + state.goalLines;
			case NOTES: return s + state.notesOf;
			case SETTINGS: return s + values.size() + (values.keySet().containsAll(asked) || waiting());		// asked again when that was not possible
			default: return s;
		}
	}

	// ------------------------------------------------------------ pieces

	private String text(int id) { return activity.getString(id); }
	private String text(int id, Object... with) { return activity.getString(id, with); }
	private int px(float units) { return Math.round(units * u); }

	private TextView words(CharSequence s, float size, int color, Typeface face) {
		TextView t = new TextView(activity);
		t.setText(s);
		t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u);
		t.setTextColor(color);
		t.setTypeface(face);
		t.setFontFeatureSettings("'lnum'");
		return t;
	}

	/** A line in bold and under it a smaller one. */
	private CharSequence lines(String title, String small, float size) {
		if (small == null || small.isEmpty()) return title;
		SpannableStringBuilder b = new SpannableStringBuilder(title).append("\n").append(small);
		int from = title.length() + 1;
		b.setSpan(new AbsoluteSizeSpan(px(size)), from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		if (android.os.Build.VERSION.SDK_INT >= 28) b.setSpan(new TypefaceSpan(medium), from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		return b;
	}

	private GradientDrawable box(int fill, int edge, float width) {
		GradientDrawable d = new GradientDrawable();
		d.setColor(fill);
		d.setCornerRadius(7 * u);
		d.setStroke(Math.max(1, px(width)), edge);
		return d;
	}
	private Drawable skin(int fill, int edge, float width) {
		StateListDrawable all = new StateListDrawable();
		all.addState(new int[] { android.R.attr.state_pressed }, box(0xFF8E4320, FRAME, 2));
		all.addState(new int[] { android.R.attr.state_selected }, box(fill, FRAME, 3.4f));
		all.addState(new int[] {}, box(fill, edge, width));
		return all;
	}

	private TextView button(CharSequence s, boolean main, Runnable work) {
		TextView t = words(s, main ? 21 : 17, CREAM, bold);
		t.setGravity(Gravity.CENTER);
		t.setMinHeight(px(main ? 58 : 46));
		t.setPadding(px(16), px(3), px(16), px(3));
		t.setBackground(main ? skin(CHOSEN, BRASS, 1.4f) : skin(LEATHER, EDGE, 1.4f));
		t.setOnClickListener(v -> work.run());
		if (main) prefer = t;
		return t;
	}
	private TextView button(int s, Runnable work) { return button(text(s), false, work); }
	private TextView wide(CharSequence s, boolean main, Runnable work) {
		TextView t = button(s, main, work);
		t.setGravity(Gravity.CENTER_VERTICAL);
		return t;
	}

	private LinearLayout stack(boolean vertical) {
		LinearLayout l = new LinearLayout(activity);
		l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
		return l;
	}
	private static final int FULL = LayoutParams.MATCH_PARENT, OWN = LayoutParams.WRAP_CONTENT;
	private LinearLayout.LayoutParams size(int w, int h, float weight, float gapLeft, float gapTop) {
		LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
		p.leftMargin = px(gapLeft);
		p.topMargin = px(gapTop);
		return p;
	}
	private void add(LinearLayout to, View v, float gap) { to.addView(v, size(FULL, OWN, 0, 0, to.getChildCount() == 0 ? 0 : gap)); }
	private LinearLayout pair(View... all) {
		LinearLayout l = stack(false);
		for (View v : all) l.addView(v, size(0, FULL, 1, l.getChildCount() == 0 ? 0 : 8, 0));
		return l;
	}

	/** A line of a list. */
	private LinearLayout row(CharSequence s, boolean on, Runnable work, View... right) {
		LinearLayout l = stack(false);
		l.setGravity(Gravity.CENTER_VERTICAL);
		l.setMinimumHeight(px(52));
		l.setPadding(px(14), px(4), px(12), px(4));
		l.setBackground(on ? skin(CHOSEN, BRASS, 1.2f) : skin(0xD9120B08, 0xFF6D4A25, 1));
		l.addView(words(s, 17, on ? 0xFFFFF3D6 : 0xFFEFE3CD, bold), size(0, OWN, 1, 0, 0));
		for (View v : right) if (v != null) l.addView(v, size(OWN, OWN, 0, 12, 0));
		if (work != null) l.setOnClickListener(v -> work.run());
		if (on) prefer = l;
		return l;
	}
	private TextView mark(String s) { return words(s, 19, BRASS, bold); }

	private ScrollView scroll(View inside) {
		ScrollView s = new ScrollView(activity) {
			@Override
			protected void onScrollChanged(int l, int t, int oldL, int oldT) {
				super.onScrollChanged(l, t, oldL, oldT);
				invalidate();
			}
		};
		s.addView(inside);
		s.setScrollbarFadingEnabled(false);
		s.setFocusable(false);
		scroller = s;
		return s;
	}
	private LinearLayout parchment() {
		LinearLayout l = stack(true);
		l.setBackgroundResource(R.drawable.setup_parchment);
		l.setPadding(px(26), px(20), px(26), px(20));
		return l;
	}

	private void backdrop() {
		page.removeAllViews();
		transfers.clear();
		scroller = null;
		prefer = chosen = null;
		if (controls.game.is(Game.PLAY)) page.setBackgroundColor(screen == PAUSE ? 0x8C040609 : 0xD2040609);		// the game itself, stopped
		else {
			page.setBackgroundColor(0xFF000000);
			ImageView back = new ImageView(activity);
			back.setImageResource(R.drawable.setup_back);
			back.setScaleType(ImageView.ScaleType.CENTER_CROP);
			if (screen != MAIN) back.setAlpha(0.55f);
			page.addView(back, new LayoutParams(FULL, FULL));
		}
	}

	/** The bar at the top with "back", the name of the screen and what is given. Returns the room below. */
	private LinearLayout under(String title, View... right) {
		LinearLayout top = stack(false);
		top.setGravity(Gravity.CENTER_VERTICAL);
		top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xCC000000, 0x66000000 }));
		int left = Math.max(px(24), cutLeft + px(10)), end = Math.max(px(24), cutRight + px(10));
		top.setPadding(left, 0, end, 0);
		TextView back = button("\u2039", false, this::back);
		back.setContentDescription(text(R.string.back));
		back.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * u);
		back.setPadding(0, 0, 0, px(4));
		top.addView(back, size(px(48), px(44), 0, 0, 0));
		TextView name = words(title, 23, CREAM, bold);
		name.setSingleLine();
		name.setEllipsize(android.text.TextUtils.TruncateAt.END);
		top.addView(name, size(0, OWN, 1, 12, 0));
		for (View v : right) if (v != null) top.addView(v, size(OWN, px(52), 0, 4, 0));
		page.addView(top, new LayoutParams(FULL, px(52)));
		LinearLayout room = stack(false);
		LayoutParams p = new LayoutParams(FULL, FULL);
		p.setMargins(left, px(58), end, px(8));
		page.addView(room, p);
		return room;
	}

	private TextView tab(int name, boolean on, Runnable work) {
		TextView t = words(text(name), 17, on ? BRASS : CREAM, bold);
		t.setGravity(Gravity.CENTER);
		t.setPadding(px(12), 0, px(12), 0);
		StateListDrawable d = new StateListDrawable();
		d.addState(new int[] { android.R.attr.state_selected }, box(0x40FFE39A, FRAME, 2.5f));
		d.addState(new int[] { android.R.attr.state_pressed }, box(0x40FFE39A, 0, 0));
		d.addState(new int[] {}, box(on ? 0x50F0B24A : 0, 0, 0));
		t.setBackground(d);
		t.setOnClickListener(v -> work.run());
		return t;
	}

	// ------------------------------------------------------------ screens

	private void build(boolean same) {
		List<View> before = targets();
		same &= filled;
		filled = true;
		int at = same && chosen != null ? before.indexOf(chosen) : -1, down = same && scroller != null ? scroller.getScrollY() : 0;
		backdrop();
		switch (screen) {
			case MAIN: main(); break;
			case PAUSE: pause(); break;
			case FAILED: failed(); break;
			case START: start(); break;
			case MISSIONS: missions(); break;
			case DOWNLOADS: downloads(); break;
			case SETTINGS: settings(); break;
			case SAVES: saves(); break;
			case GOALS: goals(); break;
			case NOTES: notes(); break;
		}
		List<View> all = targets();
		chosen = at >= 0 && at < all.size() ? all.get(at) : prefer != null ? prefer : all.isEmpty() ? null : all.get(Math.min(1, all.size() - 1));
		ScrollView s = scroller;
		if (s != null && down > 0) beforeDrawing(s, () -> s.scrollTo(0, down));
		else if (s != null && prefer != null && inside(prefer, s)) beforeDrawing(s, () -> reveal(prefer));
	}

	/** Once the sizes are known, but before anything is seen: the list must not jump. */
	private static void beforeDrawing(View v, Runnable work) {
		v.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
			@Override
			public boolean onPreDraw() {
				v.getViewTreeObserver().removeOnPreDrawListener(this);
				work.run();
				return true;
			}
		});
	}

	private void open(int next) {
		if (waiting()) return;
		if (screen == SETTINGS && next != SETTINGS) send("watch", "");
		screen = next;
		values.clear();
		built = "";
		hideKeyboard();
		update();
	}

	void back() {
		if (asking) {
			Runnable work = cancel;
			close();
			if (work != null) work.run();
			return;
		}
		if (waiting()) return;
		if (screen != root) open(screen == NOTES ? MISSIONS : root);
		else if (root == PAUSE) resume();
		else if (root == START) order("go", "BACKWARD");
		else if (root == MAIN) ask(text(R.string.menu_quit_ask), R.string.menu_quit, () -> order("quit", ""));
	}
	private void resume() { order("resume", ""); }

	private MenuState.Mission current() {
		for (MenuState.Mission m : state.missions) if (m.is(MenuState.Mission.CURRENT)) return m;
		return null;
	}

	private static String when(long seconds) {
		Date d = new Date(seconds * 1000);
		boolean today = android.text.format.DateUtils.isToday(d.getTime());
		return (today ? DateFormat.getTimeInstance(DateFormat.SHORT) : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)).format(d);
	}

	private void main() {
		int w = getWidth(), h = getHeight(), wide = Math.min(px(500), w - px(190)), left = Math.min(w - wide - Math.max(cutRight, px(20)), Math.round(w * 0.33f));
		ImageView thief = new ImageView(activity);
		thief.setImageResource(R.drawable.setup_thief);
		thief.setScaleType(ImageView.ScaleType.FIT_END);
		LayoutParams p = new LayoutParams(px(188), px(350), Gravity.BOTTOM);
		p.leftMargin = Math.max(cutLeft, left - px(188));
		page.addView(thief, p);
		LinearLayout sheet = parchment();
		sheet.setPadding(px(28), px(14), px(28), px(14));
		sheet.setGravity(Gravity.CENTER_VERTICAL);
		p = new LayoutParams(wide, h - px(12), Gravity.CENTER_VERTICAL);
		p.leftMargin = left;
		page.addView(sheet, p);
		Updater news = controls.updater;
		if (news.available()) add(sheet, wide(lines(news.title(), news.hint(!controls.padUsed), 13.5f), false, news::offer), 0);
		else {
			ImageView logo = new ImageView(activity);
			logo.setImageResource(R.drawable.setup_title);
			sheet.addView(logo, size(FULL, px(44), 0, 0, 0));
		}
		MenuState.Mission m = current();
		if (m != null && !state.saves.isEmpty()) {
			MenuState.Save s = state.saves.get(0);
			add(sheet, wide(lines(text(R.string.menu_continue), text(R.string.menu_continue_from, m.title, when(s.time)), 13.5f), true, () -> order("load", s.file)), 7);
		} else if (m != null) add(sheet, wide(lines(text(R.string.menu_play), m.title, 13.5f), true, () -> order("play", m.id)), 7);
		String count = activity.getResources().getQuantityString(R.plurals.menu_installed, state.missions.size(), state.missions.size());
		add(sheet, wide(lines(text(R.string.menu_missions), state.online.isEmpty() ? text(R.string.menu_more, count) : text(R.string.menu_more_count, count, state.online.size()), 13.5f), m == null, () -> open(MISSIONS)), 7);
		add(sheet, pair(button(R.string.menu_load, () -> open(SAVES)), button(R.string.guide_settings, () -> open(SETTINGS))), 7);
		add(sheet, pair(button(R.string.menu_credits, () -> order("go", "CREDITS")), button(R.string.menu_quit, this::back)), 7);
	}

	private LinearLayout middle(float width) {
		LinearLayout sheet = parchment();
		sheet.setGravity(Gravity.CENTER_VERTICAL);
		page.addView(sheet, new LayoutParams(px(width), getHeight() - px(14), Gravity.CENTER));
		return sheet;
	}

	private void pause() {
		LinearLayout sheet = middle(400);
		add(sheet, button(text(R.string.back_to_game), true, this::resume), 0);
		add(sheet, pair(button(R.string.menu_save, () -> {
			if (controls.game.is(Game.NO_SAVE)) say(text(R.string.say_no_save), 2500);
			else { saving = true; open(SAVES); }
		}), button(R.string.menu_load_short, () -> { saving = false; open(SAVES); })), 7);
		add(sheet, button(R.string.goals, () -> open(GOALS)), 7);
		add(sheet, pair(button(R.string.guide_settings, () -> open(SETTINGS)), button(R.string.controls, () -> controls.openGuide(true))), 7);
		add(sheet, button(R.string.menu_end, () -> ask(text(R.string.menu_end_ask), R.string.menu_end, () -> order("end", ""))), 7);
	}

	private void failed() {
		LinearLayout sheet = middle(420);
		TextView title = words(text(R.string.menu_failed), 24, INK, bold);
		title.setGravity(Gravity.CENTER);
		add(sheet, title, 0);
		if (!state.saves.isEmpty()) {
			MenuState.Save s = state.saves.get(0);
			add(sheet, button(lines(text(R.string.menu_load_last), when(s.time), 13.5f), true, () -> order("load", s.file)), 9);
			add(sheet, button(R.string.menu_load_other, () -> open(SAVES)), 7);
		}
		add(sheet, button(text(R.string.menu_restart), state.saves.isEmpty(), () -> order("restart", "")), 7);
		add(sheet, pair(button(R.string.goals, () -> open(GOALS)), button(R.string.menu_end, () -> order("go", "MAINMENU"))), 7);
	}

	private void addGoals(LinearLayout to) {
		if (state.goals.isEmpty()) add(to, words(text(R.string.menu_no_goals), 17, INK, medium), 0);
		for (MenuState.Goal g : state.goals) {
			LinearLayout l = stack(false);
			boolean over = g.state == MenuState.Goal.INVALID;
			String sign = screen == START ? "\u2022" : g.state == MenuState.Goal.DONE ? "\u2713" : g.state == MenuState.Goal.FAILED ? "\u2717" : over ? "\u2013" : "\u25CB";
			l.addView(words(sign, 17, g.state == MenuState.Goal.FAILED ? 0xFF9C1C0C : INK, bold), size(px(22), OWN, 0, 0, 0));
			TextView t = words(g.text, 17, INK, medium);
			if (over || g.state == MenuState.Goal.DONE) t.setAlpha(0.65f);
			l.addView(t, size(0, OWN, 1, 0, 0));
			add(to, l, 6);
		}
	}

	private void goals() {
		LinearLayout sheet = parchment(), inside = stack(true);
		addGoals(inside);
		sheet.addView(scroll(inside), size(FULL, 0, 1, 0, 0));
		under(text(R.string.goals)).addView(sheet, size(0, FULL, 1, 0, 0));
	}

	private void start() {
		MenuState.Mission m = current();
		LinearLayout room = under(m == null ? "" : m.title), sheet = parchment(), inside = stack(true), right = stack(true);
		add(sheet, words(text(R.string.goals), 22, INK, bold), 0);
		addGoals(inside);
		sheet.addView(scroll(inside), size(FULL, 0, 1, 0, 6));
		room.addView(sheet, size(0, FULL, 1.25f, 0, 0));
		for (int i = 0; i < state.difficulties.length; i++) {
			String level = String.valueOf(i);
			boolean on = i == state.difficulty;
			if (!state.difficulties[i].isEmpty()) add(right, row(state.difficulties[i], on, () -> order("difficulty", level), on ? mark("\u2713") : null), 6);
		}
		if (state.shop) add(right, words(text(R.string.menu_shop), 14.5f, 0xFFEFE3CD, medium), 10);
		add(right, button(text(state.shop ? R.string.menu_to_shop : R.string.menu_begin), true, () -> order("go", "FORWARD")), 10);
		room.addView(right, size(0, FULL, 1, 12, 0));
	}

	private void missions() {
		LinearLayout room = under(text(R.string.menu_missions), tab(R.string.tab_installed, true, () -> {}), tab(R.string.tab_online, false, this::openDownloads)), list = stack(true);
		MenuState.Mission seen = null;
		for (MenuState.Mission m : state.missions) if (m.id.equals(mission)) seen = m;
		if (seen == null) seen = current();
		if (seen == null && !state.missions.isEmpty()) seen = state.missions.get(0);
		for (MenuState.Mission m : state.missions)
			add(list, row(lines(m.title, m.author, 13.5f), m == seen, () -> { mission = m.id; update(); }, m.is(MenuState.Mission.COMPLETED) ? mark("\u2713") : null), 6);
		room.addView(scroll(list), size(0, FULL, 1, 0, 0));
		ScrollView lists = scroller;
		LinearLayout sheet = parchment();
		room.addView(sheet, size(0, FULL, 0.95f, 12, 0));
		if (seen == null) return;
		MenuState.Mission m = seen;
		add(sheet, words(m.title, 21, INK, bold), 0);
		sheet.addView(scroll(words(m.completed.isEmpty() ? m.about : lines(m.about, "\n" + text(R.string.menu_completed, m.completed), 15), 16.5f, INK, medium)), size(FULL, 0, 1, 0, 4));
		scroller = lists;
		View row = prefer;
		add(sheet, button(text(R.string.menu_play), true, () -> play(m)), 6);
		if (row != null) prefer = row;
		boolean mine = m.is(MenuState.Mission.CURRENT);
		TextView remove = button(R.string.menu_delete, () -> {
			if (mine) say(text(R.string.menu_delete_current), 3500);
			else ask(text(R.string.menu_delete_ask, m.title) + (BUNDLED.contains(m.id) ? "\n" + text(R.string.menu_delete_bundled) : ""), R.string.menu_delete, () -> order("stop", m.id, () -> delete(m)));		// a download of it would bring it back
		});
		if (mine) remove.setAlpha(0.55f);
		add(sheet, m.is(MenuState.Mission.NOTES) ? pair(button(R.string.menu_about, () -> { send("notes", m.id); mission = m.id; open(NOTES); }), remove) : remove, 6);
	}

	private boolean downloading() {
		for (MenuState.Online o : state.online) if (o.busy()) return true;
		return false;
	}

	private void play(MenuState.Mission m) {
		if (m.is(MenuState.Mission.NEWER)) say(text(R.string.menu_newer), 3500);
		else if (downloading() && !m.is(MenuState.Mission.CURRENT)) ask(text(R.string.menu_stop_ask), R.string.menu_play, () -> order("play", m.id));
		else order("play", m.id);
	}

	/** The engine cannot delete missions, so its folder goes, with the saves in it. */
	private void delete(MenuState.Mission m) {
		File folder = new File(new File(new GameData(activity).dir(), "fms"), m.id);
		if (m.id.isEmpty() || m.id.contains("/") || m.id.startsWith(".")) return;
		deleting = true;
		awaitedSince = SystemClock.uptimeMillis();
		loader.execute(() -> {
			remove(folder);
			activity.runOnUiThread(() -> {
				deleting = false;
				order("missions", "");
			});
		});
	}
	private static void remove(File f) {
		File[] inside = java.nio.file.Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
		if (inside != null) for (File i : inside) remove(i);
		f.delete();
	}

	private void notes() {
		LinearLayout sheet = parchment();
		MenuState.Mission m = null;
		for (MenuState.Mission o : state.missions) if (o.id.equals(mission)) m = o;
		sheet.addView(scroll(words(state.notesOf.equals(mission) ? state.notes : "\u2026", 16.5f, INK, medium)), size(FULL, 0, 1, 0, 0));
		under(m == null ? text(R.string.menu_about) : m.title).addView(sheet, size(0, FULL, 1, 0, 0));
	}

	private void openDownloads() {
		if (waiting()) return;
		if (state.list == MenuState.LIST_NONE || state.list == MenuState.LIST_FAILED) order("online", "");
		screen = DOWNLOADS;
		built = "";
	}

	private void downloads() {
		LinearLayout room = under(text(R.string.menu_missions), tab(R.string.tab_installed, false, () -> { mission = ""; open(MISSIONS); }), tab(R.string.tab_online, true, () -> {})), all = stack(true);
		room.addView(all, size(0, FULL, 1, 0, 0));
		if (state.list != MenuState.LIST_READY) {
			filled = false;
			TextView t = words(text(state.list == MenuState.LIST_FAILED ? R.string.menu_list_failed : R.string.menu_list_loading), 18, CREAM, bold);
			t.setGravity(Gravity.CENTER);
			all.setGravity(Gravity.CENTER);
			add(all, t, 0);
			if (state.list == MenuState.LIST_FAILED) all.addView(button(text(R.string.menu_again), true, () -> order("online", "")), size(px(220), OWN, 0, 0, 12));
			return;
		}
		List<MenuState.Online> missions = new ArrayList<>(state.online);
		missions.sort((a, b) -> byName ? a.title.compareToIgnoreCase(b.title) : b.date.compareTo(a.date));
		LinearLayout list = stack(true);
		Map<View, String> names = new HashMap<>();
		for (MenuState.Online o : missions) {
			String small = text(R.string.menu_online, o.author, o.date.length() > 4 ? o.date.substring(0, 4) : o.date, o.size)
				+ (o.kind == MenuState.Online.UPDATE ? ", " + text(R.string.menu_newer_version) : o.kind == MenuState.Online.LANGUAGE ? ", " + text(R.string.menu_language_pack) : "");
			TextView get = words("", 16, CREAM, bold);
			get.setGravity(Gravity.CENTER);
			get.setMinWidth(px(112));
			get.setMinHeight(px(38));
			get.setPadding(px(10), 0, px(10), 0);
			get.setBackground(box(LEATHER, EDGE, 1.2f));
			showTransfer(get, o);
			transfers.put(o.id, get);
			View row = row(lines(o.title, small, 13.5f), false, () -> tapTransfer(o.id), get);
			names.put(row, (o.title + "\n" + o.author).toLowerCase(Locale.ROOT));
			add(list, row, 6);
		}
		EditText find = new EditText(activity);
		find.setTypeface(medium);
		find.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * u);
		find.setTextColor(CREAM);
		find.setHintTextColor(0xB0EFE3CD);
		find.setHint(R.string.menu_search);
		find.setSingleLine();
		find.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
		find.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
		find.setBackground(skin(0xD9120B08, 0xFF6D4A25, 1));
		find.setBackgroundTintList((ColorStateList) null);
		find.setPadding(px(14), 0, px(14), 0);
		find.addTextChangedListener(new TextWatcher() {
			@Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
			@Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
			@Override
			public void afterTextChanged(Editable e) {
				search = e.toString();
				String s = search.trim().toLowerCase(Locale.ROOT);
				for (Map.Entry<View, String> n : names.entrySet()) n.getKey().setVisibility(n.getValue().contains(s) ? VISIBLE : GONE);
			}
		});
		find.setOnEditorActionListener((v, action, e) -> { hideKeyboard(); return true; });
		find.setOnClickListener(v -> { find.requestFocus(); getContext().getSystemService(InputMethodManager.class).showSoftInput(find, 0); });
		find.setText(search);
		LinearLayout tools = stack(false);
		tools.addView(find, size(0, px(44), 1, 0, 0));
		TextView order = button(byName ? R.string.menu_by_name : R.string.menu_newest, () -> { byName = !byName; update(); });
		tools.addView(order, size(OWN, px(44), 0, 8, 0));
		add(all, tools, 0);
		all.addView(scroll(list), size(FULL, 0, 1, 0, 6));
		if (list.getChildCount() > 0) prefer = list.getChildAt(0);
	}

	private void showTransfer(TextView t, MenuState.Online o) {
		String s = o.state.isEmpty() ? text(o.kind == MenuState.Online.UPDATE ? R.string.update_now : R.string.menu_get) : o.state.equals("q") ? text(R.string.menu_queue)
			: o.state.equals("k") ? text(R.string.menu_here) : o.state.equals("f") ? text(R.string.menu_again) : o.state.equals("m") ? text(R.string.menu_damaged) : o.state + "%";
		if (s.contentEquals(t.getText())) return;
		t.setText(s);
		t.setTextColor(o.state.isEmpty() || o.state.equals("f") ? CREAM : BRASS);
	}
	private void tapTransfer(String id) {
		for (MenuState.Online o : state.online) {
			if (!o.id.equals(id)) continue;
			if (o.state.equals("k")) { mission = id; open(MISSIONS); }
			else if (o.busy()) ask(text(R.string.menu_cancel_ask, o.title), R.string.setup_stop, () -> send("stop", id));
			else send("get", id);
			return;
		}
	}

	private void saves() {
		LinearLayout list = stack(true);
		boolean mission = root == PAUSE;		// also in the menu of the engine's own that Esc opens
		String hint = state.saves.isEmpty() ? "" : text(controls.padUsed ? R.string.menu_delete_pad : R.string.menu_delete_hold);
		TextView help = words(hint, 14.5f, 0xFFEFE3CD, medium);
		help.setGravity(Gravity.CENTER_VERTICAL);
		LinearLayout room = under(text(saving ? R.string.menu_save_title : R.string.menu_load), help);
		if (saving) add(list, button(text(R.string.menu_new_save), true, () -> save(freeName())), 0);
		else if (state.saves.isEmpty()) {
			TextView t = words(text(R.string.menu_no_saves), 18, CREAM, bold);
			t.setGravity(Gravity.CENTER);
			t.setPadding(0, px(90), 0, 0);
			add(list, t, 0);
		}
		for (MenuState.Save s : state.saves) {
			ImageView picture = new ImageView(activity);
			picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
			picture.setBackgroundColor(0xFF000000);
			show(picture, s);
			LinearLayout row = row(lines(s.name, s.map.isEmpty() ? when(s.time) : text(R.string.menu_save_from, s.map, when(s.time)), 14.5f), false, () -> {
				if (saving) ask(text(R.string.menu_overwrite_ask, s.name), R.string.menu_save, () -> save(s.file));
				else if (mission) ask(text(R.string.menu_load_ask), R.string.menu_load_short, () -> order("load", s.file));
				else order("load", s.file);
			});
			row.addView(picture, 0, size(px(124), px(70), 0, 0, 0));
			((LinearLayout.LayoutParams) row.getChildAt(1).getLayoutParams()).leftMargin = px(14);
			Runnable delete = () -> ask(text(R.string.menu_delete_save, s.name), R.string.menu_delete, () -> order("delete", s.file));
			row.setOnLongClickListener(v -> { delete.run(); return true; });
			row.setTag(delete);
			if (!saving && list.getChildCount() == 0) prefer = row;
			add(list, row, 6);
		}
		room.addView(scroll(list), size(0, FULL, 1, 0, 0));
	}

	private void show(ImageView view, MenuState.Save s) {
		if (s.picture.isEmpty()) return;
		String key = s.picture + s.time;
		Bitmap known = pictures.get(key);
		if (known != null) {
			view.setImageBitmap(known);
			return;
		}
		loader.execute(() -> {
			Bitmap b = BitmapFactory.decodeFile(s.picture);
			if (b == null) return;
			pictures.put(key, b);
			post(() -> view.setImageBitmap(b));
		});
	}

	private String freeName() {
		for (int i = 1; ; i++) {
			String name = text(R.string.menu_save_name, i);
			boolean used = false;
			for (MenuState.Save s : state.saves) used |= s.file.equalsIgnoreCase(name.replace(' ', '_'));		// as the engine names the files
			if (!used) return name;
		}
	}
	private void save(String name) {
		long since = System.currentTimeMillis() / 1000 - 2;
		order("save", name, () -> {
			boolean fine = !state.saves.isEmpty() && state.saves.get(0).time >= since;
			say(text(fine ? R.string.menu_saved : R.string.menu_not_saved), 2500);
			if (fine) open(PAUSE);
		});
	}

	// ------------------------------------------------------------ settings

	private abstract static class Setting {
		int name, about;
		abstract String value();
		abstract void step(int way);
		String[] options() { return null; }		// more than two are chosen from a list
		int now() { return -1; }				// which of them
		void pick(int i) {}
		float part() { return -1; }			// the place of a slider, 0 to 1
		void set(float part) {}
	}

	/** Resolution, bloom, detail of distant things. */
	private static final String[] QUALITY = { "r_fboResolution", "r_bloom", "tdm_lod_bias" };
	private static final String[][] QUALITIES = { { "0.5", "0", "0.75" }, { "0.6", "0", "1" }, { "0.8", "1", "1.5" } };

	private static final List<String> BUNDLED = java.util.Arrays.asList("training_mission", "newjob", "stlucia");		// come with the game; the server of missions does not have them
	private static final String FIGHT = "gui:melee_difficulty", PARRY = "tdm_melee_auto_parry", NO_PARRY = "tdm_melee_forbid_auto_parry";

	private final List<String> asked = new ArrayList<>();
	private final Map<String, String> values = new HashMap<>();

	private float number(String name, float usual) {
		try { return Float.parseFloat(values.get(name)); }
		catch (RuntimeException e) { return usual; }
	}
	private boolean equal(String name, String value) { return Math.abs(number(name, -1e6f) - Float.parseFloat(value)) < 0.001f; }
	private void ask(String name) { if (!asked.contains(name)) asked.add(name); }
	private void set(String name, String value) {
		values.put(name, value);
		send("cvar", name + " " + value);
	}

	/** One of a few values. The names are given one after another, separated by semicolons. */
	private Setting choice(int name, int about, String cvar, String numbers, int names, String command) {
		String[] all = numbers.split(";"), words = text(names).split(";");
		ask(cvar);
		Setting s = new Setting() {
			@Override String[] options() { return words; }
			@Override
			int now() {
				for (int i = 0; i < all.length; i++) if (equal(cvar, all[i])) return i;
				return -1;
			}
			@Override String value() { return now() < 0 ? "\u2026" : words[now()]; }
			@Override
			void step(int way) {
				if (cvar.equals(PARRY) && equal(NO_PARRY, "1")) {
					say(text(R.string.set_parry_master), 3000);
					return;
				}
				pick((Math.max(0, now()) + way + all.length) % all.length);
			}
			@Override
			void pick(int i) {
				String next = all[i];
				if (command == null) PhoneMenu.this.set(cvar, next);
				else {
					values.put(cvar, next);
					send("gui", cvar.substring(4) + " " + next + " " + command);
					if (cvar.equals(FIGHT)) {		// what the engine does with it
						boolean master = next.equals("3");
						values.put(NO_PARRY, master ? "1" : "0");
						if (master) values.put(PARRY, "0");
						built = "";
					}
				}
			}
		};
		s.name = name;
		s.about = about;
		return s;
	}
	private Setting yes(int name, int about, String cvar) { return choice(name, about, cvar, "0;1", R.string.no_yes, null); }

	private Setting slider(int name, String cvar, float low, float high, float step, boolean percent) {
		ask(cvar);
		Setting s = new Setting() {
			float at() { return Math.max(low, Math.min(high, number(cvar, low))); }
			@Override String value() { return percent ? Math.round(part() * 100) + "%" : step >= 1 ? String.valueOf(Math.round(at())) : String.format(Locale.getDefault(), "%.1f", at()); }
			@Override float part() { return (at() - low) / (high - low); }
			@Override void set(float part) { put(low + Math.round(part * (high - low) / step) * step); }
			@Override void step(int way) { put(at() + way * step); }
			private void put(float to) {
				String next = String.format(Locale.ROOT, "%.2f", Math.max(low, Math.min(high, to)));
				if (!next.equals(values.get(cvar))) PhoneMenu.this.set(cvar, next);
			}
		};
		s.name = name;
		return s;
	}

	private Setting quality() {
		for (String q : QUALITY) ask(q);
		String[] words = text(R.string.quality_names).split(";");
		Setting s = new Setting() {
			@Override String[] options() { return words; }
			@Override
			int now() {
				for (int i = 0; i < QUALITIES.length; i++) {
					boolean all = true;
					for (int k = 0; k < QUALITY.length; k++) all &= equal(QUALITY[k], QUALITIES[i][k]);
					if (all) return i;
				}
				return -1;
			}
			@Override String value() { return now() < 0 ? text(R.string.quality_own) : words[now()]; }
			@Override void step(int way) {}
			@Override
			void pick(int next) {
				for (int k = 0; k < QUALITY.length; k++) PhoneMenu.this.set(QUALITY[k], QUALITIES[next][k]);
				built = "";		// the resolution has a row of its own
			}
		};
		s.name = R.string.set_quality;
		s.about = R.string.set_quality_about;
		return s;
	}

	private Setting language() {
		Setting s = new Setting() {
			@Override String[] options() { return Language.NAMES; }
			@Override int now() { return Math.max(0, Language.ALL.indexOf(state.language)); }
			@Override String value() { return Language.NAMES[now()]; }
			@Override void step(int way) {}
			@Override void pick(int i) { if (i != now()) order("language", "to " + Language.ALL.get(i)); }
		};
		s.name = R.string.set_language;
		s.about = R.string.set_language_about;
		return s;
	}

	/** The app's own ones, also on the last page of the card with the controls. */
	private Setting own(int i) {
		Prefs prefs = controls.prefs;
		Setting s = new Setting() {
			@Override String value() { return i < Prefs.SLIDERS ? Math.round(prefs.get(i) * 100) + "%" : text(R.string.no_yes).split(";")[Math.round(prefs.get(i))]; }
			@Override float part() { return i < Prefs.SLIDERS ? prefs.part(i) : -1; }
			@Override void set(float part) { prefs.setPart(i, part); prefs.save(); controls.touch(); }
			@Override void step(int way) { controls.set(i, i < Prefs.SLIDERS ? prefs.get(i) + way * 0.1f : 1 - prefs.get(i)); }
		};
		s.name = Prefs.NAMES[i];
		return s;
	}

	private Setting[] settingsOf(int tab) {
		switch (tab) {
			case 0: return new Setting[] { language(),
				choice(R.string.set_subtitles, R.string.set_subtitles_about, "tdm_subtitles", "0;1;2", R.string.subtitles_names, null), yes(R.string.set_blackjack, 0, "tdm_blackjack_indicate"),
				yes(R.string.set_bow, 0, "tdm_bow_aimer"), yes(R.string.set_doors, 0, "tdm_door_auto_open_on_unlock"), yes(R.string.set_bodies, 0, "tdm_autosearch_bodies"),
				slider(R.string.set_headbob, "pm_headbob_mod", 0, 1, 0.1f, true) };
			case 1:
				ask(NO_PARRY);
				return new Setting[] {
				choice(R.string.set_vision, 0, "gui:ai_vision", "0;1;2;3", R.string.vision_names, "updateAIVision"), choice(R.string.set_hearing, 0, "gui:ai_hearing", "0;1;2;3", R.string.hearing_names, "updateAIHearing"),
				choice(R.string.set_locks, 0, "gui:lp_difficulty", "0;1;2;3;4", R.string.locks_names, "setLPDifficulty"), choice(R.string.set_fight, 0, FIGHT, "0;1;2;3", R.string.fight_names, "updateMeleeDifficulty"),
				yes(R.string.set_parry, 0, PARRY) };
			case 2: return new Setting[] {
				slider(R.string.set_volume, "s_volume_dB", -40, 0, 1, true), slider(R.string.set_ambient, "tdm_music_volume", -40, 0, 1, true), slider(R.string.set_hero, "tdm_voice_player_volume", -20, 0, 1, true),
				slider(R.string.set_narrator, "tdm_voice_from_off_volume", -20, 0, 1, true), yes(R.string.set_music, 0, "tdm_menu_music"), choice(R.string.set_voice, 0, "tdm_player_is_female", "0;1", R.string.voice_names, null) };
			case 3: return new Setting[] {
				quality(), slider(R.string.set_resolution, "r_fboResolution", 0.3f, 1, 0.1f, false), slider(R.string.set_brightness, "r_postprocess_brightness", 0.5f, 2, 0.1f, false),
				slider(R.string.set_gamma, "r_postprocess_gamma", 0.5f, 2, 0.1f, false), slider(R.string.set_fov, "g_fov", 60, 130, 5, false) };
			default: return new Setting[] { own(0), own(1), own(2), own(3), own(4), own(5) };
		}
	}

	private void settings() {
		asked.clear();
		Setting[] all = settingsOf(tab);
		boolean known = values.keySet().containsAll(asked);
		if (!known) order("watch", String.join(" ", asked), () -> {
			for (int i = 0; i < Math.min(asked.size(), state.settings.length); i++) values.put(asked.get(i), state.settings[i]);
		});
		View[] tabs = new View[TABS.length];
		for (int i = 0; i < TABS.length; i++) {
			int to = i;
			tabs[i] = tab(TABS[i], i == tab, () -> openTab(to));
		}
		LinearLayout room = under(text(R.string.guide_settings), tabs), list = stack(true);
		room.addView(scroll(list), size(0, FULL, 1, 0, 0));
		if (!known) {
			filled = false;
			return;
		}
		if (tab == 4) add(list, row(lines(text(R.string.menu_buttons), text(R.string.menu_buttons_about), 13.5f), false, () -> controls.openGuide(true), mark("\u203A")), 0);
		for (Setting s : all) add(list, settingRow(s), 6);
		prefer = list.getChildAt(0);
	}
	private void openTab(int to) {
		if (waiting() || to == tab || to < 0 || to >= TABS.length) return;
		tab = to;
		values.clear();
		built = "";
	}

	private interface Adjust { void step(int way); }

	private View settingRow(Setting s) {
		CharSequence title = s.about == 0 ? text(s.name) : lines(text(s.name), text(s.about), 13.5f);
		TextView value = words(s.value(), 17, BRASS, bold);
		value.setGravity(Gravity.CENTER);
		LinearLayout right = stack(false);
		right.setGravity(Gravity.CENTER_VERTICAL);
		Adjust adjust;
		LinearLayout row;
		if (s.part() >= 0) {
			SliderView slider = new SliderView(activity, u, s.part(), part -> {
				s.set(part);
				value.setText(s.value());
			});
			adjust = way -> {
				s.step(way);
				slider.show(s.part());
				value.setText(s.value());
			};
			right.addView(slider, size(px(230), px(44), 0, 0, 0));
			right.addView(value, size(px(58), OWN, 0, 6, 0));
			row = row(title, false, null, right);
			row.setOnClickListener(v -> {});		// so that the gamepad finds it
			row.setSoundEffectsEnabled(false);
		} else if (s.options() != null && s.options().length > 2) {
			value.setSingleLine();
			value.setEllipsize(android.text.TextUtils.TruncateAt.END);
			right.setBackground(box(LEATHER, EDGE, 1));		// selected together with its row
			right.setPadding(px(12), 0, px(12), 0);
			right.addView(value, size(0, OWN, 1, 0, 0));
			right.addView(mark("\u25BE"), size(OWN, OWN, 0, 6, 0));
			row = row(title, false, () -> choose(s));
			row.addView(right, size(px(246), px(42), 0, 12, 0));
			return row;
		} else {
			adjust = way -> {
				s.step(way);
				value.setText(s.value());
			};
			for (int way = -1; way <= 1; way++) {
				int step = way;
				if (way == 0) {
					right.addView(value, size(px(150), OWN, 0, 2, 0));
					continue;
				}
				TextView arrow = words(way < 0 ? "\u2039" : "\u203A", 24, CREAM, bold);
				arrow.setGravity(Gravity.CENTER);
				arrow.setPadding(0, 0, 0, px(4));
				arrow.setBackground(box(LEATHER, EDGE, 1));		// selected together with its row, so without the frame of its own
				arrow.setOnClickListener(v -> adjust.step(step));
				arrow.setTag("part");
				right.addView(arrow, size(px(46), px(42), 0, way < 0 ? 0 : 2, 0));
			}
			row = row(title, false, () -> adjust.step(1), right);
		}
		row.setTag(adjust);
		return row;
	}

	// ------------------------------------------------------------ questions and short messages

	/** A list of everything that a setting may be. */
	private void choose(Setting s) {
		if (waiting()) return;
		String[] all = s.options();
		int now = s.now(), columns = all.length > 8 ? 3 : 1;
		LinearLayout sheet = parchment(), list = stack(true), line = null;
		sheet.setPadding(px(26), px(14), px(26), px(16));
		TextView title = words(text(s.name), 21, INK, bold);
		title.setGravity(Gravity.CENTER);
		add(sheet, title, 0);
		if (s.name == R.string.set_language) {
			TextView more = words(text(R.string.set_language_more), 13.5f, INK, medium);
			more.setGravity(Gravity.CENTER);
			add(sheet, more, 0);
		}
		View first = null;
		for (int i = 0; i < all.length; i++) {
			int to = i;
			TextView b = button(i == now ? "\u2713  " + all[i] : all[i], false, () -> {
				close();
				s.pick(to);
				built = "" + screen + "\t";		// shown anew, at the same place
			});
			b.setMinHeight(0);
			b.setPadding(px(6), 0, px(6), 0);
			b.setSingleLine();
			if (i == now) b.setBackground(skin(CHOSEN, BRASS, 1.6f));
			if (first == null || i == now) first = b;
			if (i % columns == 0) {
				line = stack(false);
				add(list, line, 5);
			}
			line.addView(b, size(0, px(columns > 1 ? 37 : 42), 1, i % columns == 0 ? 0 : 6, 0));
		}
		for (int i = all.length; i % columns != 0; i++) line.addView(new View(activity), size(0, 1, 1, 6, 0));
		ScrollView page = scroller, room = scroll(list);
		scroller = page;
		room.setScrollbarFadingEnabled(true);
		add(sheet, room, 8);
		View at = first;
		ask(sheet, columns > 1 ? 480 : 340, at, null);
		beforeDrawing(room, () -> reveal(at));
	}

	private void question(String title, String text, String[] answers, Runnable[] work, Runnable back) {
		LinearLayout sheet = parchment();
		sheet.setGravity(Gravity.CENTER);
		if (title != null && !title.isEmpty()) {
			TextView t = words(title, 21, INK, bold);
			t.setGravity(Gravity.CENTER);
			add(sheet, t, 0);
		}
		TextView t = words(text, 17.5f, INK, medium);
		t.setGravity(Gravity.CENTER);
		t.setPadding(0, px(6), 0, px(10));
		add(sheet, t, 0);
		LinearLayout row = stack(false);
		row.setGravity(Gravity.CENTER);
		View first = null;
		for (int i = 0; i < answers.length; i++) {
			if (answers[i].isEmpty()) continue;
			Runnable does = work[i];
			TextView b = button(answers[i], false, () -> {
				close();
				if (does != null) does.run();
			});
			b.setMinWidth(px(130));
			row.addView(b, size(OWN, OWN, 0, row.getChildCount() == 0 ? 0 : 10, 0));
			if (first == null) first = b;
		}
		add(sheet, row, 0);
		ask(sheet, 440, first, back);
	}
	/** Put it over the screen until it is answered. */
	private void ask(View sheet, int width, View first, Runnable back) {
		if (!asking) under = chosen;
		front.removeAllViews();
		LayoutParams p = new LayoutParams(px(width), OWN, Gravity.CENTER);
		p.topMargin = p.bottomMargin = px(6);
		sheet.setClickable(true);		// only a touch beside it closes it
		sheet.setSoundEffectsEnabled(false);
		front.addView(sheet, p);
		front.setVisibility(VISIBLE);
		front.setOnClickListener(v -> back());
		asking = true;
		cancel = back;
		chosen = first;
		hideKeyboard();
	}
	private void ask(String text, int yes, Runnable work) {
		question(null, text, new String[] { text(yes), text(R.string.cancel) }, new Runnable[] { work, null }, null);
		List<View> all = targets();
		chosen = all.get(all.size() - 1);		// a second press by mistake must not delete anything
	}

	/** A message of the engine. */
	private void showBox(String[] box) {
		if (waiting()) return;
		Runnable[] work = { () -> order("box", "Left"), () -> order("box", "Middle"), () -> order("box", "Right") };
		question(box[0], box[1], new String[] { box[2], box[3], box[4] }, work, work[box[4].isEmpty() ? box[3].isEmpty() ? 0 : 1 : 2]);
	}

	private void close() {
		if (!asking) return;
		asking = false;
		front.setVisibility(GONE);
		front.removeAllViews();
		List<View> all = targets();
		chosen = under != null && all.contains(under) ? under : prefer != null ? prefer : all.isEmpty() ? null : all.get(0);
		under = null;
	}

	private void say(String s, int ms) {
		note.setText(s);
		note.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17 * u);
		note.setPadding(px(18), px(9), px(18), px(9));
		note.setBackground(box(0xF0120B08, EDGE, 1.2f));
		((LayoutParams) note.getLayoutParams()).bottomMargin = px(16);
		note.setVisibility(VISIBLE);
		note.requestLayout();
		noteUntil = SystemClock.uptimeMillis() + ms;
	}

	// ------------------------------------------------------------ fingers, gamepad, keyboard

	@Override
	public boolean dispatchTouchEvent(MotionEvent e) {
		if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
			frame = false;
			if (controls.padUsed) {
				controls.padUsed = false;
				controls.touch();
			}
			mark();
			if (waiting()) return true;
		}
		return super.dispatchTouchEvent(e);
	}

	/** Everything that can be chosen now. */
	private List<View> targets() {
		List<View> all = new ArrayList<>();
		collect(asking ? front : page, all);
		return all;
	}
	private static void collect(ViewGroup in, List<View> all) {
		for (int i = 0; i < in.getChildCount(); i++) {
			View v = in.getChildAt(i);
			if (v.getVisibility() != VISIBLE || "part".equals(v.getTag())) continue;
			if (v.hasOnClickListeners() || v instanceof EditText) all.add(v);
			else if (v instanceof ViewGroup) collect((ViewGroup) v, all);
		}
	}

	private View marked;
	private void mark() {
		View now = frame ? chosen : null;
		if (now == marked) return;
		if (marked != null) marked.setSelected(false);
		if (now != null) now.setSelected(true);
		marked = now;
	}

	private static boolean inside(View v, View in) {
		for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent()) if (p == in) return true;
		return false;
	}
	private void reveal(View v) {
		if (v == null || !v.isAttachedToWindow()) return;
		v.requestRectangleOnScreen(new Rect(0, -px(8), v.getWidth(), v.getHeight() + px(8)), true);
	}

	/** To the nearest thing in that direction. */
	void move(int dx, int dy) {
		if (!frame) {				// the first press only shows where the frame is
			frame = true;
			mark();
			reveal(chosen);
			return;
		}
		if (dx != 0 && chosen != null && chosen.getTag() instanceof Adjust) {
			((Adjust) chosen.getTag()).step(dx);
			return;
		}
		List<View> all = targets();
		if (chosen == null || !all.contains(chosen)) chosen = all.isEmpty() ? null : all.get(0);
		if (chosen == null) return;
		int[] at = new int[2];
		chosen.getLocationOnScreen(at);
		float x = at[0] + chosen.getWidth() / 2f, y = at[1] + chosen.getHeight() / 2f, least = Float.MAX_VALUE;
		Rect me = new Rect(at[0], at[1], at[0] + chosen.getWidth(), at[1] + chosen.getHeight());
		View best = null;
		for (View v : all) {
			if (v == chosen) continue;
			v.getLocationOnScreen(at);
			int apart = dx > 0 ? at[0] - me.right : dx < 0 ? me.left - at[0] - v.getWidth() : dy > 0 ? at[1] - me.bottom : me.top - at[1] - v.getHeight();
			if (apart < -4) continue;		// not wholly on that side
			float along = dx != 0 ? (at[0] + v.getWidth() / 2f - x) * dx : (at[1] + v.getHeight() / 2f - y) * dy;
			float aside = dx != 0 ? Math.max(0, Math.max(at[1] - me.bottom, me.top - at[1] - v.getHeight())) : Math.max(0, Math.max(at[0] - me.right, me.left - at[0] - v.getWidth()));
			if (along + 3 * aside >= least) continue;
			least = along + 3 * aside;
			best = v;
		}
		if (best != null) {
			chosen = best;
			reveal(best);
		} else if (dy != 0 && scroller != null && !asking) scroller.smoothScrollBy(0, dy * px(90));
		mark();
	}
	void scroll(float part) { if (scroller != null && !asking) scroller.scrollBy(0, Math.round(part * 14 * u)); }

	/** A button of the gamepad. */
	void pad(int b) {
		switch (b) {
			case PadControls.UP: move(0, -1); break;
			case PadControls.DOWN: move(0, 1); break;
			case PadControls.LEFT: move(-1, 0); break;
			case PadControls.RIGHT: move(1, 0); break;
			case PadControls.A: press(); break;
			case PadControls.B: back(); break;
			case PadControls.START: if (root == PAUSE && !asking) resume(); else press(); break;
			case PadControls.X: if (!asking && chosen != null && chosen.getTag() instanceof Runnable) ((Runnable) chosen.getTag()).run(); break;
			case PadControls.LB: turn(-1); break;
			case PadControls.RB: turn(1); break;
		}
	}
	private void press() {
		if (waiting()) return;
		if (!frame) move(0, 0);
		else if (chosen != null && chosen.getTag() instanceof Adjust) ((Adjust) chosen.getTag()).step(1);
		else if (chosen != null) chosen.performClick();
		mark();
	}
	private void turn(int way) {
		if (asking) return;
		if (screen == SETTINGS) openTab(tab + way);
		else if (screen == MISSIONS && way > 0) openDownloads();
		else if (screen == DOWNLOADS && way < 0) { mission = ""; open(MISSIONS); }
	}

	/** A key of a real keyboard. Returns false for those that are not used here. */
	boolean key(KeyEvent e) {
		int code = e.getKeyCode();
		if (findFocus() instanceof EditText && code != KeyEvent.KEYCODE_ESCAPE && code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
		boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
		switch (code) {
			case KeyEvent.KEYCODE_DPAD_UP: if (down) move(0, -1); return true;
			case KeyEvent.KEYCODE_DPAD_DOWN: if (down) move(0, 1); return true;
			case KeyEvent.KEYCODE_DPAD_LEFT: if (down) move(-1, 0); return true;
			case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) move(1, 0); return true;
			case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_SPACE: if (down && e.getRepeatCount() == 0) press(); return true;
			case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_BACK: if (down && e.getRepeatCount() == 0) back(); return true;
			case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE: return false;
			default: return true;
		}
	}

	private void hideKeyboard() {
		View typing = findFocus();
		if (!(typing instanceof EditText)) return;
		getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(getWindowToken(), 0);
		typing.clearFocus();
		((MainActivity) activity).focusGame();
	}
}
