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
 * Keeps what the settings ask for running: this phone's Roam, the SSH access to it and the tunnel to another Roam.
 * Roam's own supervisor restarts a server that crashed; this service starts both again when Android killed them.
 */
public final class RoamService extends Service {
    enum State { INSTALLING, STARTING, CONNECTING, RUNNING, STOPPED, FAILED }

    interface Listener { void changed(State state, String detail); }

    static final String STOP = "org.piroam.mobile.STOP";
    private static final String CHANNEL = "roam";
    private static final long CHECK_MS = 15_000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // read and written on the main thread only
    private static State state = State.STOPPED;
    private static String detail = "";
    private static Listener listener;

    /** Set when the settings changed or a person asks to try again: look now. */
    private static final Object POKE = new Object();
    private static boolean poked;
    private static volatile String accessAddress;

    private static RoamService running; // main thread only
    private Context words; // in the language chosen

    private Runtime runtime;
    private Thread keeper;
    private PowerManager.WakeLock wakeLock;

    static void listen(Listener next) {
        listener = next;
        if (next != null) next.changed(state, detail);
    }

    static State state() { return state; }

    /** Where the SSH access listens in the VPN now, or null. */
    static String accessAddress() { return accessAddress; }

    /** Shows this phone's Roam or the paired machine's. On the main thread. */
    static void show(Context context, boolean central) {
        new Settings(context).store.edit().putBoolean("central", central).apply();
        state = central ? State.CONNECTING : State.STARTING; // until the next look
        detail = "";
        if (listener != null) listener.changed(state, detail);
        poke(context);
    }

    /** The language changed: the running service's notification too. On the main thread. */
    static void speak() {
        RoamService service = running;
        if (service == null) return;
        service.words = Settings.inLanguage(service.getApplicationContext());
        service.getSystemService(NotificationManager.class).notify(1, service.notification(service.text(state)));
    }

    static void poke(Context context) {
        synchronized (POKE) { poked = true; POKE.notifyAll(); }
        start(context);
    }

    static void start(Context context) { context.startForegroundService(new Intent(context, RoamService.class)); }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        words = Settings.inLanguage(getApplicationContext());
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, notification(text(state == State.STOPPED ? State.STARTING : state)));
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
        Ssh ssh = new Ssh(this, runtime);
        try {
            if (!runtime.installed()) {
                say(State.INSTALLING, "");
                runtime.install();
            }
            ssh.endLeftovers();
            String failure = null; // why this phone's Roam did not start: tried again only when asked
            int missed = 2;
            boolean first = true;
            long last = SystemClock.elapsedRealtime();
            while (true) {
                Settings settings = new Settings(this);
                ssh.tend(settings);
                accessAddress = ssh.accessible() && settings.access() ? ssh.vpnAddress() : null;
                boolean up = Runtime.listening(Runtime.PORT);
                if (!settings.local()) {
                    if (up) { runtime.roam(40, "stop"); runtime.log("the server stopped: turned off"); }
                    missed = 2;
                } else if (up && !first) {
                    missed = 0;
                } else if (failure == null && ++missed >= 2) { // once is a restart asked for on Roam's Plugins page
                    if (!settings.central()) say(State.STARTING, "");
                    try {
                        begin();
                        missed = 0;
                    } catch (java.io.IOException e) {
                        failure = String.valueOf(e.getMessage());
                    }
                }
                first = false;
                if (settings.central()) {
                    boolean through = Runtime.listening(settings.port());
                    say(through ? State.RUNNING : State.CONNECTING, through ? "" : ssh.tunnelTrouble());
                } else if (failure != null) say(State.FAILED, failure);
                else say(missed < 2 ? State.RUNNING : State.STARTING, "");

                if (look(settings.central() && !Runtime.listening(settings.port()) ? 3000 : CHECK_MS)) failure = null;
                long now = SystemClock.elapsedRealtime();
                if (now - last > 4 * CHECK_MS + 180_000) runtime.log("no look for " + (now - last) / 1000 + " s: the phone slept");
                last = now;
            }
        } catch (InterruptedException e) {
            // stopRoam
        } catch (Exception e) {
            runtime.log("failed: " + e);
            say(State.FAILED, String.valueOf(e.getMessage()));
            MAIN.post(() -> { release(); stopForeground(false); stopSelf(); });
        } finally {
            ssh.stop();
            accessAddress = null;
        }
    }

    /** Waits for the next look; true when somebody asked for it. */
    private static boolean look(long ms) throws InterruptedException {
        synchronized (POKE) {
            if (!poked) POKE.wait(ms);
            boolean asked = poked;
            poked = false;
            return asked;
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
            if (state == next && detail.equals(words)) return;
            state = next;
            detail = words;
            if (next != State.STOPPED) getSystemService(NotificationManager.class).notify(1, notification(text(next)));
            if (listener != null) listener.changed(next, words);
        });
    }

    private int text(State of) {
        return of == State.RUNNING ? runningText() : of == State.FAILED ? R.string.failed
                : of == State.STOPPED ? R.string.stopped : of == State.CONNECTING ? R.string.connecting : R.string.starting;
    }

    private int runningText() { return new Settings(this).central() ? R.string.connected : R.string.running; }

    private Notification notification(int text) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Pi Roam", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RoamService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent settings = PendingIntent.getActivity(this, 2, new Intent(this, SettingsActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setContentTitle("Pi Roam").setContentText(words.getString(text))
                .setSmallIcon(R.drawable.ic_notification).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, words.getString(R.string.settings), settings).build())
                .addAction(new Notification.Action.Builder(null, words.getString(R.string.stop), stop).build()).build();
    }

    @Override
    public void onDestroy() {
        running = null;
        if (keeper != null) keeper.interrupt();
        release();
        super.onDestroy();
    }
}
