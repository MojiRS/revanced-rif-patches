package app.revanced.extension.rif;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** JVM tests for {@link ListingTee} and {@link PollModel#fromListing}. */
public class ListingTeeTest {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static final class Got implements ListingTee.Sink {
        final List<String> texts = new ArrayList<>();

        @Override
        public void listing(String text) {
            texts.add(text);
        }
    }

    private static byte[] drain(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[7];
        int n;
        while ((n = in.read(buf, 0, buf.length)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static final String TWO = "[{\"kind\":\"Listing\",\"data\":{\"children\":[{\"kind\":\"t3\",\"data\":{\"id\":\"abc\"}}]}},"
            + "{\"kind\":\"Listing\",\"data\":{\"children\":[{\"kind\":\"t1\",\"data\":{\"body\":\"c\"}}]}}]";
    private static final String LISTING0 = TWO.substring(0, TWO.indexOf("},{\"kind\":\"Listing\",\"data\":{\"children\":[{\"kind\":\"t1\"") + 1);

    @Test
    public void passesEverythingThroughAndCapturesListingZero() throws IOException {
        Got got = new Got();
        byte[] all = TWO.getBytes(UTF8);
        assertArrayEquals(all, drain(new ListingTee(new ByteArrayInputStream(all), got)));
        assertEquals(1, got.texts.size());
        assertEquals(LISTING0, got.texts.get(0));
    }

    @Test
    public void bracesBracketsAndQuotesInsideStringsDontCount() throws IOException {
        String text = "[{\"a\":\"}]}\\\"{[ \\\\\",\"b\":{\"c\":[1,2]}},{\"x\":1}]";
        Got got = new Got();
        assertArrayEquals(text.getBytes(UTF8), drain(new ListingTee(new ByteArrayInputStream(text.getBytes(UTF8)), got)));
        assertEquals(1, got.texts.size());
        assertEquals("[{\"a\":\"}]}\\\"{[ \\\\\",\"b\":{\"c\":[1,2]}}", got.texts.get(0));
    }

    @Test
    public void captureSurvivesAnySplit() throws IOException {
        byte[] all = TWO.getBytes(UTF8);
        for (int chunk = 1; chunk < 12; chunk++) {
            Got got = new Got();
            ListingTee tee = new ListingTee(new ByteArrayInputStream(all), got);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[chunk];
            int n;
            while ((n = tee.read(buf, 0, chunk)) >= 0) out.write(buf, 0, n);
            assertArrayEquals(all, out.toByteArray());
            assertEquals("chunk " + chunk, Arrays_asList(LISTING0), got.texts);
        }
    }

    private static List<String> Arrays_asList(String s) {
        List<String> l = new ArrayList<>();
        l.add(s);
        return l;
    }

    @Test
    public void singleByteReadsWorkToo() throws IOException {
        Got got = new Got();
        ListingTee tee = new ListingTee(new ByteArrayInputStream(TWO.getBytes(UTF8)), got);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int b;
        while ((b = tee.read()) >= 0) out.write(b);
        assertEquals(TWO, new String(out.toByteArray(), UTF8));
        assertEquals(Arrays_asList(LISTING0), got.texts);
    }

    @Test
    public void multiByteTextSurvives() throws IOException {
        String text = "[{\"t\":\"“Warthog” é\"},{}]";
        Got got = new Got();
        drain(new ListingTee(new ByteArrayInputStream(text.getBytes(UTF8)), got));
        assertEquals(Arrays_asList("[{\"t\":\"“Warthog” é\"}"), got.texts);
    }

    @Test
    public void anErrorObjectIsNotACapture() throws IOException {
        String text = "{\"message\":\"Forbidden\",\"error\":403}";
        Got got = new Got();
        assertArrayEquals(text.getBytes(UTF8), drain(new ListingTee(new ByteArrayInputStream(text.getBytes(UTF8)), got)));
        assertTrue(got.texts.isEmpty());
        // Leading whitespace is fine.
        Got ws = new Got();
        drain(new ListingTee(new ByteArrayInputStream(("\n  " + TWO).getBytes(UTF8)), ws));
        assertEquals(1, ws.texts.size());
    }

    @Test
    public void anEmptyArrayAndTruncatedInputGiveNothing() throws IOException {
        Got got = new Got();
        drain(new ListingTee(new ByteArrayInputStream("[]".getBytes(UTF8)), got));
        drain(new ListingTee(new ByteArrayInputStream("[{\"a\":".getBytes(UTF8)), got));
        assertTrue(got.texts.isEmpty());
    }

    @Test
    public void aListingOverTheCapIsPassedThroughUncaptured() throws IOException {
        StringBuilder sb = new StringBuilder("[{\"a\":\"");
        for (int i = 0; i < ListingTee.CAP + 100; i++) sb.append('x');
        sb.append("\"},{}]");
        byte[] all = sb.toString().getBytes(UTF8);
        Got got = new Got();
        assertArrayEquals(all, drain(new ListingTee(new ByteArrayInputStream(all), got)));
        assertTrue(got.texts.isEmpty());
    }

    @Test
    public void aThrowingSinkDoesNotBreakTheRead() throws IOException {
        byte[] all = TWO.getBytes(UTF8);
        ListingTee tee = new ListingTee(new ByteArrayInputStream(all), text -> {
            throw new IllegalStateException("boom");
        });
        assertArrayEquals(all, drain(tee));
    }

    @Test
    public void skipKeepsTheCaptureWhole() throws IOException {
        Got got = new Got();
        ListingTee tee = new ListingTee(new ByteArrayInputStream(TWO.getBytes(UTF8)), got);
        assertEquals(10, tee.skip(10));
        // The first 10 bytes went through the scanner, not around it.
        byte[] rest = drain(tee);
        assertEquals(TWO.length() - 10, rest.length);
        assertEquals(Arrays_asList(LISTING0), got.texts);
        assertFalse(tee.markSupported());
        try {
            tee.reset();
            fail();
        } catch (IOException expected) {
        }
    }

    @Test
    public void rifsOwnReadErrorsComeThroughUnchanged() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("network");
            }
        };
        try {
            new ListingTee(broken, new Got()).read(new byte[4], 0, 4);
            fail();
        } catch (IOException e) {
            assertEquals("network", e.getMessage());
        }
    }

    // ---- the poll in the capture -----------------------------------------------------------

    private static final String POST = "[{\"kind\":\"Listing\",\"data\":{\"children\":[{\"kind\":\"t3\",\"data\":{"
            + "\"id\":\"1y7amxm\",\"subreddit\":\"MojiTesting\",\"selftext\":\"x\","
            + "\"poll_data\":{\"voting_end_timestamp\":1796066673442,\"total_vote_count\":3,\"user_selection\":null,"
            + "\"options\":[{\"text\":\"Fish &amp; chips\",\"id\":\"1\"},{\"text\":\"a &lt;b&gt; &amp;lt; c\",\"id\":\"2\"}]}}}]}},"
            + "{\"kind\":\"Listing\",\"data\":{\"children\":[]}}]";

    @Test
    public void aPollIsReadFromTheCaptureWithItsTextUnescaped() throws IOException {
        Got got = new Got();
        drain(new ListingTee(new ByteArrayInputStream(POST.getBytes(UTF8)), got));
        assertEquals(1, got.texts.size());
        PollModel.Captured c = PollModel.fromListing(got.texts.get(0));
        assertNotNull(c);
        assertEquals("1y7amxm", c.id);
        assertEquals("MojiTesting", c.model.subreddit);
        assertEquals(3, c.model.total);
        assertEquals("Fish & chips", c.model.options.get(0).text);
        assertEquals("a <b> &lt; c", c.model.options.get(1).text);
        assertEquals("2", c.model.options.get(1).id);
        assertEquals(-1, c.model.options.get(1).votes);
    }

    @Test
    public void postsWithoutAPollGiveNothing() throws IOException {
        Got got = new Got();
        drain(new ListingTee(new ByteArrayInputStream(TWO.getBytes(UTF8)), got));
        assertNull(PollModel.fromListing(got.texts.get(0)));
        assertNull(PollModel.fromListing(null));
        assertNull(PollModel.fromListing("[{\"poll_data\":{"));
        // A poll key that is only text in the post's body is no poll.
        assertNull(PollModel.fromListing("[{\"kind\":\"Listing\",\"data\":{\"children\":[{\"kind\":\"t3\",\"data\":{"
                + "\"id\":\"q\",\"selftext\":\"\\\"poll_data\\\": {\"}}]}}"));
    }

    @Test
    public void unescapeHtmlUndoesRedditsThreeEntities() {
        assertEquals("a < b > c & d", PollModel.unescapeHtml("a &lt; b &gt; c &amp; d"));
        assertEquals("&lt;", PollModel.unescapeHtml("&amp;lt;"));
        assertEquals("plain", PollModel.unescapeHtml("plain"));
        assertNull(PollModel.unescapeHtml(null));
    }
}
