package app.revanced.extension.rif;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entry points of the "Reduce API calls" patch. Each one is called from a hook in rif and returns
 * what rif would have done when anything goes wrong (every method catches Throwable). The decisions
 * themselves are in {@link ApiThrottle}.
 */
public final class ReduceApiCalls {

    private static final String TAG = "RifApiCalls";

    private ReduceApiCalls() {}

    // ---- Feed behind a link (MainActivity.l1, the COMMENTS case) ----

    /**
     * True when rif shouldn't preload the subreddit's feed behind a post opened from a link. rif's toolbar
     * Up arrow builds a missing feed itself (MainActivity.h2), and hardware Back never shows it. Not when
     * the intent asks for a particular feed sort (after posting: the feed behind shows NEW), and not with
     * rif's Dual pane on (the feed is beside the post).
     */
    public static boolean deferLinkFeed(Activity activity) {
        try {
            if (activity == null || !Settings.apiLinkFeedOnDemand()) return false;
            if (activity.getIntent() != null && activity.getIntent().hasExtra("thread_sort_option")) return false;
            return !Settings.dualPaneSetting(activity);
        } catch (Throwable t) {
            Log.w(TAG, "link feed check failed", t);
            return false;
        }
    }

    // ---- Subscription sync (the picker fragment's onViewCreated, and the sync task's constructor) ----

    // Account -> when its last sync started (elapsedRealtime). Per process on purpose: the first
    // sync after a start always runs, so a restart is the way to sync now.
    private static final ConcurrentHashMap<String, Long> LAST_SYNC = new ConcurrentHashMap<>();

    /**
     * Whether rif's "start a subscription sync" check may go ahead. {@code rifWants} is what rif decided
     * (logged in); it is returned unchanged when false, when the setting is off, or when the account is unknown.
     */
    public static boolean allowSubscriptionSync(boolean rifWants) {
        try {
            if (!rifWants || !Settings.apiSubscriptionsHourly()) return rifWants;
            String account = account();
            if (account == null) return rifWants;
            return ApiThrottle.allowSync(LAST_SYNC.get(account), SystemClock.elapsedRealtime(), ApiThrottle.SYNC_INTERVAL_MS);
        } catch (Throwable t) {
            Log.w(TAG, "subscription sync check failed", t);
            return rifWants;
        }
    }

    /** Called when a fresh sync is created (drawer, login, account switch, reset): stamps the account. */
    public static void subscriptionSyncStarted(Context ctx) {
        try {
            String account = account(ctx);
            ABOUT.account(account);
            if (account != null) LAST_SYNC.put(account, SystemClock.elapsedRealtime());
        } catch (Throwable t) {
            Log.w(TAG, "subscription sync stamp failed", t);
        }
    }

    private static String account() {
        return account(Settings.context());
    }

    private static String account(Context ctx) {
        if (ctx == null) return null;
        String name = RedditApi.userName(ctx);
        return name == null || name.length() == 0 ? null : name;
    }

    // ---- Subreddit about.json (the about loader's onPreExecute and its response parser) ----

    private static final AboutCache ABOUT = new AboutCache();

    /** True when this subreddit's about info was loaded less than 30 minutes ago, so rif's load can be cancelled. */
    public static boolean skipAboutLoad(String name) {
        try {
            if (name == null) return false;
            boolean fresh = ABOUT.freshAtStart(name, account(), SystemClock.elapsedRealtime());
            return fresh && Settings.apiSubredditInfo30Min();
        } catch (Throwable t) {
            Log.w(TAG, "about check failed", t);
            return false;
        }
    }

    /** Called when an about reply arrives (rif parses only successful ones): starts the 30 minutes. */
    public static void aboutLoaded(String name) {
        try {
            if (name == null) return;
            ABOUT.loaded(name, account(), SystemClock.elapsedRealtime());
        } catch (Throwable t) {
            Log.w(TAG, "about stamp failed", t);
        }
    }

    /**
     * Called after rif removed subreddits from its list ("Reset subreddits", "Delete all", Remove) or cleared the
     * moderator flags (logout): the next about load writes them again, so none may be skipped.
     */
    public static void forgetAbouts() {
        try {
            ABOUT.forget();
        } catch (Throwable t) {
            Log.w(TAG, "about reset failed", t);
        }
    }

    // ---- Profile: about and trophies loaded twice (user.c.A8 / p8, and the listing's onLoadFinished) ----

    private static final WeakHashMap<Object, Long> PROFILE_STARTED = new WeakHashMap<>();

    /** Called at the top of the profile fragment's "restart the about and trophies loaders". */
    public static void profileLoadsStarted(Object fragment) {
        try {
            if (fragment == null) return;
            synchronized (PROFILE_STARTED) {
                PROFILE_STARTED.put(fragment, SystemClock.elapsedRealtime());
            }
        } catch (Throwable t) {
            Log.w(TAG, "profile stamp failed", t);
        }
    }

    /**
     * True when the listing's onLoadFinished should not restart the about and trophies loaders because they were
     * started for this fragment less than 30 seconds ago and are still on their way. (Restarting drops what they were
     * about to deliver and asks Reddit again.) Opening the profile and refreshing don't go through here.
     */
    public static boolean skipProfileReload(Object fragment) {
        try {
            if (fragment == null || !Settings.apiSkipDuplicates()) return false;
            Long at;
            synchronized (PROFILE_STARTED) {
                at = PROFILE_STARTED.get(fragment);
            }
            return ApiThrottle.profileLoadsRunning(at, SystemClock.elapsedRealtime());
        } catch (Throwable t) {
            Log.w(TAG, "profile reload check failed", t);
            return false;
        }
    }

    // ---- Gallery info (h2.c.v / i2.c.v starts the load; the task's result callback delivers it) ----

    private static final class CachedGallery {
        final Object thing;
        final long at;

        CachedGallery(Object thing, long at) {
            this.thing = thing;
            this.at = at;
        }
    }

    // Access-ordered, at most 20 galleries.
    private static final LinkedHashMap<String, CachedGallery> GALLERIES =
            new LinkedHashMap<String, CachedGallery>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedGallery> eldest) {
                    return size() > ApiThrottle.GALLERY_CAP;
                }
            };

    /** The gallery loaded for this post id less than 10 minutes ago (rif's own parsed object), or null: then rif loads it. */
    public static Object cachedGallery(String id) {
        try {
            if (id == null || !Settings.apiSkipDuplicates()) return null;
            synchronized (GALLERIES) {
                CachedGallery c = GALLERIES.get(id);
                if (c == null) return null;
                if (!ApiThrottle.isFresh(c.at, SystemClock.elapsedRealtime(), ApiThrottle.GALLERY_TTL_MS)) {
                    GALLERIES.remove(id);
                    return null;
                }
                return c.thing;
            }
        } catch (Throwable t) {
            Log.w(TAG, "gallery cache read failed", t);
            return null;
        }
    }

    /** Called when the gallery page loads its gallery: a refresh ([refresh] true) has to ask Reddit again. */
    public static void galleryOpened(String id, boolean refresh) {
        try {
            if (id == null || !refresh) return;
            synchronized (GALLERIES) {
                GALLERIES.remove(id);
            }
        } catch (Throwable t) {
            Log.w(TAG, "gallery refresh failed", t);
        }
    }

    /**
     * Called with the gallery a load delivered (null when it failed: not kept). rif has already rejected galleries with
     * broken images; one that Repair broken gallery images may have cut short isn't kept either, so reopening tries again.
     */
    public static void galleryLoaded(String id, Object thing) {
        try {
            if (id == null || thing == null || !Settings.apiSkipDuplicates() || GalleryRepair.cutShort(id)) return;
            synchronized (GALLERIES) {
                GALLERIES.put(id, new CachedGallery(thing, SystemClock.elapsedRealtime()));
            }
        } catch (Throwable t) {
            Log.w(TAG, "gallery cache write failed", t);
        }
    }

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
