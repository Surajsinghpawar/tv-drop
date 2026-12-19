package com.suraj.tvdrop;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * TV Drop v2 — Dual-mode beaming for Android TV:
 *  - Guests on the same Wi-Fi: scan the QR code + 4-char session PIN (local HTTP server while open).
 *  - Owner everywhere (4G/5G/office): private owner-locked Telegram bot running quietly in the background.
 */
public final class MainActivity extends Activity implements DropServer.Listener, DropStore.UiListener {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private DropServer server;
    private Bitmap currentBitmap;

    private AmbientView ambientView;
    private View lobbyView;
    private QrView lobbyQr;
    private TextView urlText;
    private TextView pinText;
    private TextView statusText;
    private TextView tgBadgeText;
    private View tgDot;
    private TextView lobbyClock;

    private View contentView;
    private ImageView photoView;
    private TextView photoCaption;
    private View noteWrap;
    private TextView noteTitle;
    private TextView noteSubtitle;
    private TextView noteMeta;
    private View timerWrap;
    private TimerRingView timerRing;
    private TextView timerLabel;
    private TextView timerDigits;
    private TextView timerSub;

    private View wifiWrap;
    private QrView wifiQr;
    private TextView wifiSsid;
    private TextView wifiPass;

    private FrameLayout alertWrap;
    private TextView alertHeadline;
    private TextView alertSub;
    private long alertTick = 0L;

    private AmbientSceneView ambienceView;

    private long lastSlideMs = 0L;

    private View cornerQrPill;
    private TextView cornerUrlText;
    private TextView cornerHintText;
    private TextView toastPill;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            updateClockAndTimer();
            updateTelegramBadge();
            updateSlideshow();
            updateAlertPulse();
            main.postDelayed(this, 250);
        }
    };

    private final Runnable hideToastRunnable = () -> {
        if (toastPill != null) {
            toastPill.animate().alpha(0f).translationY(dp(12)).setDuration(220).start();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        DropStore.ensureInitialized(this);
        buildUi();
        DropStore.setUiListener(this);

        // Start owner-only background Telegram listener if configured.
        TelegramService.startIfConfigured(this);

        server = new DropServer(getCacheDir(), this);
        new Thread(() -> {
            boolean ok = server.start();
            main.post(() -> onServerReady(ok));
        }, "tvdrop-start").start();

        renderCurrent(false);
        main.post(tickRunnable);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        renderCurrent(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        DropStore.setUiListener(this);
        renderCurrent(false);
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        DropStore.setUiListener(null);
        if (server != null) {
            server.stop();
            server = null;
        }
        DropStore.setLastLocalUrl("");
        recycleBitmap();
        // NOTE: Do NOT stop TelegramService here — the owner listener stays ready in the background.
        super.onDestroy();
    }

    private void onServerReady(boolean ok) {
        if (isFinishing() || isDestroyed()) return;
        if (ok) {
            String qrUrl = server.getQrUrl();
            String baseUrl = server.getBaseUrl();
            DropStore.setLastLocalUrl(baseUrl);
            lobbyQr.setText(qrUrl);
            urlText.setText(baseUrl);
            pinText.setText("PIN " + server.getToken());
            cornerUrlText.setText(baseUrl.replace("http://", "") + "  ·  PIN " + server.getToken());
            cornerQrPill.requestLayout();
            statusText.setText("Wi-Fi ready");
            statusText.setTextColor(0xFF4ADE80);
        } else {
            DropStore.setLastLocalUrl("");
            urlText.setText("No Wi-Fi / LAN address");
            pinText.setText("OFFLINE");
            statusText.setText("Connect to Wi-Fi");
            statusText.setTextColor(0xFFFF7A7A);
        }
        updateTelegramBadge();
    }

    private void updateTelegramBadge() {
        if (statusText != null && server != null && !server.getBaseUrl().isEmpty()) {
            if (DropStore.isGuestsLocked()) {
                statusText.setText("Wi-Fi locked");
                statusText.setTextColor(0xFFFBBF24);
            } else {
                statusText.setText("Wi-Fi ready");
                statusText.setTextColor(0xFF4ADE80);
            }
        }
        if (tgBadgeText == null || tgDot == null) return;
        if (!TelegramService.isConfigured(this)) {
            tgBadgeText.setVisibility(View.GONE);
            tgDot.setVisibility(View.GONE);
            return;
        }
        tgBadgeText.setVisibility(View.VISIBLE);
        tgDot.setVisibility(View.VISIBLE);
        String state = TelegramService.getConnectionState();
        if ("Ready".equals(state)) {
            tgBadgeText.setText("Owner Remote: Online");
            tgBadgeText.setTextColor(0xFF60A5FA);
            tgDot.setBackground(pillDrawable(0xFF60A5FA, 0x00000000, 999));
        } else {
            tgBadgeText.setText("Owner Remote: " + state);
            tgBadgeText.setTextColor(0xAAFFFFFF);
            tgDot.setBackground(pillDrawable(0xFFFBBF24, 0x00000000, 999));
        }
    }

    // ---- UI construction ----

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        ambientView = new AmbientView(this);
        ambientView.setMood(DropStore.getMood());
        root.addView(ambientView, matchParent());

        lobbyView = buildLobby();
        root.addView(lobbyView, matchParent());

        contentView = buildContentStage();
        contentView.setVisibility(View.GONE);
        root.addView(contentView, matchParent());

        cornerQrPill = buildCornerQrPill();
        cornerQrPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        cLp.setMargins(0, 0, dp(42), dp(34));
        root.addView(cornerQrPill, cLp);

        toastPill = makeText("", 15, 0xFF0A1020, true);
        toastPill.setBackground(pillDrawable(0xF0F4F7FB, 0x00000000, 999));
        toastPill.setPadding(dp(22), dp(11), dp(22), dp(11));
        toastPill.setAlpha(0f);
        toastPill.setTranslationY(dp(12));
        FrameLayout.LayoutParams tLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tLp.topMargin = dp(34);
        root.addView(toastPill, tLp);

        setContentView(root);
    }

    private View buildLobby() {
        FrameLayout wrap = new FrameLayout(this);

        lobbyClock = makeText(clockFmt.format(new Date()), 22, 0xB8FFFFFF, false);
        lobbyClock.setLetterSpacing(0.03f);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clp.setMargins(0, dp(38), dp(52), 0);
        wrap.addView(lobbyClock, clp);

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.HORIZONTAL);
        center.setGravity(Gravity.CENTER_VERTICAL);
        center.setPadding(dp(72), dp(36), dp(72), dp(36));

        LinearLayout qrFrame = new LinearLayout(this);
        qrFrame.setOrientation(LinearLayout.VERTICAL);
        qrFrame.setGravity(Gravity.CENTER);
        qrFrame.setBackground(pillDrawable(0x14FFFFFF, 0x30FFFFFF, 28));
        qrFrame.setPadding(dp(22), dp(22), dp(22), dp(18));

        lobbyQr = new QrView(this, 18f);
        qrFrame.addView(lobbyQr, new LinearLayout.LayoutParams(dp(260), dp(260)));

        TextView qrLabel = makeText("GUESTS: SCAN ON THIS WI-FI", 11, 0xB0FFFFFF, true);
        qrLabel.setLetterSpacing(0.10f);
        LinearLayout.LayoutParams qlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlLp.topMargin = dp(14);
        qrFrame.addView(qrLabel, qlLp);

        center.addView(qrFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.leftMargin = dp(64);

        LinearLayout badgeRow = new LinearLayout(this);
        badgeRow.setOrientation(LinearLayout.HORIZONTAL);
        badgeRow.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        dot.setBackground(pillDrawable(0xFF4ADE80, 0x00000000, 999));
        badgeRow.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));

        statusText = makeText("Starting Wi-Fi…", 13, 0xCCFFFFFF, true);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.leftMargin = dp(8);
        badgeRow.addView(statusText, stLp);

        tgDot = new View(this);
        tgDot.setBackground(pillDrawable(0xFF60A5FA, 0x00000000, 999));
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        tdLp.leftMargin = dp(20);
        badgeRow.addView(tgDot, tdLp);

        tgBadgeText = makeText("Owner Remote: Starting…", 13, 0xFF60A5FA, true);
        LinearLayout.LayoutParams tgbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tgbLp.leftMargin = dp(8);
        badgeRow.addView(tgBadgeText, tgbLp);
        info.addView(badgeRow);

        TextView heading = makeText("TV Drop", 58, 0xFFFFFFFF, true);
        heading.setLetterSpacing(-0.025f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(8);
        info.addView(heading, hLp);

        TextView sub = makeText(
                "Beam photos, giant glass notes, live timers, or YouTube links straight from any phone on this Wi-Fi — and from anywhere via your private Telegram bot.",
                18, 0xB8E6ECF5, false);
        sub.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(10);
        info.addView(sub, sLp);

        LinearLayout pillRow = new LinearLayout(this);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(28);

        urlText = makeText("http://…", 18, 0xFFFFFFFF, true);
        urlText.setBackground(pillDrawable(0x1CFFFFFF, 0x35FFFFFF, 16));
        urlText.setPadding(dp(20), dp(12), dp(20), dp(12));
        pillRow.addView(urlText);

        pinText = makeText("PIN ----", 18, 0xFF0A1020, true);
        pinText.setLetterSpacing(0.08f);
        pinText.setBackground(pillDrawable(0xF2F4F7FB, 0x00000000, 16));
        pinText.setPadding(dp(18), dp(12), dp(18), dp(12));
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pinLp.leftMargin = dp(12);
        pillRow.addView(pinText, pinLp);
        info.addView(pillRow, prLp);

        TextView hints = makeText(
                "Up: mood   ·   Left / Right: history   ·   OK: show / hide QR   ·   Back: close",
                13, 0x7AFFFFFF, false);
        hints.setSingleLine(true);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(34);
        info.addView(hints, hintLp);

        center.addView(info, infoLp);

        FrameLayout.LayoutParams cenLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        wrap.addView(center, cenLp);
        return wrap;
    }

    private View buildContentStage() {
        FrameLayout stage = new FrameLayout(this);

        photoView = new ImageView(this);
        photoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        photoView.setVisibility(View.GONE);
        stage.addView(photoView, matchParent());

        photoCaption = makeText("", 20, 0xFFFFFFFF, true);
        photoCaption.setBackground(pillDrawable(0xB80A1020, 0x35FFFFFF, 999));
        photoCaption.setPadding(dp(26), dp(12), dp(26), dp(12));
        photoCaption.setVisibility(View.GONE);
        FrameLayout.LayoutParams pcLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pcLp.bottomMargin = dp(42);
        stage.addView(photoCaption, pcLp);

        LinearLayout nw = new LinearLayout(this);
        nw.setOrientation(LinearLayout.VERTICAL);
        nw.setGravity(Gravity.CENTER);
        nw.setPadding(dp(96), dp(48), dp(96), dp(48));

        noteTitle = makeText("", 64, 0xFFFFFFFF, true);
        noteTitle.setGravity(Gravity.CENTER);
        noteTitle.setLetterSpacing(-0.02f);
        noteTitle.setLineSpacing(dp(4), 1.05f);
        nw.addView(noteTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        noteSubtitle = makeText("", 28, 0xCCE8EEF8, false);
        noteSubtitle.setGravity(Gravity.CENTER);
        noteSubtitle.setLineSpacing(dp(4), 1.15f);
        LinearLayout.LayoutParams nsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nsLp.topMargin = dp(20);
        nw.addView(noteSubtitle, nsLp);

        noteMeta = makeText("", 13, 0x99FFFFFF, true);
        noteMeta.setLetterSpacing(0.08f);
        noteMeta.setBackground(pillDrawable(0x20FFFFFF, 0x26FFFFFF, 999));
        noteMeta.setPadding(dp(18), dp(8), dp(18), dp(8));
        LinearLayout.LayoutParams nmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nmLp.topMargin = dp(34);
        nw.addView(noteMeta, nmLp);

        nw.setVisibility(View.GONE);
        noteWrap = nw;
        stage.addView(noteWrap, matchParent());

        FrameLayout tw = new FrameLayout(this);
        timerRing = new TimerRingView(this);
        tw.addView(timerRing, new FrameLayout.LayoutParams(dp(340), dp(340), Gravity.CENTER));

        LinearLayout tCenter = new LinearLayout(this);
        tCenter.setOrientation(LinearLayout.VERTICAL);
        tCenter.setGravity(Gravity.CENTER);

        timerLabel = makeText("TIMER", 18, 0xCCFFFFFF, true);
        timerLabel.setLetterSpacing(0.10f);
        timerLabel.setGravity(Gravity.CENTER);
        tCenter.addView(timerLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        timerDigits = makeText("10:00", 78, 0xFFFFFFFF, true);
        timerDigits.setLetterSpacing(0.02f);
        timerDigits.setFontFeatureSettings("tnum");
        timerDigits.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tdLp.topMargin = dp(4);
        tCenter.addView(timerDigits, tdLp);

        timerSub = makeText("LIVE COUNTDOWN", 12, 0x8CFFFFFF, true);
        timerSub.setLetterSpacing(0.14f);
        timerSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tsubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsubLp.topMargin = dp(6);
        tCenter.addView(timerSub, tsubLp);

        tw.addView(tCenter, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        tw.setVisibility(View.GONE);
        timerWrap = tw;
        stage.addView(timerWrap, matchParent());

        // Guest Wi-Fi QR card layer (/wifi)
        LinearLayout ww = new LinearLayout(this);
        ww.setOrientation(LinearLayout.VERTICAL);
        ww.setGravity(Gravity.CENTER);
        ww.setPadding(dp(48), dp(36), dp(48), dp(36));

        LinearLayout wCard = new LinearLayout(this);
        wCard.setOrientation(LinearLayout.VERTICAL);
        wCard.setGravity(Gravity.CENTER);
        wCard.setBackground(pillDrawable(0x18FFFFFF, 0x35FFFFFF, 28));
        wCard.setPadding(dp(26), dp(26), dp(26), dp(20));

        wifiQr = new QrView(this, 18f);
        wCard.addView(wifiQr, new LinearLayout.LayoutParams(dp(270), dp(270)));

        TextView wLabel = makeText("SCAN TO JOIN WI-FI", 12, 0xB8FFFFFF, true);
        wLabel.setLetterSpacing(0.12f);
        wLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams wlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlLp.topMargin = dp(14);
        wCard.addView(wLabel, wlLp);
        ww.addView(wCard);

        wifiSsid = makeText("", 40, 0xFFFFFFFF, true);
        wifiSsid.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams wsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wsLp.topMargin = dp(22);
        ww.addView(wifiSsid, wsLp);

        wifiPass = makeText("", 20, 0xCCE8EEF8, false);
        wifiPass.setGravity(Gravity.CENTER);
        wifiPass.setBackground(pillDrawable(0x20FFFFFF, 0x30FFFFFF, 14));
        wifiPass.setPadding(dp(20), dp(8), dp(20), dp(8));
        LinearLayout.LayoutParams wpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wpLp.topMargin = dp(10);
        ww.addView(wifiPass, wpLp);

        ww.setVisibility(View.GONE);
        wifiWrap = ww;
        stage.addView(wifiWrap, matchParent());

        // Full-screen pulsing red/blue alert layer (/alert)
        FrameLayout aw = new FrameLayout(this);
        aw.setBackgroundColor(0xFF140407);
        LinearLayout aCenter = new LinearLayout(this);
        aCenter.setOrientation(LinearLayout.VERTICAL);
        aCenter.setGravity(Gravity.CENTER);
        aCenter.setPadding(dp(80), dp(48), dp(80), dp(48));

        TextView aBadge = makeText("⚠  ALERT", 20, 0xFFFF5555, true);
        aBadge.setLetterSpacing(0.18f);
        aBadge.setGravity(Gravity.CENTER);
        aCenter.addView(aBadge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        alertHeadline = makeText("", 68, 0xFFFFFFFF, true);
        alertHeadline.setGravity(Gravity.CENTER);
        alertHeadline.setLetterSpacing(-0.02f);
        alertHeadline.setLineSpacing(dp(4), 1.05f);
        LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ahLp.topMargin = dp(18);
        aCenter.addView(alertHeadline, ahLp);

        alertSub = makeText("Press any button on the remote to dismiss", 18, 0xCCFFFFFF, false);
        alertSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        asLp.topMargin = dp(28);
        aCenter.addView(alertSub, asLp);

        aw.addView(aCenter, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        aw.setVisibility(View.GONE);
        alertWrap = aw;
        stage.addView(alertWrap, matchParent());

        // Animated GPU ambient scene layer (/ambience rain | embers | aurora | clock)
        ambienceView = new AmbientSceneView(this);
        ambienceView.setVisibility(View.GONE);
        stage.addView(ambienceView, matchParent());

        return stage;
    }

    private View buildCornerQrPill() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setGravity(Gravity.END);
        pill.setBackground(pillDrawable(0xC2091122, 0x35FFFFFF, 16));
        pill.setPadding(dp(16), dp(10), dp(16), dp(10));

        cornerUrlText = makeText("", 13, 0xFFFFFFFF, true);
        cornerUrlText.setSingleLine(true);
        cornerUrlText.setGravity(Gravity.END);
        pill.addView(cornerUrlText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        cornerHintText = makeText("OK: hide bar  ·  Down: QR lobby", 10, 0x99FFFFFF, false);
        cornerHintText.setSingleLine(true);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chLp.topMargin = dp(2);
        pill.addView(cornerHintText, chLp);
        return pill;
    }

    // ---- DropStore.UiListener ----

    @Override
    public void onStoreChanged(String toastMessage, boolean isNewItem) {
        main.post(() -> {
            renderCurrent(isNewItem);
            if (toastMessage != null && !toastMessage.isEmpty()) {
                showToast(toastMessage);
            }
        });
    }

    @Override
    public void onOpenLinkRequested(String url) {
        main.post(() -> openUrl(url));
    }

    @Override
    public void onMinimizeRequested() {
        main.post(() -> {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(home); } catch (Exception ignored) {}
        });
    }

    // ---- DropServer.Listener (local Wi-Fi guests) ----

    @Override
    public void onNote(String title, String subtitle, int itemMood) {
        DropStore.addItem(DropItem.note(title, subtitle, itemMood), "New note beamed");
    }

    @Override
    public void onExpiringNote(String title, String subtitle, long durationMs, int itemMood) {
        DropStore.addItem(DropItem.expiringNote(title, subtitle, durationMs, itemMood), "Temporary note beamed");
    }

    @Override
    public void onPhoto(File photoFile, String caption, int itemMood) {
        DropStore.addItem(DropItem.photo(photoFile.getAbsolutePath(), caption, itemMood), "Photo beamed");
    }

    @Override
    public void onTimer(String label, long durationMs, int itemMood) {
        DropStore.addItem(DropItem.timer(label, durationMs, itemMood), "Timer started: " + label);
    }

    @Override
    public void onLink(String url) {
        main.post(() -> openUrl(url));
    }

    @Override
    public void onQueueLink(String url) {
        DropStore.enqueueLink(url);
    }

    @Override
    public void onAction(String action) {
        switch (action) {
            case "clear":
                DropStore.clearToLobby("Back to TV Drop lobby");
                break;
            case "toggle_qr":
                DropStore.toggleCornerQr();
                break;
            case "next":
                DropStore.stepHistory(1);
                break;
            case "prev":
                DropStore.stepHistory(-1);
                break;
            case "mood":
                DropStore.cycleMood();
                break;
            default:
                break;
        }
    }

    @Override
    public void onOwnerUpdate(String token, long ownerId, boolean clear) {
        if (clear) {
            OwnerConfig.clear(this);
            stopService(new Intent(this, TelegramService.class));
            main.post(() -> {
                updateTelegramBadge();
                showToast("Telegram bot disconnected");
            });
        } else {
            OwnerConfig.save(this, token, ownerId);
            TelegramService.restart(this);
            main.post(() -> {
                updateTelegramBadge();
                showToast("Bot credentials updated!");
            });
        }
    }

    @Override
    public String getOwnerStatusJson() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("ok", true);
            o.put("configured", OwnerConfig.isConfigured(this));
            o.put("maskedToken", OwnerConfig.getMaskedToken(this));
            o.put("ownerId", OwnerConfig.getOwnerId(this));
            o.put("state", TelegramService.getConnectionState());
            o.put("dnsMode", DnsHelper.getMode(this));
            o.put("dnsHost", DnsHelper.getSpecifier(this));
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":false}";
        }
    }

    @Override
    public void onDnsUpdate(String mode, String specifier) {
        boolean ok;
        if ("hostname".equals(mode)) ok = DnsHelper.setHostname(this, specifier);
        else if ("off".equals(mode)) ok = DnsHelper.turnOff(this);
        else ok = DnsHelper.resetAuto(this);
        String msg = ok ? ("Private DNS updated: " + (specifier.isEmpty() ? mode : specifier))
                : "Could not update Private DNS";
        main.post(() -> showToast(msg));
    }

    @Override
    public int getItemCount() {
        return DropStore.getCount();
    }

    @Override
    public int getMood() {
        return DropStore.getMood();
    }

    @Override
    public boolean isQrOverlayVisible() {
        return DropStore.getCurrent() == null || DropStore.isShowCornerQr();
    }

    @Override
    public String getCurrentSummary() {
        return DropStore.getSummary();
    }

    // ---- Rendering ----

    private void openUrl(String url) {
        String host = url;
        try {
            String h = Uri.parse(url).getHost();
            if (h != null && !h.isEmpty()) host = h;
        } catch (Exception ignored) {
        }
        showToast("Opening " + host + " on TV…");
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            showToast("No app can open this link");
        }
    }

    private void renderCurrent(boolean animate) {
        DropItem item = DropStore.getCurrent();
        int m = DropStore.getMood();
        ambientView.setMood(m);

        if (item == null) {
            recycleBitmap();
            contentView.setVisibility(View.GONE);
            cornerQrPill.setVisibility(View.GONE);
            if (animate) lobbyView.setAlpha(0f);
            lobbyView.setVisibility(View.VISIBLE);
            if (animate) lobbyView.animate().alpha(1f).setDuration(260).start();
            else lobbyView.setAlpha(1f);
            return;
        }

        lobbyView.setVisibility(View.GONE);
        if (animate) contentView.setAlpha(0f);
        contentView.setVisibility(View.VISIBLE);
        if (animate) contentView.animate().alpha(1f).setDuration(280).start();
        else contentView.setAlpha(1f);

        photoView.setVisibility(View.GONE);
        photoCaption.setVisibility(View.GONE);
        noteWrap.setVisibility(View.GONE);
        timerWrap.setVisibility(View.GONE);
        wifiWrap.setVisibility(View.GONE);
        alertWrap.setVisibility(View.GONE);
        ambienceView.stop();
        ambienceView.setVisibility(View.GONE);

        int idx = DropStore.getCurrentIndex();
        int count = DropStore.getCount();
        String pinTag = item.pinned ? "  ·  PINNED" : "";

        switch (item.type) {
            case NOTE:
                noteTitle.setText(item.title);
                if (item.subtitle.isEmpty()) {
                    noteSubtitle.setVisibility(View.GONE);
                } else {
                    noteSubtitle.setText(item.subtitle);
                    noteSubtitle.setVisibility(View.VISIBLE);
                }
                int len = item.title.length();
                float sp = len <= 22 ? 72 : (len <= 52 ? 54 : (len <= 95 ? 42 : 34));
                noteTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
                noteMeta.setText((idx + 1) + " / " + count + "  ·  "
                        + DropItem.MOOD_NAMES[m].toUpperCase(Locale.US) + pinTag);
                noteWrap.setVisibility(View.VISIBLE);
                break;

            case PHOTO:
                recycleBitmap();
                Bitmap bmp = decodeScaled(item.photoPath, 1920, 1080);
                if (bmp != null) {
                    currentBitmap = bmp;
                    photoView.setImageBitmap(bmp);
                    photoView.setVisibility(View.VISIBLE);
                    String cap = item.title + (item.pinned ? (item.title.isEmpty() ? "PINNED" : "  ·  PINNED") : "");
                    if (!cap.isEmpty()) {
                        photoCaption.setText(cap);
                        photoCaption.setVisibility(View.VISIBLE);
                    }
                    lastSlideMs = System.currentTimeMillis();
                } else {
                    noteTitle.setText("Could not decode photo");
                    noteSubtitle.setVisibility(View.GONE);
                    noteMeta.setText("Try another image");
                    noteWrap.setVisibility(View.VISIBLE);
                }
                break;

            case TIMER:
                timerLabel.setText(item.title.toUpperCase(Locale.US));
                timerRing.setAccent(DropItem.MOODS[m][3]);
                timerWrap.setVisibility(View.VISIBLE);
                updateClockAndTimer();
                break;

            case WIFI:
                wifiQr.setText(item.wifiPayload);
                wifiSsid.setText(item.title);
                wifiPass.setText(item.subtitle);
                wifiWrap.setVisibility(View.VISIBLE);
                break;

            case ALERT:
                alertHeadline.setText(item.title);
                alertSub.setText(item.subtitle.isEmpty()
                        ? "Press any button on the remote to dismiss"
                        : item.subtitle);
                alertTick = 0L;
                alertWrap.setVisibility(View.VISIBLE);
                playAlertSiren();
                break;

            case AMBIENCE:
                ambienceView.setScene(item.title);
                ambienceView.setVisibility(View.VISIBLE);
                ambienceView.start();
                break;
        }
        cornerQrPill.setVisibility(item.type != DropItem.Type.ALERT
                && item.type != DropItem.Type.AMBIENCE
                && DropStore.isShowCornerQr()
                ? View.VISIBLE : View.GONE);
    }

    private void updateAlertPulse() {
        if (alertWrap == null || alertWrap.getVisibility() != View.VISIBLE) return;
        alertTick++;
        boolean red = (alertTick % 2L) == 0L;
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(red ? 0xFF280509 : 0xFF06132E);
        frame.setStroke(dp(12), red ? 0xFFFF3B3B : 0xFF3B82F6);
        alertWrap.setBackground(frame);
    }

    private void playAlertSiren() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            tg.startTone(ToneGenerator.TONE_SUP_PIP, 450);
            main.postDelayed(() -> {
                try { tg.startTone(ToneGenerator.TONE_SUP_PIP, 450); } catch (Exception ignored) {}
            }, 520);
            main.postDelayed(tg::release, 1200);
        } catch (Exception ignored) {
        }
    }

    private void updateSlideshow() {
        if (!DropStore.isSlideshowOn()) return;
        if (DropStore.countPhotos() < 2) return;
        long now = System.currentTimeMillis();
        if (lastSlideMs == 0L) lastSlideMs = now;
        if (now - lastSlideMs >= DropStore.getSlideshowSec() * 1000L) {
            lastSlideMs = now;
            DropStore.stepNextPhoto();
        }
    }

    private void updateClockAndTimer() {
        if (lobbyClock != null) {
            lobbyClock.setText(clockFmt.format(new Date()));
        }
        DropItem item = DropStore.getCurrent();
        if (item == null) return;
        if (item.type == DropItem.Type.NOTE && item.expiresAtMs > 0L) {
            long rem = item.expiresAtMs - System.currentTimeMillis();
            if (rem <= 0L) {
                DropStore.clearToLobby("Note expired");
                return;
            }
            long sec = (rem + 999L) / 1000L;
            String left = sec >= 60
                    ? String.format(Locale.US, "%dm %02ds", sec / 60, sec % 60)
                    : (sec + "s");
            noteMeta.setText("AUTO-CLEARS IN " + left + "  ·  " + DropItem.MOOD_NAMES[DropStore.getMood()].toUpperCase(Locale.US));
            return;
        }
        if (item.type != DropItem.Type.TIMER) return;

        long remaining = Math.max(0L, item.endTimeMs - System.currentTimeMillis());
        float progress = item.durationMs <= 0 ? 0f : (float) remaining / (float) item.durationMs;
        timerRing.setProgress(progress);

        if (remaining == 0L) {
            timerDigits.setText("00:00");
            timerSub.setText("TIME'S UP");
            timerSub.setTextColor(0xFFFF9E7D);
            if (!DropStore.isTimerChimed()) {
                DropStore.setTimerChimed(true);
                playChime();
            }
        } else {
            long totalSec = (remaining + 999L) / 1000L;
            long h = totalSec / 3600L;
            long m = (totalSec % 3600L) / 60L;
            long s = totalSec % 60L;
            if (h > 0) {
                timerDigits.setText(String.format(Locale.US, "%d:%02d:%02d", h, m, s));
            } else {
                timerDigits.setText(String.format(Locale.US, "%02d:%02d", m, s));
            }
            timerSub.setText("LIVE COUNTDOWN");
            timerSub.setTextColor(0x8CFFFFFF);
        }
    }

    private void playChime() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 65);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 600);
            main.postDelayed(tg::release, 800);
        } catch (Exception ignored) {
        }
    }

    private void showToast(String msg) {
        main.removeCallbacks(hideToastRunnable);
        toastPill.setText(msg);
        toastPill.animate().alpha(1f).translationY(0f).setDuration(200).start();
        main.postDelayed(hideToastRunnable, 2600);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        DropItem cur = DropStore.getCurrent();
        if (cur != null && cur.type == DropItem.Type.ALERT) {
            DropStore.clearToLobby("Alert dismissed");
            return true;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (DropStore.getCurrent() != null) {
                    DropStore.toggleCornerQr();
                } else {
                    DropStore.cycleMood();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                DropStore.stepHistory(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                DropStore.stepHistory(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                DropStore.cycleMood();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (DropStore.getCurrent() != null) {
                    DropStore.clearToLobby("Back to TV Drop lobby");
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                finish();
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    // ---- Helpers ----

    private Bitmap decodeScaled(String path, int reqW, int reqH) {
        if (path == null) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int sample = 1;
            while (bounds.outWidth / sample > reqW * 2 || bounds.outHeight / sample > reqH * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private void recycleBitmap() {
        if (photoView != null) photoView.setImageBitmap(null);
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
        }
        currentBitmap = null;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    private GradientDrawable pillDrawable(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(Math.max(1, dp(1)), strokeColor);
        }
        return gd;
    }

    private static final class AmbientView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int moodIdx = 0;

        AmbientView(Context context) {
            super(context);
        }

        void setMood(int idx) {
            this.moodIdx = DropItem.clampMood(idx);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            int[] c = DropItem.MOODS[moodIdx];
            canvas.drawColor(c[0]);

            paint.setShader(new RadialGradient(
                    w * 0.18f, h * 0.12f, Math.max(w, h) * 0.65f,
                    (c[1] & 0x00FFFFFF) | 0x6E000000,
                    0x00000000,
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            paint.setShader(new RadialGradient(
                    w * 0.85f, h * 0.88f, Math.max(w, h) * 0.60f,
                    (c[2] & 0x00FFFFFF) | 0x5C000000,
                    0x00000000,
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }
    }

    private static final class TimerRingView extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private float progress = 1f;

        TimerRingView(Context context) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(12f * d);
            track.setColor(0x22FFFFFF);

            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeCap(Paint.Cap.ROUND);
            ring.setStrokeWidth(12f * d);
            ring.setColor(0xFF6EB2FF);
        }

        void setAccent(int color) {
            ring.setColor(color);
            invalidate();
        }

        void setProgress(float p) {
            this.progress = Math.max(0f, Math.min(1f, p));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float pad = ring.getStrokeWidth() * 0.75f;
            oval.set(pad, pad, getWidth() - pad, getHeight() - pad);
            canvas.drawArc(oval, 0, 360, false, track);
            if (progress > 0f) {
                canvas.drawArc(oval, -90, 360f * progress, false, ring);
            }
        }
    }
}
