package io.github.tdmandroid;

import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

/** Turns the different ways controllers report sticks, triggers and D-pads into one GLFW-like gamepad. */
final class PadState implements InputManager.InputDeviceListener {
	private static final int LEFT_TRIGGER = 4, RIGHT_TRIGGER = 5;
	private static final int[] HAT = { Keys.PAD_UP, Keys.PAD_RIGHT, Keys.PAD_DOWN, Keys.PAD_LEFT };
	private final PadControls out;
	private final boolean[] hat = new boolean[4];
	private final boolean[] triggerKey = new boolean[2];
	private final float[] triggerAxis = new float[2];
	private final boolean[] triggerSeen = new boolean[2];
	private boolean used;
	private int device = -1;		// the one whose sticks were moved last

	PadState(PadControls out) { this.out = out; }

	/** Returns false for keys that are not part of a gamepad. */
	boolean key(int code, boolean down) {
		if (code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2) {
			int i = code == KeyEvent.KEYCODE_BUTTON_L2 ? 0 : 1;
			used = true;
			triggerKey[i] = down;
			sendTrigger(i);
			return true;
		}
		int button = Keys.padButton(code);
		if (button < 0) return false;
		used = true;
		out.button(button, down);
		return true;
	}

	void motion(MotionEvent e) {
		if (e.getDeviceId() != device) {		// a second controller that only lies there must not stop the first one's sticks
			if (device >= 0 && !moved(e)) return;
			release();
			device = e.getDeviceId();
		}
		used = true;
		out.axis(0, e.getAxisValue(MotionEvent.AXIS_X));
		out.axis(1, e.getAxisValue(MotionEvent.AXIS_Y));
		float z = e.getAxisValue(MotionEvent.AXIS_Z), rz = e.getAxisValue(MotionEvent.AXIS_RZ);
		if (rawXbox(e.getDevice())) {
			out.axis(2, e.getAxisValue(MotionEvent.AXIS_RX));
			out.axis(3, e.getAxisValue(MotionEvent.AXIS_RY));
			if (z != 0) triggerSeen[0] = true;		// 0 is half way here, and also what an untouched trigger reports
			if (rz != 0) triggerSeen[1] = true;
			triggerAxis[0] = triggerSeen[0] ? (z + 1) / 2 : 0;
			triggerAxis[1] = triggerSeen[1] ? (rz + 1) / 2 : 0;
		} else {
			out.axis(2, z);
			out.axis(3, rz);
			triggerAxis[0] = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
			triggerAxis[1] = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
		}
		sendTrigger(0);
		sendTrigger(1);
		float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
		setHat(y < -0.5f, x > 0.5f, y > 0.5f, x < -0.5f);
	}

	private static boolean moved(MotionEvent e) {
		for (int axis : new int[] { MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y }) if (Math.abs(e.getAxisValue(axis)) > 0.4f) return true;
		return false;
	}

	/** An Xbox-like controller Android has no layout for: the right stick is RX/RY, the triggers are Z/RZ resting at -1. */
	private static boolean rawXbox(InputDevice d) {
		return d != null && d.getMotionRange(MotionEvent.AXIS_RX) != null && d.getMotionRange(MotionEvent.AXIS_RY) != null
			&& d.getMotionRange(MotionEvent.AXIS_LTRIGGER) == null && d.getMotionRange(MotionEvent.AXIS_BRAKE) == null;
	}

	/** Nothing is held any more: the window lost focus or the controller is gone. */
	void release() {
		if (!used) return;		// otherwise the engine would think there is a controller
		out.releaseAll();		// first, so that letting go of a trigger does not shoot
		for (int a = 0; a < 6; a++) out.axis(a, 0);
		triggerKey[0] = triggerKey[1] = false;
		triggerAxis[0] = triggerAxis[1] = 0;
		setHat(false, false, false, false);
	}

	private void sendTrigger(int i) { out.axis(i == 0 ? LEFT_TRIGGER : RIGHT_TRIGGER, triggerKey[i] ? 1 : triggerAxis[i]); }

	private void setHat(boolean... now) {
		for (int i = 0; i < 4; i++)		// only changes: some controllers send the D-pad as keys instead
			if (hat[i] != now[i]) out.button(HAT[i], hat[i] = now[i]);
	}

	@Override public void onInputDeviceAdded(int id) {}
	@Override public void onInputDeviceChanged(int id) {}
	@Override
	public void onInputDeviceRemoved(int id) {
		if (id != device && device >= 0) return;
		release();
		device = -1;
		if (used) out.lost();
		used = false;
	}
}
