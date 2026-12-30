package org.piroam.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the person chose; the service reads it anew at every look (RoamService.poke after a change). */
final class Settings {
    private static final Pattern TARGET = Pattern.compile("([A-Za-z0-9_][A-Za-z0-9_.-]*)@([A-Za-z0-9][A-Za-z0-9.-]*)(?::([0-9]{1,5}))?");
    private static final Pattern KEY = Pattern.compile("(ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp(256|384|521)|sk-[a-z0-9@.-]+) [A-Za-z0-9+/]+=*( [^\\x00-\\x1f]*)?");

    final SharedPreferences store;

    Settings(Context context) {
        store = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        migrate(context);
    }

    /** "de", "en", or "" for the phone's language. */
    static String language(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("language", "");
    }

    /** The context a part of the app runs in, in the language chosen; the page's "browser language" follows it. */
    static Context inLanguage(Context context) {
        String language = language(context);
        android.os.LocaleList phone = android.content.res.Resources.getSystem().getConfiguration().getLocales();
        android.os.LocaleList locales = phone;
        if (!language.isEmpty()) {
            java.util.Locale first = java.util.Locale.forLanguageTag(language);
            // keep the phone's own variant (de-AT) where it has one
            for (int i = phone.size() - 1; i >= 0; i--) if (phone.get(i).getLanguage().equals(language)) first = phone.get(i);
            locales = new android.os.LocaleList(first);
        }
        android.os.LocaleList.setDefault(locales);
        android.content.res.Configuration configuration = new android.content.res.Configuration();
        configuration.setLocales(locales);
        return context.createConfigurationContext(configuration);
    }

    /** A paired computer. Its id is never given again, nor its port here: what a page kept there stays that computer's. */
    static final class Machine {
        final int id;
        /** The tab's name, the person's own. */
        final String title;
        /** user@host[:port] as entered. */
        final String address;
        final Target target;
        /** The key it works on this phone with. */
        final String key;
        /** Its Roam's port there, and the port of this phone its page is at. */
        final int port, here;
        /** What ssh and Roam there call this phone, and the port there that leads back here. */
        final String name;
        final int backPort;
        /** It may work on this phone, through the tunnel. */
        final boolean back;

        Machine(int id, String title, String address, String key, int port, int here, String name, int backPort, boolean back) {
            this.id = id; this.title = title; this.address = address; target = parse(address); this.key = key;
            this.port = port; this.here = here; this.name = name; this.backPort = backPort; this.back = back;
        }

        String origin() { return "http://127.0.0.1:" + here; }
    }

    /** The paired computers, in the order of their tabs: the tunnel to each is kept, whichever Roam shows. */
    List<Machine> machines() {
        List<Machine> machines = new ArrayList<>();
        for (String id : store.getString("machines", "").split(",")) {
            Machine machine = id.isEmpty() ? null : read(Integer.parseInt(id));
            if (machine != null) machines.add(machine);
        }
        return machines;
    }

    Machine machine(int id) {
        for (Machine machine : machines()) if (machine.id == id) return machine;
        return null;
    }

    /** The computer whose Roam shows, or null for this phone's. */
    Machine shown() { return machine(store.getInt("shown", 0)); }

    boolean paired() { return !machines().isEmpty(); }

    private Machine read(int id) {
        String at = "machine." + id + ".";
        Machine machine = new Machine(id, store.getString(at + "title", ""), store.getString(at + "target", ""), store.getString(at + "key", ""),
                store.getInt(at + "port", 8799), store.getInt(at + "here", 0), store.getString(at + "name", "pi-roam-phone"),
                store.getInt(at + "backPort", 8022), store.getBoolean(at + "back", true));
        return machine.target == null || machine.key.isEmpty() || machine.here == 0 ? null : machine;
    }

    private static void write(SharedPreferences.Editor store, Machine machine) {
        String at = "machine." + machine.id + ".";
        store.putString(at + "title", machine.title).putString(at + "target", machine.address).putString(at + "key", machine.key)
                .putInt(at + "port", machine.port).putInt(at + "here", machine.here).putString(at + "name", machine.name)
                .putInt(at + "backPort", machine.backPort).putBoolean(at + "back", machine.back);
    }

    private static void erase(SharedPreferences.Editor store, int id) {
        for (String part : new String[] {"title", "target", "key", "port", "here", "name", "backPort", "back"}) store.remove("machine." + id + "." + part);
    }

    /** An id for a computer about to be kept, given once ever. */
    int nextId() {
        synchronized (Settings.class) {
            int id = store.getInt("lastId", 0) + 1;
            // past the port the one computer of before 0.8 had, wherever that was
            while (used(hereFor(id))) id++;
            store.edit().putInt("lastId", id).commit();
            return id;
        }
    }

    private boolean used(int here) {
        if (left().contains("http://127.0.0.1:" + here)) return true;
        for (Machine machine : machines()) if (machine.here == here) return true;
        return false;
    }

    /** The port of this phone for a new computer's page: not one another computer's ever was, nor this phone's Roam's. */
    static int hereFor(int id) { return 8800 + id; }

    /** Keeps a computer, in the place of the one with the id `instead`, or last. */
    void keep(Machine machine, int instead) {
        synchronized (Settings.class) {
            Machine before = machine(instead);
            SharedPreferences.Editor edit = store.edit();
            write(edit, machine);
            edit.putString("machines", placed(store.getString("machines", ""), machine.id, before == null ? 0 : before.id));
            if (before != null && before.id != machine.id) { erase(edit, before.id); leave(edit, before); }
            edit.commit();
        }
    }

    /** The list of ids with `id` where `instead` was, else where it is already, else last. */
    static String placed(String ids, int id, int instead) {
        List<String> list = new ArrayList<>();
        for (String each : ids.split(",")) if (!each.isEmpty()) list.add(each);
        String own = String.valueOf(id);
        int at = list.indexOf(String.valueOf(instead));
        if (at >= 0 && !list.contains(own)) list.set(at, own);
        if (!list.contains(own)) list.add(own);
        return String.join(",", list);
    }

    void forget(Machine machine) {
        synchronized (Settings.class) {
            List<String> left = new ArrayList<>();
            for (Machine each : machines()) if (each.id != machine.id) left.add(String.valueOf(each.id));
            SharedPreferences.Editor edit = store.edit().putString("machines", String.join(",", left));
            erase(edit, machine.id);
            leave(edit, machine);
            if (store.getInt("shown", 0) == machine.id) edit.putInt("shown", 0);
            edit.commit();
        }
    }

    /** Its page's sign-in is to go as soon as there is a browser to do it (MainActivity.clean). */
    private void leave(SharedPreferences.Editor edit, Machine machine) {
        Set<String> origins = left();
        origins.add(machine.origin());
        edit.putStringSet("left", origins);
    }

    Set<String> left() { return new HashSet<>(store.getStringSet("left", new HashSet<>())); }

    void cleaned(String origin) {
        synchronized (Settings.class) {
            Set<String> origins = left();
            if (origins.remove(origin)) store.edit().putStringSet("left", origins).commit();
        }
    }

    void rename(int id, String title) { store.edit().putString("machine." + id + ".title", title).commit(); }

    void back(int id, boolean on) { store.edit().putBoolean("machine." + id + ".back", on).commit(); }

    /** Until 0.7 there was one computer: it becomes the first, at the same port, so its page stays signed in. */
    private void migrate(Context context) {
        synchronized (Settings.class) {
            if (!store.contains("pairedKey")) return;
            int port = store.getInt("port", 8799);
            Machine only = new Machine(1, inLanguage(context).getString(R.string.computer), store.getString("target", ""), store.getString("pairedKey", ""),
                    port, port, store.getString("name", "pi-roam-phone"), store.getInt("backPort", 8022), store.getBoolean("back", true));
            SharedPreferences.Editor edit = store.edit();
            if (only.target != null && !only.key.isEmpty()) {
                write(edit, only);
                edit.putString("machines", "1").putInt("lastId", 1).putInt("shown", store.getBoolean("central", false) ? 1 : 0);
            }
            for (String old : new String[] {"pairedKey", "target", "port", "name", "backPort", "back", "central", "epoch"}) edit.remove(old);
            edit.commit();
        }
    }

    /** What a person may call a tab: one short line. The empty string for what is none. */
    static String title(String text) {
        String title = text.trim().replaceAll("\\s+", " ");
        return title.length() > 24 || title.matches(".*\\p{Cntrl}.*") ? "" : title;
    }

    /** Another computer than `id` has this name already. */
    boolean titled(String title, int id) {
        for (Machine machine : machines()) if (machine.id != id && machine.title.equalsIgnoreCase(title)) return true;
        return false;
    }

    /** Some computer may work on this phone. */
    boolean back() {
        for (Machine machine : machines()) if (machine.back) return true;
        return false;
    }

    /** Runs a Roam on this phone; always while it is the one shown. */
    boolean local() { return shown() == null || store.getBoolean("local", true); }

    /** Lets machines with a key in keys() work on this phone over the VPN. */
    boolean access() { return store.getBoolean("access", false) && !keys().isEmpty(); }

    /** The keys of keys() work through the paired computers' ways back, too, not on the VPN alone. */
    boolean keysBack() { return back() && access() && store.getBoolean("keysBack", false); }

    String keys() { return store.getString("keys", ""); }

    /** What a computer paired next is to call this phone, unless the person says otherwise. */
    String phoneName() {
        List<Machine> machines = machines();
        return machines.isEmpty() ? ownName() : machines.get(0).name;
    }

    private static String ownName() {
        String name = android.os.Build.MODEL.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return isName(name) ? name : "pi-roam-phone";
    }

    /** A host name for an ssh config, and safe in a shell command and as a file's name. */
    static boolean isName(String name) { return name.matches("[a-z0-9][a-z0-9-]{0,30}") && !name.equals("tunnel") && !name.equals("tmp"); }

    /** The Roam's that shows. */
    String origin() { return origin(shown()); }

    /** A computer's, or this phone's for null. */
    static String origin(Machine machine) { return machine == null ? "http://127.0.0.1:" + Runtime.PORT : machine.origin(); }

    static final class Target {
        final String user, host;
        final int port;

        Target(String user, String host, int port) { this.user = user; this.host = host; this.port = port; }
    }

    /** user@host[:port], or null. Neither part can start with a dash, so neither can be read as an option. */
    static Target parse(String text) {
        Matcher match = TARGET.matcher(text.trim());
        if (!match.matches()) return null;
        int port = match.group(3) == null ? 22 : Integer.parseInt(match.group(3));
        return port < 1 || port > 65535 ? null : new Target(match.group(1), match.group(2), port);
    }

    /** Public keys, one a line, without options; null when a line is none. */
    static String parseKeys(String text) {
        StringBuilder keys = new StringBuilder();
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            if (!KEY.matcher(line).matches()) return null;
            keys.append(line).append('\n');
        }
        return keys.toString();
    }
}
