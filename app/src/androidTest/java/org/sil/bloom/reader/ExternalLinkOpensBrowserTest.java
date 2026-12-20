package org.sil.bloom.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetManager;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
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
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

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

    private static final String IMMERSIVE_NOTICE_SETTING = "immersive_mode_confirmations";

    private ActivityScenario<ReaderActivity> scenario;
    // The device's own value of the setting, which tearDown puts back ("null" when unset).
    private String originalImmersiveNoticeSetting;

    @Before
    public void setUp() throws IOException {
        // The reader hides the system bars, and the first time an app does that Android shows
        // its "Viewing full screen" notice, which takes window focus from the reader until
        // someone taps "Got it". Mark the notice as already seen while the test runs.
        originalImmersiveNoticeSetting =
                runShellCommand("settings get secure " + IMMERSIVE_NOTICE_SETTING);
        runShellCommand("settings put secure " + IMMERSIVE_NOTICE_SETTING + " confirmed");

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
        if (originalImmersiveNoticeSetting == null || originalImmersiveNoticeSetting.isEmpty()
                || originalImmersiveNoticeSetting.equals("null"))
            runShellCommand("settings delete secure " + IMMERSIVE_NOTICE_SETTING);
        else
            runShellCommand("settings put secure " + IMMERSIVE_NOTICE_SETTING + " "
                    + originalImmersiveNoticeSetting);
    }

    // Runs a shell command on the device and returns what it printed, trimmed.
    private static String runShellCommand(String command) throws IOException {
        ParcelFileDescriptor output = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation().executeShellCommand(command);
        StringBuilder text = new StringBuilder();
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(output)) {
            byte[] buffer = new byte[1024];
            int count;
            while ((count = in.read(buffer)) > 0)
                text.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
        }
        return text.toString().trim();
    }

    @Test
    public void tc766_externalLinkOpensInDefaultBrowser() throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = makeBloomPubFromAssets(targetContext);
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

    // Zips the book in the test's assets into a .bloompub in the app's cache folder.
    private static File makeBloomPubFromAssets(Context targetContext) throws IOException {
        AssetManager assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        File book = new File(targetContext.getCacheDir(), "External Link Book.bloompub");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(book))) {
            for (String name : assets.list(BOOK_ASSET_FOLDER)) {
                zip.putNextEntry(new ZipEntry(name));
                try (InputStream in = assets.open(BOOK_ASSET_FOLDER + "/" + name)) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) > 0)
                        zip.write(buffer, 0, count);
                }
                zip.closeEntry();
            }
        }
        return book;
    }
}
