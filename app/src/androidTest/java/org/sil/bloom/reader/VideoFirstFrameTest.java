package org.sil.bloom.reader;

import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Log;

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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/*
    Test Case 705, "BL-14077 - Bloom Reader video still image": on turning to a video page in
    Bloom Reader, the reader sees a still frame of the video, and not a gray placeholder, before
    the video plays.

    bloom-player gives every video a 1x1 transparent poster as it loads a book. When a video
    page becomes visible, it starts the video muted, pauses it as soon as a frame is painted,
    and starts real playback a second later. bloom-player's e2e/video-first-frame.spec.ts checks
    those steps in a browser. This test checks what the reader sees on the screen while the
    video waits on that frame: in Bloom Reader's WebView, opened from a BloomPUB, a screenshot of
    the device shows the video's first frame where the video is.

    The book (app/src/androidTest/assets/signLanguageVideoBook) is bloom-player's
    public/testBooks/sign-language-with-talking-book. Its "Just Video" page holds only a video,
    whose first frame is a woman in a dark blue dress before a white wall.
 */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class VideoFirstFrameTest {
    private static final String BOOK_ASSET_FOLDER = "signLanguageVideoBook";
    private static final String VIDEO_FILE = "eecf9d8b-9134-4180-b51e-21e98218bebb.mp4";
    private static final long WAIT_MS = 30000;
    // How long the test waits for a swipe to turn the page before it takes the swipe as one that
    // bloom-player missed. bloom-player marks the new page active as soon as it handles the
    // swipe, so this only has to cover a slow moment of the device.
    private static final long TURN_WAIT_MS = 10000;
    // How many times the test swipes to turn one page while it moves through the book.
    private static final int SWIPES_PER_TURN = 3;
    // How many times the test turns to the video page to catch the video while it waits on its
    // first frame, which lasts about a second.
    private static final int TRIES = 5;
    // How long the test takes screenshots after it turns to the video page.
    private static final long SHOOT_MS = 3000;
    // How many times smaller the test keeps each screenshot than the screen.
    private static final int SHOT_SCALE = 4;
    // How long after the video paused on its first frame a screenshot must start, and how long
    // before the video starts to play it must end, to count as showing the paused frame.
    private static final long SHOT_MARGIN_MS = 100;
    // The frame is compared as a grid of cells, each the average color of its middle.
    private static final int GRID_COLUMNS = 8;
    private static final int GRID_ROWS = 4;
    // How far, in 0-255 per channel, a cell of the screenshot may differ from the same cell of
    // the frame: the screen scales the frame and converts its colors.
    private static final int CELL_TOLERANCE = 40;
    // How much the luminance of the frame's cells must vary for the frame to be a picture and
    // not a frame of one color.
    private static final int MIN_FRAME_CONTRAST = 60;

    // A script expression for the video of the "Just Video" page while that page is shown, or
    // null. It finds the video by its source, since WebViews older than Chromium 105 have no
    // :has() selector.
    private static final String ACTIVE_VIDEO = "(function () { var source = document"
            + ".querySelector('.swiper-slide-active video > source[src$=\"" + VIDEO_FILE
            + "\"]'); return source ? source.parentElement : null; })()";
    private static final String ACTIVE_VIDEO_IS_SHOWN = "!!" + ACTIVE_VIDEO;

    // Records each play, playing, pause and error of every video in the page, with the video's
    // state at that moment, in window.__videoEvents. At an error it also records the error's
    // code and message. At a pause it
    // also records the frame that the video holds, as the average color of each cell of a
    // GRID_COLUMNS x GRID_ROWS grid, from the video's own decoder: what the screen should show
    // there.
    private static final String RECORD_VIDEO_EVENTS =
            "if (window.__videoEvents) return true;"
            + "var events = []; window.__videoEvents = events;"
            + "var frameGrid = function (video) {"
            + "  if (video.readyState < 2) return null;"
            + "  var canvas = document.createElement('canvas');"
            + "  canvas.width = " + GRID_COLUMNS * 8 + "; canvas.height = " + GRID_ROWS * 8 + ";"
            + "  var context = canvas.getContext('2d');"
            + "  context.drawImage(video, 0, 0, canvas.width, canvas.height);"
            + "  var cells = [];"
            + "  for (var row = 0; row < " + GRID_ROWS + "; row++)"
            + "    for (var column = 0; column < " + GRID_COLUMNS + "; column++) {"
            // The middle 4x4 of each 8x8 cell, as the screenshot's cells use their middles.
            + "      var pixels = context.getImageData(column * 8 + 2, row * 8 + 2, 4, 4).data;"
            + "      var sum = [0, 0, 0];"
            + "      for (var i = 0; i < pixels.length; i += 4) {"
            + "        sum[0] += pixels[i]; sum[1] += pixels[i + 1]; sum[2] += pixels[i + 2];"
            + "      }"
            + "      cells.push(sum.map(function (s) { return Math.round(s / 16); }));"
            + "    }"
            + "  return cells;"
            + "};"
            + "['play', 'playing', 'pause', 'error'].forEach(function (type) {"
            + "  document.addEventListener(type, function (ev) {"
            + "    var video = ev.target;"
            + "    if (!(video instanceof HTMLVideoElement)) return;"
            + "    var event = { type: type,"
            + "      file: (video.currentSrc || '').split('/').pop(),"
            + "      muted: video.muted, readyState: video.readyState,"
            + "      currentTime: video.currentTime, at: Date.now() };"
            + "    if (type === 'error' && video.error)"
            + "      event.error = video.error.code + ' ' + video.error.message;"
            + "    if (type === 'pause') {"
            + "      try { event.frame = frameGrid(video); }"
            + "      catch (e) { event.frameError = '' + e; }"
            + "    }"
            + "    events.push(event);"
            + "  }, true);"
            + "});"
            + "return true;";

    // A script that returns the first error (code and message) that the "Just Video" page's video
    // has reported since the book opened, or '' when it has reported none.
    private static final String VIDEO_ERROR_SINCE_THE_BOOK_OPENED =
            "var errors = window.__videoEvents.filter(function (e) {"
            + "  return e.file === '" + VIDEO_FILE + "' && e.type === 'error'; });"
            + "return errors.length ? errors[0].error || 'no error code' : '';";

    // A script expression that is true while the reader shows the front cover.
    private static final String COVER_IS_SHOWN =
            "!!document.querySelector('.swiper-slide-active .outsideFrontCover')";

    // A script expression for the id of the page that the reader shows.
    private static final String ACTIVE_PAGE_ID =
            "document.querySelector('.swiper-slide-active .bloom-page').id";

    // A script expression that is true once the page turn has finished: the active page has slid
    // all the way into its place in the swiper's box. bloom-player marks a page active as soon as
    // a swipe turns to it, and slides it into place after that.
    private static final String PAGE_TURN_FINISHED = "(function () {"
            + " var slide = document.querySelector('.swiper-slide-active');"
            + " if (!slide) return false;"
            + " var box = slide.parentElement.parentElement.getBoundingClientRect();"
            + " return Math.abs(slide.getBoundingClientRect().left - box.left) < 1; })()";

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
    public void tc705_videoPageShowsTheVideosFirstFrameBeforeItPlays() throws Exception {
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File book = AndroidTestHelper.makeBloomPubFromAssets(targetContext, BOOK_ASSET_FOLDER,
                "Sign Language Video Book.bloompub");
        Intent intent = new Intent(targetContext, ReaderActivity.class);
        intent.putExtra("bookPath", book.getAbsolutePath());
        openTheBookAtThePageBeforeTheVideo(intent);

        StringBuilder misses = new StringBuilder();
        for (int attempt = 1; attempt <= TRIES; attempt++) {
            // Turning back from the video page makes bloom-player show it anew when the test
            // turns to it again, so that it pauses the video on its first frame again. After a
            // swipe that turned no page, the reader already shows the page before it.
            turnBackFromTheVideoPage();
            // The video's events from here on are those of this visit to its page.
            int sinceEvent = Integer.parseInt(
                    runScript("return '' + window.__videoEvents.length;"));
            AndroidTestHelper.sleep(1000);
            onView(withId(R.id.bloom_player)).perform(swipeLeft());
            // Screenshots of the next seconds, while the video primes, waits on its first frame
            // and plays. Which of them fell while it waited is known only afterwards, from the
            // times of the video's events.
            List<Shot> shots = takeShots(SHOOT_MS);
            if (!becomesTrue(ACTIVE_VIDEO_IS_SHOWN, TURN_WAIT_MS)) {
                // bloom-player missed the swipe. The screenshots show no visit to the video
                // page, so the attempt is lost, and the next one swipes again.
                misses.append(" attempt ").append(attempt)
                        .append(": the swipe to the video page turned no page;");
                waitFor("the page before the video page in its place", PAGE_TURN_FINISHED);
                continue;
            }
            JSONArray events = new JSONArray(runScript(
                    "return JSON.stringify(window.__videoEvents.slice(" + sinceEvent + ")"
                    + "  .filter(function (e) { return e.file === '" + VIDEO_FILE + "'; }));"));
            String videoError = runScript(VIDEO_ERROR_SINCE_THE_BOOK_OPENED);
            if (!videoError.isEmpty()) {
                // The device's video decoder failed since the book opened: on the emulator, its
                // codec service can die. The browser then reports a decode error and pauses the
                // video before it has a frame, so a visit cannot show the frame, whatever
                // bloom-player does. The video keeps its error on every later visit to its page,
                // even when the error came while the test first turned past it, so the next
                // attempt starts from the book opened again.
                misses.append(" attempt ").append(attempt)
                        .append(": the video reported an error (").append(videoError)
                        .append("): ").append(events).append(";");
                if (attempt < TRIES) {
                    scenario.close();
                    openTheBookAtThePageBeforeTheVideo(intent);
                }
                continue;
            }
            JSONObject firstPause = firstFramePause(events);
            if (firstPause == null) {
                misses.append(" attempt ").append(attempt)
                        .append(": the video never paused after a muted start: ")
                        .append(events);
                continue;
            }
            Shot shot = shotWhilePaused(shots, events, firstPause);
            if (shot == null) {
                misses.append(" attempt ").append(attempt)
                        .append(": no screenshot fell while the video waited on its first")
                        .append(" frame;")
                        .append(" events ").append(events).append(", screenshots ")
                        .append(shots);
                continue;
            }
            assertTrue("bloom-player should pause the video on a frame near its start: "
                    + firstPause, firstPause.getDouble("currentTime") < 0.25);
            assertTrue("bloom-player should pause the video only once it has a frame: "
                    + firstPause, firstPause.has("frame") && !firstPause.isNull("frame"));
            Log.i("VideoFirstFrameTest", "attempt " + attempt + " used screenshot " + shot
                    + " of " + shots + "; events " + events + ";" + misses);
            expectScreenShowsFrame(shot, firstPause.getJSONArray("frame"), videoOnScreen());
            return;
        }
        fail("The test never took a screenshot while the video waited on its first frame ("
                + TRIES + " tries):" + misses);
    }

    // A screenshot, scaled down by SHOT_SCALE, and the device's clock just before and just
    // after Android took it.
    private static class Shot {
        final Bitmap screen;
        final long from;
        final long to;

        Shot(Bitmap screen, long from, long to) {
            this.screen = screen;
            this.from = from;
            this.to = to;
        }

        @Override
        public String toString() {
            return from + "-" + to;
        }
    }

    // Takes screenshots, one after another, for the given time.
    private static List<Shot> takeShots(long forMs) {
        UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        List<Shot> shots = new ArrayList<>();
        long end = System.currentTimeMillis() + forMs;
        while (System.currentTimeMillis() < end) {
            long from = System.currentTimeMillis();
            Bitmap full = automation.takeScreenshot();
            long to = System.currentTimeMillis();
            assertNotNull("Android gave no screenshot", full);
            Bitmap small = Bitmap.createScaledBitmap(full, full.getWidth() / SHOT_SCALE,
                    full.getHeight() / SHOT_SCALE, true);
            full.recycle();
            shots.add(new Shot(small, from, to));
        }
        return shots;
    }

    // In the events of the video since the test turned to its page, the pause that follows
    // bloom-player's muted start (the priming that it does before real playback), or null.
    private static JSONObject firstFramePause(JSONArray events) throws JSONException {
        boolean primed = false;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            if (event.getString("type").equals("play") && event.getBoolean("muted"))
                primed = true;
            else if (primed && event.getString("type").equals("pause")) {
                if (event.has("frameError"))
                    fail("Could not read the video's frame in the page: "
                            + event.getString("frameError"));
                return event;
            }
        }
        return null;
    }

    // The last screenshot that Android took wholly while the video waited on the frame that
    // firstPause holds: after that pause, and before the video's next event (its real start),
    // with a margin on each side for the screen to catch up. Null when there is none.
    private static Shot shotWhilePaused(List<Shot> shots, JSONArray events, JSONObject firstPause)
            throws JSONException {
        long pausedAt = firstPause.getLong("at");
        long playedAt = Long.MAX_VALUE;
        boolean afterPause = false;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            if (afterPause) {
                playedAt = event.getLong("at");
                break;
            }
            afterPause = event.getLong("at") == pausedAt
                    && event.getString("type").equals("pause");
        }
        Shot found = null;
        for (Shot shot : shots) {
            if (shot.from >= pausedAt + SHOT_MARGIN_MS && shot.to <= playedAt - SHOT_MARGIN_MS)
                found = shot;
        }
        return found;
    }

    // Opens the book in the reader, starts recording the events of its videos, and turns to the
    // page before the "Just Video" page.
    private void openTheBookAtThePageBeforeTheVideo(Intent intent) {
        scenario = ActivityScenario.launch(intent);
        waitFor("the front cover", COVER_IS_SHOWN);
        runScript(RECORD_VIDEO_EVENTS);
        // bloom-player ignores a page turn in the first moments after it shows a book.
        AndroidTestHelper.sleep(1000);
        turnToThePageBeforeTheVideo();
    }

    // Turns pages from the cover until the reader shows the "Just Video" page, and then back
    // one page.
    private void turnToThePageBeforeTheVideo() {
        for (int page = 0; page < 10; page++) {
            if (turnBackFromTheVideoPage())
                return;
            String before = runScript("return '' + " + ACTIVE_PAGE_ID + ";");
            turnPage(swipeLeft(), "the next page", ACTIVE_PAGE_ID + " !== '" + before + "'");
        }
        fail("The reader never showed the \"Just Video\" page");
    }

    // When the reader shows the video page, turns back to the page before it, and says whether
    // it did.
    private boolean turnBackFromTheVideoPage() {
        if (!isTrue(ACTIVE_VIDEO_IS_SHOWN))
            return false;
        turnPage(swipeRight(), "the page before the video page", "!" + ACTIVE_VIDEO_IS_SHOWN);
        return true;
    }

    // Swipes (swipeLeft for the next page, swipeRight for the previous one) until the reader
    // shows the page that the condition (a script expression) is true of, and waits until that
    // page turn has finished. bloom-player can miss a swipe that comes while the device is slow, so a swipe
    // that turned no page is made again, up to SWIPES_PER_TURN swipes in all.
    private void turnPage(ViewAction swipeAction, String what, String condition) {
        for (int swipe = 1; swipe <= SWIPES_PER_TURN; swipe++) {
            onView(withId(R.id.bloom_player)).perform(swipeAction);
            if (becomesTrue(condition, TURN_WAIT_MS)) {
                waitFor(what + " in its place", PAGE_TURN_FINISHED);
                return;
            }
            Log.i("VideoFirstFrameTest", "swipe " + swipe + " to " + what + " turned no page");
        }
        fail("The reader never showed " + what + " after " + SWIPES_PER_TURN + " swipes");
    }

    // Where the video's picture is drawn on the screen, in the pixels of a Shot (the screen's,
    // divided by SHOT_SCALE), as JSON (left, top, width, height): the video element's box, less
    // the bars that its object-fit leaves around a picture of another shape.
    private JSONObject videoOnScreen() throws JSONException {
        JSONObject box = new JSONObject(runScript(
                "var v = " + ACTIVE_VIDEO + ";"
                + "var r = v.getBoundingClientRect();"
                + "var left = r.left, top = r.top, width = r.width, height = r.height;"
                + "var fit = getComputedStyle(v).objectFit;"
                + "if (fit !== 'fill' && v.videoWidth && v.videoHeight) {"
                + "  var scale = Math.min(r.width / v.videoWidth, r.height / v.videoHeight);"
                + "  width = v.videoWidth * scale; height = v.videoHeight * scale;"
                + "  left = r.left + (r.width - width) / 2; top = r.top + (r.height - height) / 2;"
                + "}"
                + "return JSON.stringify({ left: left, top: top, width: width, height: height,"
                + "  fit: fit, ratio: window.devicePixelRatio });"));
        int[] webViewOnScreen = new int[2];
        scenario.onActivity(activity ->
                activity.findViewById(R.id.bloom_player).getLocationOnScreen(webViewOnScreen));
        double ratio = box.getDouble("ratio");
        double toShot = 1.0 / SHOT_SCALE;
        JSONObject onScreen = new JSONObject();
        onScreen.put("left", (webViewOnScreen[0] + box.getDouble("left") * ratio) * toShot);
        onScreen.put("top", (webViewOnScreen[1] + box.getDouble("top") * ratio) * toShot);
        onScreen.put("width", box.getDouble("width") * ratio * toShot);
        onScreen.put("height", box.getDouble("height") * ratio * toShot);
        onScreen.put("fit", box.getString("fit"));
        return onScreen;
    }

    // Asserts that the screenshot shows the frame (a grid of average colors, from the video's
    // decoder) where the video is, cell by cell.
    private static void expectScreenShowsFrame(Shot shot, JSONArray frame, JSONObject video)
            throws JSONException {
        assertEquals("the frame's cells", GRID_COLUMNS * GRID_ROWS, frame.length());
        int lowest = 255, highest = 0;
        for (int i = 0; i < frame.length(); i++) {
            int luminance = luminance(frame.getJSONArray(i));
            lowest = Math.min(lowest, luminance);
            highest = Math.max(highest, luminance);
        }
        assertTrue("test setup: the video's first frame should be a picture, not one color: "
                + frame, highest - lowest > MIN_FRAME_CONTRAST);

        double cellWidth = video.getDouble("width") / GRID_COLUMNS;
        double cellHeight = video.getDouble("height") / GRID_ROWS;
        StringBuilder differences = new StringBuilder();
        StringBuilder shown = new StringBuilder();
        for (int row = 0; row < GRID_ROWS; row++) {
            for (int column = 0; column < GRID_COLUMNS; column++) {
                // The middle quarter of the cell, as the frame's cells use their middles.
                int left = (int) Math.round(video.getDouble("left")
                        + (column + 0.25) * cellWidth);
                int top = (int) Math.round(video.getDouble("top") + (row + 0.25) * cellHeight);
                int right = (int) Math.round(video.getDouble("left")
                        + (column + 0.75) * cellWidth);
                int bottom = (int) Math.round(video.getDouble("top")
                        + (row + 0.75) * cellHeight);
                int[] onScreen = averageColor(shot.screen, left, top, right, bottom);
                JSONArray expected = frame.getJSONArray(row * GRID_COLUMNS + column);
                shown.append(String.format("(%d,%d,%d)", onScreen[0], onScreen[1], onScreen[2]));
                for (int channel = 0; channel < 3; channel++) {
                    if (Math.abs(onScreen[channel] - expected.getInt(channel)) > CELL_TOLERANCE) {
                        differences.append(String.format(" row %d column %d shows (%d,%d,%d),"
                                + " the frame has %s;", row, column, onScreen[0], onScreen[1],
                                onScreen[2], expected));
                        break;
                    }
                }
            }
        }
        assertEquals("While the video waits on its first frame, Bloom Reader should show that"
                + " frame where the video is (" + video + ", screenshot " + shot + "), but"
                + differences + " The screen shows " + shown + "; the frame is " + frame, "",
                differences.toString());
    }

    // The average color (red, green, blue) of the screenshot's pixels from left, top to right,
    // bottom (not included).
    private static int[] averageColor(Bitmap screen, int left, int top, int right, int bottom) {
        long red = 0, green = 0, blue = 0;
        int count = 0;
        for (int y = Math.max(0, top); y < Math.min(screen.getHeight(), bottom); y++) {
            for (int x = Math.max(0, left); x < Math.min(screen.getWidth(), right); x++) {
                int pixel = screen.getPixel(x, y);
                red += Color.red(pixel);
                green += Color.green(pixel);
                blue += Color.blue(pixel);
                count++;
            }
        }
        assertTrue("the video should be on the screen", count > 0);
        return new int[] { (int) (red / count), (int) (green / count), (int) (blue / count) };
    }

    private static int luminance(JSONArray color) throws JSONException {
        return (int) Math.round(0.299 * color.getInt(0) + 0.587 * color.getInt(1)
                + 0.114 * color.getInt(2));
    }

    // Runs the script in bloom-player's page and returns what it returned, as a string.
    private String runScript(String body) {
        return "" + onWebView(withId(R.id.bloom_player))
                .perform(script(body, castOrDie(Object.class)))
                .get();
    }

    // Whether the condition (a script expression) is true in bloom-player's page now.
    private boolean isTrue(String condition) {
        return onWebView(withId(R.id.bloom_player))
                .perform(script("return " + condition + ";", castOrDie(Boolean.class)))
                .get();
    }

    // Waits up to the given time for the condition (a script expression) to be true in
    // bloom-player's page, and says whether it became true.
    private boolean becomesTrue(String condition, long forMs) {
        long deadline = System.currentTimeMillis() + forMs;
        while (true) {
            try {
                if (isTrue(condition))
                    return true;
            } catch (RuntimeException e) {
                // Until the WebView has a page, Espresso-Web cannot run a script in it.
                if (System.currentTimeMillis() > deadline)
                    throw e;
            }
            if (System.currentTimeMillis() > deadline)
                return false;
            AndroidTestHelper.sleep(250);
        }
    }

    // Waits until the condition (a script expression) is true in bloom-player's page.
    private void waitFor(String what, String condition) {
        if (!becomesTrue(condition, WAIT_MS))
            fail("The reader never showed " + what);
    }
}
