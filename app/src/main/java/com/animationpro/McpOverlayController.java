// SPDX-License-Identifier: GPL-2.0-or-later
package com.animationpro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.animationpro.core.enginebridge.McpForegroundService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating draggable MCP pill rendered in its own {@code TYPE_APPLICATION_PANEL} window
 * via {@link WindowManager}.
 *
 * <p>Why not {@code addContentView()}? {@code NativeActivity} calls {@code takeSurface()}
 * and hands its Vulkan {@code ANativeWindow} directly to {@code libblender.so}, which on
 * many Android devices composites above/replaces the Activity's Java view hierarchy.
 * A {@code TYPE_APPLICATION_PANEL} window gets its own SurfaceFlinger layer guaranteed
 * above Blender's Vulkan surface while requiring ZERO overlay permissions.</p>
 */
public final class McpOverlayController {

    private static final String TAG = "AnimationProMcp";

    private final Activity mActivity;
    private final WindowManager mWindowManager;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcp-overlay-probe");
        t.setDaemon(true);
        return t;
    });

    @Nullable
    private LinearLayout mPillView;
    @Nullable
    private WindowManager.LayoutParams mWindowParams;
    private TextView mPillLabel;
    private View mPillDot;
    private boolean mAttachedToWindow = false;
    private volatile boolean mLastHealthOk = false;
    private volatile boolean mDestroyed = false;

    private final Runnable mPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (mDestroyed) {
                return;
            }
            ensureShown();
            refreshPillHealthAsync();
            mMainHandler.postDelayed(this, 5000L);
        }
    };

    public McpOverlayController(@NonNull Activity activity) {
        mActivity = activity;
        mWindowManager = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
    }

    /** Create the floating pill view and schedule attaching it above Blender's Vulkan surface. */
    public void attach(@SuppressWarnings("unused") @Nullable View unusedContainer) {
        if (mPillView == null) {
            mPillView = buildPillView();
            mWindowParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            mWindowParams.gravity = Gravity.TOP | Gravity.END;
            mWindowParams.x = dp(16);
            mWindowParams.y = dp(64);
            mWindowParams.setTitle("AnimationProMcpPill");
        }

        updatePillText(McpConfigStore.loadOrCreate(mActivity), false);
        View decor = mActivity.getWindow().getDecorView();
        decor.post(this::ensureShown);
        mMainHandler.postDelayed(this::ensureShown, 800L);
        mMainHandler.postDelayed(mPollRunnable, 2000L);
    }

    /** Ensure the TYPE_APPLICATION_PANEL pill window is attached once the Activity token exists. */
    public void ensureShown() {
        if (mDestroyed || mAttachedToWindow || mPillView == null || mWindowParams == null || mWindowManager == null) {
            return;
        }
        if (mActivity.isFinishing() || mActivity.isDestroyed()) {
            return;
        }
        View decor = mActivity.getWindow().getDecorView();
        IBinder token = decor.getWindowToken();
        if (token == null) {
            mMainHandler.postDelayed(this::ensureShown, 300L);
            return;
        }
        try {
            mWindowParams.token = token;
            mWindowManager.addView(mPillView, mWindowParams);
            mAttachedToWindow = true;
            Log.i(TAG, "Floating MCP pill attached above Vulkan surface");
        } catch (Exception e) {
            Log.w(TAG, "Retrying MCP pill window attach: " + e.getMessage());
        }
    }

    public void destroy() {
        mDestroyed = true;
        mMainHandler.removeCallbacksAndMessages(null);
        if (mAttachedToWindow && mPillView != null && mWindowManager != null) {
            try {
                mWindowManager.removeViewImmediate(mPillView);
            } catch (Exception ignored) {
                // Already detached during Activity teardown.
            }
            mAttachedToWindow = false;
        }
        mExecutor.shutdownNow();
    }

    private LinearLayout buildPillView() {
        LinearLayout pill = new LinearLayout(mActivity);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setClickable(true);
        pill.setFocusable(false);

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#F00F172A"));
        pillBg.setCornerRadius(dp(999));
        pillBg.setStroke(dp(2), Color.parseColor("#3B82F6"));
        pill.setBackground(pillBg);
        pill.setPadding(dp(14), dp(10), dp(16), dp(10));

        mPillDot = new View(mActivity);
        setDotColor(Color.parseColor("#EF4444"));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dotLp.rightMargin = dp(8);
        pill.addView(mPillDot, dotLp);

        mPillLabel = new TextView(mActivity);
        mPillLabel.setText("MCP");
        mPillLabel.setTextColor(Color.WHITE);
        mPillLabel.setTypeface(Typeface.DEFAULT_BOLD);
        mPillLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pill.addView(mPillLabel);

        // Drag to reposition anywhere; tap to open MCP Server dialog.
        pill.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startX;
            private int startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (mWindowParams == null || mWindowManager == null) {
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = mWindowParams.x;
                        startY = mWindowParams.y;
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                            dragged = true;
                        }
                        if (dragged && mAttachedToWindow) {
                            // Gravity is TOP | END, so dragging left increases x.
                            mWindowParams.x = Math.max(0, startX - Math.round(dx));
                            mWindowParams.y = Math.max(0, startY + Math.round(dy));
                            try {
                                mWindowManager.updateViewLayout(mPillView, mWindowParams);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!dragged) {
                            showControlDialog();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        return pill;
    }

    private void refreshPillHealthAsync() {
        final McpConfigStore.Config cfg = McpConfigStore.loadOrCreate(mActivity);
        mExecutor.submit(() -> {
            final McpConfigStore.HealthResult res = McpConfigStore.probeHealth(cfg.port);
            mLastHealthOk = res.ok;
            mMainHandler.post(() -> {
                if (!mDestroyed) {
                    updatePillText(cfg, res.ok);
                }
            });
        });
    }

    private void updatePillText(@NonNull McpConfigStore.Config cfg, boolean online) {
        if (mPillLabel == null || mPillDot == null) {
            return;
        }
        String mode = cfg.lanEnabled ? "LAN " : "";
        mPillLabel.setText("MCP " + mode + ":" + cfg.port);
        if (online) {
            setDotColor(cfg.lanEnabled ? Color.parseColor("#F59E0B") : Color.parseColor("#22C55E"));
        } else {
            setDotColor(Color.parseColor("#EF4444"));
        }
    }

    private void setDotColor(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        mPillDot.setBackground(d);
    }

    private void showControlDialog() {
        final McpConfigStore.Config cfg = McpConfigStore.loadOrCreate(mActivity);
        final String lanIp = McpConfigStore.getDeviceLanIp();
        final boolean[] revealToken = {false};

        ScrollView scroll = new ScrollView(mActivity);
        LinearLayout root = new LinearLayout(mActivity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#1E1E22"));
        int pad = dp(18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(mActivity);
        title.setText("Animation Pro — MCP Server");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        root.addView(title);

        TextView statusView = new TextView(mActivity);
        statusView.setText("Checking http://127.0.0.1:" + cfg.port + "/health …");
        statusView.setTextColor(Color.parseColor("#A1A1AA"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(8);
        statusLp.bottomMargin = dp(12);
        root.addView(statusView, statusLp);

        Runnable probeIntoDialog = () -> {
            statusView.setText("Checking /health on port " + cfg.port + " …");
            statusView.setTextColor(Color.parseColor("#A1A1AA"));
            mExecutor.submit(() -> {
                McpConfigStore.HealthResult res = McpConfigStore.probeHealth(cfg.port);
                mLastHealthOk = res.ok;
                mMainHandler.post(() -> {
                    if (res.ok) {
                        statusView.setText("● " + res.summary + " (queue: " + res.queueDepth + ")");
                        statusView.setTextColor(Color.parseColor("#4ADE80"));
                    } else {
                        statusView.setText("● " + res.summary);
                        statusView.setTextColor(Color.parseColor("#F87171"));
                    }
                    updatePillText(cfg, res.ok);
                });
            });
        };
        probeIntoDialog.run();

        addLabel(root, "ENDPOINT URL");
        TextView urlView = makeMonoBox(cfg.endpointUrl(lanIp));
        root.addView(urlView);

        LinearLayout urlBtns = makeRow();
        urlBtns.addView(makeSmallButton("Copy URL", () -> copyToClipboard("MCP Endpoint", urlView.getText().toString())));
        urlBtns.addView(makeSmallButton("Copy curl test", () -> {
            String cmd = "curl -X POST " + cfg.endpointUrl(lanIp)
                    + " -H \"Authorization: Bearer " + cfg.bearerToken + "\""
                    + " -H \"Content-Type: application/json\""
                    + " -H \"MCP-Protocol-Version: 2026-07-28\""
                    + " -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"includeAllBpy\":true}}'";
            copyToClipboard("MCP curl test", cmd);
        }));
        urlBtns.addView(makeSmallButton("Check", probeIntoDialog));
        root.addView(urlBtns);

        addLabel(root, "BEARER TOKEN");
        TextView tokenView = makeMonoBox(maskToken(cfg.bearerToken));
        root.addView(tokenView);

        LinearLayout tokenBtns = makeRow();
        Button showBtn = makeSmallButton("Show", null);
        showBtn.setOnClickListener(v -> {
            revealToken[0] = !revealToken[0];
            tokenView.setText(revealToken[0] ? cfg.bearerToken : maskToken(cfg.bearerToken));
            showBtn.setText(revealToken[0] ? "Hide" : "Show");
        });
        tokenBtns.addView(showBtn);
        tokenBtns.addView(makeSmallButton("Copy Token", () -> copyToClipboard("MCP Bearer Token", cfg.bearerToken)));
        tokenBtns.addView(makeSmallButton("Rotate", () -> {
            cfg.bearerToken = McpConfigStore.generateToken();
            McpConfigStore.saveAtomic(mActivity, cfg);
            tokenView.setText(revealToken[0] ? cfg.bearerToken : maskToken(cfg.bearerToken));
            toast("Token rotated. Tap Save & Restart to apply.");
        }));
        root.addView(tokenBtns);

        Switch lanSwitch = new Switch(mActivity);
        lanSwitch.setText("LAN Mode (expose on Wi-Fi 0.0.0.0)");
        lanSwitch.setTextColor(Color.WHITE);
        lanSwitch.setChecked(cfg.lanEnabled);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.topMargin = dp(12);
        root.addView(lanSwitch, swLp);

        TextView lanHint = new TextView(mActivity);
        lanHint.setText(lanIp != null ? "Tablet IP: " + lanIp : "Connect to Wi-Fi to see LAN IP");
        lanHint.setTextColor(Color.parseColor("#FBBF24"));
        lanHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        root.addView(lanHint);

        lanSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            cfg.lanEnabled = isChecked;
            urlView.setText(cfg.endpointUrl(lanIp));
        });

        Switch pySwitch = new Switch(mActivity);
        pySwitch.setText("Allow python_exec tool (audited)");
        pySwitch.setTextColor(Color.WHITE);
        pySwitch.setChecked(!"disabled".equals(cfg.pythonExecMode));
        LinearLayout.LayoutParams pyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pyLp.topMargin = dp(8);
        root.addView(pySwitch, pyLp);

        addLabel(root, "PORT (1024–65535)");
        EditText portEdit = new EditText(mActivity);
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setText(String.valueOf(cfg.port));
        portEdit.setTextColor(Color.WHITE);
        portEdit.setBackgroundColor(Color.parseColor("#2B2B31"));
        portEdit.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(portEdit);

        LinearLayout svcRow = makeRow();
        svcRow.addView(makeSmallButton("Start Keep-Alive", () -> {
            try {
                McpForegroundService.Companion.start(mActivity, cfg.bindHost(), cfg.port, cfg.lanEnabled);
                toast("MCP foreground service started");
            } catch (Exception e) {
                toast("Service error: " + e.getMessage());
            }
        }));
        svcRow.addView(makeSmallButton("Stop Keep-Alive", () -> {
            try {
                McpForegroundService.Companion.stop(mActivity);
                toast("MCP foreground service stopped");
            } catch (Exception e) {
                toast("Service error: " + e.getMessage());
            }
        }));
        root.addView(svcRow);

        TextView note = new TextView(mActivity);
        note.setText("Tip: drag the MCP pill anywhere on screen. Changes to Port, LAN, Token, or python_exec require Save & Restart so Blender reloads config.");
        note.setTextColor(Color.parseColor("#8A8A93"));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(10);
        root.addView(note, noteLp);

        new AlertDialog.Builder(mActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setView(scroll)
                .setPositiveButton("Save & Restart", (d, w) -> {
                    applyConfigFromUi(cfg, portEdit, lanSwitch, pySwitch);
                    restartApp();
                })
                .setNeutralButton("Save", (d, w) -> {
                    applyConfigFromUi(cfg, portEdit, lanSwitch, pySwitch);
                    updatePillText(cfg, mLastHealthOk);
                    toast("Saved. Tap Save & Restart to reload Blender MCP.");
                })
                .setNegativeButton("Close", null)
                .create()
                .show();
    }

    private void applyConfigFromUi(
            @NonNull McpConfigStore.Config cfg,
            @NonNull EditText portEdit,
            @NonNull Switch lanSwitch,
            @NonNull Switch pySwitch) {
        try {
            int p = Integer.parseInt(portEdit.getText().toString().trim());
            if (p >= 1024 && p <= 65535) {
                cfg.port = p;
            }
        } catch (NumberFormatException ignored) {
        }
        cfg.lanEnabled = lanSwitch.isChecked();
        cfg.pythonExecMode = pySwitch.isChecked() ? "enabled_with_audit" : "disabled";
        McpConfigStore.saveAtomic(mActivity, cfg);
    }

    private void restartApp() {
        Intent intent = new Intent(mActivity, StartupActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        mActivity.startActivity(intent);
        mActivity.finish();
        Runtime.getRuntime().exit(0);
    }

    private void addLabel(@NonNull LinearLayout parent, @NonNull String text) {
        TextView tv = new TextView(mActivity);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#9CA3AF"));
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        lp.bottomMargin = dp(3);
        parent.addView(tv, lp);
    }

    private TextView makeMonoBox(@NonNull String text) {
        TextView tv = new TextView(mActivity);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setBackgroundColor(Color.parseColor("#141417"));
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        tv.setTextIsSelectable(true);
        return tv;
    }

    private LinearLayout makeRow() {
        LinearLayout row = new LinearLayout(mActivity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    private Button makeSmallButton(@NonNull String label, @Nullable Runnable onClick) {
        Button btn = new Button(mActivity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        btn.setLayoutParams(lp);
        if (onClick != null) {
            btn.setOnClickListener(v -> onClick.run());
        }
        return btn;
    }

    private String maskToken(@NonNull String token) {
        if (token.length() <= 6) {
            return "••••••";
        }
        return "••••••••••••" + token.substring(token.length() - 4);
    }

    private void copyToClipboard(@NonNull String label, @NonNull String text) {
        ClipboardManager cm = (ClipboardManager) mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            toast("Copied " + label);
        }
    }

    private void toast(@NonNull String msg) {
        Toast.makeText(mActivity, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, mActivity.getResources().getDisplayMetrics()));
    }
}
