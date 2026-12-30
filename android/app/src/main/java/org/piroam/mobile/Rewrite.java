package org.piroam.mobile;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * One HTTP exchange between a page at a port of this phone and a Roam that has another port: Roam answers only where Host
 * and Origin name its own, and its answer names it to the browser again. Only those headers change, and only where they
 * name this very origin, so a foreign page's requests stay foreign. A connection carries one request: everything after its
 * head passes as it is, a WebSocket's frames as well.
 */
final class Rewrite {
    private static final int LONGEST_HEAD = 256 * 1024;

    private Rewrite() { }

    static void request(InputStream from, OutputStream out, int here, int there) throws IOException {
        InputStream in = new BufferedInputStream(from, 16 * 1024);
        String head = head(in);
        if (head == null) return;
        String[] lines = head.split("\r\n");
        boolean upgrade = false;
        for (String line : lines) upgrade |= name(line).equals("upgrade");
        String own = "127.0.0.1:" + here, to = "127.0.0.1:" + there;
        StringBuilder said = new StringBuilder(lines[0]).append("\r\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i], name = name(line), value = line.substring(line.indexOf(':') + 1).trim();
            if (name.equals("host") && value.equals(own)) line = "Host: " + to;
            else if (name.equals("origin") && value.equals("http://" + own)) line = "Origin: http://" + to;
            else if (name.equals("referer") && value.startsWith("http://" + own + "/")) line = "Referer: http://" + to + value.substring(7 + own.length());
            else if (name.equals("connection") && !upgrade) continue;
            said.append(line).append("\r\n");
        }
        if (!upgrade) said.append("Connection: close\r\n");
        send(said, out);
        Door.copy(in, out);
    }

    static void answer(InputStream from, OutputStream out, int here, int there) throws IOException {
        InputStream in = new BufferedInputStream(from, 16 * 1024);
        while (true) {
            String head = head(in);
            if (head == null) return;
            String[] lines = head.split("\r\n");
            StringBuilder said = new StringBuilder(lines[0]).append("\r\n");
            for (int i = 1; i < lines.length; i++) {
                String name = name(lines[i]);
                boolean names = name.startsWith("content-security-policy") || name.equals("location") || name.equals("access-control-allow-origin");
                said.append(names ? lines[i].replaceAll("//127\\.0\\.0\\.1:" + there + "(?![0-9])", "//127.0.0.1:" + here) : lines[i]).append("\r\n");
            }
            send(said, out);
            // "100 Continue" and its like come before the answer; 101 is one
            if (lines[0].matches("HTTP/1\\.1 1(?!01)[0-9][0-9]( .*)?")) continue;
            Door.copy(in, out);
            return;
        }
    }

    private static String name(String line) {
        int colon = line.indexOf(':');
        return colon < 0 ? "" : line.substring(0, colon).toLowerCase(Locale.ROOT);
    }

    private static void send(StringBuilder head, OutputStream out) throws IOException {
        out.write(head.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    /** The lines up to the empty one, or null where the connection ends before them. */
    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream(1024);
        for (int c, ends = 0; (c = in.read()) >= 0; ) {
            head.write(c);
            ends = c == (ends % 2 == 0 ? '\r' : '\n') ? ends + 1 : c == '\r' ? 1 : 0;
            if (ends == 4) return new String(head.toByteArray(), 0, head.size() - 4, StandardCharsets.ISO_8859_1);
            if (head.size() > LONGEST_HEAD) throw new IOException("a head without an end");
        }
        if (head.size() == 0) return null;
        throw new EOFException();
    }
}
