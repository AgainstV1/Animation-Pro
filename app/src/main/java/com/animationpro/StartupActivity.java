// SPDX-License-Identifier: GPL-2.0-or-later
package com.animationpro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.blender.blender.BlenderActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight pure-Views launcher activity that unpacks {@code blender_runtime.zip}
 * off the main thread with a visible progress bar (preventing first-launch ANRs),
 * ensures {@code animation_pro_mcp_config.json} exists, and launches {@link BlenderActivity}.
 */
public class StartupActivity extends Activity {

    private static final String TAG = "AnimationProStartup";

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "blender-startup-unpack");
        t.setDaemon(true);
        return t;
    });

    private TextView mStatusView;
    private TextView mDetailView;
    private ProgressBar mProgressBar;
    private Button mRetryButton;
    private volatile boolean mLaunched = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Fast path: skip splash UI completely if runtime is already extracted.
        if (BlenderActivity.isRuntimeInstalled(this)) {
            McpConfigStore.loadOrCreate(this);
            launchBlenderAndFinish();
            return;
        }

        setContentView(buildContentView());
        startInstall();
    }

    @Override
    protected void onDestroy() {
        mExecutor.shutdownNow();
        super.onDestroy();
    }

    private View buildContentView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#181818"));
        int pad = dp(32);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#242424"));
        cardBg.setCornerRadius(dp(16));
        cardBg.setStroke(dp(1), Color.parseColor("#383838"));
        card.setBackground(cardBg);
        int cardPad = dp(28);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);

        TextView badge = new TextView(this);
        badge.setText("An");
        badge.setTextColor(Color.WHITE);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.parseColor("#1D4ED8"));
        badgeBg.setCornerRadius(dp(12));
        badge.setBackground(badgeBg);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        badgeLp.bottomMargin = dp(16);
        card.addView(badge, badgeLp);

        TextView title = new TextView(this);
        title.setText("Animation Pro");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        card.addView(title);

        mStatusView = new TextView(this);
        mStatusView.setText("Preparing Blender 5.3.1 runtime…");
        mStatusView.setTextColor(Color.parseColor("#D4D4D8"));
        mStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(10);
        card.addView(mStatusView, statusLp);

        mProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mProgressBar.setIndeterminate(true);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(300), dp(8));
        barLp.topMargin = dp(20);
        card.addView(mProgressBar, barLp);

        mDetailView = new TextView(this);
        mDetailView.setText("First launch only — this takes ~10–20 seconds.");
        mDetailView.setTextColor(Color.parseColor("#8A8A93"));
        mDetailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = dp(10);
        card.addView(mDetailView, detailLp);

        mRetryButton = new Button(this);
        mRetryButton.setText("Retry");
        mRetryButton.setVisibility(View.GONE);
        mRetryButton.setOnClickListener(v -> startInstall());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(18);
        card.addView(mRetryButton, btnLp);

        root.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void startInstall() {
        mRetryButton.setVisibility(View.GONE);
        mProgressBar.setIndeterminate(true);
        mStatusView.setText("Preparing Blender 5.3.1 runtime…");
        mDetailView.setText("First launch only — unpacking assets & MCP server.");

        mExecutor.submit(() -> {
            try {
                McpConfigStore.loadOrCreate(StartupActivity.this);
                BlenderActivity.installRuntimeSync(
                        StartupActivity.this,
                        (extractedFiles, extractedBytes) -> {
                            final long mb = extractedBytes / (1024L * 1024L);
                            mMainHandler.post(() -> {
                                if (!isFinishing() && !isDestroyed()) {
                                    mDetailView.setText("Unpacked " + extractedFiles + " files (" + mb + " MB)");
                                }
                            });
                        });
                mMainHandler.post(this::launchBlenderAndFinish);
            } catch (Exception e) {
                Log.e(TAG, "Failed to install Blender runtime", e);
                final String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                mMainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        mProgressBar.setIndeterminate(false);
                        mStatusView.setText("Setup failed");
                        mDetailView.setText(msg);
                        mRetryButton.setVisibility(View.VISIBLE);
                    }
                });
            }
        });
    }

    private void launchBlenderAndFinish() {
        if (mLaunched || isFinishing()) {
            return;
        }
        mLaunched = true;
        Intent src = getIntent();
        Intent next = new Intent(this, BlenderActivity.class);
        if (src != null) {
            if (src.getAction() != null) {
                next.setAction(src.getAction());
            }
            if (src.getData() != null) {
                next.setDataAndType(src.getData(), src.getType());
                next.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        }
        startActivity(next);
        overridePendingTransition(0, 0);
        finish();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
