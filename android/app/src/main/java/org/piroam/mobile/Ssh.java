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
 * SSH both ways, each one program kept running by the service's looks:
 * the access lets another Roam use this phone as a machine; the tunnel brings another Roam's page to this phone.
 *
 * The access listens on the VPN's address alone (NetBird, Tailscale), never on Wi-Fi, takes keys only, and stops while
 * there is no VPN. Whoever has such a key works as this app: with all of this phone's Roam, nothing else of the phone.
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
            process.getOutputStream().close();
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
        String address = settings.access() ? vpnAddress() : null;
        if (address == null) access.stop();
        else {
            configureAccess(address, settings.keys());
            access.tend(address + settings.keys() + runtime.usr(), runtime.usr() + "/bin/sshd", "-D", "-e", "-f", file("sshd_config"));
        }
        if (!settings.central()) tunnel.stop();
        else {
            Settings.Target target = settings.target();
            String forward = "127.0.0.1:" + settings.port() + ":127.0.0.1:" + settings.port();
            publicKey();
            tunnel.tend(target.user + "@" + target.host + ":" + target.port + " " + forward, runtime.usr() + "/bin/ssh",
                    "-F", "/dev/null", "-N", "-T", "-L", forward, "-i", file("id"), "-p", String.valueOf(target.port),
                    "-o", "IdentitiesOnly=yes", "-o", "BatchMode=yes", "-o", "ExitOnForwardFailure=yes",
                    "-o", "StrictHostKeyChecking=yes", "-o", "UserKnownHostsFile=" + file("known_hosts"),
                    "-o", "GlobalKnownHostsFile=/dev/null", "-o", "ConnectTimeout=15",
                    "-o", "ServerAliveInterval=30", "-o", "ServerAliveCountMax=3", target.user + "@" + target.host);
        }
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

    private void configureAccess(String address, String keys) throws IOException, InterruptedException {
        key("host");
        String usr = runtime.usr();
        Runtime.write(new File(folder(), "authorized_keys"), keys);
        // sshd starts Android's sh; this gives what came in our environment and bash
        Runtime.write(new File(folder(), "shell.sh"), runtime.environmentScript() + "cd \"$HOME\"\n"
                + "if [ -n \"$SSH_ORIGINAL_COMMAND\" ]; then exec '" + usr + "/bin/bash' -c \"$SSH_ORIGINAL_COMMAND\"; fi\n"
                + "exec '" + usr + "/bin/bash' -l\n");
        Runtime.write(new File(folder(), "sshd_config"), String.join("\n",
                "ListenAddress " + address, "Port " + PORT, "HostKey " + file("host"), "PidFile none",
                "AuthorizedKeysFile " + file("authorized_keys"),
                // it checks every parent's owner, and Android's /data/data belongs to system; ours is 0700
                "StrictModes no",
                "AuthenticationMethods publickey", "PasswordAuthentication no", "KbdInteractiveAuthentication no",
                "AllowUsers " + user(), "DisableForwarding yes", "PermitUserRC no", "LoginGraceTime 20", "MaxAuthTries 3",
                "SshdSessionPath " + usr + "/libexec/sshd-session", "SshdAuthPath " + usr + "/libexec/sshd-auth",
                "SetEnv LD_LIBRARY_PATH=" + usr + "/lib", "ForceCommand . '" + file("shell.sh") + "'",
                "ClientAliveInterval 60", "PrintMotd no", "PrintLastLog no", ""));
    }

    /** What the other machine's ~/.ssh/authorized_keys needs: this phone may open the tunnel there and nothing else. */
    String tunnelKeyLine(int port) throws IOException, InterruptedException {
        // restrict alone still lets the key run commands
        return "restrict,command=\"/bin/false\",port-forwarding,permitopen=\"127.0.0.1:" + port + "\" " + publicKey();
    }

    private String publicKey() throws IOException, InterruptedException { return key("id"); }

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
