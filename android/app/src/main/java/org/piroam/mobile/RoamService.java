package org.piroam.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Keeps Pi Roam running: installs it, starts its server and looks after it. Roam's own supervisor restarts a server
 * that crashed; this service starts both again when Android killed them.
 */
public final class RoamService extends Service {
    enum State { INSTALLING, STARTING, RUNNING, STOPPED, FAILED }

    interface Listener { void changed(State state, String detail); }

    static final String STOP = "org.piroam.mobile.STOP";
    private static final String CHANNEL = "roam";
    private static final long CHECK_MS = 15_000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // read and written on the main thread only
    private static State state = State.STOPPED;
    private static String detail = "";
    private static Listener listener;

    private Runtime runtime;
    private Thread keeper;
    private PowerManager.WakeLock wakeLock;

    static void listen(Listener next) {
        listener = next;
        if (next != null) next.changed(state, detail);
    }

    static State state() { return state; }

    static void start(Context context) { context.startForegroundService(new Intent(context, RoamService.class)); }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, notification(state == State.RUNNING ? R.string.running : R.string.starting));
        if (intent != null && STOP.equals(intent.getAction())) {
            stopRoam();
            return START_NOT_STICKY;
        }
        if (keeper != null && keeper.isAlive()) return START_STICKY;
        if (runtime == null) runtime = new Runtime(this);
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "piroam:server");
            wakeLock.setReferenceCounted(false);
        }
        wakeLock.acquire();
        runtime.log(intent == null ? "service restarted by Android" : "service started");
        keeper = new Thread(this::keep, "roam-keeper");
        keeper.start();
        return START_STICKY;
    }

    private void keep() {
        try {
            if (!runtime.installed()) {
                say(State.INSTALLING, "");
                runtime.install();
            }
            say(State.STARTING, "");
            begin();
            say(State.RUNNING, "");
            int missed = 0;
            long last = SystemClock.elapsedRealtime();
            while (true) {
                Thread.sleep(CHECK_MS);
                long now = SystemClock.elapsedRealtime();
                if (now - last > 4 * CHECK_MS) runtime.log("the app was asleep for " + (now - last) / 1000 + " s");
                last = now;
                missed = Runtime.listening() ? 0 : missed + 1;
                if (missed < 2) continue; // once: a restart asked for on Roam's Plugins page
                runtime.log("the server is gone: starting it again");
                say(State.STARTING, "");
                begin();
                say(State.RUNNING, "");
                missed = 0;
            }
        } catch (InterruptedException e) {
            // stopRoam
        } catch (Exception e) {
            runtime.log("failed: " + e.getMessage());
            say(State.FAILED, String.valueOf(e.getMessage()));
            MAIN.post(() -> { release(); stopForeground(false); stopSelf(); });
        }
    }

    /** Starts the server, trying again while Android is short of something, at most three times. */
    private void begin() throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                long from = SystemClock.elapsedRealtime();
                runtime.start();
                runtime.log("the server runs, after " + (SystemClock.elapsedRealtime() - from) + " ms");
                return;
            } catch (java.io.IOException e) {
                runtime.log("start " + attempt + " failed: " + e.getMessage());
                if (attempt == 3) throw e;
                Thread.sleep(attempt * 5000L);
            }
        }
    }

    private void stopRoam() {
        Thread before = keeper;
        Runtime stopping = runtime == null ? new Runtime(this) : runtime;
        if (before != null) before.interrupt();
        new Thread(() -> {
            try {
                if (before != null) before.join(10_000);
                stopping.roam(40, "stop");
            } catch (Exception e) {
                stopping.log("stop: " + e.getMessage());
            }
            stopping.log("stopped by the user");
            say(State.STOPPED, "");
            MAIN.post(() -> { release(); stopForeground(true); stopSelf(); });
        }, "roam-stop").start();
    }

    private void release() { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }

    private void say(State next, String words) {
        MAIN.post(() -> {
            state = next;
            detail = words;
            int text = next == State.RUNNING ? R.string.running : next == State.FAILED ? R.string.failed
                    : next == State.STOPPED ? R.string.stopped : R.string.starting;
            if (next != State.STOPPED) getSystemService(NotificationManager.class).notify(1, notification(text));
            if (listener != null) listener.changed(next, words);
        });
    }

    private Notification notification(int text) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Pi Roam", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RoamService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setContentTitle("Pi Roam").setContentText(getString(text))
                .setSmallIcon(R.drawable.ic_notification).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop), stop).build()).build();
    }

    @Override
    public void onDestroy() {
        if (keeper != null) keeper.interrupt();
        release();
        super.onDestroy();
    }
}
