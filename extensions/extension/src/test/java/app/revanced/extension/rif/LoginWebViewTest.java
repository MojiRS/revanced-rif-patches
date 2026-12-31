package app.revanced.extension.rif;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LoginWebViewTest {

    @Test
    public void removesTheWebViewMarks() {
        assertEquals(
                "Mozilla/5.0 (Linux; Android 16; Pixel 10 Build/BE4B.251210.005) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/134.0.6998.135 Mobile Safari/537.36",
                LoginWebView.browserUserAgent(
                        "Mozilla/5.0 (Linux; Android 16; Pixel 10 Build/BE4B.251210.005; wv) AppleWebKit/537.36 "
                                + "(KHTML, like Gecko) Version/4.0 Chrome/134.0.6998.135 Mobile Safari/537.36"));
    }

    @Test
    public void leavesABrowserUserAgentAlone() {
        String chrome = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/134.0.0.0 Mobile Safari/537.36";
        assertEquals(chrome, LoginWebView.browserUserAgent(chrome));
    }

    @Test
    public void nothingToWorkFrom() {
        assertNull(LoginWebView.browserUserAgent(null));
        assertNull(LoginWebView.browserUserAgent(""));
    }
}
