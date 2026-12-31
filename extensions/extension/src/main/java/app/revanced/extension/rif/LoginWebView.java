package app.revanced.extension.rif;

import android.util.Log;
import android.webkit.WebSettings;

/**
 * Helpers for the "Fix login" patch.
 */
public final class LoginWebView {

    private static final String TAG = "RifLogin";

    private LoginWebView() {}

    /**
     * Gives the login page a browser's user agent. Reddit's website answers rif's own (or the
     * spoofed client's) app user agent with its "blocked by network security" page. API and token
     * requests don't go through the WebView and keep the app user agent.
     */
    public static void useBrowserUserAgent(WebSettings settings) {
        try {
            settings.setUserAgentString(null); // back to the WebView's default
            String browser = browserUserAgent(settings.getUserAgentString());
            if (browser != null) settings.setUserAgentString(browser);
        } catch (Throwable t) {
            Log.w(TAG, "couldn't set the login page's user agent", t);
        }
    }

    /**
     * The WebView's default user agent without its two WebView marks ("; wv" and "Version/4.0"),
     * i.e. what Chrome of the same version sends. Null if there is no default to work from.
     */
    static String browserUserAgent(String webViewDefault) {
        if (webViewDefault == null || webViewDefault.isEmpty()) return null;
        return webViewDefault.replace("; wv)", ")").replace(" Version/4.0 ", " ");
    }
}
