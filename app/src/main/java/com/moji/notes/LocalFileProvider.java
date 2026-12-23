package com.moji.notes;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;

/**
 * 本地文件 ContentProvider：把 filesDir 下的文件以 content:// 形式暴露给其他应用（分享/打开）。
 * URI 形式：content://com.moji.notes.files/root/<相对路径>
 */
public class LocalFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.moji.notes.files";

    private File rootDir() {
        return getContext().getFilesDir();
    }

    @Override public boolean onCreate() { return true; }

    private File resolve(Uri uri) {
        String path = uri.getPath();
        if (path == null) { return null; }
        if (path.startsWith("/")) { path = path.substring(1); }
        File f = new File(rootDir(), path);
        try {
            String canonical = f.getCanonicalPath();
            String rootCanonical = rootDir().getCanonicalPath();
            if (!canonical.startsWith(rootCanonical)) { return null; }
        } catch (Exception e) { return null; }
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        File f = resolve(uri);
        if (f == null || !f.exists()) {
            throw new java.io.FileNotFoundException("not found: " + uri);
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = resolve(uri);
        if (f == null) { return null; }
        String[] cols = projection != null ? projection : new String[]{"_display_name", "_size"};
        MatrixCursor cursor = new MatrixCursor(cols);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) { row[i] = f.getName(); }
            else if (OpenableColumns.SIZE.equals(cols[i])) { row[i] = f.length(); }
            else { row[i] = null; }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override public String getType(Uri uri) {
        File f = resolve(uri);
        return f == null ? "application/octet-stream" : FileTypes.mimeOf(f.getName());
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
