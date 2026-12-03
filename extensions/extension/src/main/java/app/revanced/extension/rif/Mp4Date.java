package app.revanced.extension.rif;

import java.io.IOException;

/**
 * Pure logic for {@link VideoDownloadDate}: finds an ISO BMFF (MP4/MOV/3GP) file's {@code mvhd}
 * box and sets its creation and modification times. No Android classes, so it runs in JVM tests.
 */
final class Mp4Date {
    private Mp4Date() {}

    /** Seconds from 1904-01-01 (the MP4 epoch) to 1970-01-01. */
    static final long EPOCH_1904_TO_1970 = 2082844800L;

    /** Random access to the file's bytes. */
    interface Source {
        long length() throws IOException;

        /** Reads exactly {@code len} bytes at {@code pos}; throws if the file ends first. */
        void read(long pos, byte[] dst, int len) throws IOException;

        void write(long pos, byte[] src) throws IOException;
    }

    /** Guards against a corrupt or odd file keeping the walk busy (a real file has a handful). */
    private static final int MAX_BOXES = 10000;

    /**
     * Sets {@code mvhd}'s creation and modification time to {@code nowMillis} and returns true.
     * Returns false and writes nothing when the file isn't an MP4-style video: the first box must
     * be {@code ftyp}, and a {@code moov} box with a well-formed {@code mvhd} must follow
     * ({@code moov} may come last). Images, GIFs, WebM and HEIC/AVIF stills return false.
     */
    static boolean stampNow(Source s, long nowMillis) throws IOException {
        long length = s.length();
        if (length < 16) return false;
        byte[] head = new byte[8];
        s.read(0, head, 8);
        if (!isType(head, "ftyp")) return false;

        long pos = 0;
        for (int i = 0; i < MAX_BOXES && pos + 8 <= length; i++) {
            long[] box = header(s, pos, length);
            if (box == null) return false;
            long payload = box[0], end = box[1];
            s.read(pos, head, 8);
            if (isType(head, "moov")) return stampMoov(s, payload, end, nowMillis);
            pos = end;
        }
        return false;
    }

    /** The children of moov, [start, end): finds mvhd and rewrites its times. */
    private static boolean stampMoov(Source s, long start, long end, long nowMillis) throws IOException {
        byte[] head = new byte[8];
        long pos = start;
        for (int i = 0; i < MAX_BOXES && pos + 8 <= end; i++) {
            long[] box = header(s, pos, end);
            if (box == null) return false;
            long payload = box[0], boxEnd = box[1];
            s.read(pos, head, 8);
            if (isType(head, "mvhd")) return stampMvhd(s, payload, boxEnd, nowMillis);
            pos = boxEnd;
        }
        return false;
    }

    /** mvhd payload: version(1) flags(3), then creation and modification (4 bytes each, or 8 for version 1). */
    private static boolean stampMvhd(Source s, long payload, long end, long nowMillis) throws IOException {
        if (end - payload < 4) return false;
        byte[] v = new byte[1];
        s.read(payload, v, 1);
        long seconds = nowMillis / 1000L + EPOCH_1904_TO_1970;
        byte[] times;
        if (v[0] == 0) {
            if (end - payload < 4 + 8 || seconds < 0 || seconds > 0xFFFFFFFFL) return false;
            times = new byte[8];
            put(times, 0, seconds, 4);
            put(times, 4, seconds, 4);
        } else if (v[0] == 1) {
            if (end - payload < 4 + 16 || seconds < 0) return false;
            times = new byte[16];
            put(times, 0, seconds, 8);
            put(times, 8, seconds, 8);
        } else {
            return false;
        }
        s.write(payload + 4, times);
        return true;
    }

    /**
     * Reads the box header at {@code pos}. Returns {payloadStart, boxEnd} or null when it is
     * malformed (size under its own header, or running past {@code limit}). Handles the 64-bit
     * {@code largesize} (size field 1) and size 0 (box runs to {@code limit}).
     */
    private static long[] header(Source s, long pos, long limit) throws IOException {
        byte[] h = new byte[16];
        s.read(pos, h, 8);
        long size = get(h, 0, 4);
        long headerLen = 8;
        if (size == 1) {
            if (pos + 16 > limit) return null;
            s.read(pos + 8, h, 8);
            size = get(h, 0, 8);
            headerLen = 16;
        } else if (size == 0) {
            size = limit - pos;
        }
        if (size < headerLen || size < 0 || pos + size > limit) return null;
        return new long[]{pos + headerLen, pos + size};
    }

    private static boolean isType(byte[] h, String type) {
        for (int i = 0; i < 4; i++) {
            if (h[4 + i] != (byte) type.charAt(i)) return false;
        }
        return true;
    }

    private static long get(byte[] b, int off, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | (b[off + i] & 0xFF);
        return v;
    }

    private static void put(byte[] b, int off, long v, int n) {
        for (int i = n - 1; i >= 0; i--) {
            b[off + i] = (byte) v;
            v >>>= 8;
        }
    }
}
