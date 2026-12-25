package io.github.tdmandroid;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The game files on this device: are they there, complete and of the right version, and how to import them. GameDownload.java downloads them. */
final class GameData {
	private static final String INSTALLED = ".zipsync/lastinstall.ini", MANIFEST = "manifest.iniz";		// notes of the official installer
	private final Context context;

	GameData(Context context) { this.context = Language.of(context.getApplicationContext()); }

	File dir() { return new File(context.getExternalFilesDir(null), "darkmod"); }

	/** Present while an import or a download is unfinished, or files are damaged; holds the engine version it is for. */
	private File marker() { return new File(dir(), ".copying"); }
	private File stamp() { return new File(dir(), "engine_version.txt"); }
	String engineVersion() { return context.getString(R.string.engine_version); }

	boolean present() { return new File(dir(), "tdm_base01.pk4").isFile() && !marker().exists(); }

	/** An import or a download was cut off, so old and new files may be mixed. */
	boolean interrupted() { return marker().exists(); }

	/** The engine version of the files here, null if unknown. */
	String importedFor() {
		String version = read(stamp());
		if (version != null) return version;
		try (InputStream in = new FileInputStream(new File(dir(), INSTALLED))) { return installed(in); }
		catch (IOException e) { return null; }		// copied over USB without the installer's notes
	}

	/** Remember that the files belong to this engine, so that an app built from a newer version asks for new ones. */
	void accept() {
		try { write(stamp(), engineVersion()); }
		catch (IOException e) { android.util.Log.w("tdm", "cannot write " + stamp(), e); }
	}

	boolean ready() {
		if (!present()) return false;
		String version = importedFor();
		if (version == null) accept();
		return version == null || version.equals(engineVersion());
	}

	/** Null when the game is not running. */
	Integer gameProcess() {
		for (ActivityManager.RunningAppProcessInfo p : context.getSystemService(ActivityManager.class).getRunningAppProcesses())
			if (p.processName.equals(context.getPackageName())) return p.pid;
		return null;
	}

	private static String read(File f) {
		try { return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim() : null; }
		catch (IOException e) { return null; }
	}

	private static void write(File f, String text) throws IOException {
		try (OutputStream out = new FileOutputStream(f)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
	}

	// ------------------------------------------------------------ getting the files

	/** Works in the background. One per process, so leaving and reopening the screen cannot start a second. */
	abstract static class Job extends Thread {
		final GameData data;
		volatile String file = "", error;
		volatile long done, total;
		volatile boolean stopped;

		Job(GameData data, String name) { super(name); this.data = data; }

		/** Returns a message for the user, or null when everything is in place or the user has stopped it. */
		abstract String work() throws IOException;
		/** Is something being copied or downloaded right now, so that a speed makes sense? */
		boolean moving() { return total > 0 && !stopped && !file.isEmpty(); }
		/** What to show meanwhile, above the progress bar. */
		abstract String status();

		@Override
		public void run() {
			try { error = work(); }
			catch (IOException | RuntimeException | LinkageError e) {
				android.util.Log.w("tdm", getName() + " failed", e);
				error = data.context.getString(R.string.setup_failed, String.valueOf(e.getMessage()));
			}
		}
	}

	/** Before the first change to the files. Returns a message for the user when that much does not fit. */
	String begin(long space, String mark) throws IOException {
		if (space > dir().getUsableSpace())
			return context.getString(R.string.setup_no_space, (space >> 20) + 1, dir().getUsableSpace() >> 20);
		// a game left in the background must not run on files that are being replaced
		Integer game = gameProcess();
		if (game != null) Process.killProcess(game);
		mark(mark);
		return null;
	}

	void mark(String text) throws IOException { write(marker(), text); }

	/** What an interrupted download or import left; the engine would take some of it for packages. */
	void removeParts() throws IOException {
		if (!dir().isDirectory()) return;
		try (Stream<Path> files = Files.walk(dir().toPath(), 3)) {
			files.filter(f -> f.getFileName().toString().matches("__(download\\d+|repacked|reduced)__.*|.*\\.part")).forEach(f -> f.toFile().delete());
		}
	}

	/** The official installer packs what does not belong into a package into this one. */
	void finishDownload() throws IOException {
		String root = dir().getCanonicalPath() + "/";
		File stuff = new File(dir(), "tdm_shared_stuff.zip");
		if (stuff.isFile()) try (ZipInputStream zip = new ZipInputStream(new FileInputStream(stuff))) {
			byte[] buffer = new byte[1 << 16];
			for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
				File out = new File(dir(), e.getName());
				if (e.isDirectory() || !wanted(e.getName()) || !out.getCanonicalPath().startsWith(root)) continue;
				out.getParentFile().mkdirs();
				File part = new File(out.getPath() + ".part");
				try (OutputStream os = new FileOutputStream(part)) { for (int n; (n = zip.read(buffer)) > 0; ) os.write(buffer, 0, n); }
				if (!part.renameTo(out)) throw new IOException(e.getName());
			}
		}
		accept();
		marker().delete();
	}

	// ------------------------------------------------------------ import

	private static final class Item {
		final String id, path;
		final long size;
		Item(String id, String path, long size) { this.id = id; this.path = path; this.size = size; }
	}

	/** Copies a game folder. */
	static final class Import extends Job {
		private final Uri tree;

		Import(GameData data, Uri tree) { super(data, "import"); this.tree = tree; }

		@Override String work() throws IOException { return data.copy(this); }
		@Override String status() { return data.context.getString(R.string.setup_copying, file); }
	}

	/** Returns a message for the user, or null when everything is in place. */
	private String copy(Import job) throws IOException {
		// keeps access to the folder even if the screen is closed meanwhile
		context.getContentResolver().takePersistableUriPermission(job.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
		List<Item> items = new ArrayList<>();
		scan(job.tree, DocumentsContract.getTreeDocumentId(job.tree), "", items);
		Map<String, Long> found = new HashMap<>();
		for (Item i : items) found.put(i.path, i.size);
		if (!found.containsKey("tdm_base01.pk4")) return context.getString(R.string.setup_wrong);
		String version = versionOf(job.tree, items);
		if (version != null && !version.equals(engineVersion()))
			return context.getString(version.compareTo(engineVersion()) > 0 ? R.string.setup_newer_version : R.string.setup_other_version, version, engineVersion());
		Map<String, Long> official = new HashMap<>();
		for (Item i : items)
			if (i.path.equals(MANIFEST)) try (InputStream in = open(job.tree, i)) { official.putAll(packages(in)); }
		for (Map.Entry<String, Long> e : official.entrySet()) {		// better now than after copying over files that work
			Long size = found.get(e.getKey());
			if (!e.getKey().startsWith("fms/") && (size == null || size > 0 && size < e.getValue())) return context.getString(R.string.setup_incomplete, e.getKey());
		}
		// what was played or downloaded on this device stays, whatever the PC has
		for (Iterator<Item> it = items.iterator(); it.hasNext(); ) {
			String path = it.next().path;
			boolean mission = !official.isEmpty() && path.startsWith("fms/") && !official.containsKey(path);
			if ((personal(path) || mission) && new File(dir(), path).exists()) it.remove();
		}

		dir().mkdirs();
		// files already copied by an interrupted import of the same version are kept
		boolean resume = engineVersion().equals(read(marker()));
		long missing = 0, largest = 0;		// a file is replaced only after its new copy is complete
		for (Item i : items) {
			job.total += i.size;
			long have = new File(dir(), i.path).length();
			if (resume && have == i.size) continue;
			missing += i.size - have;
			largest = Math.max(largest, i.size);
		}
		removeParts();
		String refused = begin(missing + largest, engineVersion());
		if (refused != null) return refused;
		if (!found.containsKey(MANIFEST)) new File(dir(), MANIFEST).delete();		// an older one would call these files incomplete

		byte[] buffer = new byte[1 << 20];
		for (Item i : items) {
			File out = new File(dir(), i.path);
			File part = new File(out.getPath() + ".part");
			if (resume && out.isFile() && out.length() == i.size) {
				job.done += i.size;
				continue;
			}
			job.file = i.path;
			out.getParentFile().mkdirs();
			try (InputStream in = open(job.tree, i); OutputStream os = new FileOutputStream(part)) {
				for (int n; (n = in.read(buffer)) > 0; job.done += n) os.write(buffer, 0, n);
			}
			out.delete();
			if (!part.renameTo(out)) throw new IOException(i.path);
		}
		// packages that the new version no longer has would override its files
		File[] old = dir().listFiles((d, name) -> name.startsWith("tdm_") && name.endsWith(".pk4") && !found.containsKey(name));
		if (old != null) for (File f : old) f.delete();

		String damaged = firstDamaged();
		if (damaged != null) return context.getString(R.string.setup_incomplete, damaged);
		accept();
		marker().delete();
		context.getContentResolver().releasePersistableUriPermission(job.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
		return null;
	}

	private InputStream open(Uri tree, Item i) throws IOException {
		InputStream in = context.getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, i.id));
		if (in == null) throw new IOException(i.path);
		return in;
	}

	private String versionOf(Uri tree, List<Item> items) throws IOException {
		for (Item i : items)
			if (i.path.equals(INSTALLED)) try (InputStream in = open(tree, i)) { return installed(in); }
		return null;
	}

	/** The version the official installer recorded, written like engineVersion(); null if unknown. */
	private static String installed(InputStream in) throws IOException {
		BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
		for (String s; (s = r.readLine()) != null; )
			if (s.matches("version=release\\d{3}[a-z]?")) return "TDM " + s.charAt(15) + "." + s.substring(16, 18);	// 2.09b has the engine of 2.09
		return null;
	}

	private static boolean personal(String path) {
		return path.contains("/savegames/") || path.equals("fms/missions.tdminfo") || path.equals("currentfm.txt");
	}

	/** The official installer leaves a list of all packages with their contents; use it to find missing or cut-off ones. */
	private String firstDamaged() throws IOException {
		File manifest = new File(dir(), MANIFEST);
		if (!manifest.isFile()) return null;
		try (InputStream in = new FileInputStream(manifest)) {
			for (Map.Entry<String, Long> e : packages(in).entrySet())
				if (!e.getKey().startsWith("fms/") && new File(dir(), e.getKey()).length() < e.getValue()) return e.getKey();	// missions may be removed
		}
		return null;
	}

	/** Packages of the official installation with the size each has at least; empty if the list has a different format. */
	private static Map<String, Long> packages(InputStream manifest) throws IOException {
		Map<String, Long> sizes = new HashMap<>();
		ZipInputStream zip = new ZipInputStream(manifest);
		for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
			if (!e.getName().equals("data.ini")) continue;
			BufferedReader r = new BufferedReader(new InputStreamReader(zip, StandardCharsets.UTF_8));
			String pack = null;
			for (String s; (s = r.readLine()) != null; ) {
				if (s.startsWith("[File ")) {
					int end = s.indexOf("||");
					pack = end > 0 ? s.substring(6, end) : null;
					if (pack != null && !pack.endsWith(".pk4")) pack = null;
				} else if (pack != null && s.startsWith("byterange=") && s.matches("byterange=\\d+-\\d+")) {
					sizes.merge(pack, Long.parseLong(s.substring(s.indexOf('-') + 1)), Math::max);
				}
			}
			break;
		}
		return sizes;
	}

	private static boolean wanted(String path) {
		String n = path.toLowerCase(Locale.ROOT);
		if (n.endsWith(".exe") || n.endsWith(".log") || n.endsWith(".cmd") || n.endsWith(".zip") || n.endsWith(".x64")) return false;
		// PC settings (resolution, quality) do not suit a phone
		return n.contains("/") || !n.endsWith(".cfg");
	}

	private void scan(Uri tree, String id, String prefix, List<Item> items) throws IOException {
		try (Cursor c = context.getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
				new String[] { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE },
				null, null, null)) {
			if (c == null) throw new IOException("cannot list " + (prefix.isEmpty() ? "the folder" : prefix));
			while (c.moveToNext()) {
				String name = c.getString(1);
				if (name == null || name.contains("/") || name.equals("..")) continue;
				if (Document.MIME_TYPE_DIR.equals(c.getString(2))) scan(tree, c.getString(0), prefix + name + "/", items);
				else if (wanted(prefix + name)) items.add(new Item(c.getString(0), prefix + name, c.getLong(3)));
			}
		}
	}
}
