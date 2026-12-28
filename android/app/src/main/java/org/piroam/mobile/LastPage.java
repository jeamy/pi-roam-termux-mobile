package org.piroam.mobile;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which of Roam's addresses may be kept, to open it there again. Its own form (Pi Roam's docs/page.md, "The address and
 * links"): home, an app's piece of it, and a place, with the app or the view that shows it. Whatever else an address
 * holds, a sign-in above all, is not kept.
 */
final class LastPage {
    private static final int LONGEST = 2000;
    private static final Pattern PATH = Pattern.compile("/|/(?:-|w)(?:/(?:[A-Za-z0-9._~!$&'()*+,;=:@-]|%[0-9A-Fa-f]{2})+)+");
    private static final Pattern ID = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");

    private LastPage() { }

    /** The path and query of `url` to keep, or null. */
    static String of(String url, String origin) {
        if (url == null || url.length() > LONGEST || !url.startsWith(origin + "/")) return null;
        String rest = url.substring(origin.length());
        if (rest.indexOf('#') >= 0) return null;
        int mark = rest.indexOf('?');
        String path = mark < 0 ? rest : rest.substring(0, mark);
        if (!PATH.matcher(path).matches()) return null;
        for (String segment : path.split("/")) {
            String plain = segment.replaceAll("(?i)%2e", ".");
            if (plain.equals(".") || plain.equals("..") || segment.toLowerCase(java.util.Locale.ROOT).matches(".*%(2f|5c|0[0-9a-f]|1[0-9a-f]|7f).*")) return null;
        }
        String kept = "";
        if (mark >= 0) {
            for (String pair : rest.substring(mark + 1).split("&")) {
                int equals = pair.indexOf('=');
                String name = equals < 0 ? pair : pair.substring(0, equals), value = equals < 0 ? "" : pair.substring(equals + 1);
                if (name.equals("modal")) continue; // a sheet over the page: the page below is the one
                Matcher id = ID.matcher(value);
                if (!name.equals("app") && !name.equals("view") || !kept.isEmpty() || value.length() > 200 || !id.matches()) return null;
                kept = "?" + name + "=" + value;
            }
        }
        return path + kept;
    }

    /** What was kept, checked again: another version may have written it. */
    static String kept(String stored, String origin) {
        String good = stored == null ? null : of(origin + stored, origin);
        return good == null ? "/" : good;
    }
}
