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
 * a person let other machines in; never on Wi-Fi. It takes keys only. Whoever has one works as this app: with all of
 * this phone's Roam, nothing else of the phone.
 */
final class Ssh {
    static final int PORT = 8022;

    private final Context context;
    private final Runtime runtime;
    private final Child access = new Child("ssh access"), tunnel = new Child("tunnel");

    Ssh(Context context, Runtime runtime) { this.context = context; this.runtime = runtime; }

    /** One program: started when wanted, again after it ended (5 s doubling to a minute), anew when its settings change. */
    private final class Child {
        private final String name;
        private Process process;
        private String running;
        private long next, pause = 5000, since;

        Child(String name) { this.name = name; }

        boolean alive() { return process != null && process.isAlive(); }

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
            since = now;
            runtime.log(name + " started");
        }

        String lastLine() {
            try {
                String said = Runtime.read(log());
                return said == null ? "" : said.substring(said.lastIndexOf('\n') + 1);
            } catch (IOException e) {
                return "";
            }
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
        new ProcessBuilder("/system/bin/pkill", "-f", folder().getPath() + "/").start().waitFor();
    }

    void tend(Settings settings) throws IOException, InterruptedException {
        String vpn = settings.access() ? vpnAddress() : null;
        String listen = (vpn == null ? "" : "ListenAddress " + vpn + "\n") + (settings.back() ? "ListenAddress 127.0.0.1\n" : "");
        String keys = (settings.access() ? settings.keys() : "") + (settings.back() ? settings.pairedKey() + "\n" : "");
        if (listen.isEmpty()) access.stop();
        else {
            configureAccess(listen, keys);
            access.tend(listen + keys + runtime.usr(), runtime.usr() + "/bin/sshd", "-D", "-e", "-f", file("sshd_config"));
        }
        if (!settings.paired()) { tunnel.stop(); return; }
        Settings.Target target = settings.target();
        // a connection this phone lost with its network still holds the port there: have it ended
        if (!tunnel.alive() && tunnel.lastLine().contains("remote port forwarding failed")) {
            try { runtime.output(20, connect(target, new String[0], "free")); } catch (IOException ignored) { }
        }
        String here = "127.0.0.1:" + settings.port(), back = "127.0.0.1:" + settings.backPort() + ":127.0.0.1:" + PORT;
        String[] ways = settings.back() ? new String[] {"-L", here + ":" + here, "-R", back} : new String[] {"-L", here + ":" + here};
        String[] command = connect(target, ways, "hold");
        tunnel.tend(String.join(" ", command), command);
    }

    private String[] connect(Settings.Target target, String[] ways, String what) throws IOException {
        java.util.List<String> command = options(target, "BatchMode=yes", "ExitOnForwardFailure=yes",
                "ServerAliveInterval=30", "ServerAliveCountMax=2", "PreferredAuthentications=publickey");
        java.util.Collections.addAll(command, "-i", file("id"));
        java.util.Collections.addAll(command, ways);
        java.util.Collections.addAll(command, target.user + "@" + target.host, what);
        return command.toArray(new String[0]);
    }

    private java.util.List<String> options(Settings.Target target, String... more) throws IOException {
        java.util.List<String> command = new java.util.ArrayList<>(java.util.Arrays.asList(runtime.usr() + "/bin/ssh",
                "-F", "/dev/null", "-T", "-p", String.valueOf(target.port), "-o", "IdentitiesOnly=yes",
                "-o", "StrictHostKeyChecking=yes", "-o", "UserKnownHostsFile=" + file("known_hosts"),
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

    /** Pairs with a machine whose host key a person trusted: signs in once by password and runs assets/pair.sh there. */
    Pairing pair(Settings.Target target, String password, String name) throws IOException, InterruptedException {
        String host = key("host"), values = "phone_name='" + name + "'\nphone_key='" + key("id") + "'\nphone_user='" + user() + "'\nphone_host='"
                + host.substring(0, host.lastIndexOf(' ')) + "'\n";
        File script = new File(folder(), "pair.sh"), ask = new File(folder(), "ask.sh");
        Runtime.write(script, values + runtime.asset("pair.sh"));
        Runtime.write(ask, "#!/system/bin/sh\nprintf '%s\\n' \"$PI_ROAM_PASSWORD\"\n");
        ask.setExecutable(true, true);
        java.util.Map<String, String> env = new java.util.HashMap<>();
        env.put("SSH_ASKPASS", ask.getPath());
        env.put("SSH_ASKPASS_REQUIRE", "force");
        env.put("PI_ROAM_PASSWORD", password);
        java.util.List<String> command = options(target, "PubkeyAuthentication=no", "NumberOfPasswordPrompts=1",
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
        return new Pairing(Integer.parseInt(paired.group(1)), Integer.parseInt(paired.group(2)), paired.group(3).trim(), link.find() ? link.group(1) : null);
    }

    boolean accessible() { return access.alive(); }

    String tunnelTrouble() { return tunnel.lastLine(); }

    void stop() { access.stop(); tunnel.stop(); }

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

    private void configureAccess(String listen, String keys) throws IOException, InterruptedException {
        key("host");
        String usr = runtime.usr();
        Runtime.write(new File(folder(), "authorized_keys"), keys);
        // sshd starts Android's sh; this gives what came in our environment and bash
        Runtime.write(new File(folder(), "shell.sh"), runtime.environmentScript() + "cd \"$HOME\"\n"
                + "if [ -n \"$SSH_ORIGINAL_COMMAND\" ]; then exec '" + usr + "/bin/bash' -c \"$SSH_ORIGINAL_COMMAND\"; fi\n"
                + "exec '" + usr + "/bin/bash' -l\n");
        Runtime.write(new File(folder(), "sshd_config"), String.join("\n",
                listen + "Port " + PORT, "HostKey " + file("host"), "PidFile none",
                "AuthorizedKeysFile " + file("authorized_keys"),
                // it checks every parent's owner, and Android's /data/data belongs to system; ours is 0700
                "StrictModes no",
                "AuthenticationMethods publickey", "PasswordAuthentication no", "KbdInteractiveAuthentication no",
                "AllowUsers " + user(), "DisableForwarding yes", "PermitUserRC no", "LoginGraceTime 20", "MaxAuthTries 3",
                "SshdSessionPath " + usr + "/libexec/sshd-session", "SshdAuthPath " + usr + "/libexec/sshd-auth",
                "SetEnv LD_LIBRARY_PATH=" + usr + "/lib", "ForceCommand . '" + file("shell.sh") + "'",
                "ClientAliveInterval 60", "PrintMotd no", ""));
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

    void trust(String keyLines) throws IOException { Runtime.write(new File(folder(), "known_hosts"), keyLines + "\n"); }

    String hostFingerprint() throws IOException, InterruptedException {
        key("host");
        return runtime.output(10, runtime.usr() + "/bin/ssh-keygen", "-l", "-f", file("host.pub"));
    }

    private File folder() throws IOException { return runtime.folder("ssh"); }

    private String file(String name) throws IOException { return new File(folder(), name).getPath(); }
}
