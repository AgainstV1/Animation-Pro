// SPDX-License-Identifier: GPL-2.0-or-later
package com.animationpro;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
 * Real standalone Android Activity for MCP Server controls.
 * Using a normal Activity instead of an AlertDialog over NativeActivity guarantees
 * instant rendering above Blender's Vulkan surface on every Android device/OEM skin.
 */
public class McpSettingsActivity extends Activity {

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcp-settings-probe");
        t.setDaemon(true);
        return t;
    });

    private TextView mStatusView;
    private McpConfigStore.Config mConfig;
    private EditText mPortEdit;
    private Switch mLanSwitch;
    private Switch mPySwitch;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mConfig = McpConfigStore.loadOrCreate(this);
        final String lanIp = McpConfigStore.getDeviceLanIp();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121216"));
        scroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(20);
        outer.setPadding(pad, dp(28), pad, dp(28));
        scroll.addView(outer);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#1C1C22"));
        cardBg.setCornerRadius(dp(16));
        cardBg.setStroke(dp(1), Color.parseColor("#32323D"));
        card.setBackground(cardBg);
        int cpad = dp(22);
        card.setPadding(cpad, cpad, cpad, cpad);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(40)),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.addView(card, cardLp);

        // Top row: Title + Back to Blender
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("MCP Server");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        Button backBtn = makePillButton("Back to Blender", "#27272A", this::finish);
        header.addView(backBtn);
        card.addView(header);

        // Real live status
        mStatusView = new TextView(this);
        mStatusView.setText("Checking MCP server…");
        mStatusView.setTextColor(Color.parseColor("#A1A1AA"));
        mStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(8);
        statusLp.bottomMargin = dp(18);
        card.addView(mStatusView, statusLp);

        // 3 giant 1-tap buttons
        card.addView(makeActionButton(
                "1. Copy MCP URL",
                mConfig.endpointUrl(lanIp),
                "#2563EB",
                () -> copyToClipboard("MCP URL", mConfig.endpointUrl(lanIp))));

        card.addView(makeActionButton(
                "2. Copy Bearer Token",
                "Paste into Gemini / AI agent auth header",
                "#2E3748",
                () -> copyToClipboard("MCP Token", mConfig.bearerToken)));

        final String tunnelCmd = "cloudflared tunnel --url http://127.0.0.1:" + mConfig.port;
        card.addView(makeActionButton(
                "3. Copy Cloud Tunnel Command",
                tunnelCmd,
                "#2E3748",
                () -> copyToClipboard("Tunnel command", tunnelCmd)));

        // Single clean Wi-Fi/LAN toggle
        mLanSwitch = new Switch(this);
        mLanSwitch.setText("Allow Wi-Fi / LAN access" + (lanIp != null ? " (" + lanIp + ")" : ""));
        mLanSwitch.setTextColor(Color.WHITE);
        mLanSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        mLanSwitch.setChecked(mConfig.lanEnabled);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.topMargin = dp(10);
        swLp.bottomMargin = dp(8);
        card.addView(mLanSwitch, swLp);
        mLanSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            mConfig.lanEnabled = isChecked;
            McpConfigStore.saveAtomic(this, mConfig);
            toast("Saved. Tap Restart MCP to apply.");
        });

        // Primary bottom action row
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(10);
        actionRow.setLayoutParams(arLp);

        Button checkBtn = makePillButton("Check Now", "#334155", this::probeNow);
        LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        chkLp.rightMargin = dp(8);
        actionRow.addView(checkBtn, chkLp);

        Button restartBtn = makePillButton("Restart MCP", "#DC2626", () -> {
            saveAdvanced();
            restartApp();
        });
        LinearLayout.LayoutParams rstLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        actionRow.addView(restartBtn, rstLp);
        card.addView(actionRow);

        // Collapsible Advanced section
        TextView advToggle = new TextView(this);
        advToggle.setText("Advanced ▸");
        advToggle.setTextColor(Color.parseColor("#93C5FD"));
        advToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams advToggleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        advToggleLp.topMargin = dp(18);
        card.addView(advToggle, advToggleLp);

        LinearLayout advBox = new LinearLayout(this);
        advBox.setOrientation(LinearLayout.VERTICAL);
        advBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams advBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        advBoxLp.topMargin = dp(10);
        card.addView(advBox, advBoxLp);

        advToggle.setOnClickListener(v -> {
            boolean open = advBox.getVisibility() != View.VISIBLE;
            advBox.setVisibility(open ? View.VISIBLE : View.GONE);
            advToggle.setText(open ? "Advanced ▾" : "Advanced ▸");
        });

        TextView portLabel = new TextView(this);
        portLabel.setText("Port (default 9876)");
        portLabel.setTextColor(Color.parseColor("#A1A1AA"));
        portLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        advBox.addView(portLabel);

        mPortEdit = new EditText(this);
        mPortEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        mPortEdit.setText(String.valueOf(mConfig.port));
        mPortEdit.setTextColor(Color.WHITE);
        mPortEdit.setBackgroundColor(Color.parseColor("#27272A"));
        mPortEdit.setPadding(dp(12), dp(10), dp(12), dp(10));
        advBox.addView(mPortEdit);

        mPySwitch = new Switch(this);
        mPySwitch.setText("Allow python_exec tool (audited)");
        mPySwitch.setTextColor(Color.WHITE);
        mPySwitch.setChecked(!"disabled".equals(mConfig.pythonExecMode));
        LinearLayout.LayoutParams pyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pyLp.topMargin = dp(10);
        advBox.addView(mPySwitch, pyLp);

        LinearLayout advRow = new LinearLayout(this);
        advRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams advRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        advRowLp.topMargin = dp(10);
        advBox.addView(advRow, advRowLp);

        advRow.addView(makeSmallBtn("Keep-Alive", () -> {
            try {
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9876);
                }
                McpForegroundService.Companion.start(this, mConfig.bindHost(), mConfig.port, mConfig.lanEnabled);
                toast("Keep-alive on — the server stays up when you leave the app");
            } catch (Exception e) {
                toast("Error: " + e.getMessage());
            }
        }));
        advRow.addView(makeSmallBtn("Rotate Token", () -> {
            mConfig.bearerToken = McpConfigStore.generateToken();
            McpConfigStore.saveAtomic(this, mConfig);
            toast("Token rotated. Tap Restart MCP.");
        }));
        advRow.addView(makeSmallBtn("Copy curl", () -> {
            String cmd = "curl -X POST " + mConfig.endpointUrl(lanIp)
                    + " -H \"Authorization: Bearer " + mConfig.bearerToken + "\""
                    + " -H \"Content-Type: application/json\""
                    + " -H \"MCP-Protocol-Version: 2026-07-28\""
                    + " -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"includeAllBpy\":true}}'";
            copyToClipboard("curl test", cmd);
        }));

        setContentView(scroll);
        probeNow();
    }

    @Override
    protected void onPause() {
        saveAdvanced();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mExecutor.shutdownNow();
        super.onDestroy();
    }

    private void probeNow() {
        mStatusView.setText("Checking MCP server on port " + mConfig.port + "…");
        mStatusView.setTextColor(Color.parseColor("#A1A1AA"));
        mExecutor.submit(() -> {
            McpConfigStore.HealthResult res = McpConfigStore.probeHealth(mConfig.port);
            String pyErr = res.ok ? null : McpConfigStore.readAddonStatusError(this);
            mMainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (res.ok) {
                    mStatusView.setText("● " + res.summary + " · port " + mConfig.port);
                    mStatusView.setTextColor(Color.parseColor("#4ADE80"));
                } else if (pyErr != null) {
                    mStatusView.setText("● Error: " + pyErr);
                    mStatusView.setTextColor(Color.parseColor("#F87171"));
                } else {
                    mStatusView.setText("● Not responding on port " + mConfig.port + " (tap Restart MCP)");
                    mStatusView.setTextColor(Color.parseColor("#FBBF24"));
                }
            });
        });
    }

    private void saveAdvanced() {
        if (mConfig == null || mPortEdit == null || mLanSwitch == null || mPySwitch == null) {
            return;
        }
        try {
            int p = Integer.parseInt(mPortEdit.getText().toString().trim());
            if (p >= 1024 && p <= 65535) {
                mConfig.port = p;
            }
        } catch (NumberFormatException ignored) {
        }
        mConfig.lanEnabled = mLanSwitch.isChecked();
        mConfig.pythonExecMode = mPySwitch.isChecked() ? "enabled_with_audit" : "disabled";
        McpConfigStore.saveAtomic(this, mConfig);
    }

    private void restartApp() {
        Intent intent = new Intent(this, StartupActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
        Runtime.getRuntime().exit(0);
    }

    private View makeActionButton(
            @NonNull String heading,
            @NonNull String subtitle,
            @NonNull String bgHex,
            @NonNull Runnable onClick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClickable(true);
        box.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(12));
        box.setBackground(bg);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView h = new TextView(this);
        h.setText(heading);
        h.setTextColor(Color.WHITE);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        box.addView(h);

        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextColor(Color.parseColor("#CBD5E1"));
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        box.addView(s);

        box.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        box.setLayoutParams(lp);
        return box;
    }

    private Button makePillButton(@NonNull String label, @NonNull String bgHex, @NonNull Runnable onClick) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextColor(Color.WHITE);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(10));
        btn.setBackground(bg);
        btn.setPadding(dp(14), dp(8), dp(14), dp(8));
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private Button makeSmallBtn(@NonNull String label, @NonNull Runnable onClick) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private void copyToClipboard(@NonNull String label, @NonNull String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            toast("Copied " + label);
        }
    }

    private void toast(@NonNull String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
