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
}
