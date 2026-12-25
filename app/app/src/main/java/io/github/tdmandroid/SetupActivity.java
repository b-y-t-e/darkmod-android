package io.github.tdmandroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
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
	private static final int INK = 0xFF24160C;
	private float dp;
	private TextView title, text, open;
	private ProgressView progress;
	private Button download, pick, start, update;
	private Updater updater;

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		data = new GameData(this);
		dp = getResources().getDisplayMetrics().density;
		Typeface medium = getResources().getFont(R.font.medium);
		ImageView logo = new ImageView(this);
		logo.setImageResource(R.drawable.setup_title);
		logo.setContentDescription("The Dark Mod");
		title = new TextView(this);
		title.setText(R.string.setup_title);
		title.setTypeface(getResources().getFont(R.font.bold));
		title.setTextSize(20);
		title.setTextColor(INK);
		title.setGravity(Gravity.CENTER);
		text = new TextView(this);
		text.setTypeface(medium);
		text.setTextSize(16);
		text.setTextColor(INK);
		text.setGravity(Gravity.CENTER);
		text.setPadding(0, px(6), 0, px(10));
		progress = new ProgressView(this);
		open = new TextView(this);
		open.setTypeface(medium);
		open.setTextSize(14);
		open.setTextColor(0xC024160C);
		open.setGravity(Gravity.CENTER);
		open.setText(R.string.progress_open);
		open.setPadding(0, 0, 0, px(8));
		download = button(R.string.setup_download, v -> download());
		pick = button(R.string.setup_pick, v -> {
			Intent choose = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
			choose.putExtra("android.content.extra.SHOW_ADVANCED", true);	// Android 8 and 9 otherwise hide the phone's own storage
			try { startActivityForResult(choose, PICK_FOLDER); }
			catch (ActivityNotFoundException e) { text.setText(R.string.setup_no_picker); }
		});
		start = button(R.string.setup_start, v -> play());
		updater = new Updater(this, this);
		update = button(R.string.update_now, v -> updater.offer());
		LinearLayout row = new LinearLayout(this);
		row.setGravity(Gravity.CENTER);
		for (Button b : new Button[] { start, download, pick }) row.addView(b, margins());

		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		box.setGravity(Gravity.CENTER);
		box.addView(logo, new LinearLayout.LayoutParams(px(290), px(50)));
		for (View v : new View[] { title, text, progress, open, row }) box.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
		LinearLayout.LayoutParams middle = margins();
		middle.gravity = Gravity.CENTER;
		box.addView(update, middle);
		ScrollView page = new ScrollView(this);		// a large system font may not fit a phone held sideways
		page.setFillViewport(true);
		page.addView(box);

		FrameLayout sheet = new FrameLayout(this);
		sheet.setBackgroundResource(R.drawable.setup_parchment);
		sheet.setPadding(px(30), px(22), px(30), px(20));		// inside the torn edges
		sheet.addView(page);
		ImageView back = new ImageView(this), thief = new ImageView(this);
		back.setImageResource(R.drawable.setup_back);
		back.setScaleType(ImageView.ScaleType.CENTER_CROP);
		thief.setImageResource(R.drawable.setup_thief);
		thief.setScaleType(ImageView.ScaleType.FIT_END);
		FrameLayout all = new FrameLayout(this) {
			@Override
			protected void onLayout(boolean changed, int l, int t, int r, int b) {
				int w = r - l, h = b - t, tall = Math.min(h, px(480)), wide = Math.min(w, px(660)), figure = tall * 360 / 690;
				boolean room = w - wide >= figure * 0.45f || w > h * 1.5f;
				if (room) wide = Math.min(wide, w - figure * 4 / 5 - 2 * px(16));
				int all = room ? wide + figure * 4 / 5 : wide, left = (w - all) / 2 + all - wide;
				fit(back, 0, 0, w, h);
				thief.setVisibility(room ? VISIBLE : GONE);
				fit(thief, left - figure * 9 / 10, h - (h - tall) / 2 - tall, figure, tall);
				fit(sheet, left, (h - tall) / 2 + px(8), wide, tall - 2 * px(8));
			}
			private void fit(View v, int x, int y, int w, int h) {
				v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
				v.layout(x, y, x + w, y + h);
			}
		};
		all.addView(back);
		all.addView(thief);
		all.addView(sheet);
		setContentView(all);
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

	private int px(int units) { return Math.round(units * dp); }

	private LinearLayout.LayoutParams margins() {
		LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		p.setMargins(px(5), px(4), px(5), px(4));
		return p;
	}

	/** Dark leather with a brass edge; brighter under a finger or when chosen with a gamepad. */
	private Drawable leather() {
		StateListDrawable all = new StateListDrawable();
		int[][] states = { { -android.R.attr.state_enabled }, { android.R.attr.state_pressed }, { android.R.attr.state_focused }, {} };
		int[] fills = { 0x553A2114, 0xFF7A3416, 0xFF5C2A14, 0xFF3A1A0E }, edges = { 0x558A5A28, 0xFFFFD98A, 0xFFFFD98A, 0xFFB9802F };
		for (int i = 0; i < states.length; i++) {
			GradientDrawable d = new GradientDrawable();
			d.setColor(fills[i]);
			d.setCornerRadius(px(6));
			d.setStroke(px(states[i].length == 0 || i == 0 ? 1 : 2), edges[i]);
			all.addState(states[i], d);
		}
		return all;
	}

	private Button button(int label, View.OnClickListener action) {
		Button b = new Button(this);
		b.setText(label);
		b.setAllCaps(false);
		b.setTypeface(getResources().getFont(R.font.bold));
		b.setTextSize(17);
		b.setTextColor(0xFFF6E3B4);
		b.setBackground(leather());
		b.setStateListAnimator(null);
		b.setMinHeight(px(48));
		b.setMinimumHeight(px(48));
		b.setPadding(px(18), px(6), px(18), px(6));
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
		updateChanged();
		start.setVisibility(!busy && data.ready() ? View.VISIBLE : View.GONE);
		pick.setVisibility(busy ? View.GONE : View.VISIBLE);
		title.setVisibility(busy ? View.GONE : View.VISIBLE);
		progress.setVisibility(busy ? View.VISIBLE : View.GONE);
		open.setVisibility(busy ? View.VISIBLE : View.GONE);
		if (busy) {
			text.setText(job.status());
			progress.show(job.done, job.total, job.moving());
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
