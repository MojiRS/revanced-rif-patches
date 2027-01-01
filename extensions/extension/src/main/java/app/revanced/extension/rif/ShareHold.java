package app.revanced.extension.rif;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * The hold on a share-link placeholder's subreddit listing request (I-74 B4): rif loads
 * r/&lt;sub&gt; in the placeholder MainActivity while the link resolves, and the placeholder is
 * always replaced, so that request (and the about.json that follows it) is wasted. The request's
 * worker thread waits here until the placeholder is gone. Pure Java (no Android classes) so the
 * rules are unit-testable; {@link ShareLinks} owns the wiring.
 *
 * One-shot: the first matching request claims the hold, a second request (the user navigated, a
 * recreated activity's reload) is never held.
 */
final class ShareHold {

    /** A request this long after the placeholder was created isn't its first listing load. */
    static final long CLAIM_WINDOW_MS = 3000;
    /** The longest a request waits; then it proceeds as it would have without the hold. */
    static final long HOLD_CAP_MS = 13000; // a cold-start relaunch after a failed resolve took ~10 s from the claim (emulator, 2026-12-09)

    // /r/<sub> or /r/<sub>/ , optionally followed by a sort segment, optionally ".json".
    private static final Pattern SORT = Pattern.compile(
            "(?:/(?:hot|new|top|rising|controversial|best|gilded))?/?(?:\\.json)?/?");

    private final String subLower;
    private final long createdAtMs;
    private final CountDownLatch latch = new CountDownLatch(1);
    private boolean claimed;
    private boolean released;
    private boolean skip;

    ShareHold(String sub, long createdAtMs) {
        this.subLower = sub.toLowerCase(Locale.ROOT);
        this.createdAtMs = createdAtMs;
    }

    /**
     * True if (host, path) is this sub's plain listing: reddit.com (or a subdomain), /r/&lt;sub&gt;,
     * then nothing, "/", ".json", or one sort segment with an optional ".json". Not about.json,
     * not /comments/, not another sub, not a search or wiki page. Case-insensitive.
     */
    static boolean isListing(String host, String path, String subLower) {
        if (host == null || path == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        if (!h.equals("reddit.com") && !h.endsWith(".reddit.com")) return false;
        String prefix = "/r/" + subLower;
        String p = path.toLowerCase(Locale.ROOT);
        if (!p.startsWith(prefix)) return false;
        return SORT.matcher(p.substring(prefix.length())).matches();
    }

    /** Claims the hold for a request now at [nowMs]; true once, for the first listing in the window. */
    synchronized boolean tryClaim(long nowMs, String host, String path) {
        if (claimed || released) return false;
        if (nowMs - createdAtMs > CLAIM_WINDOW_MS) return false;
        if (!isListing(host, path, subLower)) return false;
        claimed = true;
        return true;
    }

    /** True while nobody has claimed it and the claim window is still open. */
    synchronized boolean isClaimable(long nowMs) {
        return !claimed && !released && nowMs - createdAtMs <= CLAIM_WINDOW_MS;
    }

    /** Ends the hold; the first call wins. [skipRequest]: the request is to be dropped (null result). */
    synchronized void release(boolean skipRequest) {
        if (released) return;
        released = true;
        skip = skipRequest;
        latch.countDown();
    }

    synchronized boolean isReleased() {
        return released;
    }

    /** Waits for the release for at most [capMs]; true only if released with "skip the request". */
    boolean await(long capMs) {
        try {
            if (!latch.await(capMs, TimeUnit.MILLISECONDS)) return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        synchronized (this) {
            return skip;
        }
    }
}
