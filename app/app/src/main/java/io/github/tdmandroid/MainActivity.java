package io.github.tdmandroid;

import android.content.Intent;
import android.hardware.input.InputManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class MainActivity extends Language.Screen implements SurfaceHolder.Callback {
	private static final long ENGINE_STACK = 64L << 20;	// desktop builds rely on a large main-thread stack
	private static boolean engineStarted;
	private boolean backTaken, menuKey;
	private final java.util.Set<Integer> sent = new java.util.HashSet<>();		// keys pressed in the engine

	private GameData data;
	private PadState pad;
	private final Handler handler = new Handler(Looper.getMainLooper());
	private final Handler surfaceHandler = new Handler(Looper.getMainLooper());
	private TouchOverlay overlay;
	private Surface surface;
	private AudioFocusRequest audioFocus;

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		data = new GameData(this);
		if (engineStarted || data.ready()) {
			Language.first(this, new File(data.dir(), "Darkmod.cfg"));
			speak();
			showGame();
			pad = new PadState(overlay.pad);
			getSystemService(InputManager.class).registerInputDeviceListener(pad, null);
		} else {
			startActivity(new Intent(this, SetupActivity.class));
			finish();
		}
	}

	@Override
	protected void onDestroy() {
		if (pad != null) getSystemService(InputManager.class).unregisterInputDeviceListener(pad);
		super.onDestroy();
	}

	@Override
	public void onWindowFocusChanged(boolean focused) {
		super.onWindowFocusChanged(focused);
		if (focused) {
			hideSystemBars();
			if (engineStarted) takeAudioFocus();
		} else if (overlay != null) {
			pad.release();
			overlay.pause();
		}
	}

	/** Other apps stop their music while the game plays; the game is silent and paused during a call. */
	void takeAudioFocus() {
		if (audioFocus == null)
			audioFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
				.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
				.setAcceptsDelayedFocusGain(true)
				.setOnAudioFocusChangeListener(change -> {
					if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) return;
					Native.setAudioFocus(change > 0);
					if (change < 0) overlay.pause();
				}, handler)
				.build();
		Native.setAudioFocus(getSystemService(AudioManager.class).requestAudioFocus(audioFocus) != AudioManager.AUDIOFOCUS_REQUEST_DELAYED);
	}

	@Override
	protected void onStart() {
		super.onStart();
		if (overlay != null) overlay.controls.updater.check();
	}

	@Override
	protected void onStop() {
		if (audioFocus != null) getSystemService(AudioManager.class).abandonAudioFocusRequest(audioFocus);
		super.onStop();
	}

	@SuppressWarnings("deprecation")
	void hideSystemBars() {
		if (android.os.Build.VERSION.SDK_INT >= 30) {
			WindowInsetsController c = getWindow().getInsetsController();
			if (c == null) return;
			c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
			c.hide(WindowInsets.Type.systemBars());
		} else {
			View decor = getWindow().getDecorView();
			decor.setSystemUiVisibility(0);		// the same value again would be ignored
			decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
				| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
				| View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
		}
	}

	// ------------------------------------------------------------ game

	private void showGame() {
		SurfaceView view = new SurfaceView(this);
		view.getHolder().addCallback(this);
		FrameLayout frame = new FrameLayout(this);
		frame.addView(view);
		overlay = new TouchOverlay(this);
		frame.addView(overlay);
		frame.addView(overlay.controls.menu);
		frame.addView(overlay.controls.menu.ways);
		// lift the picture above the soft keyboard, but keep the middle in view: the save name
		// is typed at 3/4 of the height, the console at half; TouchOverlay does it on older versions
		if (android.os.Build.VERSION.SDK_INT >= 30)
			frame.setOnApplyWindowInsetsListener((v, insets) -> {
				int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
				v.setTranslationY(overlay.controls.menu.shown() ? 0 : -Math.max(0, keyboard - v.getHeight() * 0.2f));
				return insets;
			});
		setContentView(frame);
		overlay.requestFocus();
		hideSystemBars();
	}

	void focusGame() { overlay.requestFocus(); }

	@Override public void surfaceCreated(SurfaceHolder holder) {}

	@Override
	public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
		surface = holder.getSurface();
		surfaceHandler.removeCallbacksAndMessages(null);
		if (width >= height) useSurface();
		else surfaceHandler.postDelayed(this::useSurface, 700);	// probably still rotating to landscape; if not, take it as it is
	}

	private void useSurface() {
		Native.setSurface(surface);
		if (engineStarted) return;
		engineStarted = true;
		takeAudioFocus();
		writeDefaults();
		Thread engine = new Thread(null, () -> {
			Native.run(getApplicationContext(), data.dir().getPath(), launchArgs());
			Process.killProcess(Process.myPid());
		}, "engine", ENGINE_STACK);
		engine.start();
	}

	@Override
	public void surfaceDestroyed(SurfaceHolder holder) {
		surfaceHandler.removeCallbacksAndMessages(null);
		Native.setSurface(null);
	}

	/** Extra engine arguments for one start, for tests. A file and not an intent, which any app could send. */
	private String[] launchArgs() {
		String dir = data.dir().getPath(), extra = "";
		File file = new File(dir, "launch_args.txt");
		if (file.isFile()) {
			try { extra = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8); }
			catch (IOException e) { android.util.Log.w("tdm", "cannot read launch_args.txt", e); }
			file.delete();
		}
		return ("+set fs_basepath " + dir + " +set fs_savepath " + dir + " +set r_fullscreen 2 +set sys_lang " + Language.saved(this) + " " + extra).trim().split("\\s+");
	}

	/** Starting quality for phones; written once, later changes in the game's menu are kept. */
	private void writeDefaults() {
		File cfg = new File(data.dir(), "Darkmod.cfg");
		if (cfg.exists()) return;
		String text = String.join("\n",
			"seta r_fboResolution \"0.6\"",
			"seta r_multiSamples \"0\"",
			"seta r_ssao \"0\"",
			"seta r_bloom \"0\"",
			"seta r_softShadowsQuality \"0\"",
			"seta image_anisotropy \"2\"",
			"seta image_downSize \"1\"",
			"seta image_downSizeLimit \"512\"",
			"seta image_downSizeBump \"1\"",
			"seta image_downSizeBumpLimit \"512\"", "");
		try (FileOutputStream out = new FileOutputStream(cfg)) {
			out.write(text.getBytes(StandardCharsets.US_ASCII));
		} catch (IOException e) {
			android.util.Log.w("tdm", "cannot write default settings", e);
		}
	}

	// ------------------------------------------------------------ keyboard and gamepad

	@Override
	public boolean dispatchKeyEvent(KeyEvent e) {
		if (!engineStarted) return super.dispatchKeyEvent(e);
		boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
		if (e.getAction() == KeyEvent.ACTION_MULTIPLE) return super.dispatchKeyEvent(e);
		if ((e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK)) && pad.key(e.getKeyCode() == KeyEvent.KEYCODE_BACK ? KeyEvent.KEYCODE_BUTTON_SELECT : e.getKeyCode(), down)) return true;		// some controllers call their Back button so
		if (!down && sent.remove(e.getKeyCode())) {		// the engine got it pressed, so also released, whatever is shown now
			Native.key(Keys.glfw(e.getKeyCode()), false);
			return true;
		}
		if (overlay.controls.menu.shown() || menuKey && !down) {		// what it got pressed, it also gets released
			menuKey = down;
			return overlay.controls.menu.key(e) || super.dispatchKeyEvent(e);
		}
		if (e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
			boolean card = overlay.controls.guide || overlay.controls.game.is(Game.PAUSED);		// the app's own; otherwise Esc of a real keyboard is the game's
			if (down && e.getRepeatCount() == 0) backTaken = (card || e.getKeyCode() == KeyEvent.KEYCODE_BACK) && overlay.controls.back();
			if (backTaken) return true;
		}
		int key = Keys.glfw(e.getKeyCode()), ch = e.getUnicodeChar();
		if (key == 0 && ch < 32) return super.dispatchKeyEvent(e);
		if (key != 0 && (e.getRepeatCount() == 0 || key == Keys.BACKSPACE)) {
			Native.key(key, down);
			if (down) sent.add(e.getKeyCode());
		}
		if (down) Native.type(ch);
		return true;
	}

	@Override
	public boolean dispatchGenericMotionEvent(MotionEvent e) {
		if (!engineStarted || !e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(e);
		if (e.getActionMasked() == MotionEvent.ACTION_MOVE) pad.motion(e);
		else if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) pad.release();
		return true;
	}
}
