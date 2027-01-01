// SPDX-License-Identifier: GPL-2.0-or-later
package org.blender.blender;

import android.app.NativeActivity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.system.ErrnoException;
import android.system.Os;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.ViewModelStore;
import androidx.lifecycle.ViewModelStoreOwner;
import androidx.lifecycle.ViewTreeLifecycleOwner;
import androidx.lifecycle.ViewTreeViewModelStoreOwner;
import androidx.savedstate.SavedStateRegistry;
import androidx.savedstate.SavedStateRegistryController;
import androidx.savedstate.SavedStateRegistryOwner;
import androidx.savedstate.ViewTreeSavedStateRegistryOwner;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Thin JNI bridge hosting Blender 5.3.1's {@code libblender.so} alongside a
 * touch-pass-through overlay container for Jetpack Compose tablet studio UI.
 *
 * <p>The package and class name ({@code org.blender.blender.BlenderActivity})
 * MUST remain exact because {@code libblender.so} exports the three JNI symbols:
 * {@code nativeOnCommitText}, {@code nativeOnKey}, and {@code nativeOpenMainFile},
 * and calls back {@code showKeyboard()}, {@code hideKeyboard()}, and
 * {@code openUrl(String)}.</p>
 */
public class BlenderActivity extends NativeActivity
        implements LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private static final String TAG = "AnimationProBlender";
    private static final String BLENDER_VERSION = "5.3";
    private static final String RUNTIME_ZIP_ASSET = "blender_runtime.zip";
    private static final String RUNTIME_REV_ASSET = "blender_runtime.rev";
    private static final String PYTHON_BIN_SO = "libpython3_13_bin.so";
    private static final int IO_BUFFER_SIZE = 64 * 1024;

    /** Callback notified when the overlay container is ready to host UI overlays. */
    public interface OverlayHostCallback {
        void onOverlayReady(@NonNull BlenderActivity activity, @NonNull ViewGroup overlayContainer);
    }

    /** Progress callback reported while unpacking {@code blender_runtime.zip}. */
    public interface ProgressCallback {
        void onProgress(int extractedFiles, long extractedBytes);
    }

    // ------------------------------------------------------------------------
    // Exact 3 native methods exported by libblender.so
    // ------------------------------------------------------------------------
    private static native void nativeOnCommitText(String text);

    private static native void nativeOnKey(
            int keyCode, int action, int unicodeChar, int metaState, boolean isRepeat);

    private static native void nativeOpenMainFile(String path);

    // ------------------------------------------------------------------------
    // Lifecycle / ViewModel / SavedState owners (kept for compatibility)
    // ------------------------------------------------------------------------
    private final LifecycleRegistry mLifecycleRegistry = new LifecycleRegistry(this);
    private final ViewModelStore mViewModelStore = new ViewModelStore();
    private final SavedStateRegistryController mSavedStateRegistryController =
            SavedStateRegistryController.create(this);

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mIoExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "blender-runtime-installer");
        t.setDaemon(true);
        return t;
    });

    private FrameLayout mOverlayContainer;
    private InputView mInputView;
    @Nullable
    private com.animationpro.McpOverlayController mMcpOverlay;
    @Nullable
    private OverlayHostCallback mOverlayHostCallback;
    @Nullable
    private String mPendingOpenFile;
    private volatile boolean mNativeLoaded;
    private volatile boolean mRuntimeReady;

    // ------------------------------------------------------------------------
    // Owner interface implementations
    // ------------------------------------------------------------------------
    @NonNull
    @Override
    public Lifecycle getLifecycle() {
        return mLifecycleRegistry;
    }

    @NonNull
    @Override
    public ViewModelStore getViewModelStore() {
        return mViewModelStore;
    }

    @NonNull
    @Override
    public SavedStateRegistry getSavedStateRegistry() {
        return mSavedStateRegistryController.getSavedStateRegistry();
    }

    // ------------------------------------------------------------------------
    // Activity lifecycle
    // ------------------------------------------------------------------------
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        mSavedStateRegistryController.performAttach();
        mSavedStateRegistryController.performRestore(savedInstanceState);

        // If launched directly (e.g., from a .blend VIEW intent) before runtime extraction,
        // delegate async unpacking to StartupActivity so we never block the main UI thread.
        if (!isRuntimeInstalled(this)) {
            super.onCreate(savedInstanceState);
            mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);
            Intent setup = new Intent(this, com.animationpro.StartupActivity.class);
            Intent src = getIntent();
            if (src != null) {
                if (src.getAction() != null) {
                    setup.setAction(src.getAction());
                }
                if (src.getData() != null) {
                    setup.setDataAndType(src.getData(), src.getType());
                    setup.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
            }
            startActivity(setup);
            finish();
            return;
        }

        // Guarantee animation_pro_mcp_config.json & python3.13 symlink exist BEFORE libblender.so
        // initializes PYTHONHOME and loads scripts/startup/animation_pro_mcp.
        com.animationpro.McpConfigStore.loadOrCreate(this);
        ensurePythonExecutableSymlink(new File(getFilesDir(), "blender/" + BLENDER_VERSION));
        mRuntimeReady = true;

        mPendingOpenFile = resolveBlendPathFromIntent(getIntent());
        configureEnvironment(mPendingOpenFile);
        onBeforeNativeStart();

        try {
            super.onCreate(savedInstanceState);
            mNativeLoaded = true;
        } catch (UnsatisfiedLinkError e) {
            // Allows development/UI tests when libblender.so is not yet staged.
            mNativeLoaded = false;
            Log.e(TAG, "libblender.so unavailable; running without native viewport", e);
        }
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        attachViewTreeOwners(getWindow().getDecorView());
        installHiddenInputView();
        installOverlayContainer();

        mMcpOverlay = new com.animationpro.McpOverlayController(this);
        mMcpOverlay.attach(mOverlayContainer);
        mMainHandler.post(this::onRuntimeReady);
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String path = resolveBlendPathFromIntent(intent);
        if (path != null && !path.isEmpty()) {
            openMainFile(path);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME);
        if (mMcpOverlay != null) {
            mMcpOverlay.ensureShown();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && mMcpOverlay != null) {
            mMcpOverlay.ensureShown();
        }
    }

    @Override
    protected void onPause() {
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE);
        super.onPause();
    }

    @Override
    protected void onStop() {
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP);
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        // Keep-alive is on: send the task to the background instead of finishing the
        // activity, because finishing it tears down libblender and with it the MCP server.
        if (com.animationpro.core.enginebridge.McpForegroundService.Companion.isRunning()) {
            moveTaskToBack(true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        mSavedStateRegistryController.performSave(outState);
    }

    @Override
    protected void onDestroy() {
        if (mMcpOverlay != null) {
            mMcpOverlay.destroy();
            mMcpOverlay = null;
        }
        mLifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY);
        mViewModelStore.clear();
        mIoExecutor.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------------
    // Hooks for subclasses / studio shell wiring
    // ------------------------------------------------------------------------
    protected void onBeforeNativeStart() {
        // Subclasses may write animation_pro_mcp_config.json or start McpForegroundService here.
    }

    protected void onRuntimeReady() {
        // Subclasses may trigger service notifications or deferred opens here.
        if (mPendingOpenFile != null && mNativeLoaded) {
            String path = mPendingOpenFile;
            mPendingOpenFile = null;
            safeNativeOpenMainFile(path);
        }
    }

    protected void onOverlayAttached(@NonNull View overlayView) {
        // Optional hook for subclasses.
    }

    public boolean isNativeLoaded() {
        return mNativeLoaded;
    }

    public boolean isRuntimeReady() {
        return mRuntimeReady;
    }

    // ------------------------------------------------------------------------
    // Overlay container API (Compose attaches cleanly with touch pass-through)
    // ------------------------------------------------------------------------
    public void setOverlayHostCallback(@Nullable OverlayHostCallback callback) {
        mOverlayHostCallback = callback;
        if (callback != null && mOverlayContainer != null) {
            callback.onOverlayReady(this, mOverlayContainer);
        }
    }

    @Nullable
    public ViewGroup getOverlayContainer() {
        return mOverlayContainer;
    }

    /**
     * Replaces the overlay content displayed on top of Blender's Vulkan surface.
     * Unclaimed touch events inside the overlay fall through to NativeActivity.
     */
    public void setOverlayView(@Nullable View view) {
        Runnable apply = () -> {
            if (mOverlayContainer == null) {
                return;
            }
            mOverlayContainer.removeAllViews();
            if (view != null) {
                attachViewTreeOwners(view);
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
                mOverlayContainer.addView(view, params);
                onOverlayAttached(view);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run();
        } else {
            mMainHandler.post(apply);
        }
    }

    public void openMainFile(@NonNull String path) {
        if (mNativeLoaded) {
            safeNativeOpenMainFile(path);
        } else {
            mPendingOpenFile = path;
        }
    }

    private void attachViewTreeOwners(@NonNull View view) {
        ViewTreeLifecycleOwner.set(view, this);
        ViewTreeViewModelStoreOwner.set(view, this);
        ViewTreeSavedStateRegistryOwner.set(view, this);
    }

    private void installOverlayContainer() {
        mOverlayContainer = new FrameLayout(this);
        mOverlayContainer.setClickable(false);
        mOverlayContainer.setFocusable(false);
        attachViewTreeOwners(mOverlayContainer);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        addContentView(mOverlayContainer, params);

        if (mOverlayHostCallback != null) {
            mOverlayHostCallback.onOverlayReady(this, mOverlayContainer);
        }
    }

    private void installHiddenInputView() {
        mInputView = new InputView(this);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.START);
        addContentView(mInputView, params);
    }

    // ------------------------------------------------------------------------
    // Exact 3 JNI callbacks invoked by GHOST_SystemAndroid.cc
    // ------------------------------------------------------------------------
    public void showKeyboard() {
        mMainHandler.post(() -> {
            if (mInputView == null) {
                return;
            }
            mInputView.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(mInputView, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    public void hideKeyboard() {
        mMainHandler.post(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && mInputView != null) {
                imm.hideSoftInputFromWindow(mInputView.getWindowToken(), 0);
            }
        });
    }

    public boolean openUrl(@Nullable String url) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        try {
            Uri uri = Uri.parse(url.trim());
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            Log.w(TAG, "Unable to open URL: " + url, e);
            return false;
        }
    }

    // ------------------------------------------------------------------------
    // Hardware key forwarding
    // ------------------------------------------------------------------------
    @Override
    public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (isSystemPassThroughKey(keyCode)) {
            return super.dispatchKeyEvent(event);
        }
        if (mNativeLoaded) {
            int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP) {
                safeNativeOnKey(
                        keyCode,
                        action,
                        event.getUnicodeChar(),
                        event.getMetaState(),
                        event.getRepeatCount() > 0);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private static boolean isSystemPassThroughKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_BACK
                || keyCode == KeyEvent.KEYCODE_HOME
                || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
                || keyCode == KeyEvent.KEYCODE_POWER
                || keyCode == KeyEvent.KEYCODE_CAMERA;
    }

    // ------------------------------------------------------------------------
    // Environment setup required before libblender.so starts
    // ------------------------------------------------------------------------
    private void configureEnvironment(@Nullable String openFilePath) {
        File pythonHome = new File(getFilesDir(), "blender/" + BLENDER_VERSION + "/python");
        File mcpConfig = com.animationpro.McpConfigStore.getConfigFile(this);
        String nativeLibDir = getApplicationInfo().nativeLibraryDir;

        safeSetEnv("PYTHONHOME", pythonHome.getAbsolutePath());
        safeSetEnv("LD_LIBRARY_PATH", nativeLibDir);
        safeSetEnv("ANIMATION_PRO_MCP_CONFIG", mcpConfig.getAbsolutePath());
        safeSetEnv("BLENDER_ANDROID_DEVICE", formatDeviceName());
        safeSetEnv("BLENDER_ANDROID_SOC", formatSocName());

        if (openFilePath != null && !openFilePath.isEmpty()) {
            safeSetEnv("BLENDER_ANDROID_OPEN_FILE", openFilePath);
        }
    }

    private static void safeSetEnv(@NonNull String name, @NonNull String value) {
        try {
            Os.setenv(name, value, true);
        } catch (ErrnoException e) {
            Log.w(TAG, "Failed to set env var " + name, e);
        }
    }

    private static String formatDeviceName() {
        String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";
        if (!manufacturer.isEmpty()) {
            manufacturer = manufacturer.substring(0, 1).toUpperCase(Locale.ROOT)
                    + manufacturer.substring(1);
        }
        if (model.toLowerCase(Locale.ROOT).startsWith(manufacturer.toLowerCase(Locale.ROOT))) {
            return model;
        }
        return (manufacturer + " " + model).trim();
    }

    private static String formatSocName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            String vendor = Build.SOC_MANUFACTURER != null ? Build.SOC_MANUFACTURER.trim() : "";
            String soc = Build.SOC_MODEL != null ? Build.SOC_MODEL.trim() : "";
            return (vendor + " " + soc).trim();
        }
        return Build.HARDWARE != null ? Build.HARDWARE : "";
    }

    // ------------------------------------------------------------------------
    // Blender runtime extraction & Python executable symlink
    // ------------------------------------------------------------------------
    public static boolean isRuntimeInstalled(@NonNull Context context) {
        String rev = readRuntimeRevision(context);
        File blenderRoot = new File(context.getFilesDir(), "blender");
        File marker = new File(blenderRoot, ".installed-" + BLENDER_VERSION + "-" + rev);
        return marker.isFile();
    }

    public static void installRuntimeSync(
            @NonNull Context context,
            @Nullable ProgressCallback progressCallback) throws IOException {
        String rev = readRuntimeRevision(context);
        File blenderRoot = new File(context.getFilesDir(), "blender");
        File targetDir = new File(blenderRoot, BLENDER_VERSION);
        File marker = new File(blenderRoot, ".installed-" + BLENDER_VERSION + "-" + rev);

        if (marker.isFile()) {
            ensurePythonExecutableSymlink(context, targetDir);
            return;
        }

        if (!blenderRoot.exists() && !blenderRoot.mkdirs()) {
            throw new IOException("Failed to create " + blenderRoot);
        }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("Failed to create " + targetDir);
        }

        try (InputStream raw = context.getAssets().open(RUNTIME_ZIP_ASSET);
             ZipInputStream zis = new ZipInputStream(new BufferedInputStream(raw, IO_BUFFER_SIZE))) {
            extractZipSafely(zis, targetDir, progressCallback);
        }

        ensurePythonExecutableSymlink(context, targetDir);

        File[] existing = blenderRoot.listFiles();
        if (existing != null) {
            String prefix = ".installed-" + BLENDER_VERSION + "-";
            for (File f : existing) {
                if (f.getName().startsWith(prefix) && !f.equals(marker)) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        try (FileWriter fw = new FileWriter(marker, StandardCharsets.UTF_8)) {
            fw.write(rev + "\n");
        }
    }

    protected void ensureBlenderRuntimeInstalled() throws IOException {
        installRuntimeSync(this, null);
    }

    private static String readRuntimeRevision(@NonNull Context context) {
        try (InputStream is = context.getAssets().open(RUNTIME_REV_ASSET);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line = br.readLine();
            if (line != null && !line.trim().isEmpty()) {
                return line.trim();
            }
        } catch (IOException ignored) {
            // Fall through to default marker revision.
        }
        return "unknown";
    }

    private static void extractZipSafely(
            @NonNull ZipInputStream zis,
            @NonNull File targetDir,
            @Nullable ProgressCallback progressCallback) throws IOException {
        String canonicalBase = targetDir.getCanonicalPath() + File.separator;
        byte[] buffer = new byte[IO_BUFFER_SIZE];
        int files = 0;
        long totalBytes = 0L;
        long lastReportMs = 0L;
        ZipEntry entry;
        while ((entry = zis.getNextEntry()) != null) {
            File outFile = new File(targetDir, entry.getName());
            String canonicalOut = outFile.getCanonicalPath();
            if (!canonicalOut.startsWith(canonicalBase) && !canonicalOut.equals(targetDir.getCanonicalPath())) {
                throw new IOException("Blocked zip path traversal entry: " + entry.getName());
            }
            if (entry.isDirectory()) {
                if (!outFile.isDirectory() && !outFile.mkdirs()) {
                    throw new IOException("Failed to create directory: " + outFile);
                }
            } else {
                File parent = outFile.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Failed to create parent directory: " + parent);
                }
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    int n;
                    while ((n = zis.read(buffer)) > 0) {
                        fos.write(buffer, 0, n);
                        totalBytes += n;
                    }
                }
                files++;
                if (progressCallback != null) {
                    long now = System.currentTimeMillis();
                    if (now - lastReportMs >= 200L) {
                        lastReportMs = now;
                        progressCallback.onProgress(files, totalBytes);
                    }
                }
            }
            zis.closeEntry();
        }
        if (progressCallback != null) {
            progressCallback.onProgress(files, totalBytes);
        }
    }

    private void ensurePythonExecutableSymlink(@NonNull File targetDir) {
        ensurePythonExecutableSymlink(this, targetDir);
    }

    private static void ensurePythonExecutableSymlink(@NonNull Context context, @NonNull File targetDir) {
        File pythonDir = new File(targetDir, "python");
        File binDir = new File(pythonDir, "bin");
        if (!binDir.isDirectory() && !binDir.mkdirs()) {
            Log.w(TAG, "Unable to create python bin dir: " + binDir);
            return;
        }
        File pythonExe = new File(binDir, "python3.13");
        File sourceBin = new File(context.getApplicationInfo().nativeLibraryDir, PYTHON_BIN_SO);
        if (sourceBin.exists()) {
            try {
                if (pythonExe.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    pythonExe.delete();
                }
                Os.symlink(sourceBin.getAbsolutePath(), pythonExe.getAbsolutePath());
            } catch (ErrnoException e) {
                Log.w(TAG, "Failed to symlink python3.13 binary", e);
            }
        }
        File pyvenvCfg = new File(pythonDir, "pyvenv.cfg");
        try (FileWriter fw = new FileWriter(pyvenvCfg, StandardCharsets.UTF_8)) {
            fw.write("home = " + binDir.getAbsolutePath() + "\n");
            fw.write("include-system-site-packages = false\n");
            fw.write("version = 3.13.0\n");
        } catch (IOException e) {
            Log.w(TAG, "Failed to write pyvenv.cfg", e);
        }
    }

    // ------------------------------------------------------------------------
    // .blend Intent resolution
    // ------------------------------------------------------------------------
    @Nullable
    private String resolveBlendPathFromIntent(@Nullable Intent intent) {
        if (intent == null) {
            return null;
        }
        Uri data = intent.getData();
        if (data == null) {
            return null;
        }
        String scheme = data.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            return data.getPath();
        }
        if ("content".equalsIgnoreCase(scheme)) {
            return copyContentUriToCache(data);
        }
        return null;
    }

    @Nullable
    private String copyContentUriToCache(@NonNull Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || name.trim().isEmpty()) {
            name = "opened_scene.blend";
        } else {
            int slash = name.lastIndexOf('/');
            if (slash >= 0) {
                name = name.substring(slash + 1);
            }
            if (!name.toLowerCase(Locale.ROOT).endsWith(".blend")) {
                name = name + ".blend";
            }
        }
        File outFile = new File(getCacheDir(), name);
        try (InputStream is = getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(outFile)) {
            if (is == null) {
                return null;
            }
            byte[] buf = new byte[IO_BUFFER_SIZE];
            int n;
            while ((n = is.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            return outFile.getAbsolutePath();
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "Failed to copy .blend URI to cache: " + uri, e);
            return null;
        }
    }

    private void safeNativeOnCommitText(@NonNull String text) {
        if (!mNativeLoaded) {
            return;
        }
        try {
            nativeOnCommitText(text);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "nativeOnCommitText unavailable", e);
        }
    }

    private void safeNativeOnKey(
            int keyCode, int action, int unicodeChar, int metaState, boolean isRepeat) {
        if (!mNativeLoaded) {
            return;
        }
        try {
            nativeOnKey(keyCode, action, unicodeChar, metaState, isRepeat);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "nativeOnKey unavailable", e);
        }
    }

    private void safeNativeOpenMainFile(@NonNull String path) {
        if (!mNativeLoaded) {
            return;
        }
        try {
            nativeOpenMainFile(path);
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "nativeOpenMainFile unavailable", e);
        }
    }

    // ------------------------------------------------------------------------
    // Invisible 1x1 IME bridge view
    // ------------------------------------------------------------------------
    private final class InputView extends View {
        InputView(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        @Override
        public boolean onCheckIsTextEditor() {
            return true;
        }

        @Override
        public InputConnection onCreateInputConnection(@NonNull EditorInfo outAttrs) {
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_DONE;
            return new BaseInputConnection(this, false) {
                @Override
                public boolean commitText(CharSequence text, int newCursorPosition) {
                    if (text != null && text.length() > 0) {
                        safeNativeOnCommitText(text.toString());
                    }
                    return true;
                }

                @Override
                public boolean setComposingText(CharSequence text, int newCursorPosition) {
                    if (text != null && text.length() > 0) {
                        safeNativeOnCommitText(text.toString());
                    }
                    return true;
                }

                @Override
                public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                    for (int i = 0; i < beforeLength; i++) {
                        safeNativeOnKey(KeyEvent.KEYCODE_DEL, KeyEvent.ACTION_DOWN, 0, 0, false);
                        safeNativeOnKey(KeyEvent.KEYCODE_DEL, KeyEvent.ACTION_UP, 0, 0, false);
                    }
                    return true;
                }

                @Override
                public boolean sendKeyEvent(KeyEvent event) {
                    if (event != null) {
                        safeNativeOnKey(
                                event.getKeyCode(),
                                event.getAction(),
                                event.getUnicodeChar(),
                                event.getMetaState(),
                                event.getRepeatCount() > 0);
                        return true;
                    }
                    return false;
                }
            };
        }
    }
}
