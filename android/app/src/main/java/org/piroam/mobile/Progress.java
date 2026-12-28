package org.piroam.mobile;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Counts what is read of a stream and tells it now and then, not for every piece. */
final class Progress extends FilterInputStream {
    interface Listener { void read(long bytes, long total); }

    private static final long EVERY_MS = 400;

    private final long total;
    private final Listener listener;
    private final java.util.function.LongSupplier clock;
    private long read, told;
    private boolean ever;

    /** `total` below 0: not known. */
    Progress(InputStream in, long total, java.util.function.LongSupplier clock, Listener listener) {
        super(in);
        this.total = total;
        this.clock = clock;
        this.listener = listener;
    }

    @Override public int read() throws IOException {
        int one = in.read();
        count(one < 0 ? -1 : 1);
        return one;
    }

    @Override public int read(byte[] buffer, int from, int length) throws IOException {
        int n = in.read(buffer, from, length);
        count(n);
        return n;
    }

    private void count(int n) {
        if (n > 0) read += n;
        long now = clock.getAsLong();
        if (n >= 0 && ever && now - told < EVERY_MS) return;
        ever = true;
        told = now;
        listener.read(read, total);
    }

    /** "42 %", or the amount where the whole is not known. */
    static String words(long bytes, long total) {
        if (total > 0) return Math.min(100, bytes * 100 / total) + " %";
        return bytes / (1024 * 1024) + " MB";
    }
}
