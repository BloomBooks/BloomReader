package org.sil.bloom.reader;

import android.webkit.WebView;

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

    private WebViewVersion() {
    }

    public static boolean isAtLeast(WebView browser, int minimumChromeVersion) {
        return isAtLeast(browser.getSettings().getUserAgentString(), minimumChromeVersion);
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
        // Also unknown: is it helpful, neutral, or harmful to search for "wv" in addition to
        // looking for the Chrome version below?
        if (!agent.contains("; wv)"))
            return false;
        // The wv test did not prove sufficient, so we also look for a minimum Chrome version. The difficulty
        // is to know what version we actually require. It probably isn't very important to get the
        // exact minimum. Android 5 (lollipop) is supposed to update WebView automatically. My test
        // device, for example, which has no SIM and was recently reset to factory, reports
        // Chrome 101, the current latest.
        // Here is my attempted research:
        // According to https://developer.chrome.com/docs/multidevice/user-agent/#webview_user_agent,
        // WebViews based on Chromium should include a string like Chrome/43.0.2357.65.
        // This apparently began with 4.4, before the 'wv'; the site above shows Chrome 30 in
        // Android 4.4. Based on this and earlier experiments, it seems Chrome 30 is not good enough.
        // According to https://www.androidpolice.com/2014/10/19/lollipop-feature-spotlight-webview-now-unbundled-android-free-auto-update-google-play/,
        // Android 4.4.3 had version 33 of Chromium, and the first developer preview of 5.0 had version 37.
        //
        // I have done considerable google searching and cannot find any indication of the minimum
        // version of Chrome needed for Swiper, which IIRC is the component that forced us to require
        // Android 5. Based on the first article above, which reports version 43 with Android 5.5.1,
        // it seems likely that anything older than that ought to be updated.
        // Based on my own testing with emulators, I was able to find that a Pixel 3 running Android
        // 7.0 (api 24) reports Chrome 51 and works; a Pixel 4XL running Android 6 with API 23 reports
        // Chrome 44 and does not. I looked at CanIUse data for feature support between those two
        // versions and each adds something; it's not obvious that we can safely set a minimum
        // below 51 unless we can find a test device to confirm it is OK. Note that we're only
        // encouraging the user to update, they CAN just hit back and see if it works.
        // Given that any device with Android 5+ connected to the web will update to the
        // current version of Chrome, it's likely that most users have something much more recent
        // than 51, so I think it's reasonable to just use that until we have better data.
        Pattern p = Pattern.compile("Chrome/(\\d+)\\."); //"Chrome/(\\d*)\\."
        Matcher m = p.matcher(agent);
        if (!m.find())
            return false;
        int version = Integer.parseInt(m.group(1));
        return version >= minimumChromeVersion;
    }
}
