package org.projectzohar.android;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** What the program was doing, as a text to send: a tablet without a computer has no other way to its log. */
final class Report {
    static final String FILE = "project-zohar-report.txt";
    private static final int LOG_LINES = 60;

    private Report() {
    }

    /** Collects the report and saves it to the Download folder. Not on the interface's thread, which can be what hangs. */
    static String make(Activity activity, String reason) {
        StringBuilder out = new StringBuilder();
        out.append("Project Zohar report: ").append(reason).append('\n');
        try {
            out.append("version ")
                .append(activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName)
                .append(", ").append(activity.getClass().getSimpleName()).append('\n');
        } catch (Exception e) {
            out.append(e).append('\n');
        }
        out.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" (").append(Build.DEVICE).append("), ")
            .append(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE).append(", Android ")
            .append(Build.VERSION.RELEASE).append(" (").append(Build.VERSION.SDK_INT).append(")\n");
        section(out, "native", () -> ZoharActivity.nativeState());
        section(out, "earlier ends", () -> ends(activity));
        section(out, "java threads", Report::threads);
        section(out, "picture on the screen", () -> picture(activity));
        section(out, "the program's log", () -> log("-s", ZoharActivity.TAG + ":V"));
        section(out, "the last game's log", () -> gameLog(activity));
        section(out, "log", () -> log());
        String text = out.toString();
        try {
            save(activity, text);
        } catch (Exception e) {
            Log.w(ZoharActivity.TAG, "the report could not be saved", e);
        }
        return text;
    }

    private interface Part {
        String get() throws Exception;
    }

    private static void section(StringBuilder out, String name, Part part) {
        out.append("--- ").append(name).append('\n');
        try {
            out.append(part.get()).append('\n');
        } catch (Throwable e) {
            out.append(e).append('\n');
        }
    }

    private static String ends(Context context) {
        StringBuilder out = new StringBuilder();
        ActivityManager manager = (ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
        for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(null, 0, 4))
            out.append(info.getProcessName()).append(" reason ").append(info.getReason()).append(" status ")
                .append(info.getStatus()).append(' ').append(info.getDescription()).append('\n');
        return out.toString();
    }

    private static String threads() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<Thread, StackTraceElement[]> thread : Thread.getAllStackTraces().entrySet()) {
            String name = thread.getKey().getName();
            if (!name.equals("main") && !name.startsWith("SDL"))
                continue;
            out.append(name).append(' ').append(thread.getKey().getState()).append('\n');
            for (int i = 0; i < Math.min(12, thread.getValue().length); i++)
                out.append("  ").append(thread.getValue()[i]).append('\n');
        }
        return out.toString();
    }

    /** What the window's surface holds: whether the program draws black, or its picture does not reach the screen. */
    private static String picture(Activity activity) throws Exception {
        SurfaceView view = find(activity.getWindow().getDecorView());
        if (view == null || !view.getHolder().getSurface().isValid())
            return "no surface";
        Bitmap small = Bitmap.createBitmap(64, 40, Bitmap.Config.ARGB_8888);
        CountDownLatch done = new CountDownLatch(1);
        int[] result = {-1};
        PixelCopy.request(view, small, code -> {
            result[0] = code;
            done.countDown();
        }, new Handler(Looper.getMainLooper()));
        done.await(3, TimeUnit.SECONDS);
        int lit = 0, brightest = 0;
        for (int y = 0; y < small.getHeight(); y++)
            for (int x = 0; x < small.getWidth(); x++) {
                int color = small.getPixel(x, y);
                int level = Math.max(Color.red(color), Math.max(Color.green(color), Color.blue(color)));
                brightest = Math.max(brightest, level);
                if (level > 0)
                    lit++;
            }
        return "surface " + view.getWidth() + "x" + view.getHeight() + ", copy result " + result[0] + ", " + lit
            + " of " + small.getWidth() * small.getHeight() + " points not black, the brightest " + brightest;
    }

    private static SurfaceView find(View view) {
        if (view instanceof SurfaceView)
            return (SurfaceView)view;
        if (view instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) {
                SurfaceView found = find(((ViewGroup)view).getChildAt(i));
                if (found != null)
                    return found;
            }
        return null;
    }

    /** The log's last lines, and its first ones when there are more: the start tells about the graphics. */
    private static String log(String... filter) throws Exception {
        ArrayList<String> command = new ArrayList<>(Arrays.asList("logcat", "-d", "-v", "time"));
        command.addAll(Arrays.asList(filter));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ArrayList<String> first = new ArrayList<>();
        ArrayDeque<String> last = new ArrayDeque<>();
        int left = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"))) {
            for (String line; (line = in.readLine()) != null; ) {
                /* One line for each font, and the tablet's own one for each frame. */
                if (line.contains("Loaded font face") || line.contains("setFrameScheduleFrameStep")
                    || line.contains("/ViewRootImpl") || line.contains(": game: "))
                    continue;
                line = line.length() > 300 ? line.substring(0, 300) : line;
                if (first.size() < LOG_LINES) {
                    first.add(line);
                    continue;
                }
                last.add(line);
                if (last.size() > LOG_LINES) {
                    last.remove();
                    left++;
                }
            }
        }
        if (left > 0)
            first.add("... " + left + " lines left out");
        first.addAll(last);
        return String.join("\n", first);
    }

    /** The last session's own log, without what the game itself says: the start has the graphics and the settings,
     *  the end how the game kept up. Android's log is too short to still hold the start after some minutes. */
    private static String gameLog(Context context) throws Exception {
        ArrayList<String> first = new ArrayList<>();
        ArrayDeque<String> last = new ArrayDeque<>();
        File file = new File(context.getExternalFilesDir(null), "data/logs/zohar.log");
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.contains("] game: ") || line.contains("Loaded font face"))
                    continue;
                if (first.size() < 80) {
                    first.add(line);
                    continue;
                }
                last.add(line);
                if (last.size() > 100)
                    last.remove();
            }
        }
        first.addAll(last);
        return String.join("\n", first);
    }

    private static void save(Context context, String text) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, FILE);
        values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
        Uri uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
            out.write(text.getBytes("UTF-8"));
        }
    }

    static void show(Activity activity, String title, String text) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed())
                return;
            new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setMessage("A report was saved to the Download folder (" + FILE + "). Nothing was sent.\n\n" + text)
                .setPositiveButton("Copy", (dialog, which) -> {
                    ClipboardManager board = (ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    board.setPrimaryClip(ClipData.newPlainText(FILE, text));
                    Toast.makeText(activity, "Copied", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Share", (dialog, which) -> activity.startActivity(Intent.createChooser(
                    new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)))
                .setNegativeButton("Close", null)
                .show();
        });
    }
}
