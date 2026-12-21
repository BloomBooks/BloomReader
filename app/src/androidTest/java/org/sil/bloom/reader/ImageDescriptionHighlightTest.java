package org.sil.bloom.reader;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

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
    Test Case 575, "Bloom Reader Description Highlight": in Bloom Reader, each picture with an
    image description, the front cover's included, is highlighted in yellow while the image
    description's recording plays.

    The book (app/src/androidTest/assets/imageDescriptionTalkingBook, a copy of bloom-player's
    public/testBooks/image-description-talking-book) has a recorded description on two
    pictures, one in each layout that Bloom has saved pictures in: the front cover's, where the
    description is inside the picture's .bloom-imageContainer (before Bloom 6.2), and a content
    page's, where the description is beside the picture in its .bloom-canvas (Bloom 6.2 and
    later). Each page also has a recorded text that is not a description: the cover's title,
    and a sentence under the content page's picture.

    The test opens the book in ReaderActivity, lets bloom-player read the cover, swipes to the
    content page, and checks that each picture has the yellow highlight border while its
    description plays, and that no picture has it while the other text plays. bloom-player's
    own e2e/image-description-highlight.spec.ts checks the same in a desktop browser; this test
    checks it in Bloom Reader's WebView, with the bloom-player that Bloom Reader ships.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class ImageDescriptionHighlightTest {
    private static final String BOOK_ASSET_FOLDER = "imageDescriptionTalkingBook";
    private static final long WAIT_MS = 30000;

    // The narration highlight color, @audioHighlighting in bloom-player-content.less.
    private static final String HIGHLIGHT_YELLOW = "rgb(254, 191, 0)";

    // The ids of the recorded sentences in the book.
    private static final String COVER_TITLE = "cover-title";
    private static final String COVER_DESCRIPTION = "cover-description";
    private static final String PAGE_DESCRIPTION = "page-description";
    private static final String PAGE_TEXT = "page-text";

    // Installed in bloom-player's page. Each time the narration highlight moves, it notes in
    // window.__narrationMoments which recording has it ("" when none has, as after a page's
    // narration ends) and which elements carry the picture highlight (ui-audioCurrentImg), with
    // how each is drawn.
    private static final String RECORD_WHAT_IS_HIGHLIGHTED_SCRIPT =
            // Until the WebView has loaded bloom-player's page, a recorder would be lost when
            // that page replaces the document.
            "if (location.href.indexOf('bloomplayer.htm') < 0) return 'not loaded';"
            + "if (!window.__narrationMoments) {"
            + "  var moments = [];"
            + "  window.__narrationMoments = moments;"
            + "  var recordings = ['" + COVER_TITLE + "', '" + COVER_DESCRIPTION + "', '"
            +       PAGE_DESCRIPTION + "', '" + PAGE_TEXT + "'];"
            + "  var last = '';"
            + "  var note = function () {"
            + "    var playing = recordings.filter(function (id) {"
            + "      var element = document.getElementById(id);"
            + "      return element && element.classList.contains('ui-audioCurrent');"
            + "    });"
            + "    var pictures = Array.prototype.map.call("
            + "      document.querySelectorAll('.ui-audioCurrentImg'), function (element) {"
            + "        var style = getComputedStyle(element);"
            + "        var page = element.closest('.bloom-page');"
            + "        return {"
            + "          page: page && page.classList.contains('outsideFrontCover')"
            + "            ? 'cover' : 'content',"
            + "          kind: element.classList.contains('bloom-canvas') ? 'bloom-canvas'"
            + "            : element.classList.contains('bloom-imageContainer') ? 'bloom-imageContainer'"
            + "            : element.className,"
            + "          containsPicture: !!element.querySelector('img'),"
            + "          borderWidth: style.borderTopWidth,"
            + "          borderColor: style.borderTopColor"
            + "        };"
            + "      });"
            + "    var moment = { playing: playing.join(','), pictures: pictures };"
            + "    var key = JSON.stringify(moment);"
            + "    if (key !== last) {"
            + "      last = key;"
            + "      moments.push(moment);"
            + "    }"
            + "  };"
            + "  new MutationObserver(note).observe(document, {"
            + "    attributes: true, attributeFilter: ['class'], subtree: true });"
            + "  note();"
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

    @Test
    public void tc575_pictureIsHighlightedWhileItsImageDescriptionPlays() throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "Image Description Talking Book.bloompub");
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        scenario = ActivityScenario.launch(intent);

        startRecordingWhatIsHighlighted();
        // Espresso-Web reaches the page only once bloom-player has shown the cover, so the
        // recorder may have missed the start of the cover's narration. Going to the next page
        // and back starts the cover's narration again, with the recorder watching.
        swipeTo(swipeLeft(), "the next page", "!" + COVER_IS_SHOWN);
        swipeTo(swipeRight(), "the cover", COVER_IS_SHOWN);

        // The front cover: no picture is highlighted while the title plays, and its picture is
        // while its description plays.
        expectNoPictureHighlighted(momentsWhile(COVER_TITLE));
        expectOnlyPictureHighlighted(momentsWhile(COVER_DESCRIPTION), "cover",
                "bloom-imageContainer");

        // The content page, which a reader reaches by swiping.
        swipeToPageWith(PAGE_DESCRIPTION);
        expectOnlyPictureHighlighted(momentsWhile(PAGE_DESCRIPTION), "content", "bloom-canvas");
        expectNoPictureHighlighted(momentsWhile(PAGE_TEXT));
    }

    // Installs the recorder once the WebView has loaded bloom-player's page.
    private void startRecordingWhatIsHighlighted() {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                String result = onWebView(withId(R.id.bloom_player))
                        .perform(script(RECORD_WHAT_IS_HIGHLIGHTED_SCRIPT, castOrDie(String.class)))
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

    // Waits until the narration highlight has reached the recording and then moved on from it
    // (to another recording, or to none when the page's narration ends), so that the recording
    // has played to its end. Returns each moment that was recorded while it had the highlight.
    private List<JSONObject> momentsWhile(String recording) throws JSONException {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            JSONArray moments = new JSONArray(onWebView(withId(R.id.bloom_player))
                    .perform(script("return JSON.stringify(window.__narrationMoments);",
                            castOrDie(String.class)))
                    .get());
            List<JSONObject> matching = new ArrayList<>();
            boolean movedOn = false;
            for (int i = 0; i < moments.length(); i++) {
                JSONObject moment = moments.getJSONObject(i);
                if (moment.getString("playing").equals(recording)) {
                    matching.add(moment);
                    movedOn = false;
                } else if (!matching.isEmpty()) {
                    movedOn = true;
                }
            }
            if (movedOn)
                return matching;
            if (System.currentTimeMillis() > deadline)
                fail("The narration highlight did not reach " + recording
                        + " and move on from it. It went: " + moments);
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

    // Swipes to the next page, as a reader does, until the shown page has the recording.
    private void swipeToPageWith(String recording) {
        for (int swipes = 0; swipes < 6; swipes++) {
            if (shownPageHas(recording))
                return;
            onView(withId(R.id.bloom_player)).perform(swipeLeft());
            AndroidTestHelper.sleep(1500);
        }
        assertTrue("No page with " + recording + " after 6 swipes", shownPageHas(recording));
    }

    private boolean shownPageHas(String recording) {
        return onWebView(withId(R.id.bloom_player))
                .perform(script("return !!document.querySelector('.swiper-slide-active #"
                        + recording + "');", castOrDie(Boolean.class)))
                .get();
    }

    private static void expectOnlyPictureHighlighted(List<JSONObject> moments, String page,
            String kind) throws JSONException {
        for (JSONObject moment : moments) {
            String context = "while " + moment.getString("playing") + " plays: " + moment;
            JSONArray pictures = moment.getJSONArray("pictures");
            assertEquals("one highlighted picture " + context, 1, pictures.length());
            JSONObject picture = pictures.getJSONObject(0);
            assertEquals("the page of the highlighted picture " + context, page,
                    picture.getString("page"));
            assertEquals("the highlighted element " + context, kind, picture.getString("kind"));
            assertTrue("the highlighted element holds the picture " + context,
                    picture.getBoolean("containsPicture"));
            assertEquals("the highlight's color " + context, HIGHLIGHT_YELLOW,
                    picture.getString("borderColor"));
            // bloom-player draws a 5px border. The WebView may round it to whole device
            // pixels, so the computed width can differ from 5px by a fraction.
            float width = Float.parseFloat(picture.getString("borderWidth").replace("px", ""));
            assertTrue("the highlight's width is about 5px " + context,
                    width > 4.5f && width < 5.5f);
        }
    }

    private static void expectNoPictureHighlighted(List<JSONObject> moments)
            throws JSONException {
        for (JSONObject moment : moments) {
            assertEquals("no highlighted picture while " + moment.getString("playing")
                    + " plays: " + moment, 0, moment.getJSONArray("pictures").length());
        }
    }
}
