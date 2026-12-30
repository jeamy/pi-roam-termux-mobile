package org.piroam.mobile;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The loopback port a paired computer's page is at, held by this app for as long as its service runs, tunnel or not.
 * ssh itself listens on a socket in the private folder only. Were the port ssh's, any app of the phone could take it in a
 * moment without a tunnel, and an open page, which goes on asking, would hand its sign-in over.
 *
 * Every computer has a port of its own here, while their Roams mostly have the same one there and take only pages under it:
 * Rewrite stands between.
 */
final class Door {
    final int port;
    private final int there;
    private final File inside;
    private final ServerSocket server;
    private final Set<Closeable> open = Collections.synchronizedSet(new HashSet<>());

    /** Throws when another app has the port. */
    Door(int port, int there, File inside) throws IOException {
        this.port = port;
        this.there = there;
        this.inside = inside;
        server = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
        start("door", () -> {
            while (true) {
                Socket visitor = server.accept();
                start("door-visitor", () -> lead(visitor));
            }
        });
    }

    private interface Work { void run() throws IOException; }

    private static void start(String name, Work work) {
        Thread thread = new Thread(() -> {
            try { work.run(); } catch (IOException ignored) { } // closed, by either side or by close()
        }, name);
        thread.setDaemon(true);
        thread.start();
    }

    private void lead(Socket visitor) throws IOException {
        LocalSocket tunnel = new LocalSocket();
        open.add(visitor);
        open.add(tunnel);
        try {
            tunnel.connect(new LocalSocketAddress(inside.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            start("door-back", () -> {
                try {
                    if (port == there) copy(tunnel.getInputStream(), visitor.getOutputStream());
                    else Rewrite.answer(tunnel.getInputStream(), visitor.getOutputStream(), port, there);
                } finally { visitor.close(); }
            });
            if (port == there) copy(visitor.getInputStream(), tunnel.getOutputStream());
            else Rewrite.request(visitor.getInputStream(), tunnel.getOutputStream(), port, there);
            tunnel.shutdownOutput(); // the answer may still be on its way
            synchronized (visitor) { while (!visitor.isClosed()) visitor.wait(1000); }
        } catch (InterruptedException ignored) {
        } finally {
            // shutdown first: closing alone does not wake a read of a local socket
            try { tunnel.shutdownInput(); } catch (IOException ignored) { }
            tunnel.close();
            visitor.close();
            open.remove(visitor);
            open.remove(tunnel);
        }
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        for (int n; (n = in.read(buffer)) >= 0; ) { out.write(buffer, 0, n); out.flush(); }
    }

    void close() {
        try { server.close(); } catch (IOException ignored) { }
        for (Closeable each : open.toArray(new Closeable[0])) try { each.close(); } catch (IOException ignored) { }
    }
}
