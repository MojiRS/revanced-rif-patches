package app.revanced.extension.rif;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
}
