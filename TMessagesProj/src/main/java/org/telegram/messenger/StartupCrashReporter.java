package org.telegram.messenger;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PersistableBundle;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;

final class StartupCrashReporter implements Thread.UncaughtExceptionHandler {
    private static final String TAG = "TgCrashReporter";
    private static final String FILE_NAME = "tg_crash.txt";
    private static final AtomicBoolean REPORTING = new AtomicBoolean();

    private final Context context;
    private final Thread.UncaughtExceptionHandler previous;

    private StartupCrashReporter(Context context, Thread.UncaughtExceptionHandler previous) {
        this.context = context;
        this.previous = previous;
    }

    static void install(Context context) {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (!(previous instanceof StartupCrashReporter)) {
            Thread.setDefaultUncaughtExceptionHandler(new StartupCrashReporter(context, previous));
        }
    }

    @Override
    public void uncaughtException(Thread thread, Throwable error) {
        try {
            if (REPORTING.compareAndSet(false, true)) {
                report(thread, error);
            }
        } catch (Throwable failure) {
            Log.e(TAG, "Crash reporting failed", failure);
        } finally {
            if (previous != null) {
                previous.uncaughtException(thread, error);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }
    }

    private void report(Thread thread, Throwable error) {
        StringWriter buffer = new StringWriter();
        PrintWriter writer = new PrintWriter(buffer);
        writer.println(new Date());
        writer.println(context.getPackageName() + ", Android " + Build.VERSION.RELEASE + ", " + Build.MANUFACTURER + " " + Build.MODEL);
        writer.println("Thread: " + thread.getName());
        error.printStackTrace(writer);
        writer.flush();
        String report = buffer.toString();
        byte[] bytes = report.getBytes(StandardCharsets.UTF_8);

        try {
            if (Build.VERSION.SDK_INT >= 29) {
                writeToDownloads(context.getContentResolver(), bytes);
            } else {
                writeFile(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), bytes);
            }
        } catch (Exception publicStorageError) {
            Log.w(TAG, "Public Downloads is unavailable", publicStorageError);
            try {
                writeFile(context.getFilesDir(), bytes);
            } catch (Exception privateStorageError) {
                Log.w(TAG, "Private crash log is unavailable", privateStorageError);
            }
        }

        try {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                ClipData clip = ClipData.newPlainText(FILE_NAME, report);
                if (Build.VERSION.SDK_INT >= 24) {
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                }
                clipboard.setPrimaryClip(clip);
            }
        } catch (Exception clipboardError) {
            Log.w(TAG, "Crash log could not be copied", clipboardError);
        }
    }

    @android.annotation.TargetApi(29)
    private static void writeToDownloads(ContentResolver resolver, byte[] bytes) throws IOException {
        Uri downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        String path = Environment.DIRECTORY_DOWNLOADS + "/";
        Uri file = null;
        try (Cursor entries = resolver.query(downloads, new String[]{MediaStore.Downloads._ID},
                MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + "=?",
                new String[]{FILE_NAME, path}, null)) {
            if (entries != null && entries.moveToFirst()) {
                file = ContentUris.withAppendedId(downloads, entries.getLong(0));
            }
        }

        boolean created = file == null;
        if (created) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME);
            values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            values.put(MediaStore.Downloads.RELATIVE_PATH, path);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            file = resolver.insert(downloads, values);
            if (file == null) {
                throw new IOException("Could not create the Downloads entry");
            }
        }
        try {
            try (OutputStream stream = resolver.openOutputStream(file, "wt")) {
                if (stream == null) {
                    throw new IOException("Could not open the Downloads entry");
                }
                stream.write(bytes);
            }
            if (created) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                resolver.update(file, values, null, null);
            }
        } catch (IOException | RuntimeException e) {
            if (created) {
                resolver.delete(file, null, null);
            }
            throw e;
        }
    }

    private static void writeFile(File directory, byte[] bytes) throws IOException {
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) {
            throw new IOException("Could not open the crash log directory");
        }
        try (FileOutputStream stream = new FileOutputStream(new File(directory, FILE_NAME))) {
            stream.write(bytes);
            stream.getFD().sync();
        }
    }
}
