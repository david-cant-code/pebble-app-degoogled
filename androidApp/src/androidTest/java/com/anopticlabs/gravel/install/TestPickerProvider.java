package com.anopticlabs.gravel.install;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/*
 * Documents for PickedDocumentsTest: "ok" holds three bytes, "null" has no stream, "noname" has no display name,
 * "throws" and "denied" fail to open, and "block" waits for the OPEN_GATE call (at most ten seconds) after a
 * CLOSE_GATE call. Since the last CLOSE_GATE it counts the "block" documents asked for, the documents handed out and
 * those the reader has closed. Only the app under test is answered. Plain Java on android.* only, as
 * TestGrantProvider explains: it runs in the test package's own process.
 */
public class TestPickerProvider extends ContentProvider {

    public static final String AUTHORITY = "com.anopticlabs.gravel.test.picker";
    public static final String CLOSE_GATE = "close-gate";
    public static final String OPEN_GATE = "open-gate";
    // Waits up to five seconds for a "block" document to be asked for; DONE says whether one was.
    public static final String AWAIT_ENTRY = "await-entry";
    // ENTRIES holds how many "block" documents were asked for.
    public static final String COUNT_ENTRIES = "count-entries";
    // Waits up to five seconds until at least arg documents were handed out and all were closed; closes reported as
    // leaked or failed are not counted. See DONE.
    public static final String AWAIT_CLOSED = "await-closed";
    public static final String DONE = "done";
    public static final String ENTRIES = "entries";
    private static final String TARGET_PACKAGE = "com.anopticlabs.gravel";

    private static volatile CountDownLatch gate = new CountDownLatch(0);
    private static volatile CountDownLatch entered = new CountDownLatch(1);
    // Counts belong to one CLOSE_GATE generation, so a late close from an earlier test is not counted.
    private static volatile int generation;
    private static final AtomicInteger entries = new AtomicInteger();
    private static final AtomicInteger handedOut = new AtomicInteger();
    private static final AtomicInteger closed = new AtomicInteger();

    @Override
    public boolean onCreate() {
        return true;
    }

    private void checkCaller() {
        final int appUid;
        try {
            appUid = getContext().getPackageManager().getPackageUid(TARGET_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            throw new SecurityException("app under test not installed", e);
        }
        if (Binder.getCallingUid() != appUid) throw new SecurityException("only the app under test is answered");
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        checkCaller();
        String name = uri.getLastPathSegment();
        if ("noname".equals(name)) {
            MatrixCursor cursor = new MatrixCursor(new String[] {OpenableColumns.SIZE});
            cursor.addRow(new Object[] {3});
            return cursor;
        }
        MatrixCursor cursor = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME});
        cursor.addRow(new Object[] {name + ".pbw"});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        checkCaller();
        return "application/octet-stream";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        checkCaller();
        final int openedIn = generation;
        String name = uri.getLastPathSegment();
        if ("null".equals(name)) return null;
        if ("throws".equals(name)) throw new FileNotFoundException("no such document");
        if ("denied".equals(name)) throw new SecurityException("no access to this document");
        if ("block".equals(name)) {
            entries.incrementAndGet();
            entered.countDown();
            try {
                gate.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            File file = File.createTempFile("picked", null, getContext().getCacheDir());
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(new byte[] {1, 2, 3});
            }
            ParcelFileDescriptor document = ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_READ_ONLY,
                    new Handler(Looper.getMainLooper()),
                    e -> {
                        if (e == null && openedIn == generation) closed.incrementAndGet();
                    });
            file.delete();
            if (openedIn == generation) handedOut.incrementAndGet();
            return document;
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        checkCaller();
        Bundle out = new Bundle();
        if (CLOSE_GATE.equals(method)) {
            generation++;
            entries.set(0);
            handedOut.set(0);
            closed.set(0);
            entered = new CountDownLatch(1);
            gate = new CountDownLatch(1);
        }
        if (OPEN_GATE.equals(method)) gate.countDown();
        if (COUNT_ENTRIES.equals(method)) out.putInt(ENTRIES, entries.get());
        if (AWAIT_ENTRY.equals(method)) {
            try {
                out.putBoolean(DONE, entered.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (AWAIT_CLOSED.equals(method)) {
            int expected = Integer.parseInt(arg);
            long end = SystemClock.uptimeMillis() + 5_000;
            boolean done = false;
            while (!done && SystemClock.uptimeMillis() < end) {
                done = handedOut.get() >= expected && closed.get() == handedOut.get();
                if (!done) SystemClock.sleep(20);
            }
            out.putBoolean(DONE, done);
        }
        return out;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        checkCaller();
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        checkCaller();
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        checkCaller();
        return 0;
    }
}
