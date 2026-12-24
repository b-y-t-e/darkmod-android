package io.github.tdmandroid;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.IntConsumer;
import org.json.JSONException;
import org.json.JSONObject;

/** A version of this app on its page, as version.json there describes it. tools/deploy.py writes that file. */
final class Release {
	private static final String PAGE = "https://greysource.eu/darkmod-android/";

	final int code;
	final long size;
	final String name, engine;
	private final String file, sha256;

	private Release(JSONObject note) throws JSONException {
		code = note.getInt("code");
		size = note.getLong("size");
		name = note.getString("name");
		engine = note.getString("engine");
		file = note.getString("file");
		sha256 = note.getString("sha256");
		if (size <= 0) throw new JSONException("size " + size);
	}

	static Release newest() throws IOException {
		ByteArrayOutputStream note = new ByteArrayOutputStream();
		read("version.json", 1 << 16, note, done -> {});
		try { return new Release(new JSONObject(new String(note.toByteArray(), StandardCharsets.UTF_8))); }
		catch (JSONException e) { throw new IOException("version.json cannot be understood", e); }
	}

	/** progress gets the percent. */
	void download(File to, IntConsumer progress) throws IOException {
		int[] told = { 0 };
		try (OutputStream out = new FileOutputStream(to)) {
			read(file, size, out, done -> {
				int percent = (int) (done * 100 / size);
				if (percent != told[0]) progress.accept(told[0] = percent);
			});
		}
		if (!is(to)) throw new IOException("the downloaded file is damaged");
	}

	/** Is that file the APK of this version, complete? */
	boolean is(File apk) throws IOException {
		if (apk.length() != size) return false;
		MessageDigest sum;
		try { sum = MessageDigest.getInstance("SHA-256"); }
		catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }		// every Android has it
		byte[] part = new byte[1 << 16];
		try (InputStream in = new FileInputStream(apk)) { for (int n; (n = in.read(part)) > 0; ) sum.update(part, 0, n); }
		StringBuilder s = new StringBuilder();
		for (byte b : sum.digest()) s.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
		return sha256.contentEquals(s);
	}

	private interface Progress { void at(long done); }

	private static void read(String name, long limit, OutputStream to, Progress progress) throws IOException {
		HttpURLConnection c = (HttpURLConnection) new URL(PAGE + name + "?" + System.currentTimeMillis()).openConnection();		// never an old copy from a cache
		c.setConnectTimeout(15_000);
		c.setReadTimeout(30_000);
		try {
			if (c.getResponseCode() != 200) throw new IOException(name + ": HTTP " + c.getResponseCode());
			byte[] part = new byte[1 << 16];
			long done = 0;
			try (InputStream in = c.getInputStream()) {
				for (int n; (n = in.read(part)) > 0; ) {
					if ((done += n) > limit) throw new IOException(name + " is longer than " + limit);
					to.write(part, 0, n);
					progress.at(done);
				}
			}
		} finally { c.disconnect(); }
	}
}
