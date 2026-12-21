package org.sil.bloom.reader;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;

import androidx.test.espresso.action.CoordinatesProvider;
import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.espresso.action.Tap;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.web.model.Atoms.castOrDie;
import static androidx.test.espresso.web.model.Atoms.script;
import static androidx.test.espresso.web.sugar.Web.onWebView;

/*
    Helper methods for running on-device tests
 */

public class AndroidTestHelper {

    private static final String IMMERSIVE_NOTICE_SETTING = "immersive_mode_confirmations";

    public static void sleep(int milliseconds) {
        try {
            TimeUnit.MILLISECONDS.sleep(milliseconds);
        }
        catch (InterruptedException e) {
            Log.e("AndroidTestHelper", "Interrupted Exception during sleep:\n" + e);
        }
    }

    // Runs a shell command on the device and returns what it printed, trimmed.
    public static String runShellCommand(String command) throws IOException {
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

    // The reader hides the system bars, and the first time an app does that Android shows its
    // "Viewing full screen" notice, which takes window focus from the reader until someone taps
    // "Got it", so Espresso cannot reach the reader's WebView. This marks the notice as already
    // seen and returns the device's own value of the setting, which a test passes to
    // restoreFullScreenNotice when it ends, since the setting is device-wide.
    public static String suppressFullScreenNotice() throws IOException {
        String original = runShellCommand("settings get secure " + IMMERSIVE_NOTICE_SETTING);
        runShellCommand("settings put secure " + IMMERSIVE_NOTICE_SETTING + " confirmed");
        return original;
    }

    // Puts back the value that suppressFullScreenNotice returned, or deletes the setting when the
    // device had none.
    public static void restoreFullScreenNotice(String original) throws IOException {
        if (original == null || original.isEmpty() || original.equals("null"))
            runShellCommand("settings delete secure " + IMMERSIVE_NOTICE_SETTING);
        else
            runShellCommand("settings put secure " + IMMERSIVE_NOTICE_SETTING + " " + original);
    }

    // Zips a book folder in the test's assets, with its subfolders (such as audio), into a
    // .bloompub named bookFileName in the app's cache folder, and returns that file.
    public static File makeBloomPubFromAssets(Context targetContext, String assetFolder,
            String bookFileName) throws IOException {
        return makeBloomPubFromAssets(targetContext, assetFolder, bookFileName, null, null, null);
    }

    // Like makeBloomPubFromAssets above, but in the book's file entryToChange (a path in the
    // book, such as "my-book.htm"), which is UTF-8 text, it replaces each occurrence of
    // textToFind with replacement. It throws when that file does not hold textToFind, so that a
    // test cannot go on with a book that it did not change.
    public static File makeBloomPubFromAssets(Context targetContext, String assetFolder,
            String bookFileName, String entryToChange, String textToFind, String replacement)
            throws IOException {
        AssetManager assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        File book = new File(targetContext.getCacheDir(), bookFileName);
        boolean[] changed = { false };
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(book))) {
            addAssetsToZip(assets, assetFolder, "", zip, entryToChange, textToFind, replacement,
                    changed);
        }
        if (entryToChange != null && !changed[0])
            throw new IOException("The book's " + entryToChange + " does not hold \""
                    + textToFind + "\"");
        return book;
    }

    // Adds each file under assetFolder/pathInBook to the zip, as pathInBook/<its name>, with the
    // change that makeBloomPubFromAssets asks for in entryToChange. It sets changed[0] when it
    // made that change. AssetManager.list returns the names in a folder, and nothing for a file.
    private static void addAssetsToZip(AssetManager assets, String assetFolder, String pathInBook,
            ZipOutputStream zip, String entryToChange, String textToFind, String replacement,
            boolean[] changed) throws IOException {
        String folder = pathInBook.isEmpty() ? assetFolder : assetFolder + "/" + pathInBook;
        for (String name : assets.list(folder)) {
            String entryName = pathInBook.isEmpty() ? name : pathInBook + "/" + name;
            String[] children = assets.list(assetFolder + "/" + entryName);
            if (children != null && children.length > 0) {
                addAssetsToZip(assets, assetFolder, entryName, zip, entryToChange, textToFind,
                        replacement, changed);
                continue;
            }
            zip.putNextEntry(new ZipEntry(entryName));
            try (InputStream in = assets.open(assetFolder + "/" + entryName)) {
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) > 0)
                    content.write(buffer, 0, count);
                byte[] bytes = content.toByteArray();
                if (entryName.equals(entryToChange)) {
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    if (text.contains(textToFind)) {
                        changed[0] = true;
                        bytes = text.replace(textToFind, replacement)
                                .getBytes(StandardCharsets.UTF_8);
                    }
                }
                zip.write(bytes);
            }
            zip.closeEntry();
        }
    }

    // Taps the middle of the element that the script expression returns, in the reader's
    // bloom-player WebView, with a real touch (see tapAt).
    public static void tapElement(String elementExpression) {
        tapAt(onWebView(withId(R.id.bloom_player))
                .perform(script("var box = (" + elementExpression + ").getBoundingClientRect();"
                        + " return (box.left + box.width / 2) + ',' + (box.top + box.height / 2);",
                        castOrDie(String.class)))
                .get());
    }

    // Taps the reader's bloom-player WebView at "x,y", in the page's CSS pixels, with a real
    // touch. bloom-player's buttons and gestures need one: the WebView lets some of what they
    // do (window.open, for one) happen only during a user gesture, which a click that a script
    // dispatches (Espresso-Web's webClick) is not.
    public static void tapAt(String cssPosition) {
        onView(withId(R.id.bloom_player)).perform(new GeneralClickAction(Tap.SINGLE,
                onScreen(cssPosition), Press.FINGER, InputDevice.SOURCE_TOUCHSCREEN,
                MotionEvent.BUTTON_PRIMARY));
    }

    // Drags a finger across the reader's bloom-player WebView, with a real touch, from "x,y" to
    // "x,y" in the page's CSS pixels: it presses at the first point, moves slowly to the second
    // and lifts there.
    public static void dragAlong(String cssFrom, String cssTo) {
        onView(withId(R.id.bloom_player)).perform(new GeneralSwipeAction(Swipe.SLOW,
                onScreen(cssFrom), onScreen(cssTo), Press.FINGER));
    }

    // The point on the screen of "x,y" in the CSS pixels of the reader's bloom-player WebView.
    private static CoordinatesProvider onScreen(String cssPosition) {
        String[] parts = cssPosition.split(",");
        float ratio = Float.parseFloat(onWebView(withId(R.id.bloom_player))
                .perform(script("return '' + window.devicePixelRatio;", castOrDie(String.class)))
                .get());
        final float x = Float.parseFloat(parts[0]) * ratio;
        final float y = Float.parseFloat(parts[1]) * ratio;
        return view -> {
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            return new float[] { location[0] + x, location[1] + y };
        };
    }
}
