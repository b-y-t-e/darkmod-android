package io.github.tdmandroid;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;
import java.text.NumberFormat;
import java.util.ArrayDeque;

/** The progress of a download or a copy, drawn like the ink and brass of the game's menus. */
final class ProgressView extends View {
	private static final int INK = 0xFF24160C, BRASS = 0xFFF0B24A, DARK_BRASS = 0xFF8A3F14;
	private static final long WINDOW = 15000;		// ms the speed is measured over
	private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Typeface bold, medium;
	private final float dp, sp;
	private final ArrayDeque<long[]> past = new ArrayDeque<>();
	private long done, total;
	private String size = "", rest = "";

	ProgressView(Context context) {
		super(context);
		bold = context.getResources().getFont(R.font.bold);
		medium = context.getResources().getFont(R.font.medium);
		dp = getResources().getDisplayMetrics().density;
		sp = Math.min(getResources().getDisplayMetrics().scaledDensity, dp * 1.4f);
		text.setFontFeatureSettings("'lnum'");
	}

	/** total 0: how much there is to do is not known yet. */
	void show(long done, long total, boolean moving) {
		long now = SystemClock.elapsedRealtime();
		if (!moving || total != this.total || done < this.done) past.clear();
		this.done = Math.min(done, total);
		this.total = total;
		NumberFormat whole = NumberFormat.getIntegerInstance(), tenth = NumberFormat.getNumberInstance();
		tenth.setMinimumFractionDigits(1);
		tenth.setMaximumFractionDigits(1);
		size = total == 0 ? "" : getContext().getString(R.string.progress_size, whole.format(done >> 20), whole.format(total >> 20));
		rest = "";
		if (moving) {
			past.add(new long[] { now, done });
			while (now - past.peek()[0] > WINDOW) past.remove();
			long ms = now - past.peek()[0];
			double speed = ms < 2500 ? 0 : (done - past.peek()[1]) * 1000.0 / ms;		// bytes per second
			if (speed > 20000) {
				rest = getContext().getString(R.string.progress_speed, tenth.format(speed / (1 << 20)));
				if (ms > 6000) {
					long seconds = (long) ((total - done) / speed), minutes = (seconds + 59) / 60;
					rest += ", " + (seconds < 60 ? getContext().getString(R.string.progress_seconds) : minutes < 60 ? getContext().getString(R.string.progress_minutes, minutes)
						: getContext().getString(R.string.progress_hours, minutes / 60, minutes % 60));
				}
			}
		}
		setContentDescription(total == 0 ? "" : done * 100 / total + "%, " + size + (rest.isEmpty() ? "" : ", " + rest));
		invalidate();
	}

	@Override
	protected void onMeasure(int width, int height) { setMeasuredDimension(MeasureSpec.getSize(width), (int) (26 * dp + 26 * sp)); }

	@Override
	protected void onDraw(Canvas c) {
		float w = getWidth(), h = 24 * dp, gap = 3.5f * dp, part = total == 0 ? 0 : (float) done / total;
		paint.setShader(null);
		paint.setStyle(Paint.Style.FILL);
		paint.setColor(INK);
		c.drawRoundRect(0, 0, w, h, 5 * dp, 5 * dp, paint);
		float left = gap, right = w - gap, end = left + (right - left) * part;
		if (part > 0) {
			paint.setShader(new LinearGradient(0, gap, 0, h - gap, BRASS, DARK_BRASS, Shader.TileMode.CLAMP));
			c.save();
			c.clipRect(left, 0, end, h);
			c.drawRoundRect(left, gap, right, h - gap, 2.5f * dp, 2.5f * dp, paint);
			c.restore();
			paint.setShader(null);
		} else if (total == 0) {		// a glow going to and fro while the servers are asked
			float at = (float) (0.5 - 0.5 * Math.cos(SystemClock.uptimeMillis() / 700.0)) * 0.8f, from = left + (right - left) * at;
			paint.setShader(new LinearGradient(from, 0, from + (right - left) * 0.2f, 0, new int[] { 0x00F0B24A, 0xC0F0B24A, 0x00F0B24A }, null, Shader.TileMode.CLAMP));
			c.drawRect(from, gap, from + (right - left) * 0.2f, h - gap, paint);
			paint.setShader(null);
			postInvalidateOnAnimation();
		}
		paint.setColor(0x40F0B24A);
		for (int i = 1; i < 10; i++) c.drawRect(left + (right - left) * i / 10 - 0.5f * dp, h - gap - 4 * dp, left + (right - left) * i / 10 + 0.5f * dp, h - gap, paint);
		if (total > 0) {
			String percent = done * 100 / total + "%";
			text.setTypeface(bold);
			text.setTextSize(15 * dp);
			text.setTextAlign(Paint.Align.CENTER);
			text.setColor(0xFFFFF3D6);
			text.setShadowLayer(3 * dp, 0, 0, 0xFF000000);
			c.drawText(percent, w / 2, h / 2 + 5.3f * dp, text);
			text.clearShadowLayer();
		}
		text.setTypeface(medium);
		text.setTextSize(15 * sp);
		text.setColor(INK);
		text.setTextAlign(Paint.Align.LEFT);
		c.drawText(size, 0, h + 19 * sp, text);
		text.setTextAlign(Paint.Align.RIGHT);
		c.drawText(rest, w, h + 19 * sp, text);
	}
}
