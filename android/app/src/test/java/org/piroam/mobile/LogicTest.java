package org.piroam.mobile;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class LogicTest {
    private static final String PI = "http://127.0.0.1:8799";

    @Test public void targets() {
        assertEquals(22, Settings.parse("lux@10.0.0.1").port);
        assertEquals(2222, Settings.parse(" a@host.example:2222 ").port);
        for (String bad : new String[] {"", "host", "-oProxyCommand=x@h", "a@-oX", "a@h:0", "a@h:65536", "a@h;id", "a@h h", "a@h\nb"}) assertNull(bad, Settings.parse(bad));
    }

    @Test public void keys() {
        assertEquals("ssh-ed25519 AAAA me\nssh-rsa BBBB==\n", Settings.parseKeys("ssh-ed25519 AAAA me\n\n ssh-rsa BBBB== "));
        assertEquals("", Settings.parseKeys(" \n"));
        assertNull(Settings.parseKeys("command=\"x\" ssh-ed25519 AAAA"));
        assertNull(Settings.parseKeys("ssh-ed25519 AAAA\nrubbish"));
    }

    @Test public void names() {
        for (String good : new String[] {"phone", "m2-x", "1a"}) assertTrue(good, Settings.isName(good));
        for (String bad : new String[] {"", "-x", "A", "a b", "a.b", "tunnel", "tmp", "a/../b", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}) assertFalse(bad, Settings.isName(bad));
    }

    @Test public void titles() {
        assertEquals("S1", Settings.title("  S1 "));
        assertEquals("Büro PC", Settings.title("Büro \n PC"));
        for (String bad : new String[] {"", "  ", "aaaaaaaaaaaaaaaaaaaaaaaaa", "a\u0007b"}) assertEquals(bad, "", Settings.title(bad));
    }

    @Test public void places() {
        assertEquals("1", Settings.placed("", 1, 0));
        assertEquals("one more", "1,2", Settings.placed("1", 2, 0));
        assertEquals("again", "1,2,3", Settings.placed("1,2,3", 2, 2));
        assertEquals("a new one in its place", "1,4,3", Settings.placed("1,2,3", 4, 2));
    }

    private static String rewritten(boolean request, String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream in = new ByteArrayInputStream(text.replace("\n", "\r\n").getBytes("ISO-8859-1"));
        if (request) Rewrite.request(in, out, 8802, 8799); else Rewrite.answer(in, out, 8802, 8799);
        return out.toString("ISO-8859-1").replace("\r\n", "\n");
    }

    @Test public void requestsForAnotherPort() throws IOException {
        String body = "Host: 127.0.0.1:8802\n\n";
        assertEquals("POST /a HTTP/1.1\nHost: 127.0.0.1:8799\nOrigin: http://127.0.0.1:8799\nReferer: http://127.0.0.1:8799/w/a\nConnection: close\n\n" + body,
                rewritten(true, "POST /a HTTP/1.1\nHost: 127.0.0.1:8802\nConnection: keep-alive\nOrigin: http://127.0.0.1:8802\nreferer: http://127.0.0.1:8802/w/a\n\n" + body));
        String foreign = "GET / HTTP/1.1\nHost: evil.example:8802\nOrigin: http://127.0.0.1:88020\nReferer: http://127.0.0.1:88020/\nConnection: close\n\n";
        assertEquals("another page stays another", foreign, rewritten(true, foreign));
        assertEquals("a WebSocket's", "GET /chord HTTP/1.1\nHost: 127.0.0.1:8799\nConnection: Upgrade\nUpgrade: websocket\n\n" + body,
                rewritten(true, "GET /chord HTTP/1.1\nHost: 127.0.0.1:8802\nConnection: Upgrade\nUpgrade: websocket\n\n" + body));
        assertEquals("", rewritten(true, ""));
        assertThrows(IOException.class, () -> rewritten(true, "GET / HTTP/1.1\nHost: 127.0.0.1:8802\n"));
    }

    @Test public void answersFromAnotherPort() throws IOException {
        assertEquals("HTTP/1.1 100 Continue\n\nHTTP/1.1 200 OK\nContent-Security-Policy: script-src http://127.0.0.1:8802/x/ ws://127.0.0.1:8802; img-src http://127.0.0.1:87990\n\nhttp://127.0.0.1:8799/",
                rewritten(false, "HTTP/1.1 100 Continue\n\nHTTP/1.1 200 OK\nContent-Security-Policy: script-src http://127.0.0.1:8799/x/ ws://127.0.0.1:8799; img-src http://127.0.0.1:87990\n\nhttp://127.0.0.1:8799/"));
        String frames = "HTTP/1.1 101 Switching Protocols\nUpgrade: websocket\n\n\u0081\u0002\n";
        assertEquals(frames, rewritten(false, frames));
    }

    @Test public void retry() {
        assertEquals(Retry.START, Retry.of(false, false, false, 0));
        assertEquals("a second tap finds the first at work", Retry.LEAVE, Retry.of(true, false, false, 3_000));
        assertEquals(Retry.RENEW, Retry.of(true, false, false, 60_000));
        assertEquals("up and working", Retry.LEAVE, Retry.of(true, true, true, 1_000_000));
        assertEquals("hangs after a change of networks", Retry.RENEW, Retry.of(true, true, false, 1_000_000));
    }

    @Test public void troubles() {
        String[][] said = {
            {"ssh: connect to host 10.0.0.1 port 22: Connection timed out", "TIMEOUT"},
            {"ssh: connect to host 10.0.0.1 port 22: Connection refused", "REFUSED"},
            {"ssh: Could not resolve hostname nowhere: No address associated with hostname", "UNKNOWN_HOST"},
            {"ssh: connect to host 10.0.0.1 port 22: Network is unreachable", "NO_NETWORK"},
            {"ssh: connect to host 10.0.0.1 port 22: No route to host", "NO_NETWORK"},
            {"me@10.0.0.1: Permission denied (publickey,password).", "DENIED"},
            {"Host key verification failed.", "HOST_KEY"},
            {"client_loop: send disconnect: Broken pipe", "LOST"},
            {"Timeout, server 10.0.0.1 not responding.", "LOST"},
            {"Connection to 10.0.0.1 closed by remote host.", "LOST"},
            {"Error: remote port forwarding failed for listen port 8022", "PORT_THERE"},
            {"127.0.0.1:8799: bind failed: EADDRINUSE (Address already in use)", "PORT_HERE"},
            {"needs 712 MB of free storage", "STORAGE"},
            {"NAME_TAKEN", "NAME_TAKEN"},
            {Trouble.SILENT, "NO_ANSWER"},
            {"something new", "OTHER"},
            {"bind: Permission denied", "OTHER"},
            {" ", "NONE"},
        };
        for (String[] each : said) assertEquals(each[0], each[1], Trouble.of(each[0]).name());
        assertEquals(Trouble.NONE, Trouble.of(null));
    }

    @Test public void detailsHoldNoSecrets() {
        String link = "http://127.0.0.1:8799/_pi-roam/sign-in/owner/#abcdefghijklmnop";
        assertEquals("see … now", Trouble.details("see " + link + " now"));
        assertFalse(Trouble.details("key AAAAC3NzaC1lZDI1NTE5AAAAIPSx+gzOl0uDFg2l2jx2 end").contains("AAAAC3"));
        assertEquals("ssh: port 22: Connection refused", Trouble.details("ssh: port 22: Connection refused\n"));
        assertTrue(Trouble.details(new String(new char[900]).replace("\0", "ab ")).length() < 210);
    }

    @Test public void pagesKept() {
        String[][] kept = {
            {"/", "/"}, {"/?app=pi.home.app", "/?app=pi.home.app"},
            {"/w/a1-b2/c3?app=pi.coding.app", "/w/a1-b2/c3?app=pi.coding.app"},
            {"/w/a/b/-/~side/pi.files/x%20y?app=pi.coding.app", "/w/a/b/-/~side/pi.files/x%20y?app=pi.coding.app"},
            {"/-/~inbox?app=pi.coding.app", "/-/~inbox?app=pi.coding.app"},
            {"/w/a?view=pi.transcript.session&modal=you/preferences", "/w/a?view=pi.transcript.session"},
            {"/?modal=you", "/"},
        };
        for (String[] each : kept) assertEquals(each[0], each[1], LastPage.of(PI + each[0], PI));
        String[] refused = {
            "/_pi-roam/sign-in/owner/#secret", "/_p4/invite/", "/x/pi.files/download/a/b/c?slot=1", "/at/w/a", "/w/", "/w//a", "/w/../x", "/w/%2e%2E/x",
            "/w/a%2fb", "/w/a#x", "/w/a?app=pi.a&view=pi.b", "/w/a?app=pi.a&app=pi.b", "/w/a?app=", "/w/a?app=a%20b", "/w/a?pi-roam-token=1", "/w/a?from=pi.a", "/w/a?app=../x", "/w/a b",
        };
        for (String each : refused) assertNull(each, LastPage.of(PI + each, PI));
        for (String other : new String[] {"http://127.0.0.1:8798/", "https://127.0.0.1:8799/", "http://127.0.0.1:87990/", PI + "@evil.example/", "about:blank", "", null}) assertNull(other, LastPage.of(other, PI));
        assertNull(LastPage.of(PI + "/w/" + new String(new char[2000]).replace("\0", "a"), PI));
        assertEquals("/", LastPage.kept(null, PI));
        assertEquals("/", LastPage.kept("/_pi-roam/x", PI));
        assertEquals("/w/a", LastPage.kept("/w/a", PI));
    }

    @Test public void progress() throws IOException {
        long[] now = {0};
        List<Long> told = new ArrayList<>();
        InputStream in = new Progress(new ByteArrayInputStream(new byte[1000]), 1000, () -> now[0], (read, total) -> told.add(read));
        byte[] piece = new byte[100];
        for (int i = 0; i < 10; i++) { assertEquals(100, in.read(piece)); now[0] += 100; }
        assertEquals(-1, in.read(piece));
        assertEquals("first, every 400 ms, and the end", java.util.Arrays.asList(100L, 500L, 900L, 1000L), told);
        assertEquals("42 %", Progress.words(42, 100));
        assertEquals("100 %", Progress.words(101, 100));
        assertEquals("3 MB", Progress.words(3 << 20, -1));
        InputStream breaks = new Progress(new InputStream() {
            @Override public int read() throws IOException { throw new IOException("gone"); }
        }, 10, () -> 0, (read, total) -> fail("nothing was read"));
        assertThrows(IOException.class, breaks::read);
    }

    @Test public void diagnosis() {
        String log = "2026-12-27 22:00:27 service started\n"
                + "2026-12-27 22:00:45 the server runs, after 8640 ms\n"
                + "2026-12-27 22:01:00 the server runs, after 8640 ms http://127.0.0.1:8798/_pi-roam/sign-in/owner/#secret\n"
                + "2026-12-28 08:13:00 tunnel ended: ssh: connect to host 10.9.8.7 port 22: Connection timed out\n"
                + "2026-12-28 08:14:00 tunnel 2 ended: Connection reset by peer\n"
                + "2026-12-28 08:20:00 no look for 300 s: the phone slept\n"
                + "2026-12-28 08:30:00 service restarted by Android\n"
                + "2026-12-28 08:31:00 sign-in failed: http://127.0.0.1:8798/_pi-roam/sign-in/owner/#secret\n"
                + "2026-12-28 08:32:00 start 1 failed: #secret\n"
                + "rubbish service started\n2026-12-28 08:33:00 stopped by the user";
        StringBuilder all = new StringBuilder();
        for (Diagnosis.Entry entry : Diagnosis.of(log)) all.append(entry.time.substring(11)).append(' ').append(entry.event).append(' ').append(entry.number).append(' ').append(entry.trouble).append('\n');
        assertEquals("22:00:27 STARTED -1 NONE\n22:00:45 SERVER 8640 NONE\n08:13:00 TUNNEL_ENDED -1 TIMEOUT\n08:14:00 TUNNEL_ENDED -1 LOST\n08:20:00 GAP 300 NONE\n"
                + "08:30:00 RESTARTED -1 NONE\n08:32:00 SERVER_FAILED -1 OTHER\n08:33:00 STOPPED -1 NONE\n", all.toString());
        assertEquals(1, Diagnosis.last(Diagnosis.of(log), 1, Diagnosis.Event.STARTED, Diagnosis.Event.STOPPED).size());
        assertEquals(0, Diagnosis.of("").size());
    }

    @Test public void pairing() {
        PairFlow flow = new PairFlow();
        int first = flow.begin(new PairFlow.Wish("S1", "a@b", "phone", "secret", 0));
        assertEquals("twice is once", 0, flow.begin(new PairFlow.Wish("S1", "a@b", "phone", "secret", 0)));
        assertEquals("nothing to trust yet", 0, flow.trust());
        assertTrue(flow.found(first, "key", "print"));
        assertFalse("told twice", flow.found(first, "other key", "print"));
        flow.refuse();
        assertNull("the password is gone", flow.wish());
        assertEquals("a dialog of before", 0, flow.trust());
        int second = flow.begin(new PairFlow.Wish("S2", "c@d", "phone", "secret", 0));
        assertFalse("a late answer", flow.found(first, "key", "print"));
        assertFalse(flow.failed(first, "late"));
        assertTrue(flow.found(second, "key", "print"));
        assertEquals(second, flow.trust());
        assertEquals("a second tap", 0, flow.trust());
        flow.refuse();
        assertEquals("too late to refuse", PairFlow.Step.PAIRING, flow.step());
        assertTrue(flow.failed(second, "Permission denied"));
        assertEquals("Permission denied", flow.trouble());
        assertNull(flow.wish());
        int third = flow.begin(new PairFlow.Wish("S2", "c@d", "phone", "secret", 0));
        assertEquals("", flow.trouble());
        flow.found(third, "key", "print");
        flow.trust();
        assertTrue(flow.paired(third, "link"));
        assertFalse(flow.paired(third, "link"));
        assertTrue(flow.takeDone());
        assertFalse(flow.takeDone());
        assertEquals("link", flow.takeLink());
        assertNull(flow.takeLink());
    }

    private static long copy(byte[] bytes, long announced, long most, long room, int cancelAfter) throws IOException {
        int[] looks = {0};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long copied = Transfer.copy(new ByteArrayInputStream(bytes), out, announced, most, () -> room, () -> cancelAfter >= 0 && looks[0]++ >= cancelAfter);
        assertArrayEquals(bytes, out.toByteArray());
        return copied;
    }

    @Test public void transfers() throws IOException {
        byte[] file = new byte[200_000];
        new java.util.Random(1).nextBytes(file);
        long room = Transfer.SPARE + 10_000_000;
        assertEquals(200_000, copy(file, 200_000, Transfer.MOST, room, -1));
        assertEquals("length not known", 200_000, copy(file, -1, Transfer.MOST, room, -1));
        assertEquals(0, copy(new byte[0], 0, Transfer.MOST, room, -1));
        assertThrows(Transfer.TooLarge.class, () -> copy(file, 200_000, 199_999, room, -1));
        assertThrows("whatever was announced", Transfer.TooLarge.class, () -> copy(file, -1, 199_999, room, -1));
        assertThrows(Transfer.NoRoom.class, () -> copy(file, 200_000, Transfer.MOST, Transfer.SPARE + 199_999, -1));
        assertThrows(Transfer.NoRoom.class, () -> copy(file, -1, Transfer.MOST, Transfer.SPARE - 1, -1));
        assertThrows(Transfer.Cancelled.class, () -> copy(file, 200_000, Transfer.MOST, room, 1));
        assertThrows(Transfer.Short.class, () -> copy(file, 200_001, Transfer.MOST, room, -1));
    }

    /** Answers one request on loopback with `head` and `body`, then waits `holdMs` before it closes. */
    private static String serve(String head, byte[] body, int holdMs) throws IOException {
        java.net.ServerSocket server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread(() -> {
            try (java.net.ServerSocket one = server; java.net.Socket visitor = one.accept()) {
                InputStream in = visitor.getInputStream();
                for (int seen = 0; seen < 4; ) { int c = in.read(); seen = c == '\r' || c == '\n' ? seen + 1 : 0; if (c < 0) return; }
                visitor.getOutputStream().write((head + "\r\n\r\n").getBytes("ISO-8859-1"));
                visitor.getOutputStream().write(body);
                visitor.getOutputStream().flush();
                Thread.sleep(holdMs);
            } catch (Exception ignored) { }
        });
        thread.setDaemon(true);
        thread.start();
        return "http://127.0.0.1:" + server.getLocalPort() + "/x/f";
    }

    private static Transfer.Fetched fetch(String address, java.io.File into) throws IOException {
        return Transfer.fetch(address, into, 1_000_000, 700, () -> Transfer.SPARE + 10_000_000, () -> false, System::currentTimeMillis, (read, total) -> { });
    }

    @Test public void fetches() throws IOException {
        java.io.File into = java.io.File.createTempFile("transfer", "");
        byte[] body = new byte[150_000];
        new java.util.Random(2).nextBytes(body);
        String ok = "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: text/plain; charset=utf-8\r\n", saved = ok + "Content-Disposition: attachment; filename*=UTF-8''..%2FB%C3%A4ume.txt";
        Transfer.Fetched got = fetch(serve(saved + "\r\nContent-Length: 150000", body, 0), into);
        assertEquals("Bäume.txt text/plain 150000", got.name + " " + got.type + " " + got.size);
        assertArrayEquals(body, java.nio.file.Files.readAllBytes(into.toPath()));
        assertThrows("a page, not a file", IOException.class, () -> fetch(serve(ok + "Content-Length: 3", new byte[3], 0), into));
        assertThrows("elsewhere", IOException.class, () -> fetch(serve("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:1/\r\nContent-Disposition: attachment\r\nContent-Length: 0", new byte[0], 0), into));
        assertThrows("spent", IOException.class, () -> fetch(serve("HTTP/1.1 403 Forbidden\r\nContent-Length: 0", new byte[0], 0), into));
        assertThrows("breaks off", IOException.class, () -> fetch(serve(saved + "\r\nContent-Length: 150001", body, 0), into));
        assertThrows("stalls", java.net.SocketTimeoutException.class, () -> fetch(serve(saved + "\r\nContent-Length: 150001", body, 3000), into));
        assertThrows(Transfer.TooLarge.class, () -> fetch(serve(saved + "\r\nContent-Length: 1000001", new byte[0], 0), into));
        assertTrue(into.delete());
    }

    @Test public void fileNames() {
        assertEquals("Bäume & Straße.pdf", Transfer.fileName("Bäume & Straße.pdf"));
        assertEquals("passwd", Transfer.fileName("../../etc/passwd"));
        assertEquals("x.txt", Transfer.fileName("C:\\a\\x.txt"));
        assertEquals("hidden", Transfer.fileName("..hidden"));
        assertEquals("a_b", Transfer.fileName("a\nb"));
        assertEquals("a_gpj.exe", Transfer.fileName("a\u202egpj.exe"));
        for (String none : new String[] {null, "", "..", "/", "a/"}) assertEquals("download", Transfer.fileName(none));
        String longName = Transfer.fileName(new String(new char[300]).replace("\0", "ä") + ".tar");
        assertEquals(120, longName.length());
        assertTrue(longName.endsWith(".tar"));
        assertEquals("Bäume.pdf", Transfer.nameIn("attachment; filename=\"B_ume.pdf\"; filename*=UTF-8''B%C3%A4ume.pdf"));
        assertEquals("a+b.txt", Transfer.nameIn("attachment; filename*=UTF-8''a+b.txt"));
        assertEquals("a \"b\".txt", Transfer.nameIn("attachment; filename=\"a \\\"b\\\".txt\""));
        assertEquals("plain.txt", Transfer.nameIn("attachment; filename=plain.txt"));
        assertNull(Transfer.nameIn("attachment"));
        assertNull(Transfer.nameIn(null));
    }
}
