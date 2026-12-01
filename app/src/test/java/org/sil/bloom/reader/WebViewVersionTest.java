package org.sil.bloom.reader;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WebViewVersionTest {

    // A real Android System WebView user agent, with the Chrome version left to fill in.
    private static String webViewAgent(int chromeVersion) {
        return "Mozilla/5.0 (Linux; Android 9; Android SDK built for x86_64 Build/PSR1.180720.075; wv) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/" + chromeVersion
                + ".0.3497.100 Mobile Safari/537.36";
    }

    @Test
    public void readerMinimum_acceptsChrome54AndRejects53() {
        assertTrue(WebViewVersion.isAtLeast(webViewAgent(54), WebViewVersion.READER_MINIMUM));
        assertFalse(WebViewVersion.isAtLeast(webViewAgent(53), WebViewVersion.READER_MINIMUM));
    }

    @Test
    public void libraryMinimum_acceptsChrome64AndRejects63() {
        assertTrue(WebViewVersion.isAtLeast(webViewAgent(64), WebViewVersion.LIBRARY_MINIMUM));
        assertFalse(WebViewVersion.isAtLeast(webViewAgent(63), WebViewVersion.LIBRARY_MINIMUM));
    }

    @Test
    public void aWebViewNewEnoughToReadCanStillBeTooOldForTheLibrary() {
        assertTrue(WebViewVersion.isAtLeast(webViewAgent(60), WebViewVersion.READER_MINIMUM));
        assertFalse(WebViewVersion.isAtLeast(webViewAgent(60), WebViewVersion.LIBRARY_MINIMUM));
    }

    @Test
    public void agentWithoutTheWebViewMarker_isRejected() {
        // Chrome the browser, not a WebView: no "; wv)".
        String chromeBrowser = "Mozilla/5.0 (Linux; Android 9; Pixel 3) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0.6099.43 Mobile Safari/537.36";
        assertFalse(WebViewVersion.isAtLeast(chromeBrowser, WebViewVersion.READER_MINIMUM));
    }

    @Test
    public void agentWithoutAChromeVersion_isRejected() {
        String noChromeToken = "Mozilla/5.0 (Linux; Android 9; Pixel 3 Build/PQ3A.190801.002; wv) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Mobile Safari/537.36";
        assertFalse(WebViewVersion.isAtLeast(noChromeToken, WebViewVersion.READER_MINIMUM));
    }
}
