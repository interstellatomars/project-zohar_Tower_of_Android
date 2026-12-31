package org.projectzohar.android;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.system.Os;
import android.util.Log;
import android.view.Display;
import android.view.SurfaceHolder;
import android.view.WindowManager;
import android.widget.Toast;

import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLSurface;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** What the launcher's activity and a game's have in common. The native side is base/infra/platform/zp_android.cpp. */
public abstract class ZoharActivity extends SDLActivity {
    static final String TAG = "zohar";
    static final String EXTRA_ARGS = "org.projectzohar.args";
    static final String EXTRA_STATUS = "org.projectzohar.status";

    private static final int REQUEST_PICK = 0x5A01;
    private static final int REQUEST_FILES = 0x5A02;

    /* The kinds of zp_android_pick. */
    private static final int PICK_FILE = 0, PICK_FOLDER = 1, PICK_SAVE = 2;

    private long pickToken;
    private int pickKind;
    private volatile boolean inFront;
    private String pickName;

    static native void nativePicked(long token, String path);
    static native void nativeSurfaceGone(boolean gone);
    /** How many pictures reached the window. */
    static native int nativeFrames();
    /** Where the program's main thread is, as a text. */
    static native String nativeState();

    /** How long the first picture may take before a report is made. */
    abstract int firstPictureSeconds();

    @Override
    protected void onCreate(Bundle state) {
        try {
            File program = new File(getFilesDir(), "program");
            unpackProgram(program);
            File data = getExternalFilesDir(null);
            if (data == null)
                data = new File(getFilesDir(), "user");
            Os.setenv("ZOHAR_PROGRAM_DIR", program.getPath(), true);
            Os.setenv("ZOHAR_DATA_DIR", data.getPath(), true);
            Os.setenv("HOME", getFilesDir().getPath(), true);
            Os.setenv("TMPDIR", getCacheDir().getPath(), true);
            String status = getIntent().getStringExtra(EXTRA_STATUS);
            Os.setenv("ZOHAR_STATUS_FILE", status == null ? "" : status, true);
        } catch (Exception e) {
            Log.e(TAG, "the program's files could not be prepared", e);
            Toast.makeText(this, "Project Zohar: " + e, Toast.LENGTH_LONG).show();
        }
        super.onCreate(state);
        useFastestDisplayMode();
        if (!mBrokenLibraries)
            watchFirstPicture();
    }

    /** Makes a report when no picture comes, instead of a black screen that says nothing. */
    private void watchFirstPicture() {
        Thread thread = new Thread(() -> {
            for (int second = 0; second < firstPictureSeconds(); ) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                if (nativeFrames() > 0 || isFinishing() || isDestroyed())
                    return;
                if (inFront)
                    second++;
            }
            Report.show(this, "No picture yet", Report.make(this, "no picture after " + firstPictureSeconds() + " s"));
        }, "zohar-watch");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inFront = true;
    }

    /** After the program's end the process goes at once. onDestroy can come many seconds later, and a session
     *  started until then would get this process, with the memory of the last one, and end with it. */
    @Override
    protected void onPause() {
        inFront = false;
        super.onPause();
        if (isFinishing() && mSDLThread == null)
            new Handler(Looper.getMainLooper()).postDelayed(
                () -> android.os.Process.killProcess(android.os.Process.myPid()), 200);
    }

    @Override
    protected void onDestroy() {
        boolean ends = !isChangingConfigurations();
        super.onDestroy();
        /* The program's memory is as it was left: the next start needs a new process. */
        if (ends)
            android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    protected String[] getLibraries() {
        return new String[] {"SDL3", "zohar"};
    }

    @Override
    protected String[] getArguments() {
        String[] args = getIntent().getStringArrayExtra(EXTRA_ARGS);
        return args == null ? new String[0] : args;
    }

    /** The renderer lets go of the surface before the system takes it, see zp_android_surface_lock. */
    @Override
    protected SDLSurface createSDLSurface(Context context) {
        return new SDLSurface(context) {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                super.surfaceCreated(holder);
                nativeSurfaceGone(false);
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                nativeSurfaceGone(true);
                super.surfaceDestroyed(holder);
            }
        };
    }

    /** Called by the program when the platform library runs, from the program's thread. */
    public void onProgramStarted() {
    }

    /** Called by the program: starts a session, or a launcher, in an activity of its own. */
    public boolean startProgram(String[] args, String status, boolean session) {
        final Intent intent = new Intent(this, session ? GameActivity.class : LauncherActivity.class);
        intent.putExtra(EXTRA_ARGS, args);
        intent.putExtra(EXTRA_STATUS, status);
        runOnUiThread(() -> startActivity(intent));
        return true;
    }

    private void useFastestDisplayMode() {
        Display display = getDisplay();
        if (display == null)
            return;
        Display.Mode now = display.getMode(), best = now;
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() == now.getPhysicalWidth() && mode.getPhysicalHeight() == now.getPhysicalHeight()
                && mode.getRefreshRate() > best.getRefreshRate())
                best = mode;
        }
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(params);
    }

    /* ---- The files beside the program ---- */

    private void unpackProgram(File folder) throws Exception {
        String installed = String.valueOf(getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime);
        File marker = new File(getFilesDir(), "program.version");
        if (folder.isDirectory() && installed.equals(readText(marker)))
            return;
        marker.delete();
        deleteTree(folder);
        String root = folder.getCanonicalPath() + File.separator;
        try (ZipInputStream zip = new ZipInputStream(getAssets().open("program.zip"))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                File file = new File(folder, entry.getName());
                if (!(file.getCanonicalPath() + File.separator).startsWith(root))
                    throw new IOException("bad name in program.zip: " + entry.getName());
                if (entry.isDirectory()) {
                    file.mkdirs();
                    continue;
                }
                file.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(file)) {
                    copy(zip, out);
                }
            }
        }
        try (OutputStream out = new FileOutputStream(marker)) {
            out.write(installed.getBytes("UTF-8"));
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] block = new byte[1 << 16];
        for (int n; (n = in.read(block)) > 0; )
            out.write(block, 0, n);
    }

    private static String readText(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] text = new byte[64];
            int n = in.read(text);
            return n > 0 ? new String(text, 0, n, "UTF-8") : "";
        } catch (IOException e) {
            return "";
        }
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null)
            for (File child : children)
                deleteTree(child);
        file.delete();
    }

    /* ---- Choosers ---- */

    /** Called by the program. The answer goes to nativePicked, once. */
    public void pick(final int kind, final String name, final long token) {
        runOnUiThread(() -> {
            answer(null); /* a chooser that was open and is forgotten */
            pickToken = token;
            pickKind = kind;
            pickName = name;
            if (Environment.isExternalStorageManager())
                showChooser();
            else
                askForFiles();
        });
    }

    private void askForFiles() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Access to files")
            .setMessage("To read a disc image, a mod or a save from the tablet's storage, Project Zohar needs the "
                        + "permission \"All files access\". Turn it on in the next screen and come back.")
            .setPositiveButton("Continue", (dialog, which) -> {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                           Uri.parse("package:" + getPackageName()));
                try {
                    startActivityForResult(intent, REQUEST_FILES);
                } catch (ActivityNotFoundException e) {
                    try {
                        startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                                               REQUEST_FILES);
                    } catch (ActivityNotFoundException none) {
                        answer(null);
                    }
                }
            })
            .setNegativeButton(android.R.string.cancel, (dialog, which) -> answer(null))
            .setOnCancelListener(dialog -> answer(null))
            .show();
    }

    private void showChooser() {
        Intent intent;
        if (pickKind == PICK_FOLDER) {
            intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        } else {
            intent = new Intent(pickKind == PICK_SAVE ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(pickKind == PICK_SAVE ? "application/octet-stream" : "*/*");
            if (pickKind == PICK_SAVE && pickName != null && !pickName.isEmpty())
                intent.putExtra(Intent.EXTRA_TITLE, new File(pickName).getName());
        }
        intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        try {
            startActivityForResult(intent, REQUEST_PICK);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "This tablet has no file chooser", Toast.LENGTH_LONG).show();
            answer(null);
        }
    }

    private void answer(String path) {
        long token = pickToken;
        pickToken = 0;
        if (token != 0)
            nativePicked(token, path);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == REQUEST_FILES) {
            if (Environment.isExternalStorageManager())
                showChooser();
            else
                answer(null);
            return;
        }
        if (request != REQUEST_PICK) {
            super.onActivityResult(request, result, data);
            return;
        }
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        String path = uri == null ? null : pathOf(uri);
        if (uri != null && path == null)
            Toast.makeText(this, "Choose from the tablet's own storage or a memory card, not from an app or a cloud",
                           Toast.LENGTH_LONG).show();
        answer(path);
    }

    /** The path of a document or folder that the system's chooser gave, or null when it is not a file of the storage. */
    private String pathOf(Uri uri) {
        String path = null;
        try {
            String id = pickKind == PICK_FOLDER ? DocumentsContract.getTreeDocumentId(uri)
                                                : DocumentsContract.getDocumentId(uri);
            int colon = id.indexOf(':');
            String volume = colon < 0 ? "" : id.substring(0, colon), rest = id.substring(colon + 1);
            if (id.startsWith("raw:")) {
                path = rest;
            } else if ("com.android.externalstorage.documents".equals(uri.getAuthority()) && colon >= 0) {
                File root;
                if (volume.equals("primary"))
                    root = Environment.getExternalStorageDirectory();
                else if (volume.equals("home"))
                    root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
                else
                    root = new File("/storage", volume);
                path = rest.isEmpty() ? root.getPath() : new File(root, rest).getPath();
            } else if ("com.android.providers.downloads.documents".equals(uri.getAuthority()) && id.equals("downloads")) {
                path = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).getPath();
            }
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "not a document: " + uri);
        }
        if (path == null && pickKind != PICK_FOLDER)
            path = pathOfOpenFile(uri);
        if (path == null || !new File(path).exists()) {
            Log.w(TAG, "no file for " + uri + " (" + path + ")");
            return null;
        }
        return path;
    }

    /** Other providers (Downloads, the media lists) name a document by a number: the open file knows its path. */
    private String pathOfOpenFile(Uri uri) {
        try (ParcelFileDescriptor file = getContentResolver().openFileDescriptor(uri, "r")) {
            String path = file == null ? null : Os.readlink("/proc/self/fd/" + file.getFd());
            if (path != null && path.startsWith("/mnt/user/"))
                path = "/storage/" + path.substring(path.indexOf('/', "/mnt/user/".length()) + 1);
            return path != null && path.startsWith("/storage/") ? path : null;
        } catch (Exception e) {
            Log.w(TAG, "the document cannot be opened: " + uri, e);
            return null;
        }
    }
}
