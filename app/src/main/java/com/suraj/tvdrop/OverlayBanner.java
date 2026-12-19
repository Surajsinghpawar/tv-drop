package com.suraj.tvdrop;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Non-interrupting Apple TV–style corner glass banner drawn via TYPE_APPLICATION_OVERLAY
 * so Telegram /toast messages, voice intercom alerts, volume updates, and reminders appear
 * right over YouTube, Netflix, Home, or HDMI without closing what you're watching.
 */
final class OverlayBanner {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static View currentView;
    private static WindowManager currentWm;
    private static Runnable dismissTask;

    private OverlayBanner() {}

    static boolean canDraw(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    static boolean show(Context ctx, String badge, String message, int accentColor, long durationMs) {
        final Context appCtx = ctx.getApplicationContext();
        if (!canDraw(appCtx)) return false;
        main.post(() -> {
            dismissNow();
            if (!canDraw(appCtx)) return;
            WindowManager wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            float d = appCtx.getResources().getDisplayMetrics().density;
            int dp = Math.round(d);

            LinearLayout card = new LinearLayout(appCtx);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEB0B1222);
            bg.setCornerRadius(18f * d);
            bg.setStroke(Math.max(1, dp), 0x44FFFFFF);
            card.setBackground(bg);
            card.setPadding(Math.round(22 * d), Math.round(14 * d), Math.round(22 * d), Math.round(15 * d));
            card.setElevation(12 * d);

            LinearLayout header = new LinearLayout(appCtx);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            View dot = new View(appCtx);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setColor(accentColor);
            dotBg.setCornerRadius(99 * d);
            dot.setBackground(dotBg);
            header.addView(dot, new LinearLayout.LayoutParams(Math.round(8 * d), Math.round(8 * d)));

            TextView badgeTv = new TextView(appCtx);
            badgeTv.setText(badge == null ? "TV DROP" : badge.toUpperCase());
            badgeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            badgeTv.setTextColor(accentColor);
            badgeTv.setLetterSpacing(0.10f);
            badgeTv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = Math.round(8 * d);
            header.addView(badgeTv, bLp);
            card.addView(header);

            TextView msgTv = new TextView(appCtx);
            msgTv.setText(message);
            msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            msgTv.setTextColor(0xFFFFFFFF);
            msgTv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            msgTv.setMaxWidth(Math.round(380 * d));
            msgTv.setMaxLines(4);
            msgTv.setLineSpacing(2 * d, 1.08f);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mLp.topMargin = Math.round(6 * d);
            card.addView(msgTv, mLp);

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = Math.round(40 * d);
            lp.y = Math.round(34 * d);

            card.setAlpha(0f);
            card.setTranslationX(28 * d);
            try {
                wm.addView(card, lp);
                currentView = card;
                currentWm = wm;
                card.animate().alpha(1f).translationX(0f).setDuration(240).start();
            } catch (Exception e) {
                return;
            }

            dismissTask = () -> {
                View v = currentView;
                if (v == card) {
                    card.animate().alpha(0f).translationX(28 * d).setDuration(220)
                            .withEndAction(OverlayBanner::dismissNow).start();
                }
            };
            main.postDelayed(dismissTask, Math.max(2000L, durationMs));
        });
        return true;
    }

    static void dismissNow() {
        if (dismissTask != null) {
            main.removeCallbacks(dismissTask);
            dismissTask = null;
        }
        if (currentView != null && currentWm != null) {
            try {
                currentWm.removeView(currentView);
            } catch (Exception ignored) {
            }
        }
        currentView = null;
        currentWm = null;
    }
}
