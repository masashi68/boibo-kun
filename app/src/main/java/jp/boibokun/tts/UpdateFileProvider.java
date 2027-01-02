package jp.boibokun.tts;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * ダウンロードした新しい版を、Androidのインストール画面に読ませるための窓口。
 * 外には公開せず（exported=false）、渡した相手だけが、渡した1つを読める。
 */
public class UpdateFileProvider extends ContentProvider {
    static final String APK_TYPE = "application/vnd.android.package-archive";

    static Uri uri(Context c, File apk) {
        return new Uri.Builder().scheme("content")
                .authority(c.getPackageName() + ".update")
                .appendPath(apk.getName()).build();
    }

    /** 更新用の置き場所の中の、できあがったAPKだけ。ほかは見つからないことにする。 */
    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.indexOf('/') >= 0 || !name.endsWith(".apk")) {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        return new File(Updates.dir(getContext()), name);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only: " + uri);
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        String[] columns = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(columns, 1);
        try {
            File f = file(uri);
            MatrixCursor.RowBuilder row = c.newRow();
            for (String column : columns) {
                row.add(OpenableColumns.DISPLAY_NAME.equals(column) ? f.getName()
                        : OpenableColumns.SIZE.equals(column) ? f.length() : null);
            }
        } catch (FileNotFoundException e) {
            return c; // 無いときは0行
        }
        return c;
    }

    @Override
    public String getType(Uri uri) {
        return APK_TYPE;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
