package org.sil.bloom.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.InputDevice;
import android.view.MotionEvent;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Tap;
import androidx.test.espresso.intent.Intents;
import androidx.test.espresso.web.webdriver.Locator;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.hamcrest.Description;
import org.hamcrest.Matcher;
import org.hamcrest.TypeSafeMatcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.intent.Intents.intended;
import static androidx.test.espresso.intent.Intents.intending;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasAction;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasData;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.web.assertion.WebViewAssertions.webMatches;
import static androidx.test.espresso.web.model.Atoms.castOrDie;
import static androidx.test.espresso.web.model.Atoms.script;
import static androidx.test.espresso.web.sugar.Web.onWebView;
import static androidx.test.espresso.web.webdriver.DriverAtoms.findElement;
import static androidx.test.espresso.web.webdriver.DriverAtoms.getText;
import static org.hamcrest.CoreMatchers.allOf;
import static org.hamcrest.CoreMatchers.containsString;

/*
    Test Case 766, "External Links Default Browser": Bloom Reader should open external links
    in your default browser.

    The test opens a book whose only page has a web link, taps the link, and checks that Bloom
    Reader asks Android to view that address with an implicit intent (no package or component),
    which Android hands to the default browser. The intent is stubbed, so no browser opens.
    It also checks that the book is still showing in the reader, so the link did not open
    inside Bloom Reader's own WebView.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class ExternalLinkOpensBrowserTest {
    // The link in app/src/androidTest/assets/externalLinkBook/External Link Book.htm
    private static final String LINK_URL = "https://bloomlibrary.org/?tc766=external-link";
    private static final String LINK_SELECTOR = "a[href='" + LINK_URL + "']";
    private static final String BOOK_ASSET_FOLDER = "externalLinkBook";
    private static final long WAIT_MS = 30000;

    private ActivityScenario<ReaderActivity> scenario;
    // The device's own value of the setting, which tearDown puts back ("null" when unset).
    private String originalImmersiveNoticeSetting;

    @Before
    public void setUp() throws IOException {
        originalImmersiveNoticeSetting = AndroidTestHelper.suppressFullScreenNotice();

        Intents.init();
        // Answer the browser intent ourselves, so that no browser opens on the device.
        intending(hasAction(Intent.ACTION_VIEW))
                .respondWith(new Instrumentation.ActivityResult(Activity.RESULT_OK, null));
    }

    @After
    public void tearDown() throws IOException {
        if (scenario != null)
            scenario.close();
        Intents.release();
        AndroidTestHelper.restoreFullScreenNotice(originalImmersiveNoticeSetting);
    }


    @Test
    public void tc766_externalLinkOpensInDefaultBrowser() throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "External Link Book.bloompub");
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        scenario = ActivityScenario.launch(intent);

        waitForLink();
        tapLink();

        waitForBrowserIntent();

        // The reader still shows the book: the link did not load in its own WebView.
        onWebView()
                .withElement(findElement(Locator.CSS_SELECTOR, "body"))
                .check(webMatches(getText(), containsString("Read more books at")));
    }

    // bloom-player builds the page after the WebView loads, so the link appears a little later.
    private void waitForLink() {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                onWebView().withElement(findElement(Locator.CSS_SELECTOR, LINK_SELECTOR));
                return;
            } catch (RuntimeException e) {
                if (System.currentTimeMillis() > deadline)
                    throw e;
                AndroidTestHelper.sleep(250);
            }
        }
    }

    // Taps the link with a real touch on the WebView. bloom-player opens a web link with
    // window.open, which the WebView allows only during a user gesture, so a click that a
    // script dispatches (Espresso-Web's webClick) would not open anything.
    private void tapLink() {
        // The middle of the link's first line box, in CSS pixels, and the device pixel ratio.
        String position = onWebView()
                .perform(script(
                        "var box = document.querySelector(\"" + LINK_SELECTOR + "\").getClientRects()[0];"
                                + " return (box.left + box.width / 2) + ',' + (box.top + box.height / 2)"
                                + " + ',' + window.devicePixelRatio;",
                        castOrDie(String.class)))
                .get();
        String[] parts = position.split(",");
        final float x = Float.parseFloat(parts[0]) * Float.parseFloat(parts[2]);
        final float y = Float.parseFloat(parts[1]) * Float.parseFloat(parts[2]);
        onView(withId(R.id.bloom_player)).perform(new GeneralClickAction(Tap.SINGLE, view -> {
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            return new float[] { location[0] + x, location[1] + y };
        }, Press.FINGER, InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.BUTTON_PRIMARY));
    }

    // The click goes through bloom-player's handler and the WebView before the intent is sent.
    private void waitForBrowserIntent() {
        Matcher<Intent> browserIntent = allOf(
                hasAction(Intent.ACTION_VIEW),
                hasData(Uri.parse(LINK_URL)),
                isImplicit());
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                intended(browserIntent);
                return;
            } catch (AssertionError e) {
                if (System.currentTimeMillis() > deadline)
                    throw e;
                AndroidTestHelper.sleep(250);
            }
        }
    }

    // An intent that names no package or component goes to the user's default handler,
    // which for a web address is the default browser.
    private static Matcher<Intent> isImplicit() {
        return new TypeSafeMatcher<Intent>() {
            @Override
            protected boolean matchesSafely(Intent intent) {
                return intent.getPackage() == null && intent.getComponent() == null;
            }

            @Override
            public void describeTo(Description description) {
                description.appendText("an implicit intent (no package or component)");
            }
        };
    }

}
