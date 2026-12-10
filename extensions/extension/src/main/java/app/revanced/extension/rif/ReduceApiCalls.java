package app.revanced.extension.rif;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Entry points of the "Reduce API calls" patch. Each one is called from a hook in rif and returns
 * what rif would have done when anything goes wrong (every method catches Throwable). The decisions
 * themselves are in {@link ApiThrottle}.
 */
public final class ReduceApiCalls {

    private static final String TAG = "RifApiCalls";

    private ReduceApiCalls() {}

    // ---- In-app mail check (b5.r0.c7 / c5.r0.R6 before CheckMailService.m()) ----

    /**
     * True when the in-app mail check may run now. CheckMailService.k() keeps its own 5-minute gate
     * (rif's stamp); this adds the longer interval from the setting on top of the same stamp. The
     * background "Check mail outside app" job doesn't pass through here.
     */
    public static boolean allowInAppMailCheck() {
        try {
            int minutes = Settings.apiMailCheckMinutes();
            if (minutes <= 5) return true;
            Context ctx = Settings.context();
            if (ctx == null) return true;
            SharedPreferences p = ctx.getSharedPreferences("LAST_MAIL_CHECK_TIME_MILLIS", Context.MODE_PRIVATE);
            long last = p.getLong("lastMailCheckTimeMillis", 0L);
            return ApiThrottle.allowMailCheck(System.currentTimeMillis(), last, minutes);
        } catch (Throwable t) {
            Log.w(TAG, "mail interval check failed", t);
            return true;
        }
    }

    // ---- Reddit's block page (h3.c.Y / i3.c.Y, top of the non-success handler) ----

    /**
     * True when rif's "invalidate the token and retry" should be skipped for this 403 (the hook then
     * sets rif's own "retry done" flag, so rif throws the same error it throws after the second 403).
     */
    public static boolean skipTokenRetry(Object response, String contentType, String wwwAuthenticate) {
        try {
            if (!Settings.apiSkipDuplicates()) return false;
            String url = ApiThrottle.urlOfResponseText(String.valueOf(response));
            return ApiThrottle.skipBlockedRetry(403, contentType, wwwAuthenticate, url);
        } catch (Throwable t) {
            Log.w(TAG, "block page check failed", t);
            return false;
        }
    }
}
