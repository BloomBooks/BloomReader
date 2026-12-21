package org.sil.bloom.reader;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.swipeLeft;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.web.model.Atoms.castOrDie;
import static androidx.test.espresso.web.model.Atoms.script;
import static androidx.test.espresso.web.sugar.Web.onWebView;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/*
    Test Case 576, "Toggle Descriptions In BR": in Bloom Reader, the "eye" button beside the
    play button turns off the reading of image descriptions, and a second tap turns it on again.

    The book (app/src/androidTest/assets/imageDescriptionTalkingBook, a copy of bloom-player's
    public/testBooks/image-description-talking-book) has a content page with a picture whose
    image description is recorded, and a recorded sentence under the picture. bloom-player
    reads a page's recordings in document order, so with image descriptions on it reads the
    description and then the sentence.

    The test opens the book in ReaderActivity, swipes to that page, taps the page to show the
    control bar, as a reader does, and taps the eye button with a real touch. It checks that
    bloom-player then reads the page again without the description, that the button's tooltip
    and opacity change, and that a second tap brings the description back. bloom-player's own
    e2e/image-description-toggle.spec.ts checks the same in a desktop browser; this test checks
    it in Bloom Reader's WebView, with the bloom-player that Bloom Reader ships.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class ImageDescriptionToggleTest {
    private static final String BOOK_ASSET_FOLDER = "imageDescriptionTalkingBook";
    private static final long WAIT_MS = 30000;
    // How long the page must stay silent before the test takes its narration as ended.
    // bloom-player starts a page's next recording as soon as one ends.
    private static final long SILENCE_AT_END_MS = 3000;

    // The ids of the content page's recordings, in the order that the page has them.
    private static final String PAGE_DESCRIPTION = "page-description";
    private static final String PAGE_TEXT = "page-text";
    private static final List<String> PAGE_RECORDINGS = Arrays.asList(PAGE_DESCRIPTION, PAGE_TEXT);

    // The eye button's tooltip (its icon's <title>) names what a tap will do.
    private static final String TOOLTIP_WHILE_ON = "Ignore Image Descriptions";
    private static final String TOOLTIP_WHILE_OFF = "Read Image Descriptions";

    // Installed in bloom-player's page. Each time the narration highlight moves, it notes in
    // window.__narrationMoments which recording has it, or "" when none has, as after a page's
    // narration ends.
    private static final String RECORD_WHAT_IS_READ_SCRIPT =
            // Until the WebView has loaded bloom-player's page, a recorder would be lost when
            // that page replaces the document.
            "if (location.href.indexOf('bloomplayer.htm') < 0) return 'not loaded';"
            + "if (!window.__narrationMoments) {"
            + "  var moments = [];"
            + "  window.__narrationMoments = moments;"
            + "  var note = function () {"
            + "    var playing = Array.prototype.map.call(document.querySelectorAll("
            + "      '.swiper-slide-active .audio-sentence.ui-audioCurrent'),"
            + "      function (element) { return element.id; }).join(',');"
            + "    if (moments.length === 0 || moments[moments.length - 1] !== playing)"
            + "      moments.push(playing);"
            + "  };"
            + "  window.__noteNarration = note;"
            + "  new MutationObserver(note).observe(document, {"
            + "    attributes: true, attributeFilter: ['class'], subtree: true });"
            + "  note();"
            + "}"
            + "return 'installed';";

    // A script expression for the eye button's icon (an <svg> whose <title> is its tooltip),
    // or null while the control bar has none.
    private static final String EYE_ICON =
            "(function () {"
            + "  var titles = document.querySelectorAll('#control-bar svg title');"
            + "  for (var i = 0; i < titles.length; i++) {"
            + "    if (titles[i].textContent === '" + TOOLTIP_WHILE_ON + "'"
            + "        || titles[i].textContent === '" + TOOLTIP_WHILE_OFF + "')"
            + "      return titles[i].parentElement;"
            + "  }"
            + "  return null;"
            + "})()";

    private ActivityScenario<ReaderActivity> scenario;
    // The device's own value of the full-screen notice setting, which tearDown puts back.
    private String originalImmersiveNoticeSetting;

    @Before
    public void setUp() throws IOException {
        originalImmersiveNoticeSetting = AndroidTestHelper.suppressFullScreenNotice();
    }

    @After
    public void tearDown() throws IOException {
        if (scenario != null)
            scenario.close();
        AndroidTestHelper.restoreFullScreenNotice(originalImmersiveNoticeSetting);
    }

    @Test
    public void tc576_eyeButtonTurnsReadingOfImageDescriptionsOffAndOn() throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "Image Description Talking Book.bloompub");
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        scenario = ActivityScenario.launch(intent);

        startRecordingWhatIsRead();
        swipeToPageWith(PAGE_DESCRIPTION);
        showControlBar();

        // Image descriptions are on at first: the page's description is read, then its text.
        expectEyeButton(TOOLTIP_WHILE_ON, "1");
        assertEquals("what is read with image descriptions on, at first",
                Arrays.asList(PAGE_DESCRIPTION, PAGE_TEXT), recordingsReadUntilPageEnds());

        // A tap on the eye button turns them off, and bloom-player reads the page again
        // without the description.
        forgetWhatWasRead();
        AndroidTestHelper.tapElement(EYE_ICON);
        expectEyeButton(TOOLTIP_WHILE_OFF, "0.38");
        assertEquals("what is read after the eye button turned image descriptions off",
                Arrays.asList(PAGE_TEXT), recordingsReadUntilPageEnds());

        // A second tap turns them on again, and the description is read before the text again.
        forgetWhatWasRead();
        AndroidTestHelper.tapElement(EYE_ICON);
        expectEyeButton(TOOLTIP_WHILE_ON, "1");
        assertEquals("what is read after the eye button turned image descriptions on again",
                Arrays.asList(PAGE_DESCRIPTION, PAGE_TEXT), recordingsReadUntilPageEnds());
    }

    // Installs the recorder once the WebView has loaded bloom-player's page.
    private void startRecordingWhatIsRead() {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                String result = onWebView(withId(R.id.bloom_player))
                        .perform(script(RECORD_WHAT_IS_READ_SCRIPT, castOrDie(String.class)))
                        .get();
                if (result.equals("installed"))
                    return;
                if (System.currentTimeMillis() > deadline)
                    fail("The WebView never loaded bloom-player");
                AndroidTestHelper.sleep(250);
            } catch (RuntimeException e) {
                if (System.currentTimeMillis() > deadline)
                    throw e;
                AndroidTestHelper.sleep(50);
            }
        }
    }

    // Swipes to the next page, as a reader does, until the shown page has the recording.
    private void swipeToPageWith(String recording) {
        // bloom-player ignores a page turn in the first moments after it shows a book.
        AndroidTestHelper.sleep(1000);
        for (int swipes = 0; swipes < 6; swipes++) {
            if (shownPageHas(recording))
                return;
            onView(withId(R.id.bloom_player)).perform(swipeLeft());
            AndroidTestHelper.sleep(1500);
        }
        assertTrue("No page with " + recording + " after 6 swipes", shownPageHas(recording));
    }

    private boolean shownPageHas(String recording) {
        return evaluate("!!document.querySelector('.swiper-slide-active #" + recording + "')",
                Boolean.class);
    }

    // Bloom Reader opens a book with bloom-player's control bar hidden, and a tap on the page
    // shows it. The tap goes in the page's bottom margin, below its text and picture.
    private void showControlBar() {
        AndroidTestHelper.tapAt(evaluate(
                "(function () {"
                + "  var box = document.querySelector('.swiper-slide-active .bloom-page')"
                + "    .getBoundingClientRect();"
                + "  return (box.left + box.width / 2) + ',' + (box.bottom - 5);"
                + "})()", String.class));
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (!evaluate(EYE_ICON + " !== null && document.getElementById('control-bar')"
                + ".classList.contains('visible')", Boolean.class)) {
            if (System.currentTimeMillis() > deadline)
                fail("A tap on the page did not show the control bar with the eye button");
            AndroidTestHelper.sleep(250);
        }
    }

    // Waits until the eye button's tooltip says what a tap will do next, and checks its opacity,
    // which shows whether image descriptions are being read.
    private void expectEyeButton(String tooltip, String opacity) {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (!evaluate(EYE_ICON + ".querySelector('title').textContent === '" + tooltip + "'",
                Boolean.class)) {
            if (System.currentTimeMillis() > deadline)
                fail("The eye button's tooltip never became \"" + tooltip + "\"");
            AndroidTestHelper.sleep(250);
        }
        assertEquals("the eye button's opacity when its tooltip is \"" + tooltip + "\"",
                opacity, evaluate(EYE_ICON + ".getAttribute('opacity')", String.class));
    }

    // Empties the record of what was read, once the page's narration has ended, so that the
    // record holds only what the next tap makes bloom-player read.
    private void forgetWhatWasRead() {
        evaluate("(function () { window.__narrationMoments.length = 0;"
                + " window.__noteNarration(); return true; })()", Boolean.class);
    }

    // Waits until the page's narration has ended, and returns each of the page's recordings
    // read since the record was emptied, in order. (The record also holds the cover's, read
    // before the swipe to the page.) A recording that bloom-player starts more than once, as
    // when it starts a page's narration again, counts once.
    //
    // The narration has ended when it has read the page's last recording and no recording has
    // had the highlight since, for longer than bloom-player ever takes to go from one recording
    // to the next. So a description that started late, after the text, would still be counted.
    private List<String> recordingsReadUntilPageEnds() throws JSONException {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        int silentSince = -1;
        long silentFrom = 0;
        while (true) {
            JSONArray moments = new JSONArray(evaluate(
                    "JSON.stringify(window.__narrationMoments)", String.class));
            List<String> read = new ArrayList<>();
            for (int i = 0; i < moments.length(); i++) {
                String playing = moments.getString(i);
                if (PAGE_RECORDINGS.contains(playing) && !read.contains(playing))
                    read.add(playing);
            }
            boolean silent = read.contains(PAGE_TEXT)
                    && moments.getString(moments.length() - 1).isEmpty();
            if (!silent) {
                silentSince = -1;
            } else if (silentSince != moments.length()) {
                // A new silence: the record changed since the last look.
                silentSince = moments.length();
                silentFrom = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - silentFrom >= SILENCE_AT_END_MS) {
                return read;
            }
            if (System.currentTimeMillis() > deadline)
                fail("The page's narration did not reach " + PAGE_TEXT
                        + " and end. It went: " + moments);
            AndroidTestHelper.sleep(250);
        }
    }

    private static <T> T evaluate(String expression, Class<T> type) {
        return onWebView(withId(R.id.bloom_player))
                .perform(script("return " + expression + ";", castOrDie(type)))
                .get();
    }
}
