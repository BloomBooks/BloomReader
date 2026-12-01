package org.sil.bloom.reader;

import android.content.Context;
import android.webkit.WebSettings;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Decides whether the device's WebView is new enough for the web apps that Bloom Reader hosts.
// Below the minimum, callers show NeedNewerWebViewActivity, which asks the user to update it.
public final class WebViewVersion {

    // The oldest WebView (Chrome) version that bloom-player supports, i.e. for reading books. It
    // must match the "browserslist" entry in bloom-player's package.json ("chrome 54");
    // bloom-player's AGENTS.md ("Browser support") lists every place that changes with it, this
    // one included. If bloom-player needs a newer browser than this, a WebView in between passes
    // this check and then hangs on "Loading Bloom Player..." with no warning (BL-17113).
    public static final int READER_MINIMUM = 54;

    // The oldest WebView (Chrome) version that the app-hosted Bloom Library supports. It must match
    // the "browserslist" entry in BloomLibrary2's package.json; BloomLibrary2's AGENTS.md
    // ("Browser support") lists every place that changes with it, this one included. It is higher
    // than READER_MINIMUM because the library needs more of the browser (BL-17113). Below it the
    // library page would hang on "Loading...", so BloomLibraryActivity shows the update message.
    public static final int LIBRARY_MINIMUM = 64;

    // WebViews based on Chromium include a string like Chrome/43.0.2357.65 in their user agent.
    // See https://developer.chrome.com/docs/multidevice/user-agent/#webview_user_agent
    private static final Pattern CHROME_VERSION = Pattern.compile("Chrome/(\\d+)\\.");

    private WebViewVersion() {
    }

    // True if this device's WebView is at least the given Chrome version.
    public static boolean isAtLeast(Context context, int minimumChromeVersion) {
        return isAtLeast(WebSettings.getDefaultUserAgent(context), minimumChromeVersion);
    }

    // True if a WebView user agent shows a Lollipop+ WebView of at least the given Chrome version.
    public static boolean isAtLeast(String agent, int minimumChromeVersion) {
        // We're looking for something like
        // Mozilla/5.0 (Linux; Android 11; moto g(8) power Build/RPES31.Q4U-47-35-12; wv)...
        // If we don't find the wv at the end of the Mozilla section, we need a newer WebView.
        // Unfortunately, while I've found doc that says to look for this "wv" as characteristic
        // of Lollipop+ WebView, I haven't found instructions on exactly how to search for it.
        // Maybe a weaker search...simply for "wv"...is better? Perhaps the wv won't follow a semi-colon
        // and precede a parenthesis in some future version? Maybe it should be stronger...
        // try to check that it's  whole word in the Mozilla section? Not very easy to do, as
        // device names like g(8) complicate picking out the Mozilla section. Could there be an
        // old device whose name happens to contain "wv"? This seems like a reasonable compromise
        // subject to testing.
        if (!agent.contains("; wv)"))
            return false;
        // The wv test alone is not sufficient: a Lollipop+ WebView can still be too old for the
        // page it hosts, so we also require a minimum Chrome version.
        Matcher m = CHROME_VERSION.matcher(agent);
        if (!m.find())
            return false;
        int version = Integer.parseInt(m.group(1));
        return version >= minimumChromeVersion;
    }
}
