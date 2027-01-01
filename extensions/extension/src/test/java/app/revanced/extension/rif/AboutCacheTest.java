package app.revanced.extension.rif;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AboutCacheTest {

    private static final long MIN = 60_000L;

    private final AboutCache cache = new AboutCache();

    private void load(String subreddit, String account, long now) {
        cache.freshAtStart(subreddit, account, now);
        cache.loaded(subreddit, account, now);
    }

    @Test
    public void reusedForThirtyMinutes() {
        assertFalse(cache.freshAtStart("Pics", "x", 0));
        cache.loaded("Pics", "x", 0);
        assertTrue(cache.freshAtStart("pics", "x", 29 * MIN));
        assertFalse(cache.freshAtStart("pics", "x", 30 * MIN));
        assertFalse(cache.freshAtStart("aww", "x", MIN));
    }

    @Test
    public void anotherAccountLoadsAgain() {
        load("mysub", "x", 0);
        assertFalse(cache.freshAtStart("mysub", "y", MIN));
    }

    @Test
    public void returningToTheFirstAccountLoadsAgain() {
        load("mysub", "x", 0);
        load("mysub", "y", MIN);
        assertFalse(cache.freshAtStart("mysub", "x", 2 * MIN));
    }

    @Test
    public void loggedOutIsAnotherAccount() {
        load("mysub", "x", 0);
        assertFalse(cache.freshAtStart("mysub", null, MIN));
        cache.loaded("mysub", null, MIN);
        assertTrue(cache.freshAtStart("mysub", null, 2 * MIN));
        assertFalse(cache.freshAtStart("mysub", "x", 3 * MIN));
    }

    @Test
    public void aSwitchSeenOnlyByTheSyncCounts() {
        load("mysub", "x", 0);
        cache.account("y");
        cache.account("x");
        assertFalse(cache.freshAtStart("mysub", "x", MIN));
    }

    @Test
    public void forgetLoadsAgain() {
        load("mysub", "x", 0);
        cache.forget();
        assertFalse(cache.freshAtStart("mysub", "x", MIN));
    }

    @Test
    public void aReplyFromBeforeTheSwitchDoesNotCount() {
        cache.freshAtStart("mysub", "x", 0);
        cache.account("y");
        cache.loaded("mysub", "y", MIN);
        assertFalse(cache.freshAtStart("mysub", "y", 2 * MIN));
        cache.loaded("mysub", "y", 2 * MIN);
        assertTrue(cache.freshAtStart("mysub", "y", 3 * MIN));
    }

    @Test
    public void aReplyWithoutASeenStartCounts() {
        cache.loaded("mysub", "x", 0);
        assertTrue(cache.freshAtStart("mysub", "x", MIN));
    }
}
