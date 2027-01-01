package app.revanced.extension.rif;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.Charset;

public class MediaSocketTest {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    /** An unmasked server frame. */
    private static byte[] frame(int firstByte, byte[] payload) {
        byte[] head;
        if (payload.length < 126) head = bytes(firstByte, payload.length);
        else if (payload.length < 65536) head = bytes(firstByte, 126, payload.length >> 8, payload.length & 0xff);
        else head = bytes(firstByte, 127, 0, 0, 0, 0, payload.length >> 24, payload.length >> 16, payload.length >> 8,
                payload.length);
        return concat(head, payload);
    }

    private static MediaSocket.Reader reader(byte[] in, ByteArrayOutputStream out) {
        return new MediaSocket.Reader(new ByteArrayInputStream(in), out);
    }

    @Test
    public void base64AndAcceptKeyMatchTheRfcExample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", MediaSocket.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="));
        assertEquals("", MediaSocket.base64(new byte[0]));
        assertEquals("Zg==", MediaSocket.base64("f".getBytes(UTF8)));
        assertEquals("Zm8=", MediaSocket.base64("fo".getBytes(UTF8)));
        assertEquals("Zm9v", MediaSocket.base64("foo".getBytes(UTF8)));
        assertEquals("Zm9vYg==", MediaSocket.base64("foob".getBytes(UTF8)));
    }

    @Test
    public void handshakeRequestHasTheUpgradeHeaders() {
        String req = MediaSocket.handshakeRequest("ws.example.com", "/abc?m=1", "KEY==");
        assertTrue(req.startsWith("GET /abc?m=1 HTTP/1.1\r\n"));
        assertTrue(req.contains("\r\nHost: ws.example.com\r\n"));
        assertTrue(req.contains("\r\nUpgrade: websocket\r\n"));
        assertTrue(req.contains("\r\nConnection: Upgrade\r\n"));
        assertTrue(req.contains("\r\nSec-WebSocket-Version: 13\r\n"));
        assertTrue(req.contains("\r\nSec-WebSocket-Key: KEY==\r\n"));
        assertTrue(req.endsWith("\r\n\r\n"));
    }

    @Test
    public void handshakeNeedsStatus101AndTheRightAcceptKey() {
        String key = "dGhlIHNhbXBsZSBub25jZQ==";
        String ok = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "sec-websocket-accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n";
        assertTrue(MediaSocket.handshakeAccepted(ok, key));
        assertFalse(MediaSocket.handshakeAccepted(ok.replace("101 Switching Protocols", "200 OK"), key));
        assertFalse(MediaSocket.handshakeAccepted(ok.replace("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", "AAAA"), key));
        assertFalse(MediaSocket.handshakeAccepted("HTTP/1.1 101 Switching Protocols\r\n\r\n", key));
        assertFalse(MediaSocket.handshakeAccepted("", key));
    }

    @Test
    public void readsTheHeadUpToTheBlankLineOnly() throws IOException {
        byte[] data = concat("HTTP/1.1 101 X\r\nA: b\r\n\r\n".getBytes(UTF8), bytes(0x81, 0x01, 'x'));
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        assertEquals("HTTP/1.1 101 X\r\nA: b\r\n\r\n", MediaSocket.readHead(in));
        assertEquals(3, in.available());
        try {
            MediaSocket.readHead(new ByteArrayInputStream("HTTP/1.1 101".getBytes(UTF8)));
            fail();
        } catch (EOFException expected) {
        }
    }

    @Test
    public void readsShortMediumAndLongTextFrames() throws IOException {
        assertEquals("hi", reader(frame(0x81, "hi".getBytes(UTF8)), new ByteArrayOutputStream()).next());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 300; i++) sb.append('a');
        assertEquals(sb.toString(), reader(frame(0x81, sb.toString().getBytes(UTF8)), new ByteArrayOutputStream()).next());
        sb = new StringBuilder();
        for (int i = 0; i < 70000 - 1000; i++) sb.append('b');
        try {
            reader(frame(0x81, sb.toString().getBytes(UTF8)), new ByteArrayOutputStream()).next();
            fail("64 KB cap");
        } catch (IOException expected) {
        }
        // 8-byte length form with a small value
        byte[] eight = concat(bytes(0x81, 127, 0, 0, 0, 0, 0, 0, 0, 3), "abc".getBytes(UTF8));
        assertEquals("abc", reader(eight, new ByteArrayOutputStream()).next());
        // a length over the cap in the 8-byte form (and a negative one) is refused without reading it
        try {
            reader(bytes(0x81, 127, 0x7f, 0, 0, 0, 0, 0, 0, 0), new ByteArrayOutputStream()).next();
            fail();
        } catch (IOException expected) {
        }
        try {
            reader(bytes(0x81, 127, 0xff, 0, 0, 0, 0, 0, 0, 0), new ByteArrayOutputStream()).next();
            fail();
        } catch (IOException expected) {
        }
    }

    @Test
    public void unmasksMaskedFrames() throws IOException {
        byte[] mask = bytes(1, 2, 3, 4);
        byte[] masked = MediaSocket.maskedFrame(0x1, "hello".getBytes(UTF8), mask);
        assertEquals(0x81, masked[0] & 0xff);
        assertEquals("hello", reader(masked, new ByteArrayOutputStream()).next());
    }

    @Test
    public void joinsFragmentedMessages() throws IOException {
        byte[] in = concat(frame(0x01, "{\"a\":".getBytes(UTF8)), frame(0x00, "1,".getBytes(UTF8)),
                frame(0x80, "\"b\":2}".getBytes(UTF8)));
        assertEquals("{\"a\":1,\"b\":2}", reader(in, new ByteArrayOutputStream()).next());
        try {
            reader(frame(0x80, "x".getBytes(UTF8)), new ByteArrayOutputStream()).next();
            fail("continuation without a start");
        } catch (IOException expected) {
        }
    }

    @Test
    public void answersAPingWithAMaskedPongOfTheSamePayload() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] in = concat(frame(0x89, "ping!".getBytes(UTF8)), frame(0x8A, new byte[0]), frame(0x81, "ok".getBytes(UTF8)));
        assertEquals("ok", reader(in, out).next());
        byte[] pong = out.toByteArray();
        assertEquals(2 + 4 + 5, pong.length);
        assertEquals(0x8A, pong[0] & 0xff);
        assertEquals(0x80 | 5, pong[1] & 0xff);
        byte[] payload = new byte[5];
        for (int i = 0; i < 5; i++) payload[i] = (byte) (pong[6 + i] ^ pong[2 + (i & 3)]);
        assertEquals("ping!", new String(payload, UTF8));
    }

    @Test
    public void pingsDoNotOutliveTheTimeLimit() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MediaSocket.Reader late = new MediaSocket.Reader(new ByteArrayInputStream(frame(0x89, "ping!".getBytes(UTF8))),
                out, System.currentTimeMillis() - 1);
        try {
            late.next();
            fail("past the limit");
        } catch (IOException expected) {
            assertEquals(0, out.size());
        }
    }

    @Test
    public void aCloseFrameOrTheEndOfTheStreamEndsReading() throws IOException {
        assertNull(reader(frame(0x88, bytes(0x03, 0xe8)), new ByteArrayOutputStream()).next());
        assertNull(reader(new byte[0], new ByteArrayOutputStream()).next());
        try {
            reader(bytes(0x81, 5, 'a'), new ByteArrayOutputStream()).next();
            fail("cut off");
        } catch (EOFException expected) {
        }
    }

    @Test
    public void closeFrameIsMaskedAndEmpty() {
        byte[] f = MediaSocket.maskedFrame(0x8, new byte[0], bytes(9, 9, 9, 9));
        assertArrayEquals(bytes(0x88, 0x80, 9, 9, 9, 9), f);
    }

    @Test
    public void readsTheAnnouncement() {
        String redirect = "https://www.reddit.com/r/u_moji-testing/comments/1yh8soq/i74_b1_websocket_png_test/";
        assertEquals(redirect, MediaSocket.parseMessage(
                "{\"type\":\"success\",\"payload\":{\"redirect\":\"" + redirect + "\"}}"));
        assertEquals(redirect, MediaSocket.parseMessage("{\"payload\":{\"redirect\":\"" + redirect + "\"},\"type\":\"success\"}"));
        assertEquals(MediaSocket.FAILED, MediaSocket.parseMessage("{\"type\":\"failed\"}"));
        assertNull(MediaSocket.parseMessage("{\"type\":\"processing\"}"));
        assertNull(MediaSocket.parseMessage("{\"payload\":{}}"));
        assertNull(MediaSocket.parseMessage("not json"));
    }

    @Test
    public void takesThePostFromTheRedirect() {
        assertEquals("1yh8soq", MediaSocket.redirectId("https://www.reddit.com/r/a/comments/1yh8soq/t/"));
        assertNull(MediaSocket.redirectId("https://www.reddit.com/r/a/"));
        assertNull(MediaSocket.redirectId(null));
        assertArrayEquals(new String[] {"/r/a/comments/1yh8soq/t/", "1yh8soq"},
                MediaSocket.redirectPost("https://www.reddit.com/r/a/comments/1yh8soq/t/?x=1"));
        assertArrayEquals(new String[] {"/r/a/comments/abc/t/", "abc"}, MediaSocket.redirectPost("/r/a/comments/abc/t/"));
        assertNull(MediaSocket.redirectPost("https://www.reddit.com/r/a/"));
    }

    @Test
    public void anUnusableUrlEndsAtOnceWithNoAnswer() {
        MediaSocket s = MediaSocket.open("https://not-a-websocket.example/", 5000);
        assertNull(s.await(3000));
        assertTrue(s.isDone());
        s.close();
        MediaSocket t = MediaSocket.open("::bad url::", 5000);
        assertNull(t.await(3000));
        assertTrue(t.isDone());
    }
}
