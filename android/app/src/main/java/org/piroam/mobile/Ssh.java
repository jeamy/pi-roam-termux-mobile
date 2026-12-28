package org.piroam.mobile;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.net.Inet4Address;

/**
 * SSH both ways, each one program kept running by the service's looks.
 *
 * The tunnel is this phone's connection to the machine it was paired with. It carries that machine's Roam here and, on
 * the way back, that machine's work on this phone: a port there (Settings.backPort), on its loopback, is the access here.
 *
 * The access is an sshd on this phone's loopback for the way back, and on the VPN's address (NetBird, Tailscale) where
 * a person let other machines in; never on Wi-Fi. It takes keys only, each way its own. Whoever has one works as this app: with all of
 * this phone's Roam, nothing else of the phone.
 */
final class Ssh {
    static final int PORT = 8022;
    /** ssh writes it once it is signed in and its ways are open (LocalCommand, after ExitOnForwardFailure). */
    private static final String READY = "pi-roam-tunnel-ready";

    private final Context context;
    private final Runtime runtime;
    private Door door;
    private String blocked; // why this app has not got the door's port, or null
    private String admitted = ""; // the keys the running access lets in
    private final Child access = new Child("ssh access"), tunnel = new Child("tunnel");

    Ssh(Context context, Runtime runtime) { this.context = context; this.runtime = runtime; }

    /** One program: started when wanted, again after it ended (5 s doubling to a minute), anew when its settings change. */
    private final class Child {
        private final String name;
        private Process process;
        private String running;
        private long next, pause = 5000, since;
        private boolean ready;

        Child(String name) { this.name = name; }

        boolean alive() { return process != null && process.isAlive(); }

        boolean runs(String settings) { return alive() && settings.equals(running); }

        boolean ready() {
            if (!ready && alive()) ready = Runtime.tail(log()).contains(READY);
            return ready && alive();
        }

        File log() { return new File(context.getFilesDir(), "log/" + name.replace(' ', '-') + ".log"); }

        void tend(String settings, String... command) throws IOException {
            long now = SystemClock.elapsedRealtime();
            if (process != null && !process.isAlive()) {
                runtime.log(name + " ended: " + lastLine());
                process = null;
                if (now - since > 60_000) pause = 5000;
                next = now + pause;
                pause = Math.min(pause * 2, 60_000);
            }
            if (!settings.equals(running)) { stop(); pause = 5000; }
            if (process != null || now < next) return;
            log().getParentFile().mkdirs();
            process = runtime.program(log(), command).start();
            // its input stays open: the tunnel ends with it, so also when Android ends this app
            running = settings;
            ready = false;
            since = now;
            runtime.log(name + " started");
        }

        long age() { return SystemClock.elapsedRealtime() - since; }

        /** Ends it and has the next look start it, whatever pause it waited out. */
        void renew() { stop(); pause = 5000; }

        String lastLine() {
            String said = Runtime.tail(log());
            String line = said.substring(said.lastIndexOf('\n') + 1);
            return line.equals(READY) ? "" : line;
        }

        void stop() {
            if (process != null) { process.destroy(); runtime.log(name + " stopped"); }
            process = null;
            running = null;
            next = 0;
        }
    }

    /** Ends programs a killed app left: they hold the ports. */
    void endLeftovers() throws IOException, InterruptedException {
        for (String left : new String[] {folder().getPath() + "/", "^sshd-session"})
            new ProcessBuilder("/system/bin/pkill", "-f", left).start().waitFor();
    }

    private void endSessions() throws IOException, InterruptedException {
        new ProcessBuilder("/system/bin/pkill", "-f", "^sshd-session").start().waitFor();
        runtime.log("ssh sessions ended: a key was taken back");
    }

    void tend(Settings settings) throws IOException, InterruptedException {
        String vpn = settings.access() ? vpnAddress() : null;
        String overVpn = vpn == null ? "" : settings.keys();
        String overBack = settings.back() ? settings.pairedKey() + "\n" + (settings.keysBack() ? settings.keys() : "") : "";
        String wanted = vpn + "\n" + overVpn + "\n" + overBack + "\n" + runtime.usr();
        if (!access.runs(wanted)) {
            // a connection outlives the key it came with and the sshd that took it: end them where a key went
            for (String key : admitted.split("\n"))
                if (!key.isEmpty() && !((settings.access() ? settings.keys() : "") + overBack).contains(key)) { endSessions(); break; }
            admitted = overVpn + overBack;
            if (!admitted.isEmpty()) configureAccess(vpn, overVpn, overBack);
        }
        if (admitted.isEmpty()) access.stop();
        else access.tend(wanted, runtime.usr() + "/bin/sshd", "-D", "-e", "-f", file("sshd_config"));
        if (door != null && (!settings.paired() || door.port != settings.port())) { door.close(); door = null; }
        if (!settings.paired()) { tunnel.stop(); return; }
        blocked = null;
        if (door == null) {
            try {
                door = new Door(settings.port(), new File(folder(), "door"));
            } catch (IOException e) {
                blocked = "127.0.0.1:" + settings.port() + ": " + e.getMessage();
            }
        }
        Settings.Target target = settings.target();
        // a connection this phone lost with its network still holds the port there: have it ended
        if (!tunnel.alive() && tunnel.lastLine().contains("remote port forwarding failed")) {
            try { runtime.output(20, connect(target, new String[0], "free")); } catch (IOException ignored) { }
        }
        String here = file("door") + ":127.0.0.1:" + settings.port(), back = "127.0.0.1:" + settings.backPort() + ":127.0.0.1:" + PORT;
        String[] ways = settings.back() ? new String[] {"-L", here, "-R", back} : new String[] {"-L", here};
        String[] command = connect(target, ways, "hold");
        tunnel.tend(String.join(" ", command), command);
    }

    private String[] connect(Settings.Target target, String[] ways, String what) throws IOException {
        java.util.List<String> command = options(target, "known_hosts", "BatchMode=yes", "ExitOnForwardFailure=yes",
                "PermitLocalCommand=" + (ways.length > 0 ? "yes" : "no"), "LocalCommand=echo " + READY,
                "StreamLocalBindUnlink=yes", "ServerAliveInterval=30", "ServerAliveCountMax=2", "PreferredAuthentications=publickey");
        java.util.Collections.addAll(command, "-i", file("id"));
        java.util.Collections.addAll(command, ways);
        java.util.Collections.addAll(command, target.user + "@" + target.host, what);
        return command.toArray(new String[0]);
    }

    private java.util.List<String> options(Settings.Target target, String hosts, String... more) throws IOException {
        java.util.List<String> command = new java.util.ArrayList<>(java.util.Arrays.asList(runtime.usr() + "/bin/ssh",
                "-F", "/dev/null", "-T", "-p", String.valueOf(target.port), "-o", "IdentitiesOnly=yes",
                "-o", "StrictHostKeyChecking=yes", "-o", "UserKnownHostsFile=" + file(hosts),
                "-o", "GlobalKnownHostsFile=/dev/null", "-o", "ConnectTimeout=15"));
        for (String option : more) java.util.Collections.addAll(command, "-o", option);
        return command;
    }

    static final class Pairing {
        final int port, back;
        /** The key that machine works here with; its Roam's one-time sign-in link, or null. */
        final String key, link;

        Pairing(int port, int back, String key, String link) { this.port = port; this.back = back; this.key = key; this.link = link; }
    }

    /**
     * Pairs with a machine whose host key (as scan gave it) a person trusted: signs in once by password and runs
     * assets/pair.sh there. The key takes the place of the last machine's only when all went well.
     */
    Pairing pair(Settings.Target target, String hostKey, String password, String name) throws IOException, InterruptedException {
        String host = key("host"), values = "phone_name='" + name + "'\nphone_key='" + key("id") + "'\nphone_user='" + user() + "'\nphone_host='"
                + host.substring(0, host.lastIndexOf(' ')) + "'\n";
        File script = new File(folder(), "pair.sh"), ask = new File(folder(), "ask.sh");
        Runtime.write(new File(folder(), "known_hosts.new"), hostKey + "\n");
        Runtime.write(script, values + runtime.asset("pair.sh"));
        Runtime.write(ask, "#!/system/bin/sh\nprintf '%s\\n' \"$PI_ROAM_PASSWORD\"\n");
        ask.setExecutable(true, true);
        java.util.Map<String, String> env = new java.util.HashMap<>();
        env.put("SSH_ASKPASS", ask.getPath());
        env.put("SSH_ASKPASS_REQUIRE", "force");
        env.put("PI_ROAM_PASSWORD", password);
        java.util.List<String> command = options(target, "known_hosts.new", "PubkeyAuthentication=no", "NumberOfPasswordPrompts=1",
                "PreferredAuthentications=password,keyboard-interactive");
        java.util.Collections.addAll(command, target.user + "@" + target.host, "sh -s");
        String said;
        try {
            said = runtime.output(60, script, env, command.toArray(new String[0]));
        } finally {
            script.delete();
            ask.delete();
        }
        java.util.regex.Matcher paired = java.util.regex.Pattern.compile("(?m)^PAIRED ([0-9]{1,5}) ([0-9]{1,5}) (ssh-ed25519 .+)$").matcher(said);
        java.util.regex.Matcher link = java.util.regex.Pattern.compile("(?m)^LINK (\\S+)$").matcher(said);
        if (!paired.find() || Settings.parseKeys(paired.group(3)) == null) throw new IOException(said);
        if (!new File(folder(), "known_hosts.new").renameTo(new File(folder(), "known_hosts"))) throw new IOException("known_hosts");
        return new Pairing(Integer.parseInt(paired.group(1)), Integer.parseInt(paired.group(2)), paired.group(3).trim(), link.find() ? link.group(1) : null);
    }

    boolean accessible() { return access.alive(); }

    /** The tunnel is up, and so is the door to it. */
    boolean tunnelReady() { return door != null && tunnel.ready(); }

    /** A person asked to try again. `answers`: the computer's Roam does, through the tunnel. */
    void retry(boolean answers) {
        Retry what = Retry.of(tunnel.alive(), tunnel.ready(), answers, tunnel.age());
        if (what == Retry.LEAVE) return;
        runtime.log("tunnel tried again");
        tunnel.renew();
    }

    /** ssh is on its way to the computer. */
    boolean tunnelTrying() { return tunnel.alive() && !tunnel.ready() && tunnel.age() < Retry.COMING_UP_MS; }

    String tunnelTrouble() { return blocked != null ? blocked : tunnel.lastLine(); }

    void stop() {
        access.stop();
        tunnel.stop();
        if (door != null) door.close();
        door = null;
    }

    /** This phone's IPv4 address in the VPN, or null without one. */
    String vpnAddress() {
        ConnectivityManager networks = context.getSystemService(ConnectivityManager.class);
        for (Network network : networks.getAllNetworks()) {
            NetworkCapabilities can = networks.getNetworkCapabilities(network);
            LinkProperties link = networks.getLinkProperties(network);
            if (can == null || link == null || !can.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            for (LinkAddress address : link.getLinkAddresses())
                if (address.getAddress() instanceof Inet4Address) return address.getAddress().getHostAddress();
        }
        return null;
    }

    /** The account sshd knows this app by: Android names an app's user after its uid. */
    static String user() {
        int uid = android.os.Process.myUid();
        return "u" + uid / 100_000 + "_a" + (uid % 100_000 - 10_000);
    }

    private void configureAccess(String vpn, String overVpn, String overBack) throws IOException, InterruptedException {
        key("host");
        String usr = runtime.usr();
        Runtime.write(new File(folder(), "keys-vpn"), overVpn);
        Runtime.write(new File(folder(), "keys-back"), overBack);
        new File(folder(), "authorized_keys").delete(); // before 0.6, one for both ways
        // sshd starts Android's sh; this gives what came in our environment and bash
        Runtime.write(new File(folder(), "shell.sh"), runtime.environmentScript() + "cd \"$HOME\"\n"
                + "if [ -n \"$SSH_ORIGINAL_COMMAND\" ]; then exec '" + usr + "/bin/bash' -c \"$SSH_ORIGINAL_COMMAND\"; fi\n"
                + "exec '" + usr + "/bin/bash' -l\n");
        Runtime.write(new File(folder(), "sshd_config"), String.join("\n",
                (overVpn.isEmpty() ? "" : "ListenAddress " + vpn + "\n") + (overBack.isEmpty() ? "" : "ListenAddress 127.0.0.1\n")
                        + "Port " + PORT, "HostKey " + file("host"), "PidFile none",
                "AuthorizedKeysFile none",
                // it checks every parent's owner, and Android's /data/data belongs to system; ours is 0700
                "StrictModes no",
                "AuthenticationMethods publickey", "PasswordAuthentication no", "KbdInteractiveAuthentication no",
                "AllowUsers " + user(), "DisableForwarding yes", "PermitUserRC no", "LoginGraceTime 20", "MaxAuthTries 3",
                "SshdSessionPath " + usr + "/libexec/sshd-session", "SshdAuthPath " + usr + "/libexec/sshd-auth",
                "SetEnv LD_LIBRARY_PATH=" + usr + "/lib", "ForceCommand . '" + file("shell.sh") + "'",
                "ClientAliveInterval 60", "PrintMotd no",
                (overVpn.isEmpty() ? "" : "Match LocalAddress " + vpn + "\n  AuthorizedKeysFile " + file("keys-vpn") + "\n")
                        + (overBack.isEmpty() ? "" : "Match LocalAddress 127.0.0.1\n  AuthorizedKeysFile " + file("keys-back") + "\n")));
    }

    private synchronized String key(String name) throws IOException, InterruptedException {
        File key = new File(folder(), name), shown = new File(folder(), name + ".pub");
        if (!shown.isFile()) {
            key.delete();
            runtime.output(20, runtime.usr() + "/bin/ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "pi-roam-phone", "-f", key.getPath());
        }
        return Runtime.read(shown);
    }

    /** The host key a machine shows now, to be compared by a person before trust() keeps it. */
    String scan(Settings.Target target) throws IOException, InterruptedException {
        String lines = runtime.output(25, "/system/bin/sh", "-c", "exec \"$0\" -T 10 -t ed25519 -p \"$1\" \"$2\" 2>/dev/null",
                runtime.usr() + "/bin/ssh-keyscan", String.valueOf(target.port), target.host);
        if (lines == null || lines.isEmpty()) throw new IOException(target.host + ":" + target.port + " …");
        return lines;
    }

    String fingerprint(String keyLines) throws IOException, InterruptedException {
        File scanned = new File(folder(), "scanned");
        Runtime.write(scanned, keyLines + "\n");
        try {
            return runtime.output(10, runtime.usr() + "/bin/ssh-keygen", "-l", "-f", scanned.getPath());
        } finally {
            scanned.delete();
        }
    }

    /** Whether a machine is the one paired last. */
    boolean trusted(String hostKey) throws IOException { return hostKey.equals(Runtime.read(new File(folder(), "known_hosts"))); }

    void forget() throws IOException { new File(folder(), "known_hosts").delete(); }

    private static String hostPrint; // it never changes while the app is installed

    String hostFingerprint() throws IOException, InterruptedException {
        if (hostPrint != null) return hostPrint;
        key("host");
        return hostPrint = runtime.output(10, runtime.usr() + "/bin/ssh-keygen", "-l", "-f", file("host.pub"));
    }

    private File folder() throws IOException { return runtime.folder("ssh"); }

    private String file(String name) throws IOException { return new File(folder(), name).getPath(); }
}
