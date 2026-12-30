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
 * A tunnel is this phone's connection to a machine it was paired with, one for each. It carries that machine's Roam here and, on
 * the way back, that machine's work on this phone: a port there (Machine.backPort), on its loopback, is the access here.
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
    private String admitted = ""; // the keys the running access lets in
    private final Child access = new Child("ssh access");
    private final java.util.Map<Integer, Tunnel> tunnels = new java.util.HashMap<>(); // by the machine's id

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

    /** The way to one paired machine, and the door its page is at. */
    private final class Tunnel {
        private final Child child;
        private Door door;
        private String blocked; // why this app has not got the door's port, or null

        Tunnel(int id) { child = new Child("tunnel " + id); }

        void tend(Settings.Machine machine) throws IOException, InterruptedException {
            blocked = null;
            String inside = "door-" + machine.id;
            if (door == null) {
                try {
                    door = new Door(machine.here, machine.port, new File(folder(), inside));
                } catch (IOException e) {
                    blocked = "127.0.0.1:" + machine.here + ": " + e.getMessage();
                }
            }
            // a connection this phone lost with its network still holds the port there: have it ended
            if (!child.alive() && child.lastLine().contains("remote port forwarding failed")) {
                try { runtime.output(20, connect(machine, new String[0], "free")); } catch (IOException ignored) { }
            }
            String here = file(inside) + ":127.0.0.1:" + machine.port, back = "127.0.0.1:" + machine.backPort + ":127.0.0.1:" + PORT;
            String[] ways = machine.back ? new String[] {"-L", here, "-R", back} : new String[] {"-L", here};
            String[] command = connect(machine, ways, "hold");
            child.tend(String.join(" ", command), command);
        }

        void stop() {
            child.stop();
            if (door != null) door.close();
            door = null;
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
        java.util.List<Settings.Machine> machines = settings.machines();
        String overBack = "";
        for (Settings.Machine machine : machines) if (machine.back) overBack += machine.key + "\n";
        if (settings.keysBack()) overBack += settings.keys();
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
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (Settings.Machine machine : machines) ids.add(machine.id);
        for (java.util.Iterator<java.util.Map.Entry<Integer, Tunnel>> each = tunnels.entrySet().iterator(); each.hasNext(); ) {
            java.util.Map.Entry<Integer, Tunnel> tunnel = each.next();
            if (ids.contains(tunnel.getKey())) continue;
            tunnel.getValue().stop();
            each.remove();
        }
        for (Settings.Machine machine : machines) {
            Tunnel tunnel = tunnels.get(machine.id);
            if (tunnel == null) tunnels.put(machine.id, tunnel = new Tunnel(machine.id));
            tunnel.tend(machine);
        }
    }

    private String[] connect(Settings.Machine machine, String[] ways, String what) throws IOException {
        Settings.Target target = machine.target;
        java.util.List<String> command = options(target, hosts(machine.id).getName(), "BatchMode=yes", "ExitOnForwardFailure=yes",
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
     * assets/pair.sh there. Nothing of the machines paired so far changes here; keep() ends it.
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
        return new Pairing(Integer.parseInt(paired.group(1)), Integer.parseInt(paired.group(2)), paired.group(3).trim(), link.find() ? link.group(1) : null);
    }

    boolean accessible() { return access.alive(); }

    /** The tunnel is up, and so is the door to it. */
    boolean tunnelReady(int id) {
        Tunnel tunnel = tunnels.get(id);
        return tunnel != null && tunnel.door != null && tunnel.child.ready();
    }

    /** A person asked to try again. `answers`: the computer's Roam does, through the tunnel. */
    void retry(int id, boolean answers) {
        Tunnel tunnel = tunnels.get(id);
        if (tunnel == null) return;
        Child child = tunnel.child;
        Retry what = Retry.of(child.alive(), child.ready(), answers, child.age());
        if (what == Retry.LEAVE) return;
        runtime.log("tunnel tried again");
        child.renew();
    }

    /** ssh is on its way to the computer. */
    boolean tunnelTrying(int id) {
        Tunnel tunnel = tunnels.get(id);
        return tunnel != null && tunnel.child.alive() && !tunnel.child.ready() && tunnel.child.age() < Retry.COMING_UP_MS;
    }

    String tunnelTrouble(int id) {
        Tunnel tunnel = tunnels.get(id);
        return tunnel == null ? "" : tunnel.blocked != null ? tunnel.blocked : tunnel.child.lastLine();
    }

    void stop() {
        access.stop();
        for (Tunnel tunnel : tunnels.values()) tunnel.stop();
        tunnels.clear();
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

    /** Whether the machine with this id showed the same host key when it was paired, at whichever address. */
    boolean trusted(int id, String hostKey) throws IOException {
        File hosts = hosts(id);
        return hosts.isFile() && material(hostKey).equals(material(Runtime.read(hosts)));
    }

    private static String material(String line) { return line.trim().substring(line.trim().indexOf(' ') + 1); }

    /** The host key trusted while pairing is the one of the machine kept with this id. */
    void keep(int id) throws IOException {
        if (!new File(folder(), "known_hosts.new").renameTo(hosts(id))) throw new IOException("known_hosts");
    }

    void forget(int id) throws IOException { hosts(id).delete(); }

    private File hosts(int id) throws IOException {
        File hosts = new File(folder(), "known_hosts-" + id), only = new File(folder(), "known_hosts");
        if (id == 1 && !hosts.exists() && only.exists()) only.renameTo(hosts); // until 0.7, of the one machine
        return hosts;
    }

    private static String hostPrint; // it never changes while the app is installed

    String hostFingerprint() throws IOException, InterruptedException {
        if (hostPrint != null) return hostPrint;
        key("host");
        return hostPrint = runtime.output(10, runtime.usr() + "/bin/ssh-keygen", "-l", "-f", file("host.pub"));
    }

    private File folder() throws IOException { return runtime.folder("ssh"); }

    private String file(String name) throws IOException { return new File(folder(), name).getPath(); }
}
