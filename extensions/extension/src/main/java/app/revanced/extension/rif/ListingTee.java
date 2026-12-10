package app.revanced.extension.rif;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Arrays;

/**
 * Passes rif's thread reply through unchanged and copies the first element of its top-level JSON
 * array (listing 0: the post) on the way, so {@link Polls} can read the post's {@code poll_data}
 * without a request of its own. Pure Java (no Android), unit-tested.
 *
 * <p>A tiny scanner (inside a string, escaped, bracket depth) finds the end of listing 0: the
 * first byte must be {@code [}, and the capture is over when depth falls from 2 back to 1. After
 * that, or past {@link #CAP} bytes, or after the first problem of any kind, the stream is a plain
 * pass-through. Nothing the scanner or the sink does can break rif's own read: only the wrapped
 * stream's exceptions come out of {@code read}.
 */
final class ListingTee extends FilterInputStream {

    /** Called once, with the captured text (e.g. {@code [{"kind":"Listing",...}}), on the reading thread. */
    interface Sink {
        void listing(String text);
    }

    /** A post listing is usually 5-200 KB; a bigger one is not worth holding. */
    static final int CAP = 1 << 20;

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Sink sink;
    private byte[] buf = new byte[8192];
    private int len;
    private boolean capturing = true;
    private boolean started;
    private boolean inString;
    private boolean escaped;
    private int depth;

    ListingTee(InputStream in, Sink sink) {
        super(in);
        this.sink = sink;
    }

    @Override
    public int read() throws IOException {
        int b = in.read();
        if (b >= 0 && capturing) {
            try {
                scan((byte) b);
            } catch (Throwable t) {
                capturing = false;
            }
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int n) throws IOException {
        int got = in.read(b, off, n);
        if (got > 0 && capturing) {
            try {
                for (int i = off; i < off + got && capturing; i++) scan(b[i]);
            } catch (Throwable t) {
                capturing = false;
            }
        }
        return got;
    }

    @Override
    public long skip(long n) throws IOException {
        if (!capturing) return in.skip(n);
        // Skipped bytes would leave a hole in the capture: read them through the scanner instead.
        byte[] tmp = new byte[(int) Math.min(n, 4096)];
        long left = n;
        while (left > 0) {
            int got = read(tmp, 0, (int) Math.min(left, tmp.length));
            if (got <= 0) break;
            left -= got;
        }
        return n - left;
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public synchronized void mark(int readlimit) {}

    @Override
    public synchronized void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }

    /** Takes one byte of the reply; ends or abandons the capture when its time has come. */
    private void scan(byte b) {
        if (!started) {
            if (b == ' ' || b == '\t' || b == '\n' || b == '\r') return;
            if (b != '[') {
                capturing = false;
                buf = null;
                return;
            }
            started = true;
        }
        if (len == buf.length) {
            if (len >= CAP) {
                capturing = false;
                buf = null;
                return;
            }
            buf = Arrays.copyOf(buf, Math.min(CAP, len * 2));
        }
        buf[len++] = b;
        if (inString) {
            if (escaped) escaped = false;
            else if (b == '\\') escaped = true;
            else if (b == '"') inString = false;
            return;
        }
        switch (b) {
            case '"':
                inString = true;
                break;
            case '{':
            case '[':
                depth++;
                break;
            case '}':
            case ']':
                depth--;
                if (depth == 1) finish();
                else if (depth < 1) capturing = false; // the array ended without a listing 0
                break;
            default:
                break;
        }
    }

    private void finish() {
        capturing = false;
        String text = new String(buf, 0, len, UTF8);
        buf = null;
        try {
            sink.listing(text);
        } catch (Throwable ignored) {
            // never breaks the read
        }
    }
}
