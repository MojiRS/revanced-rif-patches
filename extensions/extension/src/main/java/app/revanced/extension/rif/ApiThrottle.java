package app.revanced.extension.rif;

/**
 * Pure decisions behind "Reduce API calls" (no Android, so JVM tests reach them): how long
 * to wait between in-app mail checks. {@link ReduceApiCalls} holds the hooks and the clocks.
 */
final class ApiThrottle {

    static final int MAIL_DEFAULT_MINUTES = 15;

    private ApiThrottle() {}

    /** The in-app mail interval from the stored list value: 5, 15, 30 or 60 minutes, else 15. */
    static int mailMinutes(String stored) {
        if (stored == null) return MAIL_DEFAULT_MINUTES;
        switch (stored.trim()) {
            case "5":
                return 5;
            case "15":
                return 15;
            case "30":
                return 30;
            case "60":
                return 60;
            default:
                return MAIL_DEFAULT_MINUTES;
        }
    }

    static final long SYNC_INTERVAL_MS = 60L * 60_000L;
    static final long ABOUT_TTL_MS = 30L * 60_000L;

    /**
     * Whether a fresh subscription sync may start: none yet in this process for the account
     * ({@code last == null}), or the last one is at least an hour old. A clock that went backwards
     * (negative age) counts as old, so a sync is never blocked for long.
     */
    static boolean allowSync(Long last, long now, long intervalMs) {
        if (last == null) return true;
        long age = now - last;
        return age < 0 || age >= intervalMs;
    }

    /** Whether something fetched at {@code at} (null: never) is still fresh at {@code now}, for a {@code ttlMs} lifetime. */
    static boolean isFresh(Long at, long now, long ttlMs) {
        if (at == null) return false;
        long age = now - at;
        return age >= 0 && age < ttlMs;
    }

    static final long PROFILE_WINDOW_MS = 30_000L;
    static final long GALLERY_TTL_MS = 10L * 60_000L;
    static final int GALLERY_CAP = 20;

    /** Whether a profile's about/trophies loads were started at {@code startedAt} (null: never), less than 30 s before {@code now}. */
    static boolean profileLoadsRunning(Long startedAt, long now) {
        return isFresh(startedAt, now, PROFILE_WINDOW_MS);
    }

    /**
     * Whether the in-app mail check may run. At 5 minutes or less rif's own gate in
     * CheckMailService.k() applies, so we let it through. Otherwise the last check (rif's stamp,
     * 0 when never) must be at least {@code minutes} old. abs(), like rif's gate, so a clock change
     * can't block the check forever.
     */
    static boolean allowMailCheck(long now, long lastCheck, int minutes) {
        if (minutes <= 5) return true;
        return Math.abs(now - lastCheck) >= minutes * 60_000L;
    }

    // ---- Reddit's permanent block page (h3.c.Y / i3.c.Y) ----

    private static final String[] BLOCKED_PATHS_EXACT = {
        "/api/info", "/api/info.json", "/api/morechildren", "/api/morechildren.json",
    };
    private static final String BLOCKED_PATH_PREFIX = "/by_id/";

    /**
     * Whether a 403 should not trigger rif's "invalidate the token and send the request again":
     * Reddit's block page (HTML, and no WWW-Authenticate challenge, so the token isn't the problem)
     * for an endpoint it blocks for good. A listing or any other URL keeps rif's retry, because the
     * edge block there can be short-lived.
     */
    static boolean skipBlockedRetry(int code, String contentType, String wwwAuthenticate, String url) {
        if (code != 403) return false;
        if (wwwAuthenticate != null) return false;
        if (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT).contains("text/html")) return false;
        String path = pathOf(url);
        if (path == null) return false;
        if (path.startsWith(BLOCKED_PATH_PREFIX)) return true;
        for (String p : BLOCKED_PATHS_EXACT) {
            if (path.equals(p)) return true;
        }
        return false;
    }

    /** The request URL out of OkHttp's {@code Response.toString()} ("Response{protocol=h2, code=403, message=, url=...}"). */
    static String urlOfResponseText(String text) {
        if (text == null) return null;
        int i = text.indexOf("url=");
        if (i < 0) return null;
        String url = text.substring(i + 4);
        if (url.endsWith("}")) url = url.substring(0, url.length() - 1);
        return url;
    }

    /** The path of an absolute URL, without query or fragment ("https://h/a/b?x=1" gives "/a/b"); null if there is none. */
    static String pathOf(String url) {
        if (url == null) return null;
        int scheme = url.indexOf("://");
        int start = scheme < 0 ? 0 : url.indexOf('/', scheme + 3);
        if (start < 0) return null;
        int end = url.length();
        int q = url.indexOf('?', start);
        if (q >= 0) end = q;
        int h = url.indexOf('#', start);
        if (h >= 0 && h < end) end = h;
        return url.substring(start, end);
    }
}
