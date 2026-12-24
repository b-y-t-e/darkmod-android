package io.github.tdmandroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import java.io.File;
import java.io.IOException;

/** Offers a newer version of the app, downloads it and hands it to Android, which asks the player and installs it. */
final class Updater {
	/** Where the news are shown. */
	interface Screen {
		/** Something to show is different. */
		void updateChanged();
		/** Would the player lose what is not saved? */
		boolean missionRunning();
		/** Are the news in sight, so that the installer may open without another tap? */
		boolean updateInSight();
	}

	private static final String STORE = "com.android.vending", PART = "part";
	private static final long CHECK_AFTER = 3600_000, FORGOTTEN = 600_000;

	private final Activity activity;
	private final Screen screen;
	private final Handler main = new Handler(Looper.getMainLooper());
	private Release newer;			// null when this version is the newest known
	private long checked;
	private boolean ready;			// downloaded
	private String problem;			// why the last download failed
	int percent = -1;				// of the download, -1 when there is none

	Updater(Activity activity, Screen screen) {
		this.activity = activity;
		this.screen = screen;
	}

	/** Always complete and checked: a download gets this name when it is finished. The first screen has a process of its own and may download too. */
	static File file(Context context) { return new File(context.getCacheDir(), "update.apk"); }

	boolean available() { return newer != null; }
	String title() { return activity.getString(R.string.update_new, newer.name); }
	String hint(boolean touch) {
		if (percent >= 0) return activity.getString(R.string.update_loading, percent);
		return problem != null ? problem : activity.getString(ready ? R.string.update_ready : touch ? R.string.update_tap : R.string.update_now);
	}

	/** Quietly: without a network there is simply nothing to tell. */
	void check() {
		long now = SystemClock.elapsedRealtime();
		if (percent >= 0 || checked != 0 && now - checked < CHECK_AFTER || fromStore()) return;
		checked = now;
		new Thread(() -> {
			File[] cut = activity.getCacheDir().listFiles((dir, name) -> name.startsWith(PART));		// the app was closed during a download
			if (cut != null) for (File f : cut) if (System.currentTimeMillis() - f.lastModified() > FORGOTTEN) f.delete();
			try {
				Release latest = Release.newest();
				main.post(() -> {
					if (percent >= 0) return;
					learn(latest);
					if (newer == null) file(activity).delete();		// it has been installed
					screen.updateChanged();
				});
			} catch (IOException e) {
				Log.i("tdm", "no news about updates: " + e);
				main.post(() -> checked = 0);
			}
		}, "update check").start();
	}

	private void learn(Release latest) {
		if (newer == null || newer.code != latest.code) {
			ready = false;
			problem = null;
		}
		newer = latest.code > installed() ? latest : null;
	}

	/** The player wants it: the next step. */
	void offer() {
		if (newer == null || percent >= 0) return;
		String text;
		if (!ready) {
			text = activity.getString(R.string.update_text, Math.round(newer.size / 1e6));
			if (!newer.engine.equals(activity.getString(R.string.engine_version))) text += "\n\n" + activity.getString(R.string.update_files, newer.engine);
		} else if (screen.missionRunning()) text = activity.getString(R.string.update_save);
		else {
			install();
			return;
		}
		new AlertDialog.Builder(activity)
			.setTitle(title())
			.setMessage(text)
			.setPositiveButton(R.string.update_now, (d, w) -> { if (ready) install(); else download(); })
			.setNegativeButton(R.string.update_later, null)
			.show();
	}

	private void download() {
		if (newer == null || percent >= 0) return;
		Release wanted = newer;
		File to = file(activity);
		long missing = to.length() == wanted.size ? 0 : 2 * wanted.size - activity.getCacheDir().getUsableSpace();		// Android makes a copy of its own
		if (missing > 0) {
			show(-1, activity.getString(R.string.update_space, missing / 1_000_000 + 1));
			return;
		}
		show(0, null);
		new Thread(() -> {
			File part = null;
			try {
				Release latest = Release.newest();		// the page keeps only the newest APK
				boolean same = latest.code == wanted.code;		// otherwise the player has not agreed to it yet
				if (same && !latest.is(to)) {
					part = File.createTempFile(PART, ".apk", activity.getCacheDir());
					latest.download(part, p -> main.post(() -> show(p, null)));
					verify(part, latest);
					if (!part.renameTo(to)) throw new IOException("cannot rename " + part);
				}
				main.post(() -> {
					learn(latest);
					ready = same;
					show(-1, null);
					if (screen.updateInSight() && activity.getWindow().getDecorView().getWindowVisibility() == View.VISIBLE) offer();		// Android ignores an app that is not on the screen
				});
			} catch (IOException e) {
				Log.w("tdm", "cannot download the update", e);
				main.post(() -> show(-1, activity.getString(R.string.update_failed)));
			} finally { if (part != null) part.delete(); }
		}, "update").start();
	}

	private void show(int percent, String problem) {
		this.percent = percent;
		this.problem = problem;
		screen.updateChanged();
	}

	/** Android refuses this app signed with another key, but it would install another app. */
	@SuppressWarnings("deprecation")
	private void verify(File apk, Release release) throws IOException {
		PackageInfo p = activity.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
		if (p == null || !activity.getPackageName().equals(p.packageName) || p.versionCode != release.code) throw new IOException("the downloaded file is not version " + release.name + " of this app");
	}

	/** Android asks the player, also about the right to install apps when it is the first time. */
	private void install() {
		if (file(activity).length() != newer.size) {		// Android empties the cache when it needs space
			ready = false;
			download();
			return;
		}
		Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://" + activity.getPackageName() + ".update/update.apk"), UpdateProvider.TYPE)
			.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
		try { activity.startActivity(i); }
		catch (ActivityNotFoundException e) { show(-1, activity.getString(R.string.update_failed)); }
	}

	// ------------------------------------------------------------ this copy of the app

	@SuppressWarnings("deprecation")
	private int installed() {
		try { return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionCode; }
		catch (PackageManager.NameNotFoundException e) { return Integer.MAX_VALUE; }
	}

	/** Google Play updates what it installed, and does not let apps do it themselves. */
	@SuppressWarnings("deprecation")
	private boolean fromStore() {
		PackageManager pm = activity.getPackageManager();
		String me = activity.getPackageName();
		try { return STORE.equals(Build.VERSION.SDK_INT >= 30 ? pm.getInstallSourceInfo(me).getInstallingPackageName() : pm.getInstallerPackageName(me)); }
		catch (PackageManager.NameNotFoundException e) { return false; }
	}
}
