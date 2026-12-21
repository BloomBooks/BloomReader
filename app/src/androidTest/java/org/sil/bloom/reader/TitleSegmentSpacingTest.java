package org.sil.bloom.reader;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.swipeLeft;
import static androidx.test.espresso.action.ViewActions.swipeRight;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.web.model.Atoms.castOrDie;
import static androidx.test.espresso.web.model.Atoms.script;
import static androidx.test.espresso.web.sugar.Web.onWebView;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/*
    Test Case 185, "Playback Spacing With Segments" (BL-12675), as Bloom Reader plays it: a
    cover title that was recorded as one text box and split into phrases with a segment marker
    keeps the space between its phrases while each phrase is highlighted. bloom-player shows the
    highlighted phrase of a Title-On-Cover-style title as an inline-block, which on its own drops
    a space at the start or end of the phrase, so "A berete |ae" read as "A bereteae" while the
    first phrase played.

    The book (app/src/androidTest/assets/segmentedTitleTalkingBook, a copy of bloom-player's
    public/testBooks/segmented-title-talking-book) is in the Device 16x9 Portrait layout, as the
    case asks, and its cover title is two segments of one text-box recording, "A berete " and
    "ae a iana". The second test moves the space into the second segment, for a segment marker
    put after the space instead of before it.

    Each test opens the book in ReaderActivity and measures, the first time each phrase gets the
    narration highlight, the gap between "berete" and "ae": it must be most of a space's width,
    with both words on one line. bloom-player's own e2e/title-segment-spacing.spec.ts checks the
    same in a desktop browser; this test checks it in Bloom Reader's WebView, with the
    bloom-player that Bloom Reader ships.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class TitleSegmentSpacingTest {
    private static final String BOOK_ASSET_FOLDER = "segmentedTitleTalkingBook";
    private static final String BOOK_HTM = "segmented-title-talking-book.htm";
    private static final long WAIT_MS = 30000;

    private static final String FIRST_SEGMENT = "title-seg-1";
    private static final String SECOND_SEGMENT = "title-seg-2";

    // The cover title's two segments, as the book has them.
    private static final String SEGMENTS_IN_BOOK =
            "<span id=\"title-seg-1\" class=\"bloom-highlightSegment\">A berete </span>"
            + "<span id=\"title-seg-2\" class=\"bloom-highlightSegment\">ae a iana</span>";

    // Installed in bloom-player's page. The first time each segment of the cover title gets the
    // narration highlight, it measures the gap between the two phrases in the same task, before
    // the next segment can take the highlight, and keeps it in window.__titleGaps by the
    // segment's id: gap, from the right edge of "berete" to the left edge of "ae"; spaceWidth,
    // one space's width in the title's font; sameLine, whether the two words are on one line.
    // All three are in CSS pixels.
    private static final String RECORD_GAPS_SCRIPT =
            // Until the WebView has loaded bloom-player's page, a recorder would be lost when
            // that page replaces the document.
            "if (location.href.indexOf('bloomplayer.htm') < 0) return 'not loaded';"
            + "if (!window.__titleGaps) {"
            + "  var gaps = {};"
            + "  window.__titleGaps = gaps;"
            + "  var textNodeOf = function (span) {"
            + "    return document.createTreeWalker(span, NodeFilter.SHOW_TEXT).nextNode();"
            + "  };"
            + "  var widthOf = function (box, text) {"
            + "    var probe = document.createElement('span');"
            + "    probe.style.whiteSpace = 'pre';"
            + "    probe.textContent = text;"
            + "    box.appendChild(probe);"
            + "    var width = probe.getBoundingClientRect().width;"
            + "    probe.remove();"
            + "    return width;"
            + "  };"
            + "  var measure = function (box) {"
            + "    var first = textNodeOf(box.querySelector('#" + FIRST_SEGMENT + "'));"
            + "    var second = textNodeOf(box.querySelector('#" + SECOND_SEGMENT + "'));"
            + "    var lastWord = document.createRange();"
            + "    var lastWordStart = first.data.indexOf('berete');"
            + "    lastWord.setStart(first, lastWordStart);"
            + "    lastWord.setEnd(first, lastWordStart + 6);"
            + "    var firstWord = document.createRange();"
            + "    var firstWordStart = second.data.indexOf('ae');"
            + "    firstWord.setStart(second, firstWordStart);"
            + "    firstWord.setEnd(second, firstWordStart + 2);"
            + "    var lastRect = lastWord.getBoundingClientRect();"
            + "    var firstRect = firstWord.getBoundingClientRect();"
            + "    return {"
            + "      gap: firstRect.left - lastRect.right,"
            + "      spaceWidth: widthOf(box, 'x x') - widthOf(box, 'xx'),"
            + "      sameLine: Math.abs(firstRect.top - lastRect.top) < lastRect.height / 2,"
            + "      firstText: first.data,"
            + "      secondText: second.data"
            + "    };"
            + "  };"
            + "  new MutationObserver(function () {"
            + "    var box = document.querySelector('.swiper-slide-active #title-box');"
            + "    if (!box) return;"
            + "    ['" + FIRST_SEGMENT + "', '" + SECOND_SEGMENT + "'].forEach(function (id) {"
            + "      var segment = box.querySelector('#' + id);"
            + "      if (!gaps[id] && segment && segment.classList.contains('ui-audioCurrent'))"
            + "        gaps[id] = measure(box);"
            + "    });"
            + "  }).observe(document, {"
            + "    attributes: true, attributeFilter: ['class'], subtree: true });"
            + "}"
            + "return 'installed';";

    // A script expression that is true while the reader shows the front cover.
    private static final String COVER_IS_SHOWN =
            "!!document.querySelector('.swiper-slide-active .outsideFrontCover')";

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

    // The segment marker before the space: "A berete |ae a iana".
    @Test
    public void tc185_titleSplitBeforeTheSpaceKeepsTheSpaceWhileEachPhrasePlays()
            throws Exception {
        expectSpaceKeptWhileEachPhrasePlays("A berete ", "ae a iana");
    }

    // The segment marker after the space: "A berete| ae a iana".
    @Test
    public void tc185_titleSplitAfterTheSpaceKeepsTheSpaceWhileEachPhrasePlays()
            throws Exception {
        expectSpaceKeptWhileEachPhrasePlays("A berete", " ae a iana");
    }

    private void expectSpaceKeptWhileEachPhrasePlays(String first, String second)
            throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String segments = "<span id=\"" + FIRST_SEGMENT + "\" class=\"bloom-highlightSegment\">"
                + first + "</span><span id=\"" + SECOND_SEGMENT
                + "\" class=\"bloom-highlightSegment\">" + second + "</span>";
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "Segmented Title Talking Book.bloompub", BOOK_HTM, SEGMENTS_IN_BOOK, segments);
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        scenario = ActivityScenario.launch(intent);

        startRecordingGaps();
        // Espresso-Web reaches the page only once bloom-player has shown the cover, so the
        // recorder may have missed the start of the cover's narration. Going to the next page
        // and back starts the cover's narration again, with the recorder watching.
        swipeTo(swipeLeft(), "the next page", "!" + COVER_IS_SHOWN);
        swipeTo(swipeRight(), "the cover", COVER_IS_SHOWN);

        for (String segment : new String[] { FIRST_SEGMENT, SECOND_SEGMENT }) {
            JSONObject measured = gapWhile(segment);
            String context = "while " + segment + " plays: " + measured;
            // The book that the reader shows has the segments that this test is about.
            assertEquals("the first segment's text " + context, first,
                    measured.getString("firstText"));
            assertEquals("the second segment's text " + context, second,
                    measured.getString("secondText"));
            assertTrue("\"berete\" and \"ae\" on the same line " + context,
                    measured.getBoolean("sameLine"));
            double spaceWidth = measured.getDouble("spaceWidth");
            assertTrue("a space has a width " + context, spaceWidth > 2);
            // The space between "berete" and "ae" is drawn: at least most of a space's width
            // separates the two words.
            assertTrue("the gap between \"berete\" and \"ae\" " + context,
                    measured.getDouble("gap") > spaceWidth * 0.75);
        }
    }

    // Installs the recorder once the WebView has loaded bloom-player's page.
    private void startRecordingGaps() {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                String result = onWebView(withId(R.id.bloom_player))
                        .perform(script(RECORD_GAPS_SCRIPT, castOrDie(String.class)))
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

    // Waits until the segment has had the narration highlight, and returns what the recorder
    // measured then.
    private JSONObject gapWhile(String segment) throws JSONException {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            String measured = onWebView(withId(R.id.bloom_player))
                    .perform(script("var gap = window.__titleGaps['" + segment + "'];"
                            + "return gap ? JSON.stringify(gap) : '';",
                            castOrDie(String.class)))
                    .get();
            if (!measured.isEmpty())
                return new JSONObject(measured);
            if (System.currentTimeMillis() > deadline)
                fail("The narration highlight never reached " + segment + " of the cover title");
            AndroidTestHelper.sleep(250);
        }
    }

    // Swipes once, as a reader does, and waits until the shown page is what the condition (a
    // script that returns true or false) says.
    private void swipeTo(ViewAction swipe, String what, String condition) {
        // bloom-player ignores a page turn in the first moments after it shows a book.
        AndroidTestHelper.sleep(1000);
        onView(withId(R.id.bloom_player)).perform(swipe);
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (!onWebView(withId(R.id.bloom_player))
                .perform(script("return " + condition + ";", castOrDie(Boolean.class))).get()) {
            if (System.currentTimeMillis() > deadline)
                fail("The reader did not show " + what + " after a swipe");
            AndroidTestHelper.sleep(250);
        }
    }
}
