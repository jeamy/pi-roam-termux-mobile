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

    /** `detail`: how far a set-up is, else why it does not run, in the programs' words (Trouble tells them). */
    interface Listener { void changed(State state, String detail, boolean trying); }

    static final String STOP = "org.piroam.mobile.STOP";
    private static final String CHANNEL = "roam";
    private static final long CHECK_MS = 15_000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // read and written on the main thread only
    private static State state = State.STOPPED;
    private static String detail = "";
    private static boolean trying;
    private static Listener listener;

    /** Set when the settings changed or a person asks to try again: look now. */
    private static final Object POKE = new Object();
    private static boolean poked, retry;
    private static volatile String accessAddress, trouble;
    private static volatile boolean tunnelUp;

    private static RoamService running; // main thread only
    private Context words; // in the language chosen

    private Runtime runtime;
    private Thread keeper;
    private boolean wanted; // main thread only: what was asked for last, start or stop
    private PowerManager.WakeLock wakeLock;

    static void listen(Listener next) {
        listener = next;
        if (next != null) next.changed(state, detail, trying);
    }

    static State state() { return state; }

    static String detail() { return detail; }

    static boolean trying() { return trying; }

    static boolean tunnelUp() { return tunnelUp; }

    /** Why an update of the programs did not go in, or null: the version before runs on. */
    static String trouble() { return trouble; }

    /** Where the SSH access listens in the VPN now, or null. */
    static String accessAddress() { return accessAddress; }

    /** Shows this phone's Roam or the paired machine's. On the main thread. */
    static void show(Context context, boolean central) {
        new Settings(context).store.edit().putBoolean("central", central).apply();
        state = central ? State.CONNECTING : State.STARTING; // until the next look
        detail = "";
        trying = true;
        if (listener != null) listener.changed(state, detail, trying);
        poke(context);
    }

    /** The language changed: the running service's notification too. On the main thread. */
    static void speak() {
        RoamService service = running;
        if (service == null) return;
        service.words = Settings.inLanguage(service.getApplicationContext());
        service.getSystemService(NotificationManager.class).notify(1, service.notification(service.text(state)));
    }

    /** A person asks to try again now: not what a poke for a changed setting does, which leaves pauses as they are. */
    static void retry(Context context) {
        synchronized (POKE) { retry = true; }
        trying = true;
        if (listener != null) listener.changed(state, detail, trying);
        poke(context);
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
        Settings settings = new Settings(this);
        // until 0.5 the keys for the VPN worked through the paired computer as well: leave it so where both are in use
        if (!settings.store.contains("keysBack")) settings.store.edit().putBoolean("keysBack", settings.back() && settings.access()).apply();
        words = Settings.inLanguage(getApplicationContext());
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, notification(text(state == State.STOPPED ? State.STARTING : state)));
        wanted = intent == null || !STOP.equals(intent.getAction());
        if (!wanted) {
            // the keeper ends what it runs, itself: one that starts or installs is not left behind
            if (keeper != null) keeper.interrupt(); else ended();
            return START_NOT_STICKY;
        }
        if (keeper != null) return START_STICKY; // it runs, or is stopping and ended() starts the next
        begun(intent == null ? "service restarted by Android" : "service started");
        return START_STICKY;
    }

    private void begun(String why) {
        if (runtime == null) runtime = new Runtime(this);
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "piroam:server");
            wakeLock.setReferenceCounted(false);
        }
        wakeLock.acquire();
        runtime.log(why);
        keeper = new Thread(this::keep, "roam-keeper");
        keeper.start();
    }

    /** The keeper is done, on the main thread: what was asked for meanwhile counts. */
    private void ended() {
        keeper = null;
        if (wanted && state == State.STOPPED) { begun("service started again"); return; }
        release();
        stopForeground(state == State.STOPPED);
        stopSelf();
    }

    private void keep() {
        Ssh ssh = new Ssh(this, runtime);
        try {
            if (!runtime.installed()) {
                say(State.INSTALLING, "");
                try {
                    runtime.install(new Told());
                    trouble = null;
                } catch (java.io.IOException e) {
                    runtime.log("update failed: " + e.getMessage());
                    if (!runtime.usable()) throw e;
                    trouble = String.valueOf(e.getMessage());
                }
            }
            ssh.endLeftovers();
            String failure = null; // why this phone's Roam did not start
            long again = 0, pause = 60_000;
            int missed = 2;
            boolean first = true;
            int soon = 20; // quick looks left while a connection comes up: a computer that is off is not worth the battery
            long last = SystemClock.elapsedRealtime();
            while (true) {
                Settings settings = new Settings(this);
                boolean asked;
                synchronized (POKE) { asked = retry; retry = false; }
                if (asked && settings.paired()) ssh.retry(ssh.tunnelReady() && Runtime.answers(settings.port()));
                ssh.tend(settings);
                accessAddress = ssh.accessible() && settings.access() ? ssh.vpnAddress() : null;
                tunnelUp = ssh.tunnelReady();
                boolean up = runtime.serving();
                long now = SystemClock.elapsedRealtime();
                if (!settings.local()) {
                    if (up) { runtime.roam(40, "stop"); runtime.log("the server stopped: turned off"); }
                    missed = 2;
                    failure = null;
                } else if (up && !first) {
                    missed = 0;
                    failure = null;
                    pause = 60_000;
                } else if (failure != null ? now >= again : ++missed >= 2) { // missed once: a restart asked for on Roam's Plugins page
                    if (!settings.central()) say(State.STARTING, "");
                    try {
                        begin();
                        missed = 0;
                        failure = null;
                    } catch (java.io.IOException e) {
                        failure = String.valueOf(e.getMessage());
                        again = SystemClock.elapsedRealtime() + pause;
                        pause = Math.min(pause * 2, 900_000);
                    }
                }
                first = false;
                boolean connected = tunnelUp;
                if (settings.central()) {
                    // green only for a Roam that answers, asked through a port known to be the tunnel's
                    boolean answers = tunnelUp && Runtime.answers(settings.port());
                    connected = answers;
                    say(answers ? State.RUNNING : State.CONNECTING, answers ? "" : tunnelUp ? Trouble.SILENT : ssh.tunnelTrouble(), !answers && ssh.tunnelTrying());
                } else if (failure != null) say(State.FAILED, failure);
                else say(missed < 2 ? State.RUNNING : State.STARTING, "");

                if (connected || !settings.paired()) soon = 20;
                if (look(settings.paired() && !connected && soon-- > 0 ? 3000 : CHECK_MS)) { again = 0; soon = 20; }
                now = SystemClock.elapsedRealtime();
                if (now - last > 4 * CHECK_MS + 180_000) runtime.log("no look for " + (now - last) / 1000 + " s");
                last = now;
            }
        } catch (InterruptedException e) {
            ssh.stop();
            try {
                if (runtime.usable()) runtime.roam(40, "stop");
            } catch (Exception failed) {
                runtime.log("stop: " + failed.getMessage());
            }
            runtime.log("stopped by the user");
            say(State.STOPPED, "");
        } catch (Exception e) {
            runtime.log("failed: " + e);
            say(State.FAILED, String.valueOf(e.getMessage()));
        } finally {
            ssh.stop();
            accessAddress = null;
            tunnelUp = false;
            MAIN.post(this::ended);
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

    private void release() { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }

    /** Tells how far a set-up is, in the language chosen. */
    private final class Told implements Runtime.Setup {
        @Override public void unpacking(long bytes, long total) { say(State.INSTALLING, words.getString(R.string.setup_unpacking, Progress.words(bytes, total))); }
        @Override public void finishing() { say(State.INSTALLING, words.getString(R.string.setup_finishing)); }
        @Override public void backingUp() { say(State.INSTALLING, words.getString(R.string.setup_backup)); }
    }

    private void say(State next, String words) { say(next, words, next == State.STARTING); }

    private void say(State next, String words, boolean tries) {
        MAIN.post(() -> {
            if (state == next && detail.equals(words) && trying == tries) return;
            boolean other = state != next;
            state = next;
            detail = words;
            trying = tries;
            if (other && next != State.STOPPED) getSystemService(NotificationManager.class).notify(1, notification(text(next)));
            if (listener != null) listener.changed(next, words, tries);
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
