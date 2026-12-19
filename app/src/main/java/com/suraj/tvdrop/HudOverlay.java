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

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Tiny translucent floating corner HUD pill (/hud on | /hud 15 IND vs AUS | /hud off).
 * Lives independently from transient /toast banners so alerts never kill your clock/countdown.
 */
final class HudOverlay {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private static View hudView;
    private static TextView hudText;
    private static WindowManager hudWm;
    private static boolean active = false;
    private static String label = "";
    private static long endTimeMs = 0L;

    private static final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!active || hudText == null) return;
            hudText.setText(formatLine());
            main.postDelayed(this, 1000);
        }
    };

    private HudOverlay() {}

    static boolean isActive() {
        return active;
    }

    static String getStatus() {
        if (!active) return "Off";
        return formatLine();
    }

    static boolean show(Context ctx, String customLabel, long durationMs) {
        Context app = ctx.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(app)) {
            return false;
        }
        label = customLabel == null ? "" : customLabel.trim();
        endTimeMs = durationMs > 0 ? (System.currentTimeMillis() + durationMs) : 0L;
        active = true;

        main.post(() -> {
            ensureView(app);
            if (hudText != null) hudText.setText(formatLine());
            main.removeCallbacks(ticker);
            main.postDelayed(ticker, 1000);
        });
        return true;
    }

    static void hide() {
        active = false;
        label = "";
        endTimeMs = 0L;
        main.post(() -> {
            main.removeCallbacks(ticker);
            if (hudView != null && hudWm != null) {
                try {
                    hudWm.removeView(hudView);
                } catch (Exception ignored) {
                }
            }
            hudView = null;
            hudText = null;
            hudWm = null;
        });
    }

    private static void ensureView(Context app) {
        if (hudView != null) return;
        WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;

        float d = app.getResources().getDisplayMetrics().density;
        LinearLayout pill = new LinearLayout(app);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xB8091122);
        bg.setCornerRadius(999 * d);
        bg.setStroke(Math.max(1, Math.round(d)), 0x35FFFFFF);
        pill.setBackground(bg);
        pill.setPadding(Math.round(16 * d), Math.round(7 * d), Math.round(16 * d), Math.round(7 * d));

        View dot = new View(app);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setColor(0xFF4ADE80);
        dotBg.setCornerRadius(99 * d);
        dot.setBackground(dotBg);
        pill.addView(dot, new LinearLayout.LayoutParams(Math.round(7 * d), Math.round(7 * d)));

        TextView tv = new TextView(app);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(0xF0FFFFFF);
        tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tv.setFontFeatureSettings("tnum");
        tv.setSingleLine(true);
        LinearLayout.LayoutParams lpTv = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpTv.leftMargin = Math.round(9 * d);
        pill.addView(tv, lpTv);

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
        lp.gravity = Gravity.BOTTOM | Gravity.START;
        lp.x = Math.round(34 * d);
        lp.y = Math.round(28 * d);

        try {
            wm.addView(pill, lp);
            hudWm = wm;
            hudView = pill;
            hudText = tv;
        } catch (Exception ignored) {
        }
    }

    private static String formatLine() {
        String clock = clockFmt.format(new Date());
        if (endTimeMs > 0L) {
            long rem = Math.max(0L, endTimeMs - System.currentTimeMillis());
            if (rem == 0L) {
                return clock + "  ·  " + (label.isEmpty() ? "LIVE NOW" : (label + " · NOW!"));
            }
            long totalSec = (rem + 999L) / 1000L;
            long h = totalSec / 3600L;
            long m = (totalSec % 3600L) / 60L;
            long s = totalSec % 60L;
            String countdown = h > 0
                    ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                    : String.format(Locale.US, "%02d:%02d", m, s);
            return clock + "  ·  " + (label.isEmpty() ? countdown : (label + " " + countdown));
        }
        return label.isEmpty() ? clock : (clock + "  ·  " + label);
    }
}
