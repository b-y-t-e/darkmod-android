package io.github.tdmandroid;

import android.content.Context;
import android.net.ConnectivityManager;
import android.util.Base64;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Downloads the game files from the servers of The Dark Mod, or only what is missing, old or damaged.
 * port/gamefiles/gamefiles.cpp does the work with the code of the official installer.
 */
final class GameDownload extends GameData.Job {
	private static final int ATTEMPTS = 4;
	private final Context context;
	private final File folder;
	/** Started with a complete game. */
	final boolean repair;
	private long complete, best;
	private String refused;
	private volatile boolean offline;

	GameDownload(GameData data, Context context) {
		super(data, "download");
		this.context = Language.of(context.getApplicationContext());
		repair = data.ready();
		folder = new File(context.getFilesDir(), "download");		// Android empties the cache folder when space gets short
	}

	/** Null when there is no connection. */
	static Boolean metered(Context context) {
		ConnectivityManager net = context.getSystemService(ConnectivityManager.class);
		return net.getActiveNetwork() == null ? null : net.isActiveNetworkMetered();
	}

	@Override boolean moving() { return super.moving() && !offline; }

	@Override
	String status() {
		if (stopped) return context.getString(R.string.download_stopping);
		if (offline) return context.getString(R.string.download_offline);
		if (total == 0) return context.getString(R.string.download_lists);
		return file.isEmpty() ? context.getString(R.string.download_checking) : context.getString(R.string.setup_downloading, file);
	}

	@Override
	String work() throws IOException {
		System.loadLibrary("gamefiles");
		folder.mkdirs();
		File authorities = new File(folder, "authorities.pem");
		writeAuthorities(authorities);
		data.dir().mkdirs();
		data.removeParts();
		for (int failures = 0; !stopped; ) {
			waitForNetwork();
			String problem = fetch(data.dir().getPath(), folder.getPath(), data.engineVersion(), authorities.getPath(), data.importedFor() == null);
			data.removeParts();
			if (refused != null) return refused;
			if (stopped) break;
			if (problem == null) {
				data.finishDownload();
				File[] lists = folder.listFiles();
				if (lists != null) for (File f : lists) f.delete();
				return null;
			}
			android.util.Log.w("tdm", "download failed: " + problem);
			if (complete > best) failures = 0;
			best = Math.max(best, complete);
			if (++failures == ATTEMPTS) return context.getString(R.string.download_failed, problem);
			for (int i = 0; i < 20 * failures && !stopped; i++) android.os.SystemClock.sleep(500);
		}
		return null;
	}

	private native String fetch(String root, String cache, String engine, String authorities, boolean firstTime);

	/** Called by the native code. complete: bytes in finished packages. Returns false to stop. */
	private boolean report(String file, long complete, long done, long total) {
		this.file = file;
		this.done = done;
		this.total = total;
		if (!file.isEmpty()) this.complete = complete;
		return !stopped && refused == null;
	}

	/** Called by the native code before it changes anything. */
	private boolean start(long space) {
		try { refused = data.begin(space, data.engineVersion() + " download"); }
		catch (IOException e) { refused = context.getString(R.string.download_failed, e.getMessage()); }
		return refused == null;
	}

	/** Called by the native code. */
	private void damaged() {
		if (!data.present()) return;
		try { data.mark(data.engineVersion() + " download"); }
		catch (IOException e) { refused = context.getString(R.string.download_failed, e.getMessage()); }
	}

	/** Also called by the native code. A download left for the night goes on when the connection is back. */
	private void waitForNetwork() {
		while (!stopped && (offline = metered(context) == null)) android.os.SystemClock.sleep(500);
	}

	/** Android's own certificates, for curl. */
	private static void writeAuthorities(File to) throws IOException {
		try (OutputStream out = new FileOutputStream(to)) {
			TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
			factory.init((KeyStore) null);
			for (TrustManager m : factory.getTrustManagers())
				if (m instanceof X509TrustManager) for (X509Certificate c : ((X509TrustManager) m).getAcceptedIssuers())
					out.write(("-----BEGIN CERTIFICATE-----\n" + Base64.encodeToString(c.getEncoded(), Base64.DEFAULT) + "-----END CERTIFICATE-----\n").getBytes(StandardCharsets.US_ASCII));
		} catch (GeneralSecurityException e) { throw new IOException(e); }
	}
}
