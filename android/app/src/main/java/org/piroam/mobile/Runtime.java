package org.piroam.mobile;

import android.content.Context;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pi Roam's files on the phone and its command.
 *
 * All of it is in roam/ of the app's data folder, beside files/: Android makes files/ group-writable, which Roam's
 * check of its config's parents refuses.
 *   versions/<hash>/   usr (Termux programs) and app (Pi Roam), one folder per payload, never changed once complete
 *   current            the hash of the version in use
 *   home, tmp, run     the data: kept over updates
 *   ssh                keys and settings of the SSH access and the tunnel (Ssh)
 *   backups/<time>     Pi's data as it was before an update's first start
 */
final class Runtime {
    /** Not Roam's usual 8799: a Roam elsewhere refuses a page asked at another port than its own, so its tunnel needs that one. */
    static final int PORT = 8798;
    private static final Pattern OWNER_LINK = Pattern.compile("http://127\\.0\\.0\\.1:\\d+/_pi-roam/sign-in/owner/#\\S+");
    private static final int KEPT_BACKUPS = 2;

    private final Context context;
    private final File root;

    Runtime(Context context) {
        this.context = context;
        // the path Roam's folder check was tested with; /data/user/0 is the same folder
        File plain = new File("/data/data/" + context.getPackageName());
        File data = context.getDataDir();
        root = new File(sameFolder(plain, data) ? plain : data, "roam");
    }

    private static boolean sameFolder(File a, File b) {
        try {
            return android.system.Os.stat(a.getPath()).st_ino == android.system.Os.stat(b.getPath()).st_ino;
        } catch (Exception e) {
            return false;
        }
    }

    boolean installed() throws IOException {
        String hash = payloadHash();
        return hash.equals(read(new File(root, "current"))) && new File(version(hash), "complete").isFile();
    }

    /** A whole version is there to run, be it the one before a failed update. */
    boolean usable() throws IOException {
        String hash = read(new File(root, "current"));
        return hash != null && new File(version(hash), "complete").isFile();
    }

    /** How far a set-up is: unpacking with the bytes read, then what follows it. */
    interface Setup {
        void unpacking(long bytes, long total);
        void finishing();
        void backingUp();
    }

    /** Unpacks the APK's payload beside the version in use and switches to it once it is whole. */
    void install(Setup setup) throws IOException, InterruptedException {
        String hash = payloadHash(), before = read(new File(root, "current"));
        File target = version(hash);
        for (String folder : new String[] {"versions", "home", "tmp", "run"}) privateFolder(new File(root, folder));
        if (!new File(target, "complete").isFile()) {
            remove(target);
            // the programs, and the copy of Pi's data made below, with room to go on working
            long needed = (600L << 20) + (before == null ? 0 : size(data())) + (100L << 20);
            if (root.getUsableSpace() < needed) throw new IOException("needs " + (needed >> 20) + " MB of free storage");
            privateFolder(target);
            try {
                unpack(target, setup);
                setup.finishing();
            } catch (IOException | InterruptedException e) {
                Thread.interrupted(); // the clean-up below waits for a program itself
                remove(target);
                throw e;
            }
            for (String file : new String[] {"usr/bin/node", "app/node_modules/@earendil-works/pi-roam/dist/pi-roam.js"})
                if (!new File(target, file).isFile()) throw new IOException("missing after unpacking: " + file);
            write(new File(target, "complete"), hash);
        }
        if (before != null && !before.equals(hash)) { setup.backingUp(); backUp(); }
        write(new File(root, "current"), hash);
        File[] versions = new File(root, "versions").listFiles();
        // the one before stays, for going back by hand
        if (versions != null) for (File old : versions) if (!old.equals(target) && !old.equals(version(before))) remove(old);
        log("installed " + hash.substring(0, 12));
    }

    private void unpack(File target, Setup setup) throws IOException, InterruptedException {
        Process tar = new ProcessBuilder("/system/bin/tar", "-xzf", "-", "-C", target.getPath()).redirectErrorStream(true).start();
        StringBuilder said = new StringBuilder();
        Thread reader = new Thread(() -> said.append(drain(tar.getInputStream())), "tar-output");
        reader.start();
        IOException broken = null;
        try (InputStream in = new Progress(context.getAssets().open("payload.bin"), payloadSize(), android.os.SystemClock::elapsedRealtime, setup::unpacking); OutputStream out = tar.getOutputStream()) {
            byte[] buffer = new byte[256 * 1024];
            for (int n; (n = in.read(buffer)) >= 0; ) out.write(buffer, 0, n);
        } catch (IOException e) {
            broken = e;
        }
        int code;
        try {
            code = tar.waitFor();
            reader.join(2000);
        } finally {
            tar.destroyForcibly();
        }
        if (code != 0 || broken != null) throw new IOException("tar exited " + code + ": " + said, broken);
    }

    private File data() { return new File(root, "home/.local/share/pi/pis"); }

    private static long size(File file) {
        File[] inside = file.listFiles();
        if (inside == null || java.nio.file.Files.isSymbolicLink(file.toPath())) return file.length();
        long sum = 0;
        for (File each : inside) sum += size(each);
        return sum;
    }

    /** A new version may migrate Pi's stores for good: keep a copy from before. Nothing of Roam runs at this point. */
    private void backUp() throws IOException, InterruptedException {
        File data = data();
        if (!data.isDirectory()) return;
        File backups = new File(root, "backups");
        privateFolder(backups);
        File partial = new File(backups, "partial");
        remove(partial);
        run("/system/bin/cp", "-a", data.getPath(), partial.getPath());
        File backup = new File(backups, new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()));
        if (!partial.renameTo(backup)) throw new IOException("could not keep the backup");
        String[] names = backups.list();
        if (names == null) return;
        java.util.Arrays.sort(names);
        for (int i = 0; i < names.length - KEPT_BACKUPS; i++) remove(new File(backups, names[i]));
        log("backed up Pi's data to " + backup.getName());
    }

    /** Runs `pi-roam <args>` and returns what it printed. */
    String roam(long seconds, String... args) throws IOException, InterruptedException {
        String[] command = new String[args.length + 2];
        command[0] = usr() + "/bin/node";
        command[1] = new File(usr()).getParent() + "/app/node_modules/@earendil-works/pi-roam/dist/pi-roam.js";
        System.arraycopy(args, 0, command, 2, args.length);
        return output(seconds, command);
    }

    /** Starts Pi's server unless it runs, and answers a fresh one-time link that signs its owner in. */
    String start() throws IOException, InterruptedException {
        Matcher link = OWNER_LINK.matcher(roam(180, "start", "--port", String.valueOf(PORT)));
        if (!link.find()) throw new IOException("pi-roam printed no sign-in link");
        return link.group();
    }

    File folder(String name) throws IOException {
        File folder = new File(root, name);
        privateFolder(folder);
        return folder;
    }

    /** The folder of the Termux programs in use. */
    String usr() throws IOException { return version(read(new File(root, "current"))).getPath() + "/usr"; }

    /** A program of ours, not started yet, its output in `log`. */
    ProcessBuilder program(File log, String... command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).directory(folder("home")).redirectOutput(log);
        environment(builder.environment(), version(read(new File(root, "current"))));
        return builder;
    }

    /** Runs a program of ours and returns what it printed; an exit code but 0 throws it. */
    String output(long seconds, String... command) throws IOException, InterruptedException {
        return output(seconds, null, java.util.Collections.emptyMap(), command);
    }

    /** The same, reading `input` where there is one, with `extra` in its environment. */
    String output(long seconds, File input, Map<String, String> extra, String... command) throws IOException, InterruptedException {
        File log = File.createTempFile("run", ".out", context.getCacheDir());
        try {
            ProcessBuilder builder = program(log, command);
            builder.environment().putAll(extra);
            if (input != null) builder.redirectInput(input);
            Process process = builder.start();
            try {
                process.getOutputStream().close();
                if (!process.waitFor(seconds, TimeUnit.SECONDS))
                    throw new IOException(new File(command[0]).getName() + " took longer than " + seconds + " s");
            } finally {
                process.destroyForcibly(); // also when the wait was interrupted; one that ended is left as it is
            }
            String said = read(log);
            if (process.exitValue() != 0) throw new IOException(said);
            return said;
        } finally {
            log.delete();
        }
    }

    /** The environment as a shell script, for commands that come in over SSH. */
    String environmentScript() throws IOException {
        Map<String, String> env = new java.util.TreeMap<>();
        environment(env, version(read(new File(root, "current"))));
        StringBuilder script = new StringBuilder();
        for (Map.Entry<String, String> entry : env.entrySet())
            script.append("export ").append(entry.getKey()).append("='").append(entry.getValue()).append("'\n");
        return script.toString();
    }

    private void environment(Map<String, String> env, File version) {
        String usr = version.getPath() + "/usr", home = new File(root, "home").getPath();
        env.put("HOME", home);
        env.put("PREFIX", usr);
        env.put("TMPDIR", new File(root, "tmp").getPath());
        env.put("XDG_RUNTIME_DIR", new File(root, "run").getPath());
        env.put("PATH", usr + "/bin:/system/bin");
        env.put("SHELL", usr + "/bin/bash");
        env.put("LANG", "C.UTF-8");
        env.put("LD_LIBRARY_PATH", usr + "/lib");
        // Termux builds have their own prefix compiled in
        env.put("OPENSSL_CONF", usr + "/etc/tls/openssl.cnf");
        env.put("SSL_CERT_FILE", usr + "/etc/tls/cert.pem");
        env.put("GIT_EXEC_PATH", usr + "/libexec/git-core");
        env.put("GIT_TEMPLATE_DIR", usr + "/share/git-core/templates");
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        env.put("TERMINFO", usr + "/share/terminfo");
        // termux-exec: scripts starting with #!/usr/bin/env or #!/bin/sh
        env.put("LD_PRELOAD", usr + "/lib/libtermux-exec-ld-preload.so");
        env.put("TERMUX__PREFIX", usr);
        env.put("TERMUX__ROOTFS", version.getPath());
        env.put("TERMUX_APP__DATA_DIR", root.getParent());
        env.put("TERMUX_APP__LEGACY_DATA_DIR", root.getParent());
    }

    /**
     * This phone's Roam runs and takes connections. The socket in its private data folder says it is ours: any app of the
     * phone may listen on a loopback port, and the page there gets the sign-in kept for it.
     */
    boolean serving() {
        try (android.net.LocalSocket socket = new android.net.LocalSocket()) {
            socket.connect(new android.net.LocalSocketAddress(new File(data(), "default/server.sock").getPath(),
                    android.net.LocalSocketAddress.Namespace.FILESYSTEM));
        } catch (IOException e) {
            return false;
        }
        return listening(PORT);
    }

    /** A Roam answers at the tunnel's end; the tunnel alone takes connections without one, too. */
    static boolean answers(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 1000);
            socket.setSoTimeout(6000);
            socket.getOutputStream().write(("HEAD / HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            byte[] start = new byte[12];
            new java.io.DataInputStream(socket.getInputStream()).readFully(start);
            return new String(start, StandardCharsets.US_ASCII).equals("HTTP/1.1 200");
        } catch (IOException e) {
            return false;
        }
    }

    static boolean listening(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 1000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** The app's own log, files/log/app.log: starts, stops and gaps, to see what Android does in the background. */
    synchronized void log(String line) {
        android.util.Log.i("PiRoam", line);
        File file = new File(context.getFilesDir(), "log/app.log");
        file.getParentFile().mkdirs();
        if (file.length() > 1 << 20) file.renameTo(new File(file.getPath() + ".1"));
        try (FileWriter out = new FileWriter(file, true)) {
            out.write(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()) + " " + line + "\n");
        } catch (IOException ignored) { }
    }

    private File version(String hash) { return new File(root, "versions/" + (hash == null ? "none" : hash.substring(0, 16))); }

    String asset(String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) { return drain(in); }
    }

    /** The payload's length, which the APK knows as long as it holds it uncompressed; else -1. */
    private long payloadSize() {
        try (android.content.res.AssetFileDescriptor payload = context.getAssets().openFd("payload.bin")) {
            return payload.getLength();
        } catch (IOException e) {
            return -1;
        }
    }

    private String payloadHash() throws IOException {
        try (InputStream in = context.getAssets().open("payload.sha256")) {
            String hash = drain(in).trim();
            if (!hash.matches("[0-9a-f]{64}")) throw new IOException("bad payload.sha256");
            return hash;
        }
    }

    private static void privateFolder(File folder) throws IOException {
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("could not make " + folder);
        for (File each : new File[] {folder, folder.getParentFile()}) {
            try {
                if ((android.system.Os.stat(each.getPath()).st_mode & 0777) != 0700) android.system.Os.chmod(each.getPath(), 0700);
            } catch (android.system.ErrnoException e) {
                throw new IOException(e);
            }
        }
    }

    private static void remove(File file) throws IOException, InterruptedException {
        run("/system/bin/rm", "-rf", file.getPath());
    }

    private static void run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = drain(process.getInputStream());
        if (process.waitFor() != 0) throw new IOException(command[0] + ": " + said);
    }

    private static String drain(InputStream in) {
        StringBuilder text = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) if (text.length() < 64_000) text.append(line).append('\n');
        } catch (IOException ignored) { }
        return text.toString();
    }

    /** The end of a log, at most 16 KB. */
    static String tail(File file) {
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(file, "r")) {
            long from = Math.max(0, in.length() - 16_384);
            byte[] bytes = new byte[(int) (in.length() - from)];
            in.seek(from);
            in.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    static String read(File file) throws IOException {
        if (!file.isFile()) return null;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) >= 0; ) bytes.write(buffer, 0, n);
        }
        return bytes.toString("UTF-8").trim();
    }

    static void write(File file, String text) throws IOException {
        File partial = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(partial)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!partial.renameTo(file)) throw new IOException("could not write " + file);
    }
}
