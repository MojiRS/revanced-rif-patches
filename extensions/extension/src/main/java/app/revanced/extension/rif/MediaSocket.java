package app.revanced.extension.rif;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * A minimal websocket client for Reddit's upload socket: after an image or video post is sent, the
 * upload's websocket_url announces the finished post (one text frame, {"payload":{"redirect":
 * "<post url>"}}, or {"type":"failed"}), which saves polling the user's submitted page. rif's build
 * has no OkHttp WebSocket, so this speaks the protocol itself: a TLS socket (hostname verified), the
 * HTTP upgrade, and a reader for text, ping, pong and close frames (RFC 6455). It runs on a daemon
 * thread that stops by itself after a fixed time, so a post that is never sent can't leak it. Any
 * failure just means "no answer": the caller then polls as it always did.
 */
final class MediaSocket {

    private static final String TAG = "RifImageHosting";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** {@link #await}'s answer when Reddit says the post failed. */
    static final String FAILED = "\u0000failed";

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int CONNECT_TIMEOUT_MS = 10000;
    /** The largest message (and frame) accepted; the one we want is a few hundred bytes. */
    static final int MAX_PAYLOAD = 64 * 1024;
    private static final Pattern COMMENTS = Pattern.compile("/comments/([a-z0-9]+)");
    private static final SecureRandom RANDOM = new SecureRandom();

    // ------------------------------------------------------------ pure parts

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    /** Standard base64 with padding (android.util.Base64 isn't there in JVM tests). */
    static String base64(byte[] in) {
        StringBuilder sb = new StringBuilder((in.length + 2) / 3 * 4);
        for (int i = 0; i < in.length; i += 3) {
            int b0 = in[i] & 0xff;
            int b1 = i + 1 < in.length ? in[i + 1] & 0xff : 0;
            int b2 = i + 2 < in.length ? in[i + 2] & 0xff : 0;
            sb.append(B64[b0 >> 2]).append(B64[((b0 & 3) << 4) | (b1 >> 4)]);
            sb.append(i + 1 < in.length ? B64[((b1 & 15) << 2) | (b2 >> 6)] : '=');
            sb.append(i + 2 < in.length ? B64[b2 & 63] : '=');
        }
        return sb.toString();
    }

    /** The Sec-WebSocket-Accept value the server must answer {@code key} with. */
    static String acceptKey(String key) {
        try {
            return base64(MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(UTF8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The HTTP upgrade request; {@code pathAndQuery} is sent as it is. */
    static String handshakeRequest(String host, String pathAndQuery, String key) {
        return "GET " + pathAndQuery + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Origin: https://www.reddit.com\r\n\r\n";
    }

    /** Whether the server's reply (status line and headers) accepts the upgrade for {@code key}. */
    static boolean handshakeAccepted(String response, String key) {
        String[] lines = response.split("\r\n");
        if (lines.length == 0) return false;
        String[] status = lines[0].split(" ");
        if (status.length < 2 || !"101".equals(status[1])) return false;
        String accept = null;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0 && "sec-websocket-accept".equalsIgnoreCase(lines[i].substring(0, colon).trim())) {
                accept = lines[i].substring(colon + 1).trim();
            }
        }
        return accept != null && accept.equals(acceptKey(key));
    }

    /** A client frame (always masked, as the protocol demands) with a payload under 126 bytes. */
    static byte[] maskedFrame(int opcode, byte[] payload, byte[] mask) {
        if (payload.length > 125) throw new IllegalArgumentException("payload too long");
        byte[] out = new byte[2 + 4 + payload.length];
        out[0] = (byte) (0x80 | opcode);
        out[1] = (byte) (0x80 | payload.length);
        System.arraycopy(mask, 0, out, 2, 4);
        for (int i = 0; i < payload.length; i++) out[6 + i] = (byte) (payload[i] ^ mask[i & 3]);
        return out;
    }

    /**
     * Reads frames and returns whole text messages. A ping is answered with a pong that repeats its
     * payload (written to {@code out}); a close frame or the end of the stream ends it (null).
     */
    static final class Reader {
        private final InputStream in;
        private final OutputStream out;
        private final long deadlineMs;

        Reader(InputStream in, OutputStream out) {
            this(in, out, Long.MAX_VALUE);
        }

        /** Gives up at the first frame after {@code deadlineMs} (wall clock), so pings can't keep it reading. */
        Reader(InputStream in, OutputStream out, long deadlineMs) {
            this.in = in;
            this.out = out;
            this.deadlineMs = deadlineMs;
        }

        /** The next text message, or null once the server closed. */
        String next() throws IOException {
            ByteArrayOutputStream message = null;
            while (true) {
                if (System.currentTimeMillis() >= deadlineMs) throw new IOException("time limit");
                int b0 = in.read();
                if (b0 < 0) return null;
                int b1 = in.read();
                if (b1 < 0) throw new EOFException();
                int opcode = b0 & 0x0f;
                boolean fin = (b0 & 0x80) != 0;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7f;
                if (len == 126) {
                    len = ((long) readByte() << 8) | readByte();
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
                }
                if (len < 0 || len > MAX_PAYLOAD) throw new IOException("frame too long: " + len);
                byte[] mask = null;
                if (masked) {
                    mask = new byte[4];
                    readFully(mask);
                }
                byte[] payload = new byte[(int) len];
                readFully(payload);
                if (mask != null) {
                    for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
                }
                switch (opcode) {
                    case 0x1:
                    case 0x0:
                        if (opcode == 0x1) message = new ByteArrayOutputStream();
                        if (message == null) throw new IOException("continuation without a start");
                        if (message.size() + payload.length > MAX_PAYLOAD) throw new IOException("message too long");
                        message.write(payload, 0, payload.length);
                        if (fin) return new String(message.toByteArray(), UTF8);
                        break;
                    case 0x9:
                        byte[] mk = new byte[4];
                        RANDOM.nextBytes(mk);
                        out.write(maskedFrame(0xA, payload.length <= 125 ? payload : new byte[0], mk));
                        out.flush();
                        break;
                    case 0x8:
                        return null;
                    default:
                        // pong, binary: nothing we want
                        break;
                }
            }
        }

        private int readByte() throws IOException {
            int b = in.read();
            if (b < 0) throw new EOFException();
            return b;
        }

        private void readFully(byte[] buf) throws IOException {
            int at = 0;
            while (at < buf.length) {
                int n = in.read(buf, at, buf.length - at);
                if (n < 0) throw new EOFException();
                at += n;
            }
        }
    }

    /**
     * What one websocket message says: the post's URL, {@link #FAILED}, or null for anything else
     * (keep reading).
     */
    static String parseMessage(String text) {
        try {
            JSONObject o = new JSONObject(text);
            if ("failed".equals(o.optString("type", ""))) return FAILED;
            JSONObject payload = o.optJSONObject("payload");
            String redirect = payload != null ? payload.optString("redirect", "") : "";
            return redirect.length() > 0 ? redirect : null;
        } catch (JSONException e) {
            return null;
        }
    }

    /** The post id in a redirect URL (.../comments/{id}/...), or null. */
    static String redirectId(String redirect) {
        if (redirect == null) return null;
        Matcher m = COMMENTS.matcher(redirect);
        return m.find() ? m.group(1) : null;
    }

    /** {permalink, id} for a redirect URL (the path from /r/... on), or null if it names no post. */
    static String[] redirectPost(String redirect) {
        String id = redirectId(redirect);
        if (id == null) return null;
        String path = redirect;
        int scheme = path.indexOf("://");
        if (scheme >= 0) {
            int slash = path.indexOf('/', scheme + 3);
            path = slash >= 0 ? path.substring(slash) : "/";
        }
        int cut = path.indexOf('?');
        if (cut >= 0) path = path.substring(0, cut);
        return path.startsWith("/") ? new String[] {path, id} : null;
    }

    // -------------------------------------------------------------- the socket

    private final String url;
    private final long deadlineMs;
    private final Object lock = new Object();
    private String result;
    private boolean done;
    private boolean closed;
    private Socket socket;
    private volatile OutputStream out;
    private final long openedMs = System.currentTimeMillis();

    private MediaSocket(String url, long capMs) {
        this.url = url;
        this.deadlineMs = openedMs + capMs;
    }

    /**
     * Connects to {@code wssUrl} on a daemon thread and listens for the post's message for up to
     * {@code capMs}. Never throws; a bad URL gives a socket that has already ended.
     */
    static MediaSocket open(final String wssUrl, long capMs) {
        final MediaSocket s = new MediaSocket(wssUrl, capMs);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                s.run();
            }
        }, "RifMediaSocket");
        t.setDaemon(true);
        t.start();
        return s;
    }

    /**
     * Waits up to {@code ms} (0: just look) for the answer. Returns the redirect URL, {@link #FAILED},
     * or null if there is none yet, the socket failed or ended, or time ran out.
     */
    String await(long ms) {
        long end = System.currentTimeMillis() + ms;
        synchronized (lock) {
            while (result == null && !done) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return result;
        }
    }

    /** Whether the socket has ended without (or with) an answer. */
    boolean isDone() {
        synchronized (lock) {
            return done;
        }
    }

    /** Stops listening and closes the connection (a close frame first, best effort). */
    void close() {
        Socket s;
        synchronized (lock) {
            closed = true;
            done = true;
            s = socket;
            lock.notifyAll();
        }
        finish(s);
    }

    private void finish(Socket s) {
        if (s == null) return;
        try {
            OutputStream o = out;
            if (o != null) {
                byte[] mask = new byte[4];
                RANDOM.nextBytes(mask);
                synchronized (o) {
                    o.write(maskedFrame(0x8, new byte[0], mask));
                    o.flush();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            s.close();
        } catch (Throwable ignored) {
        }
    }

    private void run() {
        long t0 = System.currentTimeMillis();
        Socket s = null;
        try {
            URI uri = new URI(url);
            if (!"wss".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                Log.w(TAG, "websocket: not a wss URL");
                return;
            }
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : 443;
            String path = uri.getRawPath() == null || uri.getRawPath().length() == 0 ? "/" : uri.getRawPath();
            if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();

            Socket plain = new Socket();
            plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, host, port, true);
            s = ssl;
            synchronized (lock) {
                if (closed) return;
                socket = ssl;
            }
            ssl.setSoTimeout(CONNECT_TIMEOUT_MS);
            ssl.startHandshake();
            SSLSession session = ssl.getSession();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)) {
                Log.w(TAG, "websocket: host name not verified");
                return;
            }
            byte[] keyBytes = new byte[16];
            RANDOM.nextBytes(keyBytes);
            String key = base64(keyBytes);
            OutputStream o = ssl.getOutputStream();
            o.write(handshakeRequest(port == 443 ? host : host + ":" + port, path, key).getBytes(UTF8));
            o.flush();
            InputStream in = ssl.getInputStream();
            String head = readHead(in);
            if (!handshakeAccepted(head, key)) {
                Log.w(TAG, "websocket: upgrade refused: " + head.split("\r\n")[0]);
                return;
            }
            out = o;
            Log.d(TAG, "websocket: connected in " + (System.currentTimeMillis() - t0) + " ms");
            Reader reader = new Reader(in, new SyncOut(o), deadlineMs);
            while (true) {
                long left = deadlineMs - System.currentTimeMillis();
                if (left <= 0) {
                    Log.w(TAG, "websocket: gave up after the time limit");
                    return;
                }
                ssl.setSoTimeout((int) Math.min(left, Integer.MAX_VALUE));
                String text = reader.next();
                if (text == null) {
                    Log.w(TAG, "websocket: closed by the server");
                    return;
                }
                String answer = parseMessage(text);
                Log.d(TAG, "websocket: message after " + (System.currentTimeMillis() - openedMs) + " ms: "
                        + (answer == null ? "(ignored)" : FAILED.equals(answer) ? "failed" : "redirect"));
                if (answer != null) {
                    synchronized (lock) {
                        result = answer;
                        lock.notifyAll();
                    }
                    return;
                }
            }
        } catch (java.net.SocketTimeoutException e) {
            Log.w(TAG, "websocket: timed out");
        } catch (Throwable e) {
            if (!closed) Log.w(TAG, "websocket: " + e);
        } finally {
            synchronized (lock) {
                done = true;
                lock.notifyAll();
            }
            finish(s);
        }
    }

    /** Writes from the reader thread (pongs) and from {@link #close} never interleave. */
    private static final class SyncOut extends OutputStream {
        private final OutputStream o;

        SyncOut(OutputStream o) {
            this.o = o;
        }

        @Override
        public void write(int b) throws IOException {
            synchronized (o) {
                o.write(b);
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            synchronized (o) {
                o.write(b, off, len);
            }
        }

        @Override
        public void flush() throws IOException {
            synchronized (o) {
                o.flush();
            }
        }
    }

    /** Reads up to the blank line ending an HTTP reply head, without reading past it. */
    static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int b = in.read();
            if (b < 0) throw new EOFException();
            head.write(b);
            if (head.size() > 16 * 1024) throw new IOException("reply head too long");
            if ((b == '\r' && (state == 0 || state == 2)) || (b == '\n' && (state == 1 || state == 3))) state++;
            else state = b == '\r' ? 1 : 0;
        }
        return new String(head.toByteArray(), UTF8);
    }
}
