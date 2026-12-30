package org.piroam.mobile;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The app's log as events to pass on: only lines of a form known here, and of those the time, the kind and numbers, never
 * their text. A line that is none of them, or has anything more to it, is not there.
 */
final class Diagnosis {
    enum Event {
        STARTED("service started|service started again", R.string.event_started),
        RESTARTED("service restarted by Android", R.string.event_restarted),
        STOPPED("stopped by the user", R.string.event_stopped),
        SERVER("the server runs, after (\\d{1,9}) ms", R.string.event_server),
        SERVER_FAILED("start \\d{1,2} failed: .*", R.string.event_server_failed),
        INSTALLED("installed [0-9a-f]{12}", R.string.event_installed),
        UPDATE_FAILED("update failed: .*", R.string.event_update_failed),
        TUNNEL("tunnel(?: \\d{1,9})? started", R.string.event_tunnel),
        TUNNEL_ENDED("tunnel(?: \\d{1,9})? ended: .*", R.string.event_tunnel_ended),
        GAP("no look for (\\d{1,9}) s(?:: the phone slept)?", R.string.event_gap);

        final Pattern form;
        final int text;

        Event(String form, int text) { this.form = Pattern.compile(form); this.text = text; }
    }

    static final class Entry {
        final String time;
        final Event event;
        /** Milliseconds of a start, seconds of a gap; -1 without one. */
        final long number;
        /** Why a tunnel or a start ended, as a kind. */
        final Trouble trouble;

        Entry(String time, Event event, long number, Trouble trouble) { this.time = time; this.event = event; this.number = number; this.trouble = trouble; }
    }

    private static final Pattern LINE = Pattern.compile("(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d) (.*)");

    private Diagnosis() { }

    static List<Entry> of(String log) {
        List<Entry> entries = new ArrayList<>();
        for (String line : log.split("\n")) {
            Matcher parts = LINE.matcher(line);
            if (!parts.matches()) continue;
            for (Event event : Event.values()) {
                Matcher known = event.form.matcher(parts.group(2));
                if (!known.matches()) continue;
                long number = known.groupCount() > 0 && known.group(1) != null ? Long.parseLong(known.group(1)) : -1;
                boolean failed = event == Event.TUNNEL_ENDED || event == Event.SERVER_FAILED || event == Event.UPDATE_FAILED;
                entries.add(new Entry(parts.group(1), event, number, failed ? Trouble.of(parts.group(2).replaceFirst("^[^:]*:", "")) : Trouble.NONE));
                break;
            }
        }
        return entries;
    }

    /** The last `most` of the entries of the kinds given. */
    static List<Entry> last(List<Entry> entries, int most, Event... kinds) {
        List<Entry> found = new ArrayList<>();
        for (Entry entry : entries) if (java.util.Arrays.asList(kinds).contains(entry.event)) found.add(entry);
        return found.subList(Math.max(0, found.size() - most), found.size());
    }
}
