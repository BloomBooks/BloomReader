package org.sil.bloom.reader;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ActivityScenario;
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
    Test Case 322, "Device Format Display Match", as Bloom Reader shows it: a speech bubble on a
    Device 16x9 Portrait page, sized tight around its text by Bloom's Auto Height, shows every
    letter in Bloom Reader, descenders included, and breaks its lines where Bloom's Edit tab
    does.

    The words are those of BL-7929, where the "y" of "baby" and the "g" of "going" were cut off
    in a Device16x9Portrait speech bubble in Bloom Player. The book
    (app/src/androidTest/assets/deviceBubbleBook) has one Canvas page with one speech bubble,
    60 px wide, so that "baby" and "going" fall on two lines, and 50 px high: the height that
    Auto Height gives it in Bloom's Edit tab, the tightest that shows the "g" of "going" there
    plus the 4 px that Bloom adds. Its markup and stylesheets are those of Bloom 6.6.

    BloomDesktop's src/BloomE2E/tests/device-bubble-descenders-in-preview.spec.ts checks the
    same in Publish > BloomPUB's preview; this test checks it in Bloom Reader's WebView, with the
    bloom-player that Bloom Reader ships. It measures the ink of each line as that spec's
    helpers/textInk.ts does: from the font's own measurements of the line's letters, since a
    cut-off descender can lie inside the box that the browser gives the run of text.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class DeviceBubbleDescendersTest {
    private static final String BOOK_ASSET_FOLDER = "deviceBubbleBook";
    private static final long WAIT_MS = 30000;
    // How far, in CSS pixels, a line's ink may cross an edge before it counts as cut off, as
    // in BloomDesktop's e2e helpers/geometry.ts: rounding of the page's scale.
    private static final double EDGE_TOLERANCE = 1.5;

    // A script expression for the text box of the speech bubble on the shown page.
    private static final String BUBBLE_TEXT =
            "document.querySelector('.swiper-slide-active #speech-bubble .bloom-editable')";

    // Where the letters of the bubble's text are drawn, line by line, and what could cut them
    // off, as JSON: lines (text, and left, top, right, bottom of its ink, and descent, how far
    // its letters fall below the baseline), clip (the part of the page that every element
    // around the text whose overflow is not visible lets show), clippedBy (those elements) and
    // bubble (the speech bubble's box). All are in the page's CSS pixels. It returns '' until
    // the shown page has the bubble and the page's fonts have loaded.
    private static final String TEXT_INK_SCRIPT =
            "var element = " + BUBBLE_TEXT + ";"
            + "if (!element || document.fonts.status !== 'loaded') return '';"
            // Every word of the box, with the box (one per line it is on) that the browser
            // gives it.
            + "var words = [];"
            + "var walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);"
            + "for (var node = walker.nextNode(); node; node = walker.nextNode()) {"
            + "  var re = /\\S+/g, match;"
            + "  while ((match = re.exec(node.data))) {"
            + "    var range = document.createRange();"
            + "    range.setStart(node, match.index);"
            + "    range.setEnd(node, match.index + match[0].length);"
            + "    Array.prototype.forEach.call(range.getClientRects(), function (rect) {"
            + "      if (rect.width > 0) words.push({ word: match[0], rect: rect, node: node });"
            + "    });"
            + "  }"
            + "}"
            // A word starts a new line when it sits lower than the line so far by more than
            // half a line.
            + "var groups = [];"
            + "words.forEach(function (w) {"
            + "  var current = groups[groups.length - 1];"
            + "  if (current && w.rect.top < current[0].rect.top + current[0].rect.height / 2)"
            + "    current.push(w);"
            + "  else groups.push([w]);"
            + "});"
            + "var measurer = document.createElement('canvas').getContext('2d');"
            + "var lines = groups.map(function (group) {"
            + "  var pick = function (f) { return group.map(function (w) { return f(w.rect); }); };"
            + "  var text = group.map(function (w) { return w.word; }).join(' ');"
            + "  var top = Math.min.apply(null, pick(function (r) { return r.top; }));"
            + "  var height = Math.max.apply(null, pick(function (r) { return r.height; }));"
            + "  var style = getComputedStyle(group[0].node.parentElement);"
            + "  measurer.font = style.fontStyle + ' ' + style.fontWeight + ' ' + style.fontSize"
            + "    + ' ' + style.fontFamily;"
            + "  var metrics = measurer.measureText(text);"
            // The font's measurements are in its own pixels, and bloom-player scales the page
            // to fit the screen, so they are scaled by how tall the browser drew the run.
            + "  var scale = height"
            + "    / (metrics.fontBoundingBoxAscent + metrics.fontBoundingBoxDescent);"
            + "  var baseline = top + metrics.fontBoundingBoxAscent * scale;"
            + "  return {"
            + "    text: text,"
            + "    left: Math.min.apply(null, pick(function (r) { return r.left; })),"
            + "    right: Math.max.apply(null, pick(function (r) { return r.right; })),"
            + "    top: baseline - metrics.actualBoundingBoxAscent * scale,"
            + "    bottom: baseline + metrics.actualBoundingBoxDescent * scale,"
            + "    descent: metrics.actualBoundingBoxDescent * scale"
            + "  };"
            + "});"
            + "var clip = { left: 0, top: 0, right: window.innerWidth, bottom: window.innerHeight };"
            + "var clippedBy = [];"
            + "for (var around = element; around && around !== document.documentElement;"
            + "    around = around.parentElement) {"
            + "  var aroundStyle = getComputedStyle(around);"
            + "  if (aroundStyle.overflowX === 'visible' && aroundStyle.overflowY === 'visible')"
            + "    continue;"
            + "  var box = around.getBoundingClientRect();"
            + "  clip = { left: Math.max(clip.left, box.left), top: Math.max(clip.top, box.top),"
            + "    right: Math.min(clip.right, box.right),"
            + "    bottom: Math.min(clip.bottom, box.bottom) };"
            + "  clippedBy.push(around.tagName.toLowerCase() + '.'"
            + "    + Array.prototype.join.call(around.classList, '.'));"
            + "}"
            + "var bubble = element.closest('.bloom-canvas-element').getBoundingClientRect();"
            + "return JSON.stringify({ lines: lines, clip: clip, clippedBy: clippedBy,"
            + "  bubble: { left: bubble.left, top: bubble.top, right: bubble.right,"
            + "    bottom: bubble.bottom } });";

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
    public void tc322_tightSpeechBubbleOnDevicePageShowsDescendersWithEditTabLineBreaks()
            throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "Device Bubble Book.bloompub");
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        scenario = ActivityScenario.launch(intent);

        waitFor("the front cover", COVER_IS_SHOWN);
        // bloom-player ignores a page turn in the first moments after it shows a book.
        AndroidTestHelper.sleep(1000);
        onView(withId(R.id.bloom_player)).perform(swipeLeft());
        waitFor("the page with the speech bubble", "!!" + BUBBLE_TEXT);

        JSONObject ink = textInk();
        JSONArray lines = ink.getJSONArray("lines");
        // Bloom's Edit tab breaks the bubble's text after "baby", in the bubble's 60 px.
        assertEquals("Bloom Reader should break the bubble's lines where the Edit tab does: "
                + ink, 2, lines.length());
        assertEquals("the first line " + ink, "baby", lines.getJSONObject(0).getString("text"));
        assertEquals("the second line " + ink, "going",
                lines.getJSONObject(1).getString("text"));

        JSONObject clip = ink.getJSONObject("clip");
        JSONObject bubble = ink.getJSONObject("bubble");
        for (int i = 0; i < lines.length(); i++) {
            JSONObject line = lines.getJSONObject(i);
            String letters = "the letters of \"" + line.getString("text") + "\"";
            assertTrue("test setup: " + letters + " should have a descender: " + ink,
                    line.getDouble("descent") > 0);
            expectInside(line, clip, letters, "the part of the page that "
                    + ink.getJSONArray("clippedBy") + " lets show");
            expectInside(line, bubble, letters, "the speech bubble");
        }
    }

    // Asserts that the inner box (left, top, right, bottom) lies inside the outer one, to
    // within EDGE_TOLERANCE.
    private static void expectInside(JSONObject inner, JSONObject outer, String innerName,
            String outerName) throws JSONException {
        StringBuilder outside = new StringBuilder();
        if (inner.getDouble("left") < outer.getDouble("left") - EDGE_TOLERANCE)
            outside.append(" its left edge is left of ").append(outerName).append("'s;");
        if (inner.getDouble("top") < outer.getDouble("top") - EDGE_TOLERANCE)
            outside.append(" its top edge is above ").append(outerName).append("'s;");
        if (inner.getDouble("right") > outer.getDouble("right") + EDGE_TOLERANCE)
            outside.append(" its right edge is right of ").append(outerName).append("'s;");
        if (inner.getDouble("bottom") > outer.getDouble("bottom") + EDGE_TOLERANCE)
            outside.append(" its bottom edge is below ").append(outerName).append("'s;");
        assertEquals("In Bloom Reader, " + innerName + " (" + inner + ") should be inside "
                + outerName + " (" + outer + "), but" + outside, "", outside.toString());
    }

    // Waits until the page has the bubble and its fonts, and returns where the bubble's
    // letters are drawn.
    private JSONObject textInk() throws JSONException {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            String measured = onWebView(withId(R.id.bloom_player))
                    .perform(script(TEXT_INK_SCRIPT, castOrDie(String.class)))
                    .get();
            if (!measured.isEmpty())
                return new JSONObject(measured);
            if (System.currentTimeMillis() > deadline)
                fail("The speech bubble's text never showed with its fonts loaded");
            AndroidTestHelper.sleep(250);
        }
    }

    // Waits until the condition (a script expression) is true in bloom-player's page.
    private void waitFor(String what, String condition) {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        while (true) {
            try {
                if (onWebView(withId(R.id.bloom_player))
                        .perform(script("return " + condition + ";", castOrDie(Boolean.class)))
                        .get())
                    return;
            } catch (RuntimeException e) {
                // Until the WebView has a page, Espresso-Web cannot run a script in it.
                if (System.currentTimeMillis() > deadline)
                    throw e;
            }
            if (System.currentTimeMillis() > deadline)
                fail("The reader never showed " + what);
            AndroidTestHelper.sleep(250);
        }
    }
}
