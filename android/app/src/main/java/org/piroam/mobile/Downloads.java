package org.piroam.mobile;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * One download at a time from the Roam shown: first whole into the private cache, then to where the person says, through
 * Android's own dialog, so the app needs no right to the storage. The process's, not a screen's. Main thread only but for
 * take(), which the page's own thread calls.
 */
final class Downloads {
    interface Listener { void changed(boolean ready); }

    private enum Step { NONE, FETCHING, WAITING, PICKING, SAVING, OVER }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Downloads only;

    private final Context app;
    private final File folder;
    private Listener listener;
    private Step step = Step.NONE;
    private String words;
    private Transfer.Fetched got;
    private File file;
    private boolean unasked; // whole, but the dialog has not been shown for it
    private static final class Job { volatile boolean cancelled; }
    private Job job;
    private volatile long taken;

    static Downloads of(Context context) {
        if (only == null) only = new Downloads(context.getApplicationContext());
        return only;
    }

    private Downloads(Context app) {
        this.app = app;
        folder = new File(app.getCacheDir(), "downloads");
        // left by a process that ended: nobody knows of them any more
        File[] left = folder.listFiles();
        if (left != null) for (File each : left) each.delete();
    }

    void listen(Listener next) {
        listener = next;
        if (next == null) return;
        boolean ask = step == Step.WAITING && unasked;
        unasked = unasked && !ask;
        next.changed(ask);
    }

    /** What to show, or null for nothing. */
    String words() { return words; }

    boolean waits() { return step == Step.WAITING; }

    boolean over() { return step == Step.OVER; }

    String name() { return got == null ? "download" : got.name; }

    String type() { return got == null ? "application/octet-stream" : got.type; }

    /** A download of the page's, which it has not asked the server for yet. */
    void take(String address) {
        taken = android.os.SystemClock.elapsedRealtime();
        MAIN.post(() -> fetch(address));
    }

    /** The browser has asked for a download itself: its link is spent, unless take() was there first. */
    void missed() {
        if (android.os.SystemClock.elapsedRealtime() - taken < 15_000 || step != Step.NONE && step != Step.OVER) return;
        tell(Step.OVER, text(R.string.download_missed));
    }

    private void fetch(String address) {
        if (step != Step.NONE && step != Step.OVER) { // the second of two taps, or another file
            android.widget.Toast.makeText(Settings.inLanguage(app), text(R.string.download_busy), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Job fetching = job = new Job();
        got = null;
        folder.mkdirs();
        File into = new File(folder, java.util.UUID.randomUUID().toString());
        file = into;
        tell(Step.FETCHING, text(R.string.download_running, "…"));
        new Thread(() -> {
            try {
                Transfer.Fetched whole = Transfer.fetch(address, into, Transfer.MOST, Transfer.STALL_MS, folder::getUsableSpace, () -> fetching.cancelled,
                        android.os.SystemClock::elapsedRealtime, (bytes, total) -> MAIN.post(() -> {
                            if (step == Step.FETCHING && job == fetching && !fetching.cancelled) tell(Step.FETCHING, text(R.string.download_running, Progress.words(bytes, total)));
                        }));
                MAIN.post(() -> {
                    if (job != fetching || fetching.cancelled) { clear(into); return; }
                    got = whole;
                    unasked = listener == null; // behind another app no dialog may open: the next time the app shows
                    step = Step.WAITING;
                    words = text(R.string.download_whole, whole.name, size(whole.size));
                    if (listener != null) listener.changed(true);
                });
            } catch (IOException e) {
                MAIN.post(() -> { clear(into); if (job == fetching && !fetching.cancelled) tell(Step.OVER, why(e)); });
            }
        }, "download").start();
    }

    boolean picking() {
        if (step != Step.WAITING) return false;
        tell(Step.PICKING, words);
        return true;
    }

    void pickerClosed() {
        if (step == Step.PICKING) tell(Step.WAITING, words);
    }

    /** The person chose where: the document exists, empty. */
    void save(Uri document) {
        File from = file;
        Transfer.Fetched what = got;
        if (step != Step.PICKING || from == null) { // the process ended while the dialog was open
            new Thread(() -> remove(document)).start();
            tell(Step.OVER, text(R.string.download_gone));
            return;
        }
        Job saving = job;
        tell(Step.SAVING, text(R.string.download_saving, what.name));
        new Thread(() -> {
            try {
                try (InputStream in = new FileInputStream(from); OutputStream out = app.getContentResolver().openOutputStream(document, "w")) {
                    if (out == null) throw new IOException("no document");
                    Transfer.copy(in, out, what.size, Transfer.MOST, folder::getUsableSpace, () -> saving.cancelled);
                }
                if (saving.cancelled) throw new Transfer.Cancelled();
                MAIN.post(() -> { clear(from); tell(Step.OVER, text(R.string.download_saved, what.name)); });
            } catch (Exception e) {
                boolean gone = remove(document);
                String said = (saving.cancelled ? text(R.string.download_cancelled) : why(e)) + (gone ? "" : " " + text(R.string.download_partial));
                MAIN.post(() -> {
                    if (saving.cancelled || gone && e instanceof Transfer.NoRoom) clear(from);
                    if (saving.cancelled) tell(Step.OVER, said); else tell(from.isFile() ? Step.WAITING : Step.OVER, said);
                });
            }
        }, "download-save").start();
    }

    private boolean remove(Uri document) {
        try { return DocumentsContract.deleteDocument(app.getContentResolver(), document); } catch (Exception e) { return false; }
    }

    /** Cancel, or Close once it is over. */
    void drop() {
        if (step == Step.PICKING) return;
        if (job != null) job.cancelled = true;
        if (step == Step.SAVING) return; // its thread takes the document away and tells
        clear(file);
        tell(Step.NONE, null);
    }

    void nowhere() { tell(Step.WAITING, text(R.string.download_nowhere)); }

    private void clear(File each) {
        if (each != null) each.delete();
        if (each == file) file = null;
    }

    private void tell(Step next, String said) {
        step = next;
        words = said;
        if (listener != null) listener.changed(false);
    }

    private String why(Exception e) {
        if (e instanceof Transfer.TooLarge) return text(R.string.download_large, Transfer.MOST >> 20);
        if (e instanceof Transfer.NoRoom || Trouble.of(e.getMessage()) == Trouble.STORAGE) return text(R.string.download_room, Transfer.SPARE >> 20);
        if (e instanceof java.net.SocketTimeoutException) return text(R.string.download_stalled);
        return text(R.string.download_failed);
    }

    private static String size(long bytes) { return bytes < 1024 * 1024 ? (bytes + 1023) / 1024 + " KB" : (bytes >> 20) + " MB"; }

    private String text(int id, Object... with) { return Settings.inLanguage(app).getString(id, with); }
}
