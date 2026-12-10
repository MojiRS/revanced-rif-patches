package app.revanced.extension.rif;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ApiThrottleTest {

    private static final long MIN = 60_000L;

    @Test
    public void mailMinutesParsesTheListValues() {
        assertEquals(5, ApiThrottle.mailMinutes("5"));
        assertEquals(15, ApiThrottle.mailMinutes("15"));
        assertEquals(30, ApiThrottle.mailMinutes("30"));
        assertEquals(60, ApiThrottle.mailMinutes("60"));
        assertEquals(60, ApiThrottle.mailMinutes(" 60 "));
    }

    @Test
    public void mailMinutesFallsBackToFifteen() {
        assertEquals(15, ApiThrottle.mailMinutes(null));
        assertEquals(15, ApiThrottle.mailMinutes(""));
        assertEquals(15, ApiThrottle.mailMinutes("10"));
        assertEquals(15, ApiThrottle.mailMinutes("abc"));
    }

    @Test
    public void fiveMinutesLeavesTheDecisionToRif() {
        assertTrue(ApiThrottle.allowMailCheck(1000, 999, 5));
        assertTrue(ApiThrottle.allowMailCheck(1000, 1000, 5));
    }

    @Test
    public void longerIntervalsWaitSinceTheLastCheck() {
        long now = 100 * MIN;
        assertFalse(ApiThrottle.allowMailCheck(now, now - 6 * MIN, 15));
        assertFalse(ApiThrottle.allowMailCheck(now, now - (15 * MIN - 1), 15));
        assertTrue(ApiThrottle.allowMailCheck(now, now - 15 * MIN, 15));
        assertTrue(ApiThrottle.allowMailCheck(now, now - 16 * MIN, 15));
        assertFalse(ApiThrottle.allowMailCheck(now, now - 59 * MIN, 60));
        assertTrue(ApiThrottle.allowMailCheck(now, now - 60 * MIN, 60));
    }

    @Test
    public void neverCheckedAllows() {
        assertTrue(ApiThrottle.allowMailCheck(100 * MIN, 0, 60));
    }

    @Test
    public void aClockChangeCannotBlockForever() {
        long now = 100 * MIN;
        // A stamp far in the future (clock set back): abs() lets it through, like rif's own gate.
        assertTrue(ApiThrottle.allowMailCheck(now, now + 2 * 60 * MIN, 30));
        assertFalse(ApiThrottle.allowMailCheck(now, now + 5 * MIN, 30));
    }

    private static boolean skip(int code, String type, String auth, String url) {
        return ApiThrottle.skipBlockedRetry(code, type, auth, url);
    }

    @Test
    public void skipsRetryOnPermanentlyBlockedPaths() {
        assertTrue(skip(403, "text/html", null, "https://oauth.reddit.com/api/info.json?raw_json=1&id=t3_abc"));
        assertTrue(skip(403, "text/html; charset=utf-8", null, "https://oauth.reddit.com/api/info?id=t1_a,t3_b"));
        assertTrue(skip(403, "TEXT/HTML", null, "https://oauth.reddit.com/by_id/t3_abc.json"));
        assertTrue(skip(403, "text/html", null, "https://oauth.reddit.com/api/morechildren?link_id=t3_a"));
    }

    @Test
    public void keepsRetryEverywhereElse() {
        // JSON 403 (a real token problem), HTML with a challenge, other URLs, other codes.
        assertFalse(skip(403, "application/json", null, "https://oauth.reddit.com/api/info.json?id=t3_a"));
        assertFalse(skip(403, "text/html", "Bearer realm=\"reddit\"", "https://oauth.reddit.com/api/info.json"));
        assertFalse(skip(403, "text/html", null, "https://oauth.reddit.com/r/x/hot"));
        assertFalse(skip(403, "text/html", null, "https://oauth.reddit.com/r/info/hot?x=/api/info"));
        assertFalse(skip(403, null, null, "https://oauth.reddit.com/api/info.json"));
        assertFalse(skip(401, "text/html", null, "https://oauth.reddit.com/api/info.json"));
        assertFalse(skip(403, "text/html", null, null));
    }

    @Test
    public void readsTheUrlFromOkHttpsResponseText() {
        assertEquals("https://oauth.reddit.com/api/info.json?id=t3_a",
                ApiThrottle.urlOfResponseText("Response{protocol=h2, code=403, message=, url=https://oauth.reddit.com/api/info.json?id=t3_a}"));
        assertNull(ApiThrottle.urlOfResponseText("nothing"));
        assertNull(ApiThrottle.urlOfResponseText(null));
        assertEquals("/api/info.json", ApiThrottle.pathOf("https://oauth.reddit.com/api/info.json?id=t3_a#x"));
        assertEquals("/", ApiThrottle.pathOf("https://oauth.reddit.com/"));
        assertNull(ApiThrottle.pathOf("https://oauth.reddit.com"));
    }
}
