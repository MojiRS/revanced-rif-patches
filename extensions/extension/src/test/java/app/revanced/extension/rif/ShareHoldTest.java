package app.revanced.extension.rif;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class ShareHoldTest {

    private static boolean listing(String host, String path) {
        return ShareHold.isListing(host, path, "claudeai");
    }

    @Test
    public void listingPaths() {
        String h = "www.reddit.com";
        assertTrue(listing(h, "/r/claudeai"));
        assertTrue(listing(h, "/r/claudeai/"));
        assertTrue(listing(h, "/r/claudeai.json"));
        assertTrue(listing(h, "/r/claudeai/.json"));
        assertTrue(listing(h, "/r/claudeai/hot"));
        assertTrue(listing(h, "/r/claudeai/hot/"));
        assertTrue(listing(h, "/r/claudeai/hot.json"));
        for (String sort : new String[] {"new", "top", "rising", "controversial", "best", "gilded"}) {
            assertTrue(sort, listing(h, "/r/claudeai/" + sort));
            assertTrue(sort, listing(h, "/r/claudeai/" + sort + ".json"));
        }
    }

    @Test
    public void caseIsIgnored() {
        assertTrue(listing("WWW.Reddit.com", "/R/ClaudeAI/Hot.JSON"));
        assertTrue(ShareHold.isListing("www.reddit.com", "/r/ClaudeAI", "claudeai"));
    }

    @Test
    public void hosts() {
        assertTrue(listing("reddit.com", "/r/claudeai"));
        assertTrue(listing("oauth.reddit.com", "/r/claudeai/hot"));
        assertFalse(listing("evil.example", "/r/claudeai"));
        assertFalse(listing("reddit.com.evil.example", "/r/claudeai"));
        assertFalse(listing("notreddit.com", "/r/claudeai"));
        assertFalse(listing(null, "/r/claudeai"));
        assertFalse(listing("www.reddit.com", null));
    }

    @Test
    public void otherRequestsAreNotListings() {
        String h = "www.reddit.com";
        assertFalse(listing(h, "/r/claudeai/about.json"));
        assertFalse(listing(h, "/r/claudeai/about"));
        assertFalse(listing(h, "/r/claudeai/about/rules.json"));
        assertFalse(listing(h, "/r/claudeai/comments/abc123/title"));
        assertFalse(listing(h, "/r/claudeai/comments/abc123.json"));
        assertFalse(listing(h, "/r/claudeai/search.json"));
        assertFalse(listing(h, "/r/claudeai/wiki/index"));
        assertFalse(listing(h, "/r/claudeai/hot/extra"));
        assertFalse(listing(h, "/r/claudeaix"));
        assertFalse(listing(h, "/r/claude"));
        assertFalse(listing(h, "/r/other"));
        assertFalse(listing(h, "/user/claudeai"));
        assertFalse(listing(h, "/api/info.json"));
        assertFalse(listing(h, ""));
    }

    @Test
    public void claimWindowAndOneShot() {
        ShareHold hold = new ShareHold("ClaudeAI", 1000);
        assertTrue(hold.isClaimable(1000));
        assertTrue(hold.isClaimable(1000 + ShareHold.CLAIM_WINDOW_MS));
        assertFalse(hold.isClaimable(1000 + ShareHold.CLAIM_WINDOW_MS + 1));
        // Not a listing: not claimed, still claimable.
        assertFalse(hold.tryClaim(1100, "www.reddit.com", "/r/claudeai/about.json"));
        assertTrue(hold.isClaimable(1100));
        // The first listing claims it, a second never does.
        assertTrue(hold.tryClaim(1200, "www.reddit.com", "/r/claudeai/hot.json"));
        assertFalse(hold.isClaimable(1200));
        assertFalse(hold.tryClaim(1300, "www.reddit.com", "/r/claudeai"));
    }

    @Test
    public void lateRequestIsNotClaimed() {
        ShareHold hold = new ShareHold("claudeai", 0);
        assertFalse(hold.tryClaim(ShareHold.CLAIM_WINDOW_MS + 1, "www.reddit.com", "/r/claudeai"));
        assertTrue(hold.tryClaim(ShareHold.CLAIM_WINDOW_MS, "www.reddit.com", "/r/claudeai"));
    }

    @Test
    public void releasedHoldCannotBeClaimed() {
        ShareHold hold = new ShareHold("claudeai", 0);
        hold.release(false);
        assertFalse(hold.isClaimable(0));
        assertFalse(hold.tryClaim(0, "www.reddit.com", "/r/claudeai"));
    }

    @Test
    public void releaseWithSkipDropsTheRequest() {
        ShareHold hold = new ShareHold("claudeai", 0);
        hold.release(true);
        assertTrue(hold.await(10));
    }

    @Test
    public void releaseWithoutSkipLetsItProceed() {
        ShareHold hold = new ShareHold("claudeai", 0);
        hold.release(false);
        assertFalse(hold.await(10));
    }

    @Test
    public void capLetsItProceed() {
        ShareHold hold = new ShareHold("claudeai", 0);
        long start = System.nanoTime();
        assertFalse(hold.await(50));
        assertTrue((System.nanoTime() - start) / 1_000_000L >= 40);
        // A late release after the cap changes nothing for the request that already went on.
        hold.release(true);
    }

    @Test
    public void firstReleaseWins() {
        ShareHold a = new ShareHold("claudeai", 0);
        a.release(true);
        a.release(false);
        assertTrue(a.await(10));
        ShareHold b = new ShareHold("claudeai", 0);
        b.release(false);
        b.release(true);
        assertFalse(b.await(10));
        assertTrue(b.isReleased());
    }

    @Test
    public void waiterWakesWhenReleasedFromAnotherThread() throws Exception {
        ShareHold hold = new ShareHold("claudeai", 0);
        AtomicBoolean result = new AtomicBoolean();
        Thread waiter = new Thread(() -> result.set(hold.await(5000)));
        waiter.start();
        Thread.sleep(50);
        assertTrue(waiter.isAlive());
        long start = System.nanoTime();
        hold.release(true);
        waiter.join(2000);
        assertFalse(waiter.isAlive());
        assertTrue(result.get());
        assertEquals(true, (System.nanoTime() - start) / 1_000_000L < 1000);
    }
}
