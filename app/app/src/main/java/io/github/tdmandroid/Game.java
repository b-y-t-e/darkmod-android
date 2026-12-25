package io.github.tdmandroid;

import android.graphics.Bitmap;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What is going on in the game. The numbers are those of port/src/controls.h, in the same order. */
final class Game {
	static final int PLAY = 1, MENU = 2, PAUSED = 4, CINEMATIC = 8, WAITING = 16, DEAD = 32, READABLE = 64, MAP = 128, OBJECTIVES = 256, SPYGLASS = 512,
		CROUCHED = 1 << 10, CLIMBING = 1 << 11, SWIMMING = 1 << 12, CLIMBABLE = 1 << 13, KNOCKOUT = 1 << 14, GUI = 1 << 15,
		NO_WEAPONS = 1 << 16, NO_ITEMS = 1 << 17, NO_HUD = 1 << 18, NO_FROB = 1 << 20,
		PAGES = 1 << 21, MISSION = 1 << 22, TYPING = 1 << 23, NO_SAVE = 1 << 24, ROPE = 1 << 25, NO_ATTACK = 1 << 26, NO_TURN = 1 << 27, LOADING = 1 << 28;
	static final int NONE = 0, OPEN = 1, CLOSE = 2, KEY = 3, PICK = 4, LOCKED = 5, READ = 6, TAKE = 7, BODY = 8, LIGHT = 9, SNUFF = 10, PULL = 11, PRESS = 12, USE = 13, ITEM = 14, CLOSER = 15;
	static final int HELD_BODY = 1, HELD_OBJECT = 2, HELD_USABLE = 3, HELD_FOOD = 4, HELD_LIGHT = 5, HELD_EQUIPPED = 6, HELD_UNLIT = 7;
	static final int HOLD_ATTACK = 0, HOLD_BLOCK = 1, HOLD_JUMP = 2, HOLD_CROUCH = 3, HOLD_FROB = 4;
	static final int DO_WEAPON = 0, DO_USE = 1, DO_DROP_ITEM = 2, DO_THROW = 3, DO_ITEM_DOWN = 4, DO_ITEM_UP = 5, DO_CROUCH = 6, DO_DIVE = 7, DO_LEAN = 8, DO_PAGE = 9, DO_CLOSE = 10,
		DO_OBJECTIVES = 11, DO_DROP = 12, DO_EQUIP = 13, DO_SAVE = 14, DO_LOAD = 15, DO_PAUSE = 16, DO_SLOW = 17, DO_LAYOUT = 18,
		DO_MENU_MOVE = 19, DO_MENU_STEP = 20, DO_MENU_SCROLL = 21, DO_DISTANCE = 22, DO_KEEP = 23, DO_AWAY = 24, DO_LET_GO = 25, DO_FROB = 26, DO_CALL_OFF = 27, DO_SUBTITLES = 28;
	private static final int COUNT = 18;

	/** Something in the bag, or a weapon. */
	static final class Item {
		static final int DROPPABLE = 1, THROWN = 2, ON = 4, LOCKPICK = 8, SPYGLASS = 16, SNAKE = 64;
		int id, group, flags, count = -1;		// count is -1 for things that are not counted
		String icon, name, key;
		boolean is(int flag) { return (flags & flag) != 0; }
	}

	int flags, frob, frobItem, frobTarget, weapon, health, air, light, lean, wall, held, pick;
	int menu;			// raised when Native.menu() has something new
	final float[] frobRect = new float[4];		// left, top, right, bottom as parts of the screen
	final List<Item> items = new ArrayList<>(), weapons = new ArrayList<>();
	String heldIcon = "", heldName = "";
	int loot;
	private int[] now = new int[COUNT], last = new int[COUNT];
	private int bagVersion = -1;

	boolean is(int flag) { return (flags & flag) != 0; }

	/** Returns false when nothing has changed. */
	boolean refresh() {
		Native.state(now);
		if (Arrays.equals(now, last)) return false;
		int[] s = now;
		now = last;
		last = s;
		flags = s[0]; frob = s[1]; frobItem = s[2];
		for (int i = 0; i < 4; i++) frobRect[i] = s[3 + i] / 10000f;
		weapon = s[7]; health = s[8]; air = s[9]; light = s[10]; lean = s[11]; wall = s[12]; held = s[13]; pick = s[15]; frobTarget = s[16]; menu = s[17];
		if (s[14] != bagVersion) {
			bagVersion = s[14];
			readBag();
		}
		return true;
	}

	Item item(int id) {
		for (Item i : items) if (i.id == id) return i;
		return null;
	}

	Item weapon(int index) {
		for (Item w : weapons) if (w.id == index) return w;
		return null;
	}

	/** The spellings are the game's own, see its strings folder. */
	static Charset charset(String language) {
		String name;
		switch (language) {
			case "polish": case "czech": case "slovak": case "hungarian": name = "ISO-8859-2"; break;
			case "russian": name = "windows-1251"; break;
			case "turkish": name = "ISO-8859-9"; break;
			case "romanian": name = "ISO-8859-16"; break;
			case "french": name = "ISO-8859-15"; break;
			default: name = "ISO-8859-1";
		}
		return Charset.isSupported(name) ? Charset.forName(name) : StandardCharsets.ISO_8859_1;
	}

	private void readBag() {
		byte[] raw = Native.bag();
		items.clear();
		weapons.clear();
		heldIcon = heldName = "";
		String plain = new String(raw, StandardCharsets.ISO_8859_1);
		int end = plain.indexOf('\n');
		if (end < 2) return;
		for (String line : new String(raw, charset(plain.substring(2, end))).split("\n")) {
			String[] f = line.split("\t", -1);
			switch (f[0]) {
				case "I": {
					Item i = new Item();
					i.id = Integer.parseInt(f[1]);
					i.group = Integer.parseInt(f[2]);
					i.flags = Integer.parseInt(f[3]);
					i.count = Integer.parseInt(f[4]);
					i.icon = f[5];
					i.name = f[6];
					i.key = f[7];
					items.add(i);
					break;
				}
				case "W": {
					Item w = new Item();
					w.id = Integer.parseInt(f[1]);
					w.count = Integer.parseInt(f[2]);
					w.key = f[3];
					w.icon = f[4];
					w.name = f[5];
					weapons.add(w);
					break;
				}
				case "L": loot = Integer.parseInt(f[1]); break;
				case "H": heldIcon = f[1]; heldName = f[2]; break;
			}
		}
	}

	// ------------------------------------------------------------ pictures, loaded by the engine from the game's files

	private final Map<String, Bitmap> pictures = new HashMap<>();
	boolean loading;		// a picture was asked for and is not here yet

	Bitmap picture(String name) {
		if (name == null || name.isEmpty()) return null;
		if (pictures.containsKey(name)) return pictures.get(name);
		int[] p = Native.picture(name);
		if (p == null) {
			loading = true;
			return null;
		}
		if (name.contains("lightgem"))		// the only ones with colours already multiplied by the transparency
			for (int i = 2; i < p.length; i++) {
				int a = p[i] >>> 24, c = p[i];
				if (a != 0 && a != 255) p[i] = a << 24 | Math.min(255, (c >> 16 & 255) * 255 / a) << 16 | Math.min(255, (c >> 8 & 255) * 255 / a) << 8 | Math.min(255, (c & 255) * 255 / a);
			}
		Bitmap b = p.length < 3 ? null : Bitmap.createBitmap(p, 2, p[0], p[0], p[1], Bitmap.Config.ARGB_8888);
		if (b != null && b.getWidth() > 128 && b.getWidth() == b.getHeight() && name.contains("icon")) b = Bitmap.createScaledBitmap(b, 128, 128, true);
		pictures.put(name, b);
		return b;
	}
}
