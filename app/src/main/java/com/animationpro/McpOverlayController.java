// SPDX-License-Identifier: GPL-2.0-or-later
package com.animationpro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.animationpro.core.enginebridge.McpForegroundService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pure-Android-Views floating MCP pill button and simple control dialog mounted directly
 * over full-screen Blender 5.3.1. Zero Compose / LifecycleRegistry crash risk and zero
 * competing 4-pane overlay covering Blender's viewport.
 */
public final class McpOverlayController {

    private final Activity mActivity;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcp-overlay-probe");
        t.setDaemon(true);
        return t;
    });

    private TextView mPillLabel;
    private View mPillDot;
    private volatile boolean mLastHealthOk = false;
    private volatile boolean mDestroyed = false;

    private final Runnable mPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (mDestroyed) {
                return;
            }
            refreshPillHealthAsync();
            mMainHandler.postDelayed(this, 6000L);
        }
    };

    public McpOverlayController(@NonNull Activity activity) {
        mActivity = activity;
    }

    /** Attach the unmistakable top-right floating MCP pill to Blender's overlay container. */
    public void attach(@NonNull FrameLayout overlayContainer) {
        LinearLayout pill = new LinearLayout(mActivity);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setElevation(dp(8));

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#E61C1C1F"));
        pillBg.setCornerRadius(dp(999));
        pillBg.setStroke(dp(1), Color.parseColor("#4F86F7"));
        pill.setBackground(pillBg);
        pill.setPadding(dp(12), dp(8), dp(14), dp(8));

        mPillDot = new View(mActivity);
        setDotColor(Color.parseColor("#71717A"));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.rightMargin = dp(7);
        pill.addView(mPillDot, dotLp);

        mPillLabel = new TextView(mActivity);
        mPillLabel.setText("MCP");
        mPillLabel.setTextColor(Color.WHITE);
        mPillLabel.setTypeface(Typeface.DEFAULT_BOLD);
        mPillLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pill.addView(mPillLabel);

        pill.setOnClickListener(v -> showControlDialog());

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        lp.topMargin = dp(44);
        lp.rightMargin = dp(12);
        overlayContainer.addView(pill, lp);

        updatePillText(McpConfigStore.loadOrCreate(mActivity), false);
        mMainHandler.postDelayed(mPollRunnable, 2000L);
    }

    public void destroy() {
        mDestroyed = true;
        mMainHandler.removeCallbacks(mPollRunnable);
        mExecutor.shutdownNow();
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

        // Title
        TextView title = new TextView(mActivity);
        title.setText("Animation Pro — MCP Server");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        root.addView(title);

        // Live health status line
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

        // Endpoint URL box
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

        // Bearer token box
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
            toast("Token rotated. Tap Restart App to apply.");
        }));
        root.addView(tokenBtns);

        // LAN mode switch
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

        // Python exec switch
        Switch pySwitch = new Switch(mActivity);
        pySwitch.setText("Allow python_exec tool (audited)");
        pySwitch.setTextColor(Color.WHITE);
        pySwitch.setChecked(!"disabled".equals(cfg.pythonExecMode));
        LinearLayout.LayoutParams pyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pyLp.topMargin = dp(8);
        root.addView(pySwitch, pyLp);

        // Port input
        addLabel(root, "PORT (1024–65535)");
        EditText portEdit = new EditText(mActivity);
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setText(String.valueOf(cfg.port));
        portEdit.setTextColor(Color.WHITE);
        portEdit.setBackgroundColor(Color.parseColor("#2B2B31"));
        portEdit.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(portEdit);

        // Service keep-alive row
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

        // Hint about restart
        TextView note = new TextView(mActivity);
        note.setText("Changes to Port, LAN, Token, or python_exec require Restart App so Blender's embedded MCP server reloads config.");
        note.setTextColor(Color.parseColor("#8A8A93"));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(10);
        root.addView(note, noteLp);

        AlertDialog dialog = new AlertDialog.Builder(mActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setView(scroll)
                .setPositiveButton("Save & Restart", (d, w) -> {
                    applyConfigFromUi(cfg, portEdit, lanSwitch, pySwitch);
                    restartApp();
                })
                .setNeutralButton("Save", (d, w) -> {
                    applyConfigFromUi(cfg, portEdit, lanSwitch, pySwitch);
                    updatePillText(cfg, mLastHealthOk);
                    toast("Saved. Tap Restart App to reload Blender MCP.");
                })
                .setNegativeButton("Close", null)
                .create();
        dialog.show();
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
            // Keep existing port.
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

    private Button makeSmallButton(@NonNull String label, Runnable onClick) {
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
