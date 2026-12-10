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
}
