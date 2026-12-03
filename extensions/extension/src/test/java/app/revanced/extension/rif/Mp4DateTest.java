package app.revanced.extension.rif;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Test;

/** JVM tests for {@link Mp4Date}: rewriting an MP4's mvhd creation and modification time. */
public class Mp4DateTest {
    private static final long OLD = 3000000000L; // 2999 s-ish in 1904 time: a "real" old date
    private static final long NOW_MS = 1780000000000L; // 2026-05-28
    private static final long NOW_1904 = NOW_MS / 1000 + Mp4Date.EPOCH_1904_TO_1970;

    /** In-memory file. */
    private static final class Mem implements Mp4Date.Source {
        final byte[] data;

        Mem(byte[] data) {
            this.data = data;
        }

        @Override
        public long length() {
            return data.length;
        }

        @Override
        public void read(long pos, byte[] dst, int len) throws IOException {
            if (pos + len > data.length) throw new IOException("past end");
            System.arraycopy(data, (int) pos, dst, 0, len);
        }

        @Override
        public void write(long pos, byte[] src) {
            System.arraycopy(src, 0, data, (int) pos, src.length);
        }
    }

    private static void be(ByteArrayOutputStream o, long v, int n) {
        for (int i = n - 1; i >= 0; i--) o.write((int) (v >>> (8 * i)) & 0xFF);
    }

    private static byte[] box(String type, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] p : parts) body.write(p, 0, p.length);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        be(o, 8 + body.size(), 4);
        o.write(type.getBytes(StandardCharsets.US_ASCII), 0, 4);
        o.write(body.toByteArray(), 0, body.size());
        return o.toByteArray();
    }

    /** Same box with the 64-bit largesize header. */
    private static byte[] bigBox(String type, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        be(o, 1, 4);
        o.write(type.getBytes(StandardCharsets.US_ASCII), 0, 4);
        be(o, 16 + body.length, 8);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    private static byte[] mvhd(int version, long created, long modified) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(version);
        be(o, 0, 3);
        int n = version == 1 ? 8 : 4;
        be(o, created, n);
        be(o, modified, n);
        be(o, 1000, 4); // timescale
        be(o, 5000, n); // duration
        for (int i = 0; i < 80; i++) o.write(i); // rate, volume, matrix ... (not touched)
        return box("mvhd", o.toByteArray());
    }

    private static byte[] ftyp() {
        return box("ftyp", "isom".getBytes(StandardCharsets.US_ASCII), new byte[]{0, 0, 2, 0});
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static final byte[] MDAT = box("mdat", new byte[300]);

    private static long u(byte[] d, int off, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | (d[off + i] & 0xFF);
        return v;
    }

    private static int indexOf(byte[] d, String type) {
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i + 4 <= d.length; i++) {
            if (d[i] == t[0] && d[i + 1] == t[1] && d[i + 2] == t[2] && d[i + 3] == t[3]) return i;
        }
        return -1;
    }

    @Test
    public void version0MoovFirst() throws IOException {
        byte[] f = concat(ftyp(), box("moov", mvhd(0, OLD, OLD), box("trak")), MDAT);
        assertTrue(Mp4Date.stampNow(new Mem(f), NOW_MS));
        int p = indexOf(f, "mvhd") + 4 + 4;
        assertEquals(NOW_1904, u(f, p, 4));
        assertEquals(NOW_1904, u(f, p + 4, 4));
        assertEquals(1000, u(f, p + 8, 4)); // timescale untouched
    }

    @Test
    public void version1MoovAtEnd() throws IOException {
        byte[] f = concat(ftyp(), MDAT, box("moov", box("udta"), mvhd(1, OLD, OLD), box("trak")));
        assertTrue(Mp4Date.stampNow(new Mem(f), NOW_MS));
        int p = indexOf(f, "mvhd") + 4 + 4;
        assertEquals(NOW_1904, u(f, p, 8));
        assertEquals(NOW_1904, u(f, p + 8, 8));
        assertEquals(1000, u(f, p + 16, 4));
    }

    @Test
    public void onlyTheTimesChange() throws IOException {
        byte[] f = concat(ftyp(), box("moov", mvhd(0, OLD, OLD + 5)), MDAT);
        byte[] before = f.clone();
        assertTrue(Mp4Date.stampNow(new Mem(f), NOW_MS));
        int p = indexOf(f, "mvhd") + 8;
        for (int i = 0; i < f.length; i++) {
            if (i >= p && i < p + 8) continue;
            assertEquals("byte " + i, before[i], f[i]);
        }
    }

    @Test
    public void largeSizeBoxesAreWalked() throws IOException {
        byte[] f = concat(ftyp(), bigBox("mdat", new byte[40]), bigBox("moov", mvhd(0, OLD, OLD)));
        assertTrue(Mp4Date.stampNow(new Mem(f), NOW_MS));
        assertEquals(NOW_1904, u(f, indexOf(f, "mvhd") + 8, 4));
    }

    @Test
    public void sizeZeroMoovRunsToEndOfFile() throws IOException {
        byte[] moov = box("moov", mvhd(0, OLD, OLD));
        moov[0] = moov[1] = moov[2] = moov[3] = 0;
        byte[] f = concat(ftyp(), MDAT, moov);
        assertTrue(Mp4Date.stampNow(new Mem(f), NOW_MS));
        assertEquals(NOW_1904, u(f, indexOf(f, "mvhd") + 8, 4));
    }

    @Test
    public void nonVideoInputIsUnchanged() throws IOException {
        byte[][] others = {
                // GIF, PNG, JPEG, WebM (EBML) headers padded to some length
                pad("GIF89a"),
                pad("\u0089PNG\r\n\u001a\n"),
                pad("ÿØÿà"),
                pad("\u001aEß£"),
                new byte[0],
                new byte[]{1, 2, 3},
                // ISO BMFF with no moov (a HEIC/AVIF still)
                concat(ftyp(), box("meta", new byte[40]), MDAT),
                // moov without mvhd
                concat(ftyp(), box("moov", box("trak")), MDAT),
        };
        for (int i = 0; i < others.length; i++) {
            byte[] f = others[i];
            byte[] before = f.clone();
            assertFalse("case " + i, Mp4Date.stampNow(new Mem(f), NOW_MS));
            assertArrayEquals("case " + i, before, f);
        }
    }

    @Test
    public void mvhdMustBeInsideMoovAndFirstBoxFtyp() throws IOException {
        // mvhd at top level doesn't count
        byte[] a = concat(ftyp(), mvhd(0, OLD, OLD), MDAT);
        byte[] aBefore = a.clone();
        assertFalse(Mp4Date.stampNow(new Mem(a), NOW_MS));
        assertArrayEquals(aBefore, a);
        // no ftyp first
        byte[] b = concat(MDAT, ftyp(), box("moov", mvhd(0, OLD, OLD)));
        byte[] bBefore = b.clone();
        assertFalse(Mp4Date.stampNow(new Mem(b), NOW_MS));
        assertArrayEquals(bBefore, b);
    }

    @Test
    public void corruptSizesAreRejectedWithoutWriting() throws IOException {
        byte[] f = concat(ftyp(), box("moov", mvhd(0, OLD, OLD)), MDAT);
        byte[] truncated = Arrays.copyOf(f, indexOf(f, "mvhd") + 10); // moov runs past the end
        byte[] before = truncated.clone();
        assertFalse(Mp4Date.stampNow(new Mem(truncated), NOW_MS));
        assertArrayEquals(before, truncated);

        byte[] tiny = concat(ftyp(), new byte[]{0, 0, 0, 4, 'f', 'r', 'e', 'e'}); // size below its header
        assertFalse(Mp4Date.stampNow(new Mem(tiny), NOW_MS));
    }

    private static byte[] pad(String head) {
        byte[] b = new byte[64];
        byte[] h = head.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(h, 0, b, 0, h.length);
        return b;
    }
}
