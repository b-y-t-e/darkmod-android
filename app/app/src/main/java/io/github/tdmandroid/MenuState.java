package io.github.tdmandroid;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** What the game's menu would show now, as port/src/phonemenu.cpp tells it: one line per thing, fields separated by tabs. */
final class MenuState {
	static final class Mission {
		static final int CURRENT = 1, COMPLETED = 2, NOTES = 4, NEWER = 8;
		String id, title, author, about, completed;
		int flags;
		boolean is(int flag) { return (flags & flag) != 0; }
	}
	static final class Save {
		String file, name, map, picture;
		long time;		// seconds
	}
	/** A mission on the server. */
	static final class Online {
		static final int NEW = 0, UPDATE = 1, LANGUAGE = 2;
		String id, title, author, date;
		String state;	// percent of the download, q: waits for another one, k: it is here, f: failed, m: damaged on the server
		int kind;
		String size;
		boolean busy() { return !state.isEmpty() && (state.equals("q") || Character.isDigit(state.charAt(0))); }
	}
	static final class Goal {
		static final int DONE = 1, INVALID = 2, FAILED = 3;
		int state;
		String text;
	}
	static final int LIST_NONE = 0, LIST_LOADING = 1, LIST_READY = 2, LIST_FAILED = 3;

	/** Where the game's own screens lead. */
	static final int WAY_NONE = 0, WAY_BOTH = 1, WAY_SKIP = 2, WAY_BACK = 3, WAY_ON = 4, WAY_SHOP = 5, WAY_ANSWER = 6;		// the last: a question of the engine

	int screen, done, list, difficulty, way;
	String language = "";
	boolean shop;
	String[] difficulties = {}, box, settings = {};		// box: title, text, and three buttons, empty when there is none
	String notesOf = "", notes = "";
	final List<Mission> missions = new ArrayList<>();
	final List<Save> saves = new ArrayList<>();
	final List<Online> online = new ArrayList<>();
	final List<Goal> goals = new ArrayList<>();
	String missionLines = "", saveLines = "", goalLines = "";		// to see whether something has changed

	private Charset letters = StandardCharsets.ISO_8859_1;

	void read(byte[] raw) {
		missions.clear();
		saves.clear();
		online.clear();
		goals.clear();
		box = null;
		difficulties = settings = new String[0];
		list = LIST_NONE;
		notesOf = notes = "";
		StringBuilder m = new StringBuilder(), s = new StringBuilder(), g = new StringBuilder();
		for (String line : new String(raw, StandardCharsets.ISO_8859_1).split("\n")) {		// for now every character is one byte
			String[] f = line.split("\t", -1);
			switch (f[0]) {
				case "P":
					screen = Integer.parseInt(f[1]);
					done = Integer.parseInt(f[2]);
					language = f[3];
					way = Integer.parseInt(f[4]);
					letters = Game.charset(language);
					break;
				case "X":
					box = new String[5];
					for (int i = 0; i < 5; i++) box[i] = text(f[1 + i]);
					break;
				case "F":
					difficulty = Integer.parseInt(f[1]);
					shop = f[2].equals("1");
					difficulties = new String[] { text(f[3]), text(f[4]), text(f[5]) };
					break;
				case "O": {
					Goal o = new Goal();
					o.state = Integer.parseInt(f[1]);
					o.text = text(f[2]);
					goals.add(o);
					g.append(line);
					break;
				}
				case "M": {
					Mission o = new Mission();
					o.id = f[1];
					o.flags = Integer.parseInt(f[2]);
					o.title = text(f[3]);
					o.author = text(f[4]).split("\n")[0];		// some put the version below
					o.about = text(f[5]);
					o.completed = text(f[6]);
					if (o.title.isEmpty()) o.title = o.id;
					missions.add(o);
					m.append(line);
					break;
				}
				case "S": {
					Save o = new Save();
					o.file = f[1];
					o.time = Long.parseLong(f[2]);
					o.name = text(f[3]).replace('_', ' ');
					o.map = text(f[4]);
					o.picture = new String(f[5].getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
					saves.add(o);
					s.append(line);
					break;
				}
				case "D": {
					Online o = new Online();
					o.id = f[1];
					o.kind = Integer.parseInt(f[2]);
					o.size = f[3];
					o.date = f[4];
					o.state = f[5];
					o.title = text(f[6]);
					o.author = text(f[7]);
					online.add(o);
					break;
				}
				case "N": notesOf = f[1]; notes = text(f[2]); break;
				case "L": list = Integer.parseInt(f[1]); break;
				case "V": settings = java.util.Arrays.copyOfRange(f, 1, f.length); break;
			}
		}
		missions.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
		missionLines = m.toString();
		saveLines = s.toString();
		goalLines = g.toString();
	}

	/** After a 1 come the game's own letters; the rest was written by the authors of missions, each in their own way. */
	private String text(String field) {
		byte[] raw = field.replace('\r', '\n').getBytes(StandardCharsets.ISO_8859_1);
		if (raw.length > 0 && raw[0] == 1) return new String(raw, 1, raw.length - 1, letters).trim();
		try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString().trim(); }
		catch (CharacterCodingException e) { return new String(raw, StandardCharsets.ISO_8859_1).trim(); }
	}
}
