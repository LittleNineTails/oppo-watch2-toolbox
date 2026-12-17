package com.watch.nativesettings;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;

/**
 * 极简 FileProvider：把应用可写目录（/app 对应的外部私有目录）里的文件
 * 通过 content:// 暴露给系统安装器，避免 FileUriExposedException。
 */
public class NsxFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.watch.nativesettings.files";

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolve(Uri uri) {
        String path = uri.getPath();
        if (path == null || path.length() < 2) {
            return null;
        }
        File base = MiniAdb.baseDirFile(getContext());
        if (base == null) {
            return null;
        }
        String name = path.substring(1);
        if (name.contains("..")) {
            return null;
        }
        return new File(base, name);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        File f = resolve(uri);
        if (f == null || !f.exists()) {
            throw new java.io.FileNotFoundException(String.valueOf(uri));
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
