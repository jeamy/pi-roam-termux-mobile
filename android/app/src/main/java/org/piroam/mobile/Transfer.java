package org.piroam.mobile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** A download's copying, with its limits. That nothing comes for a minute is the connection's read timeout. */
final class Transfer {
    static final long MOST = 512L << 20, SPARE = 200L << 20;
    static final int STALL_MS = 60_000;

    static final class TooLarge extends IOException { TooLarge() { super("larger than " + (MOST >> 20) + " MB"); } }
    static final class NoRoom extends IOException { NoRoom() { super("no space left"); } }
    static final class Cancelled extends IOException { Cancelled() { super("cancelled"); } }
    static final class Short extends IOException { Short() { super("ended early"); } }

    private Transfer() { }

    /** Copies `in` whole; `announced` is its length as the server gave it, or below 0. Returns the bytes copied. */
    static long copy(InputStream in, OutputStream out, long announced, long most, LongSupplier room, BooleanSupplier cancelled) throws IOException {
        if (announced > most) throw new TooLarge();
        if (announced > 0 && room.getAsLong() - announced < SPARE) throw new NoRoom();
        byte[] buffer = new byte[64 * 1024];
        long copied = 0;
        while (true) {
            if (cancelled.getAsBoolean()) throw new Cancelled();
            int n = in.read(buffer);
            if (n < 0) break;
            copied += n;
            if (copied > most) throw new TooLarge();
            if (room.getAsLong() < SPARE) throw new NoRoom();
            out.write(buffer, 0, n);
        }
        if (announced >= 0 && copied != announced) throw new Short();
        return copied;
    }

    static final class Fetched {
        final String name, type;
        final long size;

        Fetched(String name, String type, long size) { this.name = name; this.type = type; this.size = size; }
    }

    interface Told { void read(long bytes, long total); }

    /** Gets a download into `into`, with one request. Only an answer meant to be saved counts, and none from elsewhere. */
    static Fetched fetch(String address, java.io.File into, long most, int stallMs, LongSupplier room, BooleanSupplier cancelled,
            LongSupplier clock, Told told) throws IOException {
        java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(address).openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(stallMs);
        connection.setRequestProperty("Accept-Encoding", "identity"); // else the length is another's
        try {
            int code = connection.getResponseCode();
            String disposition = connection.getHeaderField("Content-Disposition");
            if (code != 200 || disposition == null || !disposition.trim().toLowerCase(java.util.Locale.ROOT).startsWith("attachment"))
                throw new IOException("no download, HTTP " + code);
            long announced = connection.getContentLengthLong();
            String type = connection.getContentType();
            long size;
            try (InputStream in = new Progress(connection.getInputStream(), announced, clock, told::read); OutputStream out = new java.io.FileOutputStream(into)) {
                size = copy(in, out, announced, most, room, cancelled);
            }
            return new Fetched(fileName(nameIn(disposition)), type == null ? "application/octet-stream" : type.split(";")[0].trim(), size);
        } finally {
            connection.disconnect();
        }
    }

    /** A name for a file from a header or an address, never a path, never hidden. */
    static String fileName(String said) {
        String name = said == null ? "" : said.substring(Math.max(said.lastIndexOf('/'), said.lastIndexOf('\\')) + 1)
                .replaceAll("[\\p{Cntrl}\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069<>:\"|?*]", "_").trim().replaceAll("^\\.+", "");
        if (name.codePointCount(0, name.length()) > 120) {
            int dot = name.lastIndexOf('.');
            String end = dot > 0 && name.length() - dot <= 12 ? name.substring(dot) : "";
            name = name.substring(0, name.offsetByCodePoints(0, 120 - end.length())) + end;
        }
        return name.isEmpty() ? "download" : name;
    }

    /** The name in a Content-Disposition header (RFC 6266), or null. */
    static String nameIn(String disposition) {
        if (disposition == null) return null;
        java.util.regex.Matcher wide = java.util.regex.Pattern.compile("(?i)filename\\*\\s*=\\s*utf-8''([^;]+)").matcher(disposition);
        if (wide.find()) {
            try { return java.net.URLDecoder.decode(wide.group(1).trim().replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) { }
        }
        java.util.regex.Matcher plain = java.util.regex.Pattern.compile("(?i)filename\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^;\\s]+))").matcher(disposition);
        if (!plain.find()) return null;
        return plain.group(1) != null ? plain.group(1).replaceAll("\\\\(.)", "$1") : plain.group(2);
    }
}
