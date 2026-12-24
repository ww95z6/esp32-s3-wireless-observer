/*
 * Copyright (c) 2026 Ww95z6
 *
 * ESP32-S3 Wireless Observer is licensed under Mulan PSL v2.
 * You can use this software according to the terms and conditions of the
 * Mulan PSL v2. You may obtain a copy of Mulan PSL v2 at:
 *     http://license.coscl.org.cn/MulanPSL2
 * THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY
 * KIND, EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
 * NON-INFRINGEMENT, MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
 * See the Mulan PSL v2 for more details.
 */
package top.ww95z6.observer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 只读导出文件提供者：用于把缓存 exports 目录中的 HTML/CSV/JSON 安全分享给
 * 用户选择的应用，不依赖 AndroidX FileProvider。
 */
public class ExportProvider extends ContentProvider {
    public static final String AUTHORITY = "top.ww95z6.observer.exports";
    private static final String EXPORT_DIR = "exports";

    @Override
    public boolean onCreate() {
        return true;
    }

    private File exportFile(Uri uri) throws FileNotFoundException {
        String name = uri == null ? null : uri.getLastPathSegment();
        if (name == null || !name.matches("[A-Za-z0-9._-]+") || name.startsWith(".")) {
            throw new FileNotFoundException("无效的导出文件名");
        }
        if (getContext() == null) throw new FileNotFoundException("上下文不可用");
        try {
            File dir = new File(getContext().getCacheDir(), EXPORT_DIR).getCanonicalFile();
            File file = new File(dir, name).getCanonicalFile();
            if (!file.getParentFile().equals(dir)) throw new FileNotFoundException("导出路径无效");
            if (!file.isFile()) throw new FileNotFoundException("导出文件不存在");
            return file;
        } catch (Exception e) {
            throw new FileNotFoundException("无法读取导出文件：" + e.getMessage());
        }
    }

    @Override
    public String getType(Uri uri) {
        String name = uri == null ? "" : uri.getLastPathSegment();
        if (name == null) return null;
        if (name.endsWith(".html")) return "text/html";
        if (name.endsWith(".csv")) return "text/csv";
        if (name.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File file = exportFile(uri);
            String[] columns = projection == null || projection.length == 0
                    ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
            String[] outColumns = new String[columns.length];
            Object[] values = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                outColumns[i] = columns[i];
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = file.getName();
                else if (OpenableColumns.SIZE.equals(columns[i])) values[i] = file.length();
                else values[i] = null;
            }
            MatrixCursor cursor = new MatrixCursor(outColumns, 1);
            cursor.addRow(values);
            return cursor;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("导出文件仅支持只读访问");
        return ParcelFileDescriptor.open(exportFile(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("只读导出文件");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("只读导出文件");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("只读导出文件");
    }
}
