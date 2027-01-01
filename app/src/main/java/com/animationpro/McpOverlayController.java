// SPDX-License-Identifier: GPL-2.0-or-later
package com.animationpro;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating draggable MCP pill rendered in its own {@code TYPE_APPLICATION_PANEL} WindowManager
 * window above Blender's Vulkan surface. Tapping launches {@link McpSettingsActivity} cleanly
 * (no fragile AlertDialog inside NativeActivity's overlay window).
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
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            // Safely clear of top status bar, bottom gesture bar, and Blender's bottom bar.
            mWindowParams.gravity = Gravity.TOP | Gravity.END;
            mWindowParams.x = dp(24);
            mWindowParams.y = dp(72);
            mWindowParams.setTitle("AnimationProMcpPill");
        }

        updatePillText(McpConfigStore.loadOrCreate(mActivity), false);
        View decor = mActivity.getWindow().getDecorView();
        decor.post(this::ensureShown);
        mMainHandler.postDelayed(this::ensureShown, 600L);
        mMainHandler.postDelayed(mPollRunnable, 1500L);
    }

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
        pillBg.setColor(Color.parseColor("#F20F172A"));
        pillBg.setCornerRadius(dp(999));
        pillBg.setStroke(dp(2), Color.parseColor("#3B82F6"));
        pill.setBackground(pillBg);
        pill.setPadding(dp(18), dp(12), dp(20), dp(12));

        mPillDot = new View(mActivity);
        setDotColor(Color.parseColor("#EF4444"));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(11), dp(11));
        dotLp.rightMargin = dp(8);
        pill.addView(mPillDot, dotLp);

        mPillLabel = new TextView(mActivity);
        mPillLabel.setText("MCP");
        mPillLabel.setTextColor(Color.WHITE);
        mPillLabel.setTypeface(Typeface.DEFAULT_BOLD);
        mPillLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pill.addView(mPillLabel);

        // Generous 24dp drag slop so normal finger taps ALWAYS register instantaneously.
        final int dragSlop = dp(24);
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
                        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(60).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (!dragged && (Math.abs(dx) > dragSlop || Math.abs(dy) > dragSlop)) {
                            dragged = true;
                        }
                        if (dragged && mAttachedToWindow) {
                            // Gravity is TOP | END.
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
                        v.animate().scaleX(1f).scaleY(1f).setDuration(80).start();
                        if (!dragged) {
                            openSettings();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(80).start();
                        return true;
                    default:
                        return false;
                }
            }
        });

        return pill;
    }

    private void openSettings() {
        try {
            Intent intent = new Intent(mActivity, McpSettingsActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            mActivity.startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Failed to open McpSettingsActivity", e);
        }
    }

    private void refreshPillHealthAsync() {
        final McpConfigStore.Config cfg = McpConfigStore.loadOrCreate(mActivity);
        mExecutor.submit(() -> {
            final McpConfigStore.HealthResult res = McpConfigStore.probeHealth(cfg.port);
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

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, mActivity.getResources().getDisplayMetrics()));
    }
}
