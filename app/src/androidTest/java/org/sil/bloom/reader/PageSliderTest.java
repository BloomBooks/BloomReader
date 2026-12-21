package org.sil.bloom.reader;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;

import static androidx.test.espresso.web.model.Atoms.castOrDie;
import static androidx.test.espresso.web.model.Atoms.script;
import static androidx.test.espresso.web.sugar.Web.onWebView;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/*
    Test Case 195, "Bloom Reader Page Slider": in Bloom Reader, the bar under the page that
    shows the page number (bloom-player's page chooser bar, a MUI Slider) takes the reader to a
    page both when they drag its knob and when they tap a spot on it.

    The book (app/src/androidTest/assets/imageDescriptionTalkingBook) has seven pages, in this
    order: the outside front cover, the inside front cover, the title page, the credits page, a
    content page, the inside back cover and the outside back cover. The bar's values are those
    positions, 1 to 7, laid out evenly from its left end to its right end.

    The test opens the book in ReaderActivity, taps the page to show the bar, as a reader does,
    and then drags the knob and taps the bar with a real touch, checking each time the page
    that bloom-player shows and the bar's value. bloom-player's own e2e/page-slider.spec.ts
    checks the same with a mouse in a desktop browser; this test checks it with touch in Bloom
    Reader's WebView, with the bloom-player that Bloom Reader ships.

    The drag half waits for BL-17602 (see its @Ignore); the tap half runs.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class PageSliderTest {
    private static final String BOOK_ASSET_FOLDER = "imageDescriptionTalkingBook";
    private static final long WAIT_MS = 30000;

    // A class that only the page at each position of the bar has, position 1 first.
    private static final String[] PAGE_CLASSES = { "outsideFrontCover", "insideFrontCover",
            "titlePage", "credits", "numberedPage", "insideBackCover", "outsideBackCover" };
    private static final int PAGE_COUNT = PAGE_CLASSES.length;

    private static final String BAR = "document.querySelector('#pageNumberControl .MuiSlider-root')";
    private static final String KNOB = "document.querySelector('#pageNumberControl .MuiSlider-thumb')";
    // The knob's input, which carries the bar's value as aria-valuenow.
    private static final String KNOB_INPUT =
            "document.querySelector('#pageNumberControl [role=slider]')";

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

    // On a phone with gesture navigation, the slider lies in the system's gesture zone at the
    // bottom of the screen, and Android takes a drag along it as its app-switch gesture: the
    // page gets touchcancel after the first move. Remove @Ignore once BL-17602 is fixed.
    @Ignore("BL-17602: Android's gesture navigation takes a drag along the page slider")
    @Test
    public void tc195_draggingThePageSlidersKnobGoesToThePageWhereItIsLetGo() throws Exception {
        openBookAndShowBar();

        AndroidTestHelper.dragAlong(middleOfKnob(), pointForPosition(5));
        expectPageAndBarValue(5);

        // Dragging back toward the start goes back.
        AndroidTestHelper.dragAlong(middleOfKnob(), pointForPosition(3));
        expectPageAndBarValue(3);
    }

    @Test
    public void tc195_tappingASpotOnThePageSliderGoesToThatPage() throws Exception {
        openBookAndShowBar();

        AndroidTestHelper.tapAt(pointForPosition(PAGE_COUNT));
        expectPageAndBarValue(PAGE_COUNT);

        AndroidTestHelper.tapAt(pointForPosition(4));
        expectPageAndBarValue(4);
    }

    // Opens the book in the reader, waits for bloom-player to show its cover, and taps the page
    // to show the control bar and the page chooser bar under the page, which Bloom Reader
    // hides when it opens a book.
    private void openBookAndShowBar() throws IOException {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "Image Description Talking Book.bloompub");
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        scenario = ActivityScenario.launch(intent);

        waitFor("bloom-player to show the book's cover", "location.href.indexOf('bloomplayer.htm')"
                + " >= 0 && !!document.querySelector('.swiper-slide-active .bloom-page."
                + PAGE_CLASSES[0] + "')");
        // bloom-player ignores a touch on the page in the first moments after it shows a book.
        AndroidTestHelper.sleep(1000);

        // The tap goes in the page's bottom margin, below its text and picture.
        AndroidTestHelper.tapAt(evaluate(
                "(function () {"
                + "  var box = document.querySelector('.swiper-slide-active .bloom-page')"
                + "    .getBoundingClientRect();"
                + "  return (box.left + box.width / 2) + ',' + (box.bottom - 5);"
                + "})()", String.class));
        waitFor("a tap on the page to show the page chooser bar", KNOB_INPUT + " !== null");
        assertEquals("test setup: the number of pages on the bar", String.valueOf(PAGE_COUNT),
                evaluate(KNOB_INPUT + ".getAttribute('aria-valuemax')", String.class));
        assertEquals("test setup: the bar's value on the cover", "1",
                evaluate(KNOB_INPUT + ".getAttribute('aria-valuenow')", String.class));
        // The bar slides in with the control bar; let it settle before touching it.
        AndroidTestHelper.sleep(1000);
    }

    // The middle of the bar's knob, as "x,y" in the page's CSS pixels.
    private String middleOfKnob() {
        return evaluate("(function () { var box = " + KNOB + ".getBoundingClientRect();"
                + " return (box.left + box.width / 2) + ',' + (box.top + box.height / 2); })()",
                String.class);
    }

    // The point on the bar that stands for the given page position, as "x,y" in the page's CSS
    // pixels. MUI lays the values out evenly from the bar's left end (1) to its right end.
    private String pointForPosition(int position) {
        return evaluate("(function () { var box = " + BAR + ".getBoundingClientRect();"
                + " return (box.left + " + (position - 1) + " / " + (PAGE_COUNT - 1)
                + " * box.width) + ',' + (box.top + box.height / 2); })()", String.class);
    }

    // Waits until bloom-player shows the page at the given position of the bar, and checks
    // that the bar's value is that position.
    private void expectPageAndBarValue(int position) {
        waitFor("bloom-player to show the page at position " + position + " ("
                + PAGE_CLASSES[position - 1] + ")",
                "!!document.querySelector('.swiper-slide-active .bloom-page."
                        + PAGE_CLASSES[position - 1] + "')");
        assertEquals("the bar's value on the page at position " + position,
                String.valueOf(position),
                evaluate(KNOB_INPUT + ".getAttribute('aria-valuenow')", String.class));
    }

    private void waitFor(String what, String condition) {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                if (evaluate(condition, Boolean.class))
                    return;
            } catch (RuntimeException e) {
                // The WebView may not have loaded bloom-player's page yet.
                if (System.currentTimeMillis() > deadline)
                    throw e;
            }
            if (System.currentTimeMillis() > deadline)
                fail("Waited " + WAIT_MS + " ms for " + what + ". " + describeState());
            AndroidTestHelper.sleep(250);
        }
    }

    // The shown page's classes and the bar's value, for a failure's message.
    private String describeState() {
        try {
            return evaluate("'The shown page is \"' + (document.querySelector("
                    + "'.swiper-slide-active .bloom-page') || {}).className + '\", and the"
                    + " bar\\'s value is ' + (" + KNOB_INPUT + " ? " + KNOB_INPUT
                    + ".getAttribute('aria-valuenow') : 'missing') + '.'", String.class);
        } catch (RuntimeException e) {
            return "The page's state could not be read: " + e;
        }
    }

    private static <T> T evaluate(String expression, Class<T> type) {
        return onWebView(withId(R.id.bloom_player))
                .perform(script("return " + expression + ";", castOrDie(type)))
                .get();
    }
}
