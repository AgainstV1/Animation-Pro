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
 * Floating draggable MCP pill in its own {@code TYPE_APPLICATION_PANEL} WindowManager window,
 * so SurfaceFlinger always draws it above {@code NativeActivity}'s Vulkan surface without any
 * overlay permissions.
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

    /** Create the floating pill view and attach it cleanly above Blender's Vulkan surface. */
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
            // Bottom-right right above Blender's "5.3.1" bar — never collides with status bar or header.
            mWindowParams.gravity = Gravity.BOTTOM | Gravity.END;
            mWindowParams.x = dp(16);
            mWindowParams.y = dp(48);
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
        pill.setPadding(dp(14), dp(9), dp(16), dp(9));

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

        // Drag to reposition anywhere; tap to open simple MCP dialog.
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
                            // Gravity is BOTTOM | END.
                            mWindowParams.x = Math.max(0, startX - Math.round(dx));
                            mWindowParams.y = Math.max(0, startY - Math.round(dy));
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
        if (online) {
            mPillLabel.setText(cfg.lanEnabled ? "MCP LAN ON" : "MCP ON");
            setDotColor(cfg.lanEnabled ? Color.parseColor("#F59E0B") : Color.parseColor("#22C55E"));
        } else {
            mPillLabel.setText("MCP OFF");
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

        ScrollView scroll = new ScrollView(mActivity);
        LinearLayout root = new LinearLayout(mActivity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#18181B"));
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        // Header
        TextView title = new TextView(mActivity);
        title.setText("MCP Server");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        root.addView(title);

        // Real live status (or real Python error)
        TextView statusView = new TextView(mActivity);
        statusView.setText("Checking MCP server…");
        statusView.setTextColor(Color.parseColor("#A1A1AA"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(4);
        statusLp.bottomMargin = dp(14);
        root.addView(statusView, statusLp);

        Runnable probe = () -> mExecutor.submit(() -> {
            McpConfigStore.HealthResult res = McpConfigStore.probeHealth(cfg.port);
            String pyErr = res.ok ? null : McpConfigStore.readAddonStatusError(mActivity);
            mLastHealthOk = res.ok;
            mMainHandler.post(() -> {
                if (res.ok) {
                    statusView.setText("● " + res.summary + " · port " + cfg.port);
                    statusView.setTextColor(Color.parseColor("#4ADE80"));
                } else if (pyErr != null) {
                    statusView.setText("● Error: " + pyErr);
                    statusView.setTextColor(Color.parseColor("#F87171"));
                } else {
                    statusView.setText("● Not responding on port " + cfg.port + " (tap Restart MCP)");
                    statusView.setTextColor(Color.parseColor("#FBBF24"));
                }
                updatePillText(cfg, res.ok);
            });
        });
        probe.run();

        // 3 big 1-tap action buttons
        root.addView(makeActionButton("1. Copy MCP URL", cfg.endpointUrl(lanIp), "#2563EB", () ->
                copyToClipboard("MCP URL", cfg.endpointUrl(lanIp))));

        root.addView(makeActionButton("2. Copy Bearer Token", "Required by Gemini & AI agents", "#334155", () ->
                copyToClipboard("MCP Token", cfg.bearerToken)));

        String tunnelCmd = "cloudflared tunnel --url http://127.0.0.1:" + cfg.port;
        root.addView(makeActionButton("3. Copy Cloud Tunnel Command", "For Gemini web (no PC needed)", "#334155", () ->
                copyToClipboard("Tunnel command", tunnelCmd)));

        // Single clean Wi-Fi / LAN switch (auto-saves immediately)
        Switch lanSwitch = new Switch(mActivity);
        lanSwitch.setText("Allow Wi-Fi / LAN access" + (lanIp != null ? " (" + lanIp + ")" : ""));
        lanSwitch.setTextColor(Color.WHITE);
        lanSwitch.setChecked(cfg.lanEnabled);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.topMargin = dp(12);
        root.addView(lanSwitch, swLp);
        lanSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            cfg.lanEnabled = isChecked;
            McpConfigStore.saveAtomic(mActivity, cfg);
            toast("Saved. Tap Restart MCP to apply.");
        });

        // Collapsible Advanced section (hidden by default for clean UX)
        TextView advToggle = new TextView(mActivity);
        advToggle.setText("Advanced ▸");
        advToggle.setTextColor(Color.parseColor("#93C5FD"));
        advToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams advToggleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        advToggleLp.topMargin = dp(14);
        root.addView(advToggle, advToggleLp);

        LinearLayout advBox = new LinearLayout(mActivity);
        advBox.setOrientation(LinearLayout.VERTICAL);
        advBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams advBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        advBoxLp.topMargin = dp(8);
        root.addView(advBox, advBoxLp);

        advToggle.setOnClickListener(v -> {
            boolean open = advBox.getVisibility() != View.VISIBLE;
            advBox.setVisibility(open ? View.VISIBLE : View.GONE);
            advToggle.setText(open ? "Advanced ▾" : "Advanced ▸");
        });

        TextView portLabel = new TextView(mActivity);
        portLabel.setText("Port (default 9876)");
        portLabel.setTextColor(Color.parseColor("#A1A1AA"));
        portLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        advBox.addView(portLabel);

        EditText portEdit = new EditText(mActivity);
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setText(String.valueOf(cfg.port));
        portEdit.setTextColor(Color.WHITE);
        portEdit.setBackgroundColor(Color.parseColor("#27272A"));
        portEdit.setPadding(dp(10), dp(8), dp(10), dp(8));
        advBox.addView(portEdit);

        Switch pySwitch = new Switch(mActivity);
        pySwitch.setText("Allow python_exec tool (audited)");
        pySwitch.setTextColor(Color.WHITE);
        pySwitch.setChecked(!"disabled".equals(cfg.pythonExecMode));
        LinearLayout.LayoutParams pyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pyLp.topMargin = dp(8);
        advBox.addView(pySwitch, pyLp);

        LinearLayout row = new LinearLayout(mActivity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        advBox.addView(row, rowLp);

        row.addView(makeSmallButton("Keep-Alive", () -> {
            try {
                McpForegroundService.Companion.start(mActivity, cfg.bindHost(), cfg.port, cfg.lanEnabled);
                toast("Keep-alive service started");
            } catch (Exception e) {
                toast("Error: " + e.getMessage());
            }
        }));
        row.addView(makeSmallButton("Rotate Token", () -> {
            cfg.bearerToken = McpConfigStore.generateToken();
            McpConfigStore.saveAtomic(mActivity, cfg);
            toast("Token rotated. Tap Restart MCP.");
        }));
        row.addView(makeSmallButton("Copy curl", () -> {
            String cmd = "curl -X POST " + cfg.endpointUrl(lanIp)
                    + " -H \"Authorization: Bearer " + cfg.bearerToken + "\""
                    + " -H \"Content-Type: application/json\""
                    + " -H \"MCP-Protocol-Version: 2026-07-28\""
                    + " -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"includeAllBpy\":true}}'";
            copyToClipboard("curl test", cmd);
        }));

        new AlertDialog.Builder(mActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setView(scroll)
                .setPositiveButton("Restart MCP", (d, w) -> {
                    saveAdvanced(cfg, portEdit, lanSwitch, pySwitch);
                    restartApp();
                })
                .setNeutralButton("Check Now", (d, w) -> probe.run())
                .setNegativeButton("Done", (d, w) -> saveAdvanced(cfg, portEdit, lanSwitch, pySwitch))
                .create()
                .show();
    }

    private View makeActionButton(
            @NonNull String heading,
            @NonNull String subtitle,
            @NonNull String bgHex,
            @NonNull Runnable onClick) {
        LinearLayout box = new LinearLayout(mActivity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClickable(true);
        box.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(12));
        box.setBackground(bg);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView h = new TextView(mActivity);
        h.setText(heading);
        h.setTextColor(Color.WHITE);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        box.addView(h);

        TextView s = new TextView(mActivity);
        s.setText(subtitle);
        s.setTextColor(Color.parseColor("#CBD5E1"));
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        box.addView(s);

        box.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        box.setLayoutParams(lp);
        return box;
    }

    private void saveAdvanced(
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

    private Button makeSmallButton(@NonNull String label, @NonNull Runnable onClick) {
        Button btn = new Button(mActivity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> onClick.run());
        return btn;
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
