package io.github.tdmandroid;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Lets Android's installer read the downloaded update, and nothing else. */
public class UpdateProvider extends ContentProvider {
	static final String TYPE = "application/vnd.android.package-archive";

	private File file() { return Updater.file(getContext()); }

	@Override public boolean onCreate() { return true; }
	@Override public String getType(Uri uri) { return TYPE; }
	@Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException { return ParcelFileDescriptor.open(file(), ParcelFileDescriptor.MODE_READ_ONLY); }

	@Override
	public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
		MatrixCursor c = new MatrixCursor(new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE });
		c.addRow(new Object[] { file().getName(), file().length() });
		return c;
	}

	@Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
	@Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
	@Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
}
