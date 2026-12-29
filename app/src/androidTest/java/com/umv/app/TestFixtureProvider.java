package com.umv.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Synthetic PNG in the standalone test-APK provider process. Its class loader cannot see the
 * target application's Kotlin/AndroidX libraries. Keep the entire provider Android/JDK-only.
 * No reads from the user's media, vault or network. Never included in a distribution APK.
 */
public final class TestFixtureProvider extends ContentProvider {
    private volatile boolean enabled = true;

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "image/png"; }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] args, String order) {
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME} : projection;
        MatrixCursor c = new MatrixCursor(columns, 1);
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = "fixture.png";
        }
        c.addRow(values);
        return c;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if ("enable".equals(method)) enabled = true;
        if ("disable".equals(method)) enabled = false;
        return new Bundle();
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!enabled || !"r".equals(mode) || !"image".equals(uri.getLastPathSegment())) {
            throw new FileNotFoundException("Fixture absent");
        }
        Bitmap bitmap = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
        byte[] bytes;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.setPixel(0, 0, Color.MAGENTA);
            bitmap.setPixel(1, 0, Color.CYAN);
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new FileNotFoundException("Fixture encoding failed");
            bytes = out.toByteArray();
        } finally {
            bitmap.recycle();
        }
        final ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createPipe();
        } catch (IOException e) {
            FileNotFoundException failure = new FileNotFoundException("Could not create fixture pipe");
            failure.initCause(e);
            throw failure;
        }
        new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                out.write(bytes);
            } catch (IOException ignored) {
                // The test consumer may close the read side early. No shared state or files to repair.
            }
        }, "UMV-fixture-png").start();
        return pipe[0];
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
}
