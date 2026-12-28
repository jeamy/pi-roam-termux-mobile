package org.piroam.mobile;

import java.util.Locale;

/** What went wrong, told from a program's own words, so that the app can say it in the person's. */
enum Trouble {
    NONE(0),
    TIMEOUT(R.string.trouble_timeout),
    REFUSED(R.string.trouble_refused),
    UNKNOWN_HOST(R.string.trouble_unknown_host),
    NO_NETWORK(R.string.trouble_no_network),
    DENIED(R.string.trouble_denied),
    HOST_KEY(R.string.trouble_host_key),
    LOST(R.string.trouble_lost),
    PORT_THERE(R.string.trouble_port_there),
    PORT_HERE(R.string.trouble_port_here),
    NO_ANSWER(R.string.trouble_no_answer),
    STORAGE(R.string.trouble_storage),
    NAME_TAKEN(R.string.trouble_name_taken),
    OTHER(R.string.trouble_other);

    /** The service's own word for a tunnel that is up while no Roam answers. */
    static final String SILENT = "no-answer";

    final int text;

    Trouble(int text) { this.text = text; }

    static Trouble of(String words) {
        if (words == null || words.trim().isEmpty()) return NONE;
        String said = words.toLowerCase(Locale.ROOT);
        if (said.equals(SILENT)) return NO_ANSWER;
        if (said.contains("name_taken")) return NAME_TAKEN;
        // before "denied" and "refused": ssh ends a changed host key with further lines
        if (said.contains("host key verification failed") || said.contains("host identification has changed")
                || said.contains("no ed25519 host key is known")) return HOST_KEY;
        if (said.contains("remote port forwarding failed")) return PORT_THERE;
        if (said.contains("eaddrinuse") || said.contains("address already in use")) return PORT_HERE;
        if (said.contains("could not resolve") || said.contains("name or service not known") || said.contains("no address associated")) return UNKNOWN_HOST;
        if (said.contains("connection refused")) return REFUSED;
        if (said.contains("network is unreachable") || said.contains("no route to host")) return NO_NETWORK;
        if (said.contains("not responding") || said.contains("broken pipe") || said.contains("connection reset")
                || said.contains("closed by remote host") || said.contains("software caused connection abort")) return LOST;
        if (said.contains("timed out") || said.contains("took longer than")) return TIMEOUT;
        if (said.contains("permission denied (")) return DENIED;
        if (said.contains("mb of free storage") || said.contains("no space left")) return STORAGE;
        return OTHER;
    }

    /** The original words as an addition, without anything that signs somebody in, and short. */
    static String details(String words) {
        if (words == null || words.equals(SILENT)) return "";
        String safe = words.trim().replaceAll("(?i)\\b[a-z][a-z0-9+.-]*://\\S+", "…").replaceAll("#\\S+", "…")
                .replaceAll("[A-Za-z0-9+/_=-]{32,}", "…").replaceAll("[\\x00-\\x1f]+", " ");
        return safe.length() > 200 ? safe.substring(0, 200) + "…" : safe;
    }
}
