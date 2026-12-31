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
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Map;

/** What the program was doing, as a text to send: a tablet without a computer has no other way to its log. */
final class Report {
    static final String FILE = "project-zohar-report.txt";
    private static final int LOG_LINES = 400;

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
        section(out, "log", Report::log);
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

    /** The last lines of the program's own log, of an earlier run that crashed too. */
    private static String log() throws Exception {
        Process process = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "3000").redirectErrorStream(true).start();
        ArrayDeque<String> lines = new ArrayDeque<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.contains("Loaded font face"))
                    continue;
                lines.add(line.length() > 300 ? line.substring(0, 300) : line);
                if (lines.size() > LOG_LINES)
                    lines.remove();
            }
        }
        return String.join("\n", lines);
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
