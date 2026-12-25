package io.github.tdmandroid;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** A bar with a knob for a setting of the phone menu. */
final class SliderView extends View {
	interface Moved { void to(float part); }

	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final float u;
	private final Moved moved;
	private float part;

	SliderView(Context context, float unit, float part, Moved moved) {
		super(context);
		u = unit;
		this.part = part;
		this.moved = moved;
		line.setStyle(Paint.Style.STROKE);
	}

	void show(float part) {
		this.part = part;
		invalidate();
	}

	@Override
	protected void onDraw(Canvas c) {
		float left = 15 * u, right = getWidth() - 15 * u, y = getHeight() / 2f, x = left + part * (right - left), r = 7 * u;
		fill.setShader(null);
		fill.setColor(0xFF000000);
		c.drawRoundRect(left - r, y - r, right + r, y + r, r, r, fill);
		fill.setShader(new LinearGradient(0, y - r, 0, y + r, 0xFFF0B24A, 0xFF8A3F14, Shader.TileMode.CLAMP));
		c.drawRoundRect(left - r, y - r, x, y + r, r, r, fill);
		line.setStrokeWidth(u);
		line.setColor(0xFFB9802F);
		c.drawRoundRect(left - r, y - r, right + r, y + r, r, r, line);
		fill.setShader(null);
		fill.setColor(0xFFF6E3B4);
		c.drawCircle(x, y, 13.5f * u, fill);
		line.setStrokeWidth(2 * u);
		line.setColor(0xFF3A1A0E);
		c.drawCircle(x, y, 13.5f * u, line);
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		int what = e.getActionMasked();
		if (what == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
		if (what != MotionEvent.ACTION_DOWN && what != MotionEvent.ACTION_MOVE && what != MotionEvent.ACTION_UP) return true;
		show(Math.max(0, Math.min(1, (e.getX() - 15 * u) / (getWidth() - 30 * u))));
		moved.to(part);
		return true;
	}
}
