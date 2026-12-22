package app.revanced.extension.rif;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Which subreddits' about info rif loaded lately ("Reuse subreddit details"; no Android, so JVM tests
 * reach it). rif's load also writes the signed-in account's moderator flag and adds the subreddit to the
 * picker, so everything is forgotten when the account changes and when rif resets those
 * ({@link #forget}). Not keyed by account: the flag is stored once per subreddit, so what one account's
 * visit wrote is wrong for the next account, also when the first one returns.
 */
final class AboutCache {

    private static final int CAP = 200;

    private final Map<String, Long> loaded = new HashMap<>();
    // Name -> the generation its last load started in: a reply that was still on its way when
    // everything was forgotten (the previous account's) doesn't count.
    private final Map<String, Integer> started = new HashMap<>();
    private int generation;
    private String account;
    private boolean accountSeen;

    /** Notes the signed-in account (null: none); forgets everything if it's another one than last time. */
    synchronized void account(String name) {
        if (accountSeen && !(name == null ? account == null : name.equalsIgnoreCase(account))) forget();
        account = name;
        accountSeen = true;
    }

    /** Called as a load is about to start: true if this subreddit's info is still fresh (no load needed). */
    synchronized boolean freshAtStart(String subreddit, String accountName, long now) {
        account(accountName);
        String key = key(subreddit);
        if (started.size() >= CAP) started.clear();
        started.put(key, generation);
        return ApiThrottle.isFresh(loaded.get(key), now, ApiThrottle.ABOUT_TTL_MS);
    }

    /** A load's reply arrived. */
    synchronized void loaded(String subreddit, String accountName, long now) {
        account(accountName);
        String key = key(subreddit);
        Integer startedIn = started.get(key);
        if (startedIn != null && startedIn != generation) return;
        if (loaded.size() >= CAP) loaded.clear();
        loaded.put(key, now);
    }

    synchronized void forget() {
        loaded.clear();
        generation++;
    }

    private static String key(String subreddit) {
        return subreddit.toLowerCase(Locale.ROOT);
    }
}
