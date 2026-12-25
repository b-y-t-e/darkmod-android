package io.github.tdmandroid;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Where the controls are and how they look. Sizes are in units of 1/360 of the screen's height, as in design/sterowanie.html. */
final class Painter {
	static final int GOLD = 0xFFEADF97, TEXT = 0xFFEEF0EA, PEWTER = 0xFFAAB4BB, INK = 0xFF3A2A17, SEAL = 0xFF4B2C12;
	private static final int LINE = 0x80B2BCC3, PILL = 0x9E0C1016;
	private static final String PARCHMENT = "guis/assets/mainmenu/invgrid_parchment_backdrop";
	private static final int[] PLACE = {		// from the right and from the bottom to the middle, and the diameter
		152, 100, 72,  66, 145, 78,  40, 220, 56,  124, 211, 54,  54, 46, 52,  112, 38, 48 };
	private static final int[] BELT = { -138, -91, 91, 138 };
	private static final int[] GROUPS = { R.string.tools, R.string.potions, R.string.keys, R.string.papers };
	private static final String[] ARROWS = { "\u2190", "\u2191", "\u2193", "\u2192" };
	private static final int[] PROMPTS = { Controls.PAUSE, Controls.ATTACK, Controls.BLOCK, Controls.WEAPON, Controls.JUMP, Controls.CROUCH, Controls.LEAN };
	private static final int[] PROMPT_KEYS = { PadControls.B, PadControls.RT, PadControls.LT, PadControls.Y, PadControls.A, PadControls.B, PadControls.LB };		// in the usual layout

	private final Context context;
	private final Controls controls;
	private final Game game;
	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG), picture = new Paint(Paint.FILTER_BITMAP_FLAG);
	private final Typeface bold, medium;
	private final RectF box = new RectF();

	float u = 1;		// one unit in pixels
	private int w, h, cutLeft, cutRight;
	private float beltScale;
	final float[] x = new float[Controls.COUNT], y = new float[Controls.COUNT], r = new float[Controls.COUNT];

	// what fingers can touch on the parchment
	private final RectF news = new RectF();		// a newer version of the app
	final RectF sheet = new RectF(), useButton = new RectF(), dropButton = new RectF();
	final RectF[] tabs = { new RectF(), new RectF(), new RectF() }, rows = new RectF[Prefs.COUNT];
	float cell, trackLeft, trackRight;

	// set by TouchOverlay
	boolean stick;
	float stickX, stickY, thumbX, thumbY, idle;
	int gait;
	Game.Item dragged;
	float dragX, dragY;
	int dropPlace = -1;

	private final float[] shown = new float[Controls.COUNT];		// buttons fade in and out
	private final Controls.Action[] last = new Controls.Action[Controls.COUNT];
	private long lastDraw;
	private boolean moving;

	Painter(Context context, Controls controls) {
		this.context = context;
		this.controls = controls;
		game = controls.game;
		bold = context.getResources().getFont(R.font.bold);
		medium = context.getResources().getFont(R.font.medium);
		line.setStyle(Paint.Style.STROKE);
		line.setStrokeCap(Paint.Cap.ROUND);
		line.setStrokeJoin(Paint.Join.ROUND);
		text.setFontFeatureSettings("'lnum'");
		for (int i = 0; i < rows.length; i++) rows[i] = new RectF();
	}

	private String say(int id) { return context.getString(id); }

	// ------------------------------------------------------------ places

	void place(int width, int height, int left, int right) {
		w = width;
		h = height;
		cutLeft = left;
		cutRight = right;
		if (w == 0 || h == 0) return;
		float density = context.getResources().getDisplayMetrics().density, old = u;
		u = Math.min(Math.min(h / 360f, (w - left - right) / 600f), 1.35f * density);
		if (u != old) finished.clear();
		Prefs prefs = controls.prefs;
		float size = prefs.size, spread = 1 + (size - 1) * 0.4f;		// bigger buttons need only a little more room between them
		for (int i = 0; i < 6; i++) {
			x[i] = PLACE[i * 3] * u * spread;
			x[i] = prefs.left ? left + x[i] : w - right - x[i];
			put(i, x[i], h - PLACE[i * 3 + 1] * u * spread, PLACE[i * 3 + 2] * size);
		}
		put(Controls.LEAN, prefs.left ? w - right - 60 * u * spread : left + 60 * u * spread, h - 214 * u * spread, 58 * size);
		put(Controls.PAUSE, w - right - 32 * u, 30 * u, 36);
		for (int i = 0; i < 5; i++) put(Controls.MENU + i, w / 2f + (i - 2) * 90 * u, h * 0.42f, 66);
		for (int i = 0; i < 3; i++) put(Controls.ESC + i, left + (40 + i * 48) * u, 25 * u, 36);
		news.set(left + 16 * u, 52 * u, left + 232 * u, 98 * u);
		float side = w / 2f / u - Math.max(left, right) / u - 112 * spread - 24 * size - 4;		// what the buttons leave for one half of the belt
		boolean near = side < 200;		// then the bag goes to the other end
		beltScale = Math.min(size, side / (near ? 161 : 206));
		for (int i = 0; i < 5; i++) {
			float at = i < 4 ? BELT[i] : near ? -185 : 185;
			if (prefs.left) at = -at;
			put(Controls.SLOT + (i < 4 && prefs.left ? 3 - i : i), w / 2f + at * beltScale * u, h - 24 * beltScale * u, 42 * beltScale);
		}
	}
	private void put(int id, float px, float py, float d) {
		x[id] = px;
		y[id] = py;
		r[id] = d / 2 * u;
	}

	/** How far the game's subtitles have to go up to be clear of the belt and its labels, in 1/1000 of the height. They end at 416 of 480. */
	int subtitlesUp() {
		if (h == 0) return 0;
		float top = y[Controls.SLOT] - r[Controls.SLOT] - 32 * u, half = Math.min(w, h * 16 / 9f) * 170 / 640;
		float side = Math.abs(x[Controls.USE] - w / 2f) - r[Controls.USE];
		if (half > side) top = Math.min(top, y[Controls.USE] - r[Controls.USE] - 4 * u);		// a screen that is not wide
		return Math.max(0, Math.round((416 / 480f - top / h) * 1000));
	}

	/** The button under the finger, -1 for none. */
	int hit(float px, float py) {
		if (controls.actions[Controls.UPDATE] != null && news.contains(px, py)) return Controls.UPDATE;
		int best = -1;
		float least = 1.18f;
		for (int id = 0; id < Controls.COUNT; id++) {
			if (controls.actions[id] == null || id == Controls.UPDATE) continue;
			boolean slot = id >= Controls.SLOT && id <= Controls.BAG;
			float dx = Math.abs(px - x[id]), dy = Math.abs(py - y[id]), d = (slot ? Math.max(dx, dy) : (float) Math.hypot(dx, dy)) / r[id];
			if (d >= least) continue;
			least = d;
			best = id;
		}
		return best;
	}

	/** The place on the belt under a dragged thing. */
	int slotAt(float px, float py) {
		for (int i = 0; i < 4; i++) {
			int id = Controls.SLOT + i;
			if (Math.abs(px - x[id]) < r[id] + 3 * u && Math.abs(py - y[id]) < r[id] + 14 * u) return i;
		}
		return -1;
	}

	Game.Item bagAt(float px, float py) {
		for (Controls.Cell c : controls.cells) if (Math.abs(px - c.x) < cell / 2 + 2 * u && Math.abs(py - c.y) < cell / 2 + 2 * u) return c.item;
		return null;
	}

	// ------------------------------------------------------------ everything

	/** Returns true when something still moves. */
	boolean draw(Canvas c, boolean pad, boolean own) {
		long now = SystemClock.uptimeMillis();
		float step = Math.min(1, (now - lastDraw) / 130f);
		lastDraw = now;
		moving = false;
		boolean play = game.is(Game.PLAY), paused = play && game.is(Game.PAUSED);
		if (controls.guide || paused || controls.bagOpen) c.drawColor(0x9E040609);
		if (controls.guide) {
			drawGuide(c, pad);
			if (!pad) drawButton(c, Controls.PAUSE, controls.actions[Controls.PAUSE], 1);
			return false;
		}
		if (play && !own && !paused) return false;		// the game shows its own icons and gem
		if (controls.wheel) drawSlow(c);
		if (play && !paused && !controls.reading() && !game.is(Game.NO_HUD | Game.CINEMATIC | Game.WAITING | Game.DEAD)) drawGem(c);
		if (controls.bagOpen) drawBag(c, pad);
		for (int id = 0; id < Controls.COUNT; id++) {
			boolean belt = id >= Controls.SLOT && id <= Controls.BAG;
			Controls.Action a = pad && !belt && id != Controls.UPDATE && !(paused && id != Controls.PAUSE) ? null : controls.actions[id];
			if (a != null) last[id] = a;
			float target = a != null ? 1 : 0;
			if (shown[id] != target) {
				shown[id] = target > shown[id] ? Math.min(1, shown[id] + step) : Math.max(0, shown[id] - step);
				moving |= shown[id] != target;
			}
			if (shown[id] <= 0) continue;
			if (id == Controls.UPDATE) {
				drawNews(c, last[id], shown[id], pad);
				continue;
			}
			drawButton(c, id, last[id], shown[id]);
			if (a == null || !pad) continue;
			if (belt && controls.bagOpen && id != Controls.BAG && !controls.pinning) continue;		// there the D-pad chooses in the bag
			if (belt) key(c, id == Controls.BAG ? keyFor(PadControls.X) : ARROWS[id - Controls.SLOT], x[id], y[id] - r[id] - 10 * u, 10.5f, true);
			else if (id == controls.pauseChoice) key(c, "A", x[id], y[id] + r[id] + 14 * u, 13, true);
		}
		if (pad && !play) drawMenuKeys(c);
		if (stick) drawStick(c);
		if (controls.wheel) drawWheel(c);
		if (pad && play && !paused && !controls.wheel && !controls.bagOpen) drawPrompts(c);
		if (dragged != null) icon(c, game.picture(dragged.icon), dragged.icon, dragX, dragY, 60 * u, 1.25f, 1);
		if (!controls.message.isEmpty()) drawMessage(c);
		return moving;
	}

	// ------------------------------------------------------------ pieces

	private static final class Style {
		final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		Style(int inner, int outer) { paint.setShader(new RadialGradient(0, 0, 1.41f, inner, outer, Shader.TileMode.CLAMP)); }
	}
	private static final Style PLAIN = new Style(0xB3606C78, 0xC71A2028), ITEM = new Style(0xB8788592, 0xC7222932), FIGURE = new Style(0xD1687684, 0xDB1A2028),
		LIT = new Style(0xE0A89C62, 0xE034301A), HOT = new Style(0xEB808A8E, 0xEB282E34), DOWN = new Style(0x9ED6C878, 0x9ED6C878);
	private static final Paint GLOW = new Paint(Paint.ANTI_ALIAS_FLAG);
	static {
		GLOW.setShader(new RadialGradient(0, 0, 1, new int[] { 0, 0, 0xB0EADF97, 0x00EADF97 }, new float[] { 0, 0.55f, 0.6f, 1 }, Shader.TileMode.CLAMP));
	}

	private static int fade(int color, float alpha) { return color & 0xFFFFFF | (int) ((color >>> 24) * alpha) << 24; }

	private static boolean figure(int image) {
		return image == R.drawable.fig_crouch || image == R.drawable.fig_jump || image == R.drawable.fig_scab || image == R.drawable.fig_quiv || image == R.drawable.fig_bag || full(image);
	}
	private static boolean full(int i) {		// these fill the whole circle
		return i == R.drawable.fig_climb || i == R.drawable.fig_lean || i == R.drawable.fig_hand || i == R.drawable.fig_block || i == R.drawable.fig_listen || i == R.drawable.fig_down
			|| i == R.drawable.fig_throw || i == R.drawable.fig_carry || i == R.drawable.fig_lay || i == R.drawable.fig_loop;
	}

	private void drawButton(Canvas c, int id, Controls.Action a, float alpha) {
		if (a == null) return;
		boolean slot = id >= Controls.SLOT && id <= Controls.BAG;
		Controls.Held held = controls.held[id];
		boolean pressed = held != null, lit = a.lit || id >= Controls.MENU && id <= Controls.GUIDE && id == controls.pauseChoice && controls.padUsed;
		Bitmap own = a.picture == null ? null : game.picture(a.picture);
		boolean item = own != null, fig = !item && figure(a.image);
		if (a.soft && !pressed) {
			float rest = slot || fig ? 0.86f : 0.72f, faded = slot ? 0.5f : fig ? 0.46f : 0.34f;
			alpha *= rest + (faded - rest) * idle;
		}
		float cx = x[id], cy = y[id], cr = r[id] * (pressed ? 0.95f : 1);
		if (a.hot) round(c, cx, cy, cr + 25 * u, GLOW, alpha);
		Style style = pressed ? DOWN : a.hot ? HOT : lit && fig ? LIT : fig || slot ? FIGURE : item ? ITEM : PLAIN;
		line.setStrokeWidth((a.hot ? 2.6f : lit ? 2.2f : 1.3f) * u);
		line.setColor(fade(a.hot || lit || pressed ? GOLD : LINE, alpha));
		if (slot) {
			style.paint.setAlpha((int) (255 * alpha));
			c.save();
			c.translate(cx, cy);
			c.scale(cr, cr);
			c.drawRoundRect(-1, -1, 1, 1, 0.43f, 0.43f, style.paint);
			c.restore();
			if (id - Controls.SLOT == dropPlace) line.setColor(GOLD);
			c.drawRoundRect(cx - cr, cy - cr, cx + cr, cy + cr, 0.43f * cr, 0.43f * cr, line);
		} else {
			round(c, cx, cy, cr, style.paint, alpha);
			c.drawCircle(cx, cy, cr, line);
		}
		if (item) icon(c, own, a.picture, cx, cy, cr * 1.56f, 1.55f, alpha);
		else if (a.inside != null) {
			write(bold, 13.5f, fade(TEXT, alpha), Paint.Align.CENTER);
			c.drawText(a.inside, cx, cy + 4.5f * u, text);
		} else if (a.image != 0) image(c, a.image, cx, cy, cr * 2 * (full(a.image) ? 1 : fig ? 0.84f : 0.62f), full(a.image) ? 1.4f : fig ? 1.55f : 1, alpha);

		if (pressed && a.fill > 0 && !held.cancel && !held.done) {		// how strong the shot or the throw is already
			float part = Math.min(1, held.ms() / (float) a.fill);
			line.setStrokeWidth(4 * u);
			line.setColor(a.cancellable && part < 0.4f ? PEWTER : GOLD);
			float rr = slot ? cr - 4 * u : cr + 3 * u;
			line.setStrokeCap(Paint.Cap.BUTT);
			c.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, -90, 360 * part, false, line);
			line.setStrokeCap(Paint.Cap.ROUND);
			moving |= part < 1;
		}
		if (a.count >= 0) {
			String n = String.valueOf(a.count);
			write(bold, 11, fade(TEXT, alpha), Paint.Align.CENTER);
			float half = Math.max(8.5f * u, text.measureText(n) / 2 + 3 * u), bx = cx + cr * 0.96f - half, by = cy + cr - 7.5f * u;
			fill.setColor(fade(0xD90A0D12, alpha));
			c.drawRoundRect(bx - half, by - 7.5f * u, bx + half, by + 7.5f * u, 7.5f * u, 7.5f * u, fill);
			c.drawText(n, bx, by + 3.8f * u, text);
		}
		if (a.label != null) label(c, a, cx, id == Controls.ATTACK || id == Controls.PAUSE ? cy + r[id] + 3 * u : cy - r[id] - (slot && controls.padUsed ? 36 : a.hint == null ? 18 : 30) * u, alpha);
	}

	/** In the game's menu, until the newer version is installed. */
	private void drawNews(Canvas c, Controls.Action a, float alpha, boolean pad) {
		boolean pressed = controls.held[Controls.UPDATE] != null;
		int percent = controls.updater.percent;
		float corner = 10 * u, cy = news.centerY(), left = news.left + 46 * u;
		fill.setColor(fade(pressed ? 0xF06A6234 : 0xF0403A20, alpha));
		c.drawRoundRect(news, corner, corner, fill);
		if (percent >= 0) {
			c.save();
			c.clipRect(news.left, news.top, news.left + news.width() * percent / 100, news.bottom);
			fill.setColor(fade(0xF07A7040, alpha));
			c.drawRoundRect(news, corner, corner, fill);
			c.restore();
		}
		line.setStrokeWidth(2 * u);
		line.setColor(fade(GOLD, alpha));
		c.drawRoundRect(news, corner, corner, line);
		if (pad && percent < 0) key(c, "X", news.left + 23 * u, cy, 13, true);
		else image(c, a.image, news.left + 23 * u, cy, 24 * u, 1, alpha);
		write(bold, 15, fade(GOLD, alpha), Paint.Align.LEFT);
		c.drawText(a.label, left, cy - 3.5f * u, text);
		write(medium, 13, fade(TEXT, alpha), Paint.Align.LEFT);
		c.drawText(a.hint, left, cy + 13.5f * u, text);
	}

	private void label(Canvas c, Controls.Action a, float cx, float top, float alpha) {
		write(bold, 12, 0, Paint.Align.CENTER);
		float half = text.measureText(a.label) / 2;
		text.setTypeface(medium);
		text.setTextSize(11 * u);
		if (a.hint != null) half = Math.max(half, text.measureText(a.hint) / 2);
		half += 5 * u;
		cx = Math.max(cutLeft + half + 2 * u, Math.min(w - cutRight - half - 2 * u, cx));
		fill.setColor(fade(PILL, alpha));
		c.drawRoundRect(cx - half, top, cx + half, top + (a.hint == null ? 15.5f : 28) * u, 6 * u, 6 * u, fill);
		if (a.hint != null) {
			text.setColor(fade(TEXT, alpha));
			c.drawText(a.hint, cx, top + 24 * u, text);
		}
		write(bold, 12, fade(TEXT, alpha), Paint.Align.CENTER);
		c.drawText(a.label, cx, top + 11.5f * u, text);
	}

	private void write(Typeface face, float size, int color, Paint.Align align) {
		text.setTypeface(face);
		text.setTextSize(size * u);
		text.setColor(color);
		text.setTextAlign(align);
	}

	private void round(Canvas c, float cx, float cy, float radius, Paint paint, float alpha) {
		paint.setAlpha((int) (255 * alpha));
		c.save();
		c.translate(cx, cy);
		c.scale(radius, radius);
		c.drawCircle(0, 0, 1, paint);
		c.restore();
	}

	/** A key of the gamepad. Returns its width. */
	private float key(Canvas c, String name, float left, float cy, float size, boolean centred) {
		write(bold, size * 0.92f, 0xFF20262E, Paint.Align.CENTER);
		float high = size * 1.6f * u, wide = Math.max(high, text.measureText(name) + 0.75f * size * u), corner = name.length() > 1 ? 0.35f * size * u : high / 2;
		if (centred) left -= wide / 2;
		fill.setColor(0xFFDFE4E6);
		c.drawRoundRect(left, cy - high / 2, left + wide, cy + high / 2, corner, corner, fill);
		c.drawText(name, left + wide / 2, cy + size * 0.32f * u, text);
		return wide;
	}

	// ------------------------------------------------------------ pictures, brightened and with a faint outline so that they show against the dark

	private final Map<String, Bitmap> finished = new HashMap<>();

	private Bitmap finish(String key, float side, float bright, Drawing drawing) {
		int px = Math.max(8, Math.round(side));
		key += "/" + px + "/" + bright;
		Bitmap b = finished.get(key);
		if (b != null) return b;
		int edge = Math.max(2, Math.round(2.5f * u)), all = px + 2 * edge;
		Bitmap plain = Bitmap.createBitmap(all, all, Bitmap.Config.ARGB_8888);
		Canvas p = new Canvas(plain);
		p.translate(edge, edge);
		drawing.draw(p, px);
		b = Bitmap.createBitmap(all, all, Bitmap.Config.ARGB_8888);
		Canvas out = new Canvas(b);
		if (bright > 1.45f) {
			Paint blur = new Paint();
			blur.setMaskFilter(new BlurMaskFilter(Math.max(1, 1.5f * u), BlurMaskFilter.Blur.NORMAL));
			int[] offset = new int[2];
			Bitmap shape = plain.extractAlpha(blur, offset);
			Paint halo = new Paint();
			halo.setColor(0x8CE1E8EC);
			out.drawBitmap(shape, offset[0], offset[1], halo);
		}
		Paint lighter = new Paint(Paint.FILTER_BITMAP_FLAG);
		ColorMatrix m = new ColorMatrix();
		m.setScale(bright, bright, bright, 1);
		lighter.setColorFilter(new ColorMatrixColorFilter(m));
		out.drawBitmap(plain, 0, 0, lighter);
		if (finished.size() > 200) finished.clear();
		finished.put(key, b);
		return b;
	}
	private interface Drawing { void draw(Canvas c, int px); }

	private void icon(Canvas c, Bitmap source, String name, float cx, float cy, float side, float bright, float alpha) {
		if (source == null) return;
		stamp(c, finish(name, side, bright, (p, px) -> p.drawBitmap(source, null, new RectF(0, 0, px, px), new Paint(Paint.FILTER_BITMAP_FLAG))), cx, cy, alpha);
	}
	private void image(Canvas c, int id, float cx, float cy, float side, float bright, float alpha) {
		stamp(c, finish("#" + id, side, bright, (p, px) -> {
			Drawable d = context.getDrawable(id);
			d.setBounds(0, 0, px, px);
			d.draw(p);
		}), cx, cy, alpha);
	}
	private void stamp(Canvas c, Bitmap b, float cx, float cy, float alpha) {
		picture.setAlpha((int) (255 * alpha));
		c.drawBitmap(b, cx - b.getWidth() / 2f, cy - b.getHeight() / 2f, picture);
	}

	// ------------------------------------------------------------ the light gem, health and air

	private Bitmap gem;

	private void drawGem(Canvas c) {
		Bitmap now = game.picture(String.format(Locale.ROOT, "guis/assets/hud/lightgem/lightgem_%05d", Math.max(0, Math.min(31, game.light))));
		if (now != null) gem = now;		// until the next one is loaded the old one stays
		float s = beltScale * u, half = 67 * s, bottom = h - 16 * s, high = 33.5f * s;
		if (gem != null) {
			boolean low = game.is(Game.CROUCHED);
			box.set(w / 2f - half, bottom - high, w / 2f + half, bottom);
			if (low) box.inset(0, high * 0.14f);
			if (low) box.offset(0, high * 0.115f);
			picture.setAlpha(255);
			c.drawBitmap(gem, null, box, picture);
		}
		bar(c, h - 15 * s, game.health, 0xFFA63A2A, s);
		if (game.air >= 0) bar(c, bottom - high - 9 * s, game.air, 0xFF7FB7CF, s);
	}
	private void bar(Canvas c, float top, int percent, int color, float s) {
		float left = w / 2f - 37 * s, right = w / 2f + 37 * s;
		fill.setColor(0xB3080808);
		c.drawRect(left, top, right, top + 5 * s, fill);
		fill.setColor(color);
		c.drawRect(left, top, left + (right - left) * percent / 100f, top + 5 * s, fill);
		line.setStrokeWidth(Math.max(1, 0.6f * u));
		line.setColor(0x8CAAB4BB);
		c.drawRect(left, top, right, top + 5 * s, line);
	}

	// ------------------------------------------------------------ the stick, the message, what the gamepad's buttons do now

	private void drawStick(Canvas c) {
		line.setStrokeWidth(1.5f * u);
		line.setColor(gait == 2 ? GOLD : 0x73B2BCC3);
		c.drawCircle(stickX, stickY, 60 * u, line);
		line.setStrokeWidth(Math.max(1, 0.7f * u));
		line.setColor(0x60B2BCC3);
		c.drawCircle(stickX, stickY, 27 * u, line);
		fill.setColor(0x80D2D9DD);
		c.drawCircle(thumbX, thumbY, 24 * u, fill);
		if (thumbX == stickX && thumbY == stickY) return;
		String name = say(gait == 0 ? R.string.creep : gait == 1 ? R.string.walk : R.string.run);
		write(bold, 12, TEXT, Paint.Align.CENTER);
		text.setShadowLayer(3 * u, 0, 0, 0xFF000000);
		c.drawText(name, stickX, stickY - 66 * u, text);
		text.clearShadowLayer();
	}

	private void drawMessage(Canvas c) {
		write(bold, 14, TEXT, Paint.Align.CENTER);
		float half = text.measureText(controls.message) / 2 + 9 * u;
		fill.setColor(PILL);
		c.drawRoundRect(w / 2f - half, 26 * u, w / 2f + half, 47 * u, 8 * u, 8 * u, fill);
		c.drawText(controls.message, w / 2f, 41 * u, text);
	}

	private static final String[] MENU_KEYS = { "A", "B", "Y" };
	private static final int[] MENU_WORDS = { R.string.choose, R.string.back, R.string.controls };

	private void drawMenuKeys(Canvas c) {
		float left = cutLeft + 16 * u;
		for (int i = 0; i < 3; i++) {
			String s = say(i == 1 && game.is(Game.MISSION) ? R.string.back_to_game : MENU_WORDS[i]);
			write(bold, 13.5f, TEXT, Paint.Align.LEFT);
			float all = text.measureText(s) + 37 * u;
			fill.setColor(PILL);
			c.drawRoundRect(left, 13.5f * u, left + all, 36.5f * u, 8 * u, 8 * u, fill);
			key(c, MENU_KEYS[i], left + 5 * u, 25 * u, 11, false);
			write(bold, 13.5f, TEXT, Paint.Align.LEFT);
			c.drawText(s, left + 28 * u, 29.6f * u, text);
			left += all + 6 * u;
		}
	}

	/** The name of the button that does what this one does in the usual layout. */
	private String keyFor(int does) { return PadControls.NAMES[controls.prefs.buttonFor(does)]; }

	private void drawPrompts(Canvas c) {
		Controls.Action use = controls.actions[Controls.USE];
		if (use != null && use.label != null) prompt(c, use, keyFor(PadControls.RB), w / 2f, h * 0.63f, true);
		float bottom = h - (24 + (w < 2 * h && !controls.beltHidden() ? 52 : 0)) * u;
		for (int i = PROMPTS.length - 1; i >= 0; i--) {
			Controls.Action a = controls.actions[PROMPTS[i]];
			if (a == null || a.label == null) continue;
			prompt(c, a, PROMPTS[i] == Controls.PAUSE ? game.is(Game.CINEMATIC) ? "Start" : "B" : keyFor(PROMPT_KEYS[i]), w - cutRight - 26 * u, bottom - 11 * u, false);
			bottom -= 26 * u;
		}
		if (!controls.reading() || !game.is(Game.PAGES)) return;
		Controls.Action page = new Controls.Action();
		page.label = say(R.string.page);
		prompt(c, page, "\u271A", w - cutRight - 26 * u, bottom - 11 * u, false);
	}
	private void prompt(Canvas c, Controls.Action a, String key, float px, float cy, boolean centred) {
		String s = a.hint == null ? a.label : a.label + " (" + a.hint + ")";
		write(bold, 13.5f, TEXT, Paint.Align.LEFT);
		float wide = text.measureText(s), all = wide + (key.length() > 1 ? 45 : 37) * u + (key.length() > 2 ? 14 * u : 0), left = centred ? px - all / 2 : px - all;
		fill.setColor(a.hot ? 0xD0514B28 : PILL);
		c.drawRoundRect(left, cy - 11.5f * u, left + all, cy + 11.5f * u, 8 * u, 8 * u, fill);
		if (centred) {
			float k = key(c, key, left + 5 * u, cy, 11, false);
			write(bold, 13.5f, TEXT, Paint.Align.LEFT);
			c.drawText(s, left + k + 11 * u, cy + 4.6f * u, text);
		} else {
			c.drawText(s, left + 9 * u, cy + 4.6f * u, text);
			key(c, key, left + wide + 15 * u, cy, 11, false);
		}
	}

	// ------------------------------------------------------------ the weapon wheel

	private void drawSlow(Canvas c) {
		fill.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.6f, 0x591E2838, 0xCC0A0E14, Shader.TileMode.CLAMP));
		fill.setColor(0xFF000000);
		c.drawRect(0, 0, w, h, fill);
		fill.setShader(null);
	}

	private void drawWheel(Canvas c) {
		float cx = w / 2f, cy = h * 0.47f, out = 142 * u, in = 56 * u;
		for (Controls.Sector s : Controls.WHEEL) {
			boolean chosen = s == controls.chosen;
			float from = s.angle - s.width / 2f + 0.8f - 90, sweep = s.width - 1.6f;
			Path p = new Path();
			p.arcTo(cx - out, cy - out, cx + out, cy + out, from, sweep, true);
			p.arcTo(cx - in, cy - in, cx + in, cy + in, from + sweep, -sweep, false);
			p.close();
			fill.setColor(chosen ? 0xE0565238 : 0xCC121820);
			c.drawPath(p, fill);
			line.setStrokeWidth((chosen ? 2 : 1) * u);
			line.setColor(chosen ? GOLD : 0x59B2BCC3);
			c.drawPath(p, line);
			Game.Item weapon = controls.onWheel(s);
			if (weapon == null) continue;
			double a = Math.toRadians(s.angle);
			float sin = (float) Math.sin(a), cos = (float) -Math.cos(a), ix = cx + 107 * u * sin, iy = cy + 107 * u * cos;
			icon(c, game.picture(weapon.icon), weapon.icon, ix, iy, 46 * u, weapon.key.equals("blackjack") ? 2.6f : 1.6f, weapon.count == 0 ? 0.22f : 1);
			if (weapon.count <= 0) continue;
			write(bold, 11, TEXT, Paint.Align.CENTER);
			text.setShadowLayer(3 * u, 0, 0, 0xFF000000);
			c.drawText(String.valueOf(weapon.count), ix - 31 * u * sin, iy - 31 * u * cos + 4 * u, text);
			text.clearShadowLayer();
		}
		if (controls.chosen == null) {
			write(medium, 11, TEXT, Paint.Align.CENTER);
			List<String> rows = wrap(say(R.string.wheel_hint) + "\n" + say(R.string.wheel_centre), 88 * u);
			float at = cy - (rows.size() - 1) * 6.5f * u + 4 * u;
			for (String row : rows) {
				c.drawText(row, cx, at, text);
				at += 13 * u;
			}
			return;
		}
		Game.Item weapon = controls.onWheel(controls.chosen);
		if (weapon == null) return;
		write(bold, 13, TEXT, Paint.Align.CENTER);
		List<String> rows = wrap(weapon.name, 96 * u);
		float at = cy - (rows.size() - 1) * 7 * u + (weapon.count > 0 ? -3 : 4) * u;
		for (String row : rows) {
			c.drawText(row, cx, at, text);
			at += 14 * u;
		}
		if (weapon.count <= 0) return;
		write(medium, 11, TEXT, Paint.Align.CENTER);
		c.drawText(context.getString(R.string.pieces, weapon.count), cx, at, text);
	}

	private List<String> wrap(String s, float wide) {
		List<String> rows = new java.util.ArrayList<>();
		for (String paragraph : s.split("\n")) {
			String row = "";
			for (String word : paragraph.split(" ")) {
				String longer = row.isEmpty() ? word : row + " " + word;
				if (!row.isEmpty() && text.measureText(longer) > wide) {
					rows.add(row);
					row = word;
				} else row = longer;
			}
			rows.add(row);
		}
		return rows;
	}

	// ------------------------------------------------------------ parchment

	/** Everything on it is drawn in its own units, k pixels each. */
	private float parchment(Canvas c, float wide, float high, float top, float most) {
		float room = Math.min(w / 2f - cutRight, w / 2f - cutLeft) * 2 - 104 * u, old = u;
		float k = Math.min(u, Math.min(room / wide, most / high));
		top += (most - high * k) / 2;		// in the middle of the place it was given
		sheet.set(w / 2f - wide * k / 2, top, w / 2f + wide * k / 2, top + high * k);
		Bitmap b = game.picture(PARCHMENT);
		if (b != null) {
			picture.setAlpha(255);
			c.drawBitmap(b, null, sheet, picture);
		} else {
			fill.setColor(0xFFD3A866);
			c.drawRoundRect(sheet, 6 * u, 6 * u, fill);
		}
		u = k;
		return old;
	}

	private float seal(Canvas c, RectF place, String key, String label, float right, float cy) {
		write(bold, 13, 0, Paint.Align.LEFT);
		float wide = text.measureText(label) + (key == null ? 26 : 26 + (key.length() > 1 ? 28 : 22)) * u;
		place.set(right - wide, cy - 14 * u, right, cy + 14 * u);
		fill.setColor(SEAL);
		c.drawRoundRect(place, 5 * u, 5 * u, fill);
		if (key != null) key(c, key, place.left + 7 * u, cy, 10.5f, false);
		write(bold, 13, 0xFFF7ECD2, Paint.Align.RIGHT);
		c.drawText(label, right - 13 * u, cy + 4.5f * u, text);
		return right - wide - 10 * u;
	}

	private void drawBag(Canvas c, boolean pad) {
		float slots = 52 * beltScale * u, old = parchment(c, 540, 284, 8 * u, h - 8 * u - slots);
		float left = sheet.left + 34 * u, right = sheet.right - 34 * u, top = sheet.top + 20 * u, foot = sheet.bottom - 64 * u;
		float[] column = { left, left + 278 * u };
		float[] wide = { 260 * u, right - column[1] };
		int[] count = new int[4];
		for (Game.Item i : game.items) count[Math.max(0, Math.min(3, i.group))]++;
		float size = 42, gap = 4;
		int[] rowsOf = new int[2], across = new int[2];
		for (; size > 12; size--) {		// as big as lets everything fit
			float high = 16;
			for (int g = 0; g < 2; g++) across[g] = Math.max(1, (int) ((wide[g] / u + gap) / (size + gap)));
			for (int half = 0; half < 2; half++) {
				rowsOf[half] = Math.max((count[half * 2] + across[0] - 1) / across[0], (count[half * 2 + 1] + across[1] - 1) / across[1]);
				if (rowsOf[half] > 0) high += 21 + rowsOf[half] * (size + gap);
			}
			if (high * u <= foot - top) break;
		}
		cell = size * u;
		controls.cells.clear();
		Game.Item selected = controls.selectedItem();
		float at = top;
		for (int half = 0; half < 2; half++) {
			if (rowsOf[half] == 0) continue;
			for (int side = 0; side < 2; side++) {
				int g = half * 2 + side, n = 0;
				if (count[g] == 0) continue;
				write(bold, 13.5f, INK, Paint.Align.LEFT);
				c.drawText(say(GROUPS[g]), column[side], at + 12 * u, text);
				for (Game.Item i : game.items) {
					if (i.group != g) continue;
					Controls.Cell place = new Controls.Cell();
					place.item = i;
					place.x = column[side] + (n % across[side] * (size + gap) + size / 2) * u;
					place.y = at + (17 + n / across[side] * (size + gap) + size / 2) * u;
					controls.cells.add(place);
					n++;
					boolean on = i == selected;
					box.set(place.x - cell / 2, place.y - cell / 2, place.x + cell / 2, place.y + cell / 2);
					fill.setColor(on ? 0x9E3C260E : 0x4D3C260E);
					c.drawRoundRect(box, 6 * u, 6 * u, fill);
					line.setStrokeWidth((on ? 2 : 1.2f) * u);
					line.setColor(on ? 0xFF5A2C0C : 0x59462E14);
					c.drawRoundRect(box, 6 * u, 6 * u, line);
					icon(c, game.picture(i.icon), i.icon, place.x, place.y, cell * 0.96f, 1.25f, i == dragged ? 0.35f : 1);
					if (i.count <= 1) continue;
					write(bold, 11, 0xFFFFFFFF, Paint.Align.RIGHT);
					text.setShadowLayer(3 * u, 0, 0, 0xFF000000);
					c.drawText(String.valueOf(i.count), box.right - 3 * u, box.bottom - 3 * u, text);
					text.clearShadowLayer();
				}
			}
			at += (21 + rowsOf[half] * (size + gap)) * u;
		}
		write(medium, 12.5f, INK, Paint.Align.LEFT);
		c.drawText(context.getString(R.string.loot, game.loot), left, at + 12 * u, text);
		line.setStrokeWidth(u);
		line.setColor(0x66462E14);
		c.drawLine(left, foot + 4 * u, right, foot + 4 * u, line);
		useButton.setEmpty();
		dropButton.setEmpty();
		if (selected == null) c.drawText(say(R.string.bag_empty), left, foot + 28 * u, text);
		else {
			float edge = seal(c, useButton, pad ? PadControls.bagKeyName(controls.prefs, PadControls.A) : null, say(R.string.use), right, foot + 26 * u);
			if (selected.is(Game.Item.DROPPABLE)) edge = seal(c, dropButton, pad ? PadControls.bagKeyName(controls.prefs, PadControls.LT) : null, say(R.string.drop), edge, foot + 26 * u);
			write(bold, 15, INK, Paint.Align.LEFT);
			c.drawText(android.text.TextUtils.ellipsize(selected.name, new android.text.TextPaint(text), edge - left, android.text.TextUtils.TruncateAt.END).toString(), left, foot + 22 * u, text);
			write(medium, 12.5f, INK, Paint.Align.LEFT);
			float hint = left;
			if (pad && !controls.pinning) {
				hint += key(c, PadControls.bagKeyName(controls.prefs, PadControls.Y), left, foot + 34 * u, 10, false) + 5 * u;
				write(medium, 12.5f, INK, Paint.Align.LEFT);
			}
			c.drawText(say(!pad ? R.string.pin_drag : controls.pinning ? R.string.pin_where : R.string.pin_pad), hint, foot + 38 * u, text);
		}
		u = old;
	}

	// ------------------------------------------------------------ the controls card

	private static final int[] TABS = { R.string.guide_pad, R.string.guide_touch, R.string.guide_settings };

	private void drawGuide(Canvas c, boolean pad) {
		float old = parchment(c, 640, 340, 8 * u, h - 16 * u), at = sheet.left + 40 * u, y0 = sheet.top + 35 * u;
		if (pad) at += key(c, "LB", at, y0 - 5 * u, 10, false) + 10 * u;
		for (int i = 0; i < 3; i++) {
			boolean on = i == controls.guidePage;
			write(bold, 17, on ? INK : 0xA03A2A17, Paint.Align.LEFT);
			String name = say(TABS[i]);
			float wide = text.measureText(name);
			c.drawText(name, at, y0, text);
			tabs[i].set(at - 10 * u, y0 - 26 * u, at + wide + 10 * u, y0 + 14 * u);
			if (on) {
				line.setStrokeWidth(2.4f * u);
				line.setColor(0xFF7A2A1C);
				Path stroke = new Path();		// drawn by hand
				stroke.moveTo(at - 2 * u, y0 + 6.5f * u);
				stroke.quadTo(at + wide * 0.4f, y0 + 4 * u, at + wide + 3 * u, y0 + 6 * u);
				c.drawPath(stroke, line);
			}
			at += wide + 24 * u;
		}
		if (pad) {
			key(c, "RB", at - 10 * u, y0 - 5 * u, 10, false);
			write(bold, 13, INK, Paint.Align.RIGHT);
			c.drawText(say(R.string.close), sheet.right - 40 * u, y0, text);
			key(c, "B", sheet.right - 40 * u - text.measureText(say(R.string.close)) - 24 * u, y0 - 5 * u, 11, false);
		}
		if (controls.guidePage == 0) drawPad(c, pad);
		else if (controls.guidePage == 1) drawGestures(c);
		else drawSettings(c, pad);
		u = old;
	}

	// the gamepad is 400 by 270 of its own units
	private static final float PAD = 0.6f;
	private float padLeft, padTop;
	private float px(float v) { return padLeft + v * PAD * u; }
	private float py(float v) { return padTop + v * PAD * u; }

	private static final Object[][] LEFT_KEYS = {		// button, the way of its line to the edge of the pad, what it does in the original layout
		{ PadControls.LT, new float[] { 92, 24, 60, 14 }, R.string.old_lt },
		{ PadControls.LB, new float[] { 78, 47, 44, 58 }, R.string.old_lb },
		{ PadControls.L3, new float[] { 80, 108, 16, 118 }, R.string.old_ls },
		{ PadControls.UP, new float[] { 121, 176, 100, 186, 12, 186 }, R.string.old_dp } };
	private static final Object[][] RIGHT_KEYS = {
		{ PadControls.RT, new float[] { 308, 24, 340, 12 }, R.string.old_rt },
		{ PadControls.RB, new float[] { 322, 47, 352, 46 }, R.string.old_rb },
		{ PadControls.Y, new float[] { 311, 82, 376, 82 }, R.string.old_y },
		{ PadControls.B, new float[] { 337, 108, 384, 112 }, R.string.old_b },
		{ PadControls.A, new float[] { 311, 134, 388, 140 }, R.string.old_a },
		{ PadControls.X, new float[] { 272, 121, 279, 153, 392, 168 }, R.string.old_x },
		{ PadControls.R3, new float[] { 271, 178, 330, 196, 392, 197 }, R.string.old_rs } };

	/** What a button does in the app's layout, with the player's changes. */
	private String work(int button) {
		String s;
		switch (controls.prefs.does[button]) {
			case PadControls.LT: s = say(R.string.pad_lt); break;
			case PadControls.LB: s = say(R.string.pad_lb); break;
			case PadControls.L3: s = say(R.string.pad_run); break;
			case PadControls.RT: s = say(R.string.pad_rt); break;
			case PadControls.RB: s = say(R.string.pad_rb); break;
			case PadControls.Y: s = say(R.string.pad_y); break;
			case PadControls.B: s = say(R.string.pad_b); break;
			case PadControls.A: s = say(R.string.pad_a); break;
			case PadControls.X: s = say(R.string.pad_x); break;
			case PadControls.R3: s = say(R.string.pad_glass); break;
			case PadControls.BACK: s = say(R.string.pad_back); break;
			default: return say(R.string.pad_dp);
		}
		if (button != PadControls.L3 && button != PadControls.R3) return s;
		return context.getString(button == PadControls.L3 ? R.string.pad_ls : R.string.pad_rs, s.substring(0, 1).toLowerCase(Locale.ROOT) + s.substring(1));
	}
	private boolean chosenKey(int button) { return controls.padUsed && !controls.prefs.padOriginal && PadControls.CARD[controls.padKey] == button; }

	private void drawPad(Canvas c, boolean pad) {
		boolean old = controls.prefs.padOriginal;
		padLeft = sheet.centerX() - 200 * PAD * u;
		padTop = sheet.top + 122 * u;
		fill.setColor(0x2E3C260E);
		line.setColor(INK);
		line.setStrokeWidth(1.7f * u);
		Path p = new Path();
		p.moveTo(px(92), py(60));
		p.lineTo(px(308), py(60));
		p.cubicTo(px(350), py(60), px(366), py(94), px(376), py(146));
		p.cubicTo(px(386), py(200), px(390), py(250), px(360), py(256));
		p.cubicTo(px(334), py(261), px(320), py(230), px(294), py(212));
		p.lineTo(px(106), py(212));
		p.cubicTo(px(80), py(230), px(66), py(261), px(40), py(256));
		p.cubicTo(px(10), py(250), px(14), py(200), px(24), py(146));
		p.cubicTo(px(34), py(94), px(50), py(60), px(92), py(60));
		c.drawPath(p, fill);
		c.drawPath(p, line);
		for (int side = 0; side < 2; side++) {		// triggers and bumpers
			float[] t = { 88, 34, 92, 10, 118, 10, 140, 10, 148, 10, 148, 20, 148, 34 };
			for (int i = 0; i < t.length; i += 2) t[i] = side == 0 ? t[i] + 8 : 400 - t[i] - 8;
			p.reset();
			p.moveTo(px(t[0]), py(t[1]));
			p.quadTo(px(t[2]), py(t[3]), px(t[4]), py(t[5]));
			p.lineTo(px(t[6]), py(t[7]));
			p.quadTo(px(t[8]), py(t[9]), px(t[10]), py(t[11]));
			p.lineTo(px(t[12]), py(t[13]));
			p.close();
			c.drawPath(p, line);
			box.set(px(side == 0 ? 76 : 244), py(39), px(side == 0 ? 156 : 324), py(55));
			c.drawRoundRect(box, 8 * PAD * u, 8 * PAD * u, line);
		}
		circle(c, 104, 108, 24, null);
		circle(c, 104, 108, 15, null);
		circle(c, 248, 172, 24, null);
		circle(c, 248, 172, 15, null);
		circle(c, 172, 100, 7, null);
		circle(c, 226, 100, 7, null);
		circle(c, 298, 82, 13, "Y");
		circle(c, 272, 108, 13, "X");
		circle(c, 324, 108, 13, "B");
		circle(c, 298, 134, 13, "A");
		p.reset();
		float[] cross = { 138, 148, 158, 148, 158, 166, 176, 166, 176, 186, 158, 186, 158, 204, 138, 204, 138, 186, 120, 186, 120, 166, 138, 166 };
		p.moveTo(px(cross[0]), py(cross[1]));
		for (int i = 2; i < cross.length; i += 2) p.lineTo(px(cross[i]), py(cross[i + 1]));
		p.close();
		c.drawPath(p, line);

		float inner = 200 * PAD * u + 14 * u, edgeLeft = sheet.centerX() - inner, edgeRight = sheet.centerX() + inner, wide = edgeLeft - sheet.left - 34 * u;
		float top = sheet.top + 62 * u, bottom = sheet.bottom - 26 * u;
		for (int i = 0; i < LEFT_KEYS.length; i++) callout(c, LEFT_KEYS[i], edgeLeft, top + (bottom - top) * (i + 0.5f) / LEFT_KEYS.length, wide, false, old);
		for (int i = 0; i < RIGHT_KEYS.length; i++) callout(c, RIGHT_KEYS[i], edgeRight, top + (bottom - top) * (i + 0.5f) / RIGHT_KEYS.length, wide, true, old);

		middle(c, "Back", 172, sheet.centerX() - 54 * u, old ? say(R.string.old_back) : work(PadControls.BACK), chosenKey(PadControls.BACK));
		middle(c, "Start", 226, sheet.centerX() + 58 * u, say(R.string.pad_start), false);
		float foot = sheet.bottom - 24 * u;
		write(medium, 11, 0xD03A2A17, Paint.Align.CENTER);
		if (old || !pad) {
			float at = foot - (old ? 0 : 6 * u);
			for (String row : wrap(say(old ? R.string.old_note : R.string.pad_change_touch), 2 * inner - 20 * u)) {
				c.drawText(row, sheet.centerX(), at, text);
				at += 12 * u;
			}
			return;
		}
		if (controls.padAsks) {
			write(bold, 12, 0xFF7A2A1C, Paint.Align.CENTER);
			c.drawText(say(R.string.pad_press), sheet.centerX(), foot, text);
			return;
		}
		String[] keys = { "\u271A", "A", "X" }, words = { say(R.string.choose), say(R.string.change), say(R.string.restore) };
		int n = controls.prefs.padChanged() ? 3 : 2;
		float all = -10 * u;
		for (int i = 0; i < n; i++) all += text.measureText(words[i]) + 31 * u;
		float at = sheet.centerX() - all / 2;
		for (int i = 0; i < n; i++) {
			at += inkKey(c, keys[i], at, foot - 4 * u, true) + 4 * u;
			write(medium, 11, 0xD03A2A17, Paint.Align.LEFT);
			c.drawText(words[i], at, foot, text);
			at += text.measureText(words[i]) + 10 * u;
		}
	}

	private void circle(Canvas c, float cx, float cy, float radius, String letter) {
		line.setStrokeWidth(1.7f * u);
		line.setColor(INK);
		c.drawCircle(px(cx), py(cy), radius * PAD * u, line);
		if (letter == null) return;
		write(bold, 11, INK, Paint.Align.CENTER);
		c.drawText(letter, px(cx), py(cy) + 3.7f * u, text);
	}

	private void callout(Canvas c, Object[] key, float edge, float cy, float wide, boolean right, boolean old) {
		thin(c, (float[]) key[1], edge + (right ? -3 : 3) * u, cy);
		int button = (int) key[0];
		String name = button == PadControls.UP ? "\u271A" : PadControls.NAMES[button];
		write(medium, 11.5f, INK, Paint.Align.LEFT);
		float cap = inkKey(c, name, edge, cy, right), start = right ? edge + cap + 6 * u : edge - cap - 6 * u;
		write(medium, 11.5f, INK, right ? Paint.Align.LEFT : Paint.Align.RIGHT);
		List<String> rows = wrap(old ? say((int) key[2]) : work(button), wide - cap - 6 * u);
		if (chosenKey(button)) {
			float half = Math.max(10.5f, rows.size() * 6.5f + 3) * u, far = 0;
			for (String row : rows) far = Math.max(far, text.measureText(row));
			choice(c, right ? edge - 4 * u : start - far - 6 * u, cy - half, right ? start + far + 6 * u : edge + 4 * u, cy + half);
		}
		float at = cy + 4 * u - (rows.size() - 1) * 6.5f * u;
		for (String row : rows) {
			c.drawText(row, start, at, text);
			at += 13 * u;
		}
	}
	private void choice(Canvas c, float left, float top, float right, float bottom) {
		fill.setColor(controls.padAsks ? 0x667A2A1C : 0x383C260E);
		c.drawRoundRect(left, top, right, bottom, 5 * u, 5 * u, fill);
	}
	private void middle(Canvas c, String name, float key, float cx, String label, boolean chosen) {
		float cy = sheet.top + 62 * u;
		if (chosen) {
			write(medium, 11.5f, INK, Paint.Align.CENTER);
			choice(c, cx - 42 * u, cy - 11 * u, cx + 72 * u, cy + (10 + 12.5f * wrap(label, 112 * u).size()) * u);
		}
		float cap = inkKey(c, name, cx, cy, true);
		thin(c, new float[] { key, 93, key, -12 }, cx + cap / 2, cy + 38 * u);
		write(medium, 11.5f, INK, Paint.Align.CENTER);
		float at = cy + 7 * u;
		for (String row : wrap(label, 112 * u)) c.drawText(row, cx + cap / 2, at += 12.5f * u, text);
	}
	private void thin(Canvas c, float[] way, float toX, float toY) {
		line.setStrokeWidth(0.9f * u);
		line.setColor(0xB07A2A1C);
		Path p = new Path();
		p.moveTo(px(way[0]), py(way[1]));
		for (int i = 2; i < way.length; i += 2) p.lineTo(px(way[i]), py(way[i + 1]));
		p.lineTo(toX, toY);
		c.drawPath(p, line);
		fill.setColor(0xFF7A2A1C);
		c.drawCircle(px(way[0]), py(way[1]), 1.8f * u, fill);
	}
	private float inkKey(Canvas c, String name, float edge, float cy, boolean right) {
		write(bold, 11, 0xFFF7ECD2, Paint.Align.CENTER);
		float high = 17 * u, wide = Math.max(high, text.measureText(name) + 9 * u), left = right ? edge : edge - wide;
		fill.setColor(SEAL);
		c.drawRoundRect(left, cy - high / 2, left + wide, cy + high / 2, name.length() > 1 ? 4 * u : high / 2, name.length() > 1 ? 4 * u : high / 2, fill);
		c.drawText(name, left + wide / 2, cy + 3.8f * u, text);
		return wide;
	}

	private static final int[] GESTURES = { R.string.touch_walk, R.string.touch_look, R.string.touch_weapon, R.string.touch_shoot, R.string.touch_sword,
		R.string.touch_belt, R.string.touch_pick, R.string.touch_lean, R.string.touch_body, R.string.touch_read };
	private static final int[] GESTURE_IMAGES = { 0, R.drawable.fig_hand, R.drawable.fig_quiv, R.drawable.g_x, R.drawable.fig_block, R.drawable.fig_bag, -1, R.drawable.fig_lean, R.drawable.fig_carry, R.drawable.g_goals };

	private int gestureText(int i) { return GESTURES[i] == R.string.touch_look && !controls.prefs.tapToUse ? R.string.touch_look_only : GESTURES[i]; }

	private void drawGestures(Canvas c) {
		float top = sheet.top + 62 * u, step = (sheet.bottom - 24 * u - top) / 5, wide = (sheet.width() - 80 * u) / 2;
		for (int i = 0; i < GESTURES.length; i++) {
			float left = sheet.left + 40 * u + (i / 5) * (wide + 6 * u), cy = top + step * (i % 5 + 0.5f), cx = left + 20 * u, radius = 20 * u;
			int image = GESTURE_IMAGES[i];
			fill.setColor(0xFF1F262E);
			c.drawCircle(cx, cy, radius, fill);
			round(c, cx, cy, radius, FIGURE.paint, 1);
			line.setStrokeWidth(1.4f * u);
			line.setColor(INK);
			c.drawCircle(cx, cy, radius, line);
			if (image > 0) image(c, image, cx, cy, radius * 2 * (full(image) ? 1 : figure(image) ? 0.84f : 0.62f), full(image) ? 1.4f : figure(image) ? 1.55f : 1, 1);
			else if (image == 0) {
				line.setColor(0xB0D2D9DD);
				c.drawCircle(cx, cy, 13 * u, line);
				fill.setColor(0xD0D2D9DD);
				c.drawCircle(cx + 5 * u, cy - 7 * u, 6 * u, fill);
			} else {
				line.setColor(GOLD);
				line.setStrokeWidth(3.4f * u);
				c.drawArc(cx - 12 * u, cy - 12 * u, cx + 12 * u, cy + 12 * u, -90, 270, false, line);
			}
			String s = context.getString(gestureText(i), say(controls.prefs.left ? R.string.side_right : R.string.side_left));
			int cut = s.indexOf(": ");
			write(bold, 12.5f, INK, Paint.Align.LEFT);
			float at = left + 48 * u;
			List<String> rows;
			write(medium, 12, INK, Paint.Align.LEFT);
			rows = wrap(s.substring(cut + 2, cut + 3).toUpperCase(Locale.ROOT) + s.substring(cut + 3), wide - 52 * u);
			float y0 = cy - rows.size() * 6.5f * u + 1 * u;
			write(bold, 12.5f, INK, Paint.Align.LEFT);
			c.drawText(s.substring(0, cut), at, y0, text);
			write(medium, 12, INK, Paint.Align.LEFT);
			for (String row : rows) c.drawText(row, at, y0 += 13 * u, text);
		}
	}

	private void drawSettings(Canvas c, boolean pad) {
		Prefs prefs = controls.prefs;
		float top = sheet.top + 60 * u, step = (sheet.bottom - 22 * u - top) / Prefs.COUNT, left = sheet.left + 40 * u, right = sheet.right - 40 * u;
		trackLeft = right - 210 * u;
		trackRight = right - 54 * u;
		for (int i = 0; i < Prefs.COUNT; i++) {
			float cy = top + step * (i + 0.5f);
			rows[i].set(left - 8 * u, cy - step / 2, right + 8 * u, cy + step / 2);
			if (pad && i == controls.setting) {
				fill.setColor(0x383C260E);
				c.drawRoundRect(rows[i], 5 * u, 5 * u, fill);
			}
			write(medium, 13.5f, INK, Paint.Align.LEFT);
			c.drawText(say(Prefs.NAMES[i]), left, cy + 4.6f * u, text);
			if (i < Prefs.SLIDERS) {
				float knob = trackLeft + (trackRight - trackLeft) * prefs.part(i);
				line.setStrokeWidth(2 * u);
				line.setColor(0x803A2A17);
				c.drawLine(trackLeft, cy, trackRight, cy, line);
				line.setColor(SEAL);
				c.drawLine(trackLeft, cy, knob, cy, line);
				fill.setColor(SEAL);
				c.drawCircle(knob, cy, 7.5f * u, fill);
				write(bold, 13, INK, Paint.Align.RIGHT);
				c.drawText(Math.round(prefs.get(i) * 100) + "%", right, cy + 4.6f * u, text);
				continue;
			}
			box.set(right - 17 * u, cy - 8.5f * u, right, cy + 8.5f * u);
			line.setStrokeWidth(1.7f * u);
			line.setColor(INK);
			c.drawRoundRect(box, 3 * u, 3 * u, line);
			if (prefs.get(i) < 0.5f) continue;
			Path tick = new Path();
			tick.moveTo(right - 14 * u, cy);
			tick.lineTo(right - 8.5f * u, cy + 5.5f * u);
			tick.lineTo(right + 2 * u, cy - 9 * u);
			line.setStrokeWidth(3 * u);
			line.setColor(0xFF7A2A1C);
			c.drawPath(tick, line);
		}
	}
}
