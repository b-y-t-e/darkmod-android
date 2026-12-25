package io.github.tdmandroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Downloads or imports the game files, and shows why the engine stopped if it did. Opened by MainActivity when
 * files are needed and by the "import" shortcut of the app icon. Lives in its own process, because
 * the engine's process ends whenever the game does.
 */
public class SetupActivity extends Activity implements Updater.Screen {
	static final String ERROR = "error";
	private static final int PICK_FOLDER = 1;
	private static GameData.Job job;

	private GameData data;
	private TextView title, text;
	private Button download, pick, start, update;
	private Updater updater;

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		data = new GameData(this);
		int pad = (int) (24 * getResources().getDisplayMetrics().density);
		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		box.setGravity(Gravity.CENTER);
		box.setPadding(pad, pad, pad, pad);
		title = new TextView(this);
		title.setText(R.string.setup_title);
		title.setTextSize(24);
		title.setGravity(Gravity.CENTER);
		text = new TextView(this);
		text.setTextSize(16);
		text.setGravity(Gravity.CENTER);
		text.setPadding(0, pad / 2, 0, pad);
		download = button(R.string.setup_download, v -> download());
		pick = button(R.string.setup_pick, v -> {
			Intent choose = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
			choose.putExtra("android.content.extra.SHOW_ADVANCED", true);	// Android 8 and 9 otherwise hide the phone's own storage
			try { startActivityForResult(choose, PICK_FOLDER); }
			catch (ActivityNotFoundException e) { text.setText(R.string.setup_no_picker); }
		});
		start = button(R.string.setup_start, v -> play());
		LinearLayout row = new LinearLayout(this);
		row.setGravity(Gravity.CENTER);
		row.addView(download);
		row.addView(pick);
		box.addView(title);
		box.addView(text);
		box.addView(start, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
		box.addView(row);
		updater = new Updater(this, this);
		update = button(R.string.update_now, v -> updater.offer());
		box.addView(update, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
		ScrollView page = new ScrollView(this);		// a large system font may not fit a phone held sideways
		page.setFillViewport(true);
		page.addView(box);
		setContentView(page);
		show();
	}

	@Override
	protected void onStart() {
		super.onStart();
		updater.check();
	}

	@Override
	public void updateChanged() {
		update.setVisibility(updateInSight() ? View.VISIBLE : View.GONE);
		if (updater.available()) update.setText(updater.title() + "\n" + updater.hint(true));
	}
	/** Not during a download or an import, which an update would cut off. */
	@Override public boolean updateInSight() { return updater.available() && (job == null || !job.isAlive()); }
	/** This process cannot see what the game is doing, only that it was left in the background. */
	@Override public boolean missionRunning() { return data.ready() && data.gameProcess() != null; }

	@Override
	protected void onNewIntent(Intent intent) {
		super.onNewIntent(intent);
		setIntent(intent);
		if (job == null) show();
	}

	private void show() {
		title.setText(data.ready() ? R.string.shortcut_import : R.string.setup_title);
		String error = getIntent().getStringExtra(ERROR), old = data.importedFor();
		if (error != null) {
			title.setText(R.string.setup_stopped);
			text.setText(error.trim());
		}
		else if (data.present() && old != null && !old.equals(data.engineVersion())) text.setText(getString(R.string.setup_version, old, data.engineVersion()));
		else if (data.interrupted()) text.setText(R.string.setup_interrupted);
		else if (data.ready()) text.setText(getString(R.string.setup_again, data.engineVersion()));
		else text.setText(getString(R.string.setup_text, data.engineVersion(), data.dir()));
		refresh();
	}

	private Button button(int label, View.OnClickListener action) {
		Button b = new Button(this);
		b.setText(label);
		b.setOnClickListener(action);
		return b;
	}

	/** Follows a running download or import, also one started before this screen was reopened. */
	private void refresh() {
		if (isDestroyed()) return;		// the result belongs to the screen that is still there
		boolean busy = job != null && job.isAlive();
		boolean downloading = busy && job instanceof GameDownload;
		download.setText(downloading ? R.string.setup_stop : data.ready() ? R.string.setup_repair : R.string.setup_download);
		download.setEnabled(!busy || downloading && !job.stopped);
		pick.setEnabled(!busy);
		updateChanged();
		start.setVisibility(!busy && data.ready() ? View.VISIBLE : View.GONE);
		if (busy) {
			text.setText(job.status());
			text.postDelayed(this::refresh, 300);
		} else if (job != null) {
			String error = job.error;
			boolean stopped = job.stopped, repair = job instanceof GameDownload && ((GameDownload) job).repair;
			job = null;
			show();
			if (error != null) text.setText(error);
			else if (stopped) return;
			else if (repair) text.setText(R.string.download_fine);
			else if (!isFinishing()) play();
		}
	}

	private void download() {
		if (job != null) job.stopped = true;
		else {
			boolean repair = data.ready();
			Boolean metered = GameDownload.metered(this);
			String ask = repair ? null : getString(R.string.download_ask);		// a check downloads only what is damaged
			if (metered == null) ask = getString(R.string.download_offline);
			else if (metered) ask = (repair ? "" : ask + "\n\n") + getString(R.string.download_metered);
			int title = repair ? R.string.setup_repair : R.string.setup_download;
			if (ask == null) begin(new GameDownload(data, this));
			else new AlertDialog.Builder(this).setTitle(title).setMessage(ask)
				.setPositiveButton(title, (d, w) -> { if (job == null) begin(new GameDownload(data, this)); })
				.setNegativeButton(android.R.string.cancel, null).show();
		}
		refresh();
	}

	private void begin(GameData.Job next) {
		getIntent().removeExtra(ERROR);
		job = next;
		job.start();
		refresh();
	}

	private void play() {
		startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
		finish();
	}

	@Override
	protected void onActivityResult(int request, int result, Intent intent) {
		super.onActivityResult(request, result, intent);
		if (request != PICK_FOLDER || result != RESULT_OK || intent == null || intent.getData() == null || job != null) return;
		begin(new GameData.Import(data, intent.getData()));
	}
}
