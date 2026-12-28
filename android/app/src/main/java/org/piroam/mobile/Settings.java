package org.piroam.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the person chose; the service reads it anew at every look (RoamService.poke after a change). */
final class Settings {
    private static final Pattern TARGET = Pattern.compile("([A-Za-z0-9_][A-Za-z0-9_.-]*)@([A-Za-z0-9][A-Za-z0-9.-]*)(?::([0-9]{1,5}))?");
    private static final Pattern KEY = Pattern.compile("(ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp(256|384|521)|sk-[a-z0-9@.-]+) [A-Za-z0-9+/]+=*( [^\\x00-\\x1f]*)?");

    final SharedPreferences store;

    Settings(Context context) { store = context.getSharedPreferences("settings", Context.MODE_PRIVATE); }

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

    /** Shows the Roam on another machine instead of this phone's. */
    boolean central() { return store.getBoolean("central", false) && paired(); }

    /** A machine was paired (Ssh.pair): the tunnel to it is kept, whichever Roam shows. */
    boolean paired() { return !pairedKey().isEmpty() && target() != null; }

    /** The key the paired machine works on this phone with. */
    String pairedKey() { return store.getString("pairedKey", ""); }

    /** Lets the paired machine work on this phone, through the tunnel. */
    boolean back() { return paired() && store.getBoolean("back", true); }

    /** Runs a Roam on this phone; always while it is the one shown. */
    boolean local() { return !central() || store.getBoolean("local", true); }

    /** Lets machines with a key in keys() work on this phone over the VPN. */
    boolean access() { return store.getBoolean("access", false) && !keys().isEmpty(); }

    /** The keys of keys() work through the paired machine's way back, too, not on the VPN alone. */
    boolean keysBack() { return back() && access() && store.getBoolean("keysBack", false); }

    /** Counts the changes after which nothing a page kept may be used again: another machine, or none. */
    int epoch() { return store.getInt("epoch", 0); }

    String keys() { return store.getString("keys", ""); }

    Target target() { return parse(store.getString("target", "")); }

    /** The other Roam's port there, and the tunnel's end here. */
    int port() { return store.getInt("port", 8799); }

    /** What ssh and Roam on the paired machine call this phone, and the port there that leads back here. */
    String name() { return store.getString("name", paired() ? "pi-roam-phone" : ownName()); }

    int backPort() { return store.getInt("backPort", 8022); }

    private static String ownName() {
        String name = android.os.Build.MODEL.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return isName(name) ? name : "pi-roam-phone";
    }

    /** A host name for an ssh config, and safe in a shell command and as a file's name. */
    static boolean isName(String name) { return name.matches("[a-z0-9][a-z0-9-]{0,30}") && !name.equals("tunnel") && !name.equals("tmp"); }

    String origin() { return origin(central()); }

    String origin(boolean central) { return "http://127.0.0.1:" + (central ? port() : Runtime.PORT); }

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
