package app.revanced.extension.rif;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** JVM tests for {@link RedditApi#shouldRetryWithFreshToken}. */
public class RedditApiTest {

    @Test
    public void unauthorizedAlwaysRetries() {
        assertTrue(RedditApi.shouldRetryWithFreshToken(401, null));
        assertTrue(RedditApi.shouldRetryWithFreshToken(401, "Bearer realm=\"reddit\""));
    }

    @Test
    public void forbiddenRetriesOnlyForAnInvalidToken() {
        // A private, quarantined or banned subreddit: a new token won't help.
        assertFalse(RedditApi.shouldRetryWithFreshToken(403, null));
        assertFalse(RedditApi.shouldRetryWithFreshToken(403, ""));
        assertFalse(RedditApi.shouldRetryWithFreshToken(403, "Bearer realm=\"reddit\""));
        assertTrue(RedditApi.shouldRetryWithFreshToken(403, "Bearer error=\"invalid_token\""));
        assertTrue(RedditApi.shouldRetryWithFreshToken(403,
                "Bearer realm=\"reddit\", error=\"invalid_token\", error_description=\"expired\""));
    }

    @Test
    public void otherCodesNeverRetry() {
        for (int code : new int[] {200, 204, 400, 404, 429, 500, 503}) {
            assertFalse(RedditApi.shouldRetryWithFreshToken(code, null));
            assertFalse(RedditApi.shouldRetryWithFreshToken(code, "Bearer error=\"invalid_token\""));
        }
    }
}
