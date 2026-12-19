package com.suraj.tvdrop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owner-only background Telegram Bot listener (outbound HTTPS long-polling).
 * Silently ignores every user/chat except BuildConfig.TG_OWNER_ID.
 * Handles notes, photos, voice intercom, /toast overlay banners, /vol, /mute, /app,
 * /slideshow, /pin, /wifi, /lock, /remind, /daily, /sleep, and /status.
 */
public final class TelegramService extends Service {
    private static final String CHANNEL_ID = "tvdrop_remote";
    private static final int NOTIF_ID = 4201;
    private static final String PREFS = "tvdrop_tg";
    private static final String KEY_OFFSET = "last_update_id";
    private static final int MAX_MEDIA_BYTES = 8 * 1024 * 1024;

    private static volatile boolean running = false;
    private static volatile String connectionState = "Off";
    private static volatile long sleepEndMs = 0L;
    private static volatile boolean sleepWarned = false;

    private final AtomicInteger mediaSeq = new AtomicInteger(1);
    private final Handler main = new Handler(Looper.getMainLooper());

    private Thread worker;
    private MediaPlayer activePlayer;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;

    private final Runnable schedulerTick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            checkReminders();
            checkSleepTimer();
            main.postDelayed(this, 15000);
        }
    };

    static boolean isConfigured(Context ctx) {
        return OwnerConfig.isConfigured(ctx);
    }

    static boolean isRunning() {
        return running;
    }

    static String getConnectionState() {
        return connectionState;
    }

    static void startIfConfigured(Context ctx) {
        if (!OwnerConfig.isConfigured(ctx)) return;
        Intent intent = new Intent(ctx, TelegramService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent);
            } else {
                ctx.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    static void restart(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, TelegramService.class));
        } catch (Exception ignored) {
        }
        startIfConfigured(ctx);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        DropStore.ensureInitialized(this);
        if (!OwnerConfig.isConfigured(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startInForeground();
        if (!running) {
            running = true;
            connectionState = "Connecting…";
            worker = new Thread(this::pollLoop, "tvdrop-telegram");
            worker.setDaemon(true);
            worker.start();
            main.removeCallbacks(schedulerTick);
            main.postDelayed(schedulerTick, 10000);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        connectionState = "Off";
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        HudOverlay.hide();
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
            ttsReady = false;
        }
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        super.onDestroy();
    }

    private void startInForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "TV Drop Remote", NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ch.setDescription("Keeps owner-only Telegram remote ready in the background");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification n = nb
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("TV Drop Remote")
                .setContentText("Owner Telegram listener active")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void pollLoop() {
        final String token = OwnerConfig.getToken(this);
        final long ownerId = OwnerConfig.getOwnerId(this);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        long offset = prefs.getLong(KEY_OFFSET, 0L);

        // Register Telegram command autocomplete menu automatically.
        registerBotCommands(token);

        if (offset == 0L) {
            try {
                String res = httpGet("https://api.telegram.org/bot" + token + "/getUpdates?offset=-1&timeout=0", 12000);
                JSONObject json = new JSONObject(res);
                if (json.optBoolean("ok")) {
                    JSONArray arr = json.optJSONArray("result");
                    offset = (arr != null && arr.length() > 0)
                            ? arr.getJSONObject(arr.length() - 1).optLong("update_id") + 1
                            : 1L;
                    prefs.edit().putLong(KEY_OFFSET, offset).apply();
                }
            } catch (Exception ignored) {
            }
        }

        int backoffMs = 2000;
        while (running && token.equals(OwnerConfig.getToken(this))) {
            try {
                String url = "https://api.telegram.org/bot" + token
                        + "/getUpdates?timeout=25&offset=" + offset
                        + "&allowed_updates=%5B%22message%22%2C%22callback_query%22%5D";
                String res = httpGet(url, 38000);
                JSONObject json = new JSONObject(res);
                if (!json.optBoolean("ok")) {
                    connectionState = "API error";
                    sleepQuiet(backoffMs);
                    backoffMs = Math.min(30000, backoffMs * 2);
                    continue;
                }
                connectionState = "Ready";
                backoffMs = 2000;

                JSONArray results = json.optJSONArray("result");
                if (results != null) {
                    for (int i = 0; i < results.length(); i++) {
                        JSONObject upd = results.getJSONObject(i);
                        long updateId = upd.optLong("update_id");
                        offset = Math.max(offset, updateId + 1);
                        prefs.edit().putLong(KEY_OFFSET, offset).apply();

                        JSONObject msg = upd.optJSONObject("message");
                        if (msg != null) {
                            handleOwnerMessage(token, ownerId, msg);
                        }
                        JSONObject cb = upd.optJSONObject("callback_query");
                        if (cb != null) {
                            handleCallbackQuery(token, ownerId, cb);
                        }
                    }
                }
            } catch (Exception e) {
                if (!running) break;
                connectionState = "Reconnecting…";
                sleepQuiet(backoffMs);
                backoffMs = Math.min(30000, backoffMs * 2);
            }
        }
    }

    private void handleOwnerMessage(String token, long ownerId, JSONObject msg) {
        try {
            handleOwnerMessageInner(token, ownerId, msg);
        } catch (Exception ignored) {
        }
    }

    private void handleOwnerMessageInner(String token, long ownerId, JSONObject msg) throws Exception {
        JSONObject from = msg.optJSONObject("from");
        JSONObject chat = msg.optJSONObject("chat");
        if (from == null || chat == null) return;

        // STRICT OWNER LOCK: silently ignore every other user or group chat!
        long fromId = from.optLong("id", -1L);
        long chatId = chat.optLong("id", -1L);
        String chatType = chat.optString("type", "");
        if (fromId != ownerId || chatId != ownerId || !"private".equals(chatType)) {
            return;
        }

        // 1. Voice Note / Audio Intercom!
        JSONObject voice = msg.optJSONObject("voice");
        JSONObject audio = msg.optJSONObject("audio");
        if (voice != null || audio != null) {
            JSONObject obj = voice != null ? voice : audio;
            String fileId = obj.optString("file_id", "");
            int durSec = obj.optInt("duration", 0);
            String caption = msg.optString("caption", "").trim();
            if (!fileId.isEmpty()) {
                String ext = voice != null ? ".ogg" : ".mp3";
                File out = downloadTelegramFile(token, fileId, ext);
                if (out != null) {
                    String label = caption.isEmpty() ? "Playing voice message…" : caption;
                    OverlayBanner.show(this, "Intercom", label, 0xFF38BDF8, Math.max(6000L, durSec * 1000L + 2000L));
                    playVoiceFile(out, () -> replyAsync(token, chatId, "Voice message finished playing on TV."));
                    reply(token, chatId, "Playing voice message on TV speakers (" + durSec + "s)!");
                } else {
                    reply(token, chatId, "Could not download voice note (max 8 MB).");
                }
            }
            return;
        }

        // 2. Photo
        JSONArray photos = msg.optJSONArray("photo");
        if (photos != null && photos.length() > 0) {
            JSONObject best = photos.getJSONObject(photos.length() - 1);
            String fileId = best.optString("file_id", "");
            String rawCaption = msg.optString("caption", "").trim();
            String capLow = rawCaption.toLowerCase(Locale.US);
            if (!fileId.isEmpty() && (capLow.equals("/wallpaper") || capLow.equals("/wall") || capLow.startsWith("/wallpaper "))) {
                File out = downloadTelegramFile(token, fileId, ".jpg");
                if (out != null && setLauncherWallpaper(out)) {
                    saveLastWallpaperCopy(out);
                    openHomeForWallpaper();
                    OverlayBanner.show(this, "Wallpaper", "Home screen wallpaper updated!", 0xFF4ADE80, 4500);
                    sendWallpaperRotationPicker(token, chatId, "TV Home wallpaper updated! Pick rotation or orientation:");
                } else {
                    reply(token, chatId, "Could not set wallpaper. Make sure WRITE_SECURE_SETTINGS is granted via ADB.");
                }
                if (out != null) {
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                }
                return;
            }
            if (!fileId.isEmpty() && (capLow.equals("/walladd") || capLow.startsWith("/walladd "))) {
                File out = downloadTelegramFile(token, fileId, ".jpg");
                if (out != null && addLauncherGalleryWallpaper(out)) {
                    saveLastWallpaperCopy(out);
                    int mins = getGalleryRotationMinutes();
                    ensureGalleryConfig(mins);
                    openHomeForWallpaper();
                    OverlayBanner.show(this, "Gallery", "Added to rotating wallpapers!", 0xFF4ADE80, 4500);
                    sendWallpaperRotationPicker(token, chatId,
                            "Added to Home gallery (" + countGalleryWallpapers() + " photos). Choose rotation interval:");
                } else {
                    reply(token, chatId, "Could not add wallpaper to gallery (check WRITE_SECURE_SETTINGS).");
                }
                if (out != null) {
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                }
                return;
            }
            ParsedMood parsed = extractMood(rawCaption, DropStore.getMood());
            if (!fileId.isEmpty()) {
                File out = downloadTelegramFile(token, fileId, ".img");
                if (out != null) {
                    DropStore.addItem(DropItem.photo(out.getAbsolutePath(), trimLen(parsed.text, 140), parsed.mood),
                            "Photo beamed via Telegram");
                    bringTvDropToFront();
                    reply(token, chatId, "Photo beamed to TV! Send /pin to keep it or /wallpaper to set as Home wallpaper.");
                } else {
                    reply(token, chatId, "Could not download photo (max 8 MB).");
                }
            }
            return;
        }

        // 3. Uncompressed image sent as document
        JSONObject doc = msg.optJSONObject("document");
        if (doc != null && doc.optString("mime_type", "").startsWith("image/")) {
            String fileId = doc.optString("file_id", "");
            String rawCaption = msg.optString("caption", "").trim();
            ParsedMood parsed = extractMood(rawCaption, DropStore.getMood());
            if (!fileId.isEmpty()) {
                File out = downloadTelegramFile(token, fileId, ".img");
                if (out != null) {
                    DropStore.addItem(DropItem.photo(out.getAbsolutePath(), trimLen(parsed.text, 140), parsed.mood),
                            "Photo beamed via Telegram");
                    bringTvDropToFront();
                    reply(token, chatId, "Image beamed to TV!");
                } else {
                    reply(token, chatId, "Could not download image (max 8 MB).");
                }
            }
            return;
        }

        // 4. Text or command
        String text = msg.optString("text", "").trim();
        if (text.isEmpty()) return;

        if (text.startsWith("/")) {
            handleCommand(token, chatId, text);
            return;
        }

        String lower = text.toLowerCase(Locale.US);
        if ((lower.startsWith("https://") || lower.startsWith("http://")) && !text.contains(" ") && !text.contains("\n")) {
            openUrlOnTv(text);
            reply(token, chatId, "Opening link on TV!");
            return;
        }

        ParsedMood parsed = extractMood(text, DropStore.getMood());
        String clean = parsed.text.trim();
        if (clean.isEmpty()) {
            DropStore.setMood(parsed.mood, "Mood: " + DropItem.MOOD_NAMES[parsed.mood]);
            bringTvDropToFront();
            reply(token, chatId, "Mood set to " + DropItem.MOOD_NAMES[parsed.mood]);
            return;
        }
        String title = clean;
        String subtitle = "";
        int nl = clean.indexOf('\n');
        if (nl > 0) {
            title = clean.substring(0, nl).trim();
            subtitle = clean.substring(nl + 1).trim();
        }
        DropStore.addItem(DropItem.note(trimLen(title, 160), trimLen(subtitle, 220), parsed.mood),
                "Note beamed via Telegram");
        bringTvDropToFront();
        reply(token, chatId, "Note beamed to TV!");
    }

    private void handleCommand(String token, long chatId, String raw) {
        String[] parts = raw.split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.US);
        int at = cmd.indexOf('@');
        if (at > 0) cmd = cmd.substring(0, at);
        String arg = parts.length > 1 ? parts[1].trim() : "";

        switch (cmd) {
            case "/start":
            case "/help":
                reply(token, chatId,
                        "TV Drop v5 — Owner Remote\n\n"
                                + "QUICK CONTROL\n"
                                + "• /panel → one-tap remote button grid!\n\n"
                                + "BEAM & EFFECTS\n"
                                + "• Text → giant glass note (#aurora #sunset #ember #obsidian)\n"
                                + "• /away 15m Going out → auto-expiring note\n"
                                + "• Photo → full-screen image\n"
                                + "• Voice note → intercom on TV speakers\n"
                                + "• URL → open link  ·  /queue <url> · /next\n"
                                + "• /toast [sec] msg → floating banner over any app\n"
                                + "• /say [hi:|en:] msg → Hindi or English TTS\n"
                                + "• /alert msg → full-screen pulsing red/blue alert\n"
                                + "• /hud on | weather | 15 Label | off\n"
                                + "• /ambience rain | embers | aurora | clock | off\n"
                                + "• /brief · /city <name> → live weather + AQI card\n"
                                + "• /snap → screenshot of TV sent back here\n\n"
                                + "WALLPAPER & LIVING ROOM\n"
                                + "• /wallpaper · /walladd · /wallrotate · /wallclear\n"
                                + "• /slideshow on [sec] | off · /pin · /unpin · /pins\n"
                                + "• /vol up|down|0-100 · /mute · /app <name> · /apps\n"
                                + "• /sleep <min>|off · /wifi [SSID PASS] · /lock · /unlock\n"
                                + "• /remind HH:MM msg · /daily HH:MM msg · /reminders\n"
                                + "• /status · /home · /clear");
                break;

            case "/panel":
                sendRemotePanel(token, chatId);
                break;

            case "/dns":
                handleDnsCommand(token, chatId, arg);
                break;

            case "/away": {
                String[] ap = arg.split("\\s+", 2);
                long durSec = ap.length >= 2 ? parseDurationSeconds(ap[0]) : -1L;
                if (durSec < 10 || durSec > 12 * 3600L) {
                    reply(token, chatId, "Usage: /away 15m Going to the market  (auto-clears after time is up)");
                    return;
                }
                ParsedMood parsed = extractMood(ap[1], DropStore.getMood());
                DropStore.addItem(DropItem.expiringNote(trimLen(parsed.text, 160), "", durSec * 1000L, parsed.mood),
                        "Status board note (" + ap[0] + ")");
                bringTvDropToFront();
                reply(token, chatId, "Showing note — will auto-clear in " + ap[0] + ".");
                break;
            }

            case "/ambience": {
                String sc = arg.trim().toLowerCase(Locale.US);
                if ("off".equals(sc) || "stop".equals(sc)) {
                    DropStore.clearToLobby("Ambience stopped");
                    reply(token, chatId, "Ambience turned off.");
                    return;
                }
                if (sc.isEmpty()) sc = "aurora";
                DropStore.addItem(DropItem.ambience(sc), "Ambience: " + sc);
                bringTvDropToFront();
                reply(token, chatId, "Ambience started: " + sc + " (options: rain, embers, aurora, clock, off).");
                break;
            }

            case "/city": {
                if (arg.isEmpty()) {
                    String saved = WeatherFetcher.getSavedCity(this);
                    reply(token, chatId, saved.isEmpty()
                            ? "Usage: /city Mumbai  (sets city for /brief & /hud weather)"
                            : ("Saved city: " + saved));
                    return;
                }
                boolean ok = WeatherFetcher.setCity(this, arg);
                reply(token, chatId, ok
                        ? ("City saved: " + WeatherFetcher.getSavedCity(this) + ". Now try /brief or /hud weather!")
                        : ("City '" + arg + "' not found. Try a larger nearby city name."));
                break;
            }

            case "/brief": {
                WeatherFetcher.Report rep = WeatherFetcher.fetch(this);
                if (rep == null) {
                    reply(token, chatId, "Set your city first with /city <name> (e.g. /city Pune), then send /brief.");
                    return;
                }
                String remSummary = ReminderStore.load(this).isEmpty()
                        ? "" : ("\n" + ReminderStore.load(this).size() + " reminder(s) active");
                DropStore.addItem(DropItem.note(rep.headline, rep.city + "\n" + rep.details + remSummary, 0),
                        "Morning Briefing");
                bringTvDropToFront();
                reply(token, chatId, "Morning Briefing — " + rep.city + "\n" + rep.headline + "\n" + rep.details + remSummary);
                break;
            }

            case "/queue": {
                if (!arg.isEmpty()) {
                    if (!arg.toLowerCase(Locale.US).startsWith("http://") && !arg.toLowerCase(Locale.US).startsWith("https://")) {
                        reply(token, chatId, "Usage: /queue https://youtube.com/...  (or /queue alone to view)");
                        return;
                    }
                    DropStore.enqueueLink(arg);
                    sendQueuePanel(token, chatId, "Added to Party DJ Queue (#" + DropStore.getQueueSize() + ").");
                    return;
                }
                sendQueuePanel(token, chatId, DropStore.formatQueue());
                break;
            }

            case "/next":
            case "/skip": {
                String next = DropStore.popNextLink();
                if (next == null) {
                    reply(token, chatId, "Party DJ Queue is empty.");
                    return;
                }
                openUrlOnTv(next);
                reply(token, chatId, "Playing next from queue: " + next + "\nRemaining: " + DropStore.getQueueSize());
                break;
            }

            case "/qclear":
                DropStore.clearQueue();
                reply(token, chatId, "Party DJ Queue cleared.");
                break;

            case "/wallrotate":
                sendWallpaperRotationPicker(token, chatId, "Choose Home wallpaper rotation interval (or rotate 90°):");
                break;

            case "/toast": {
                if (arg.isEmpty()) {
                    reply(token, chatId, "Usage: /toast Dinner in 10 mins\nor /toast 15 Don't forget tea");
                    return;
                }
                int secs = 8;
                String msgText = arg;
                String[] tp = arg.split("\\s+", 2);
                if (tp.length == 2 && tp[0].matches("\\d+")) {
                    int parsed = Integer.parseInt(tp[0]);
                    if (parsed >= 2 && parsed <= 60) {
                        secs = parsed;
                        msgText = tp[1].trim();
                    }
                }
                boolean shown = OverlayBanner.show(this, "TV Drop", msgText, 0xFF6EB2FF, secs * 1000L);
                if (shown) {
                    playSoftChime();
                    reply(token, chatId, "Banner shown on TV (" + secs + "s) without interrupting playback.");
                } else {
                    reply(token, chatId, "Overlay permission is OFF on the TV. Turn on Settings → Apps → Special app access → Display over other apps → TV Drop.");
                }
                break;
            }

            case "/say": {
                if (arg.isEmpty()) {
                    reply(token, chatId, "Usage: /say Dinner is ready!\nOr Hindi: /say hi: खाना तैयार है!");
                    return;
                }
                Locale lang = Locale.getDefault();
                String speech = arg;
                String lowArg = arg.toLowerCase(Locale.US);
                if (lowArg.startsWith("hi:") || lowArg.startsWith("hindi:")) {
                    lang = new Locale("hi", "IN");
                    speech = arg.substring(arg.indexOf(':') + 1).trim();
                } else if (lowArg.startsWith("en:") || lowArg.startsWith("english:")) {
                    lang = Locale.ENGLISH;
                    speech = arg.substring(arg.indexOf(':') + 1).trim();
                }
                String tag = "hi".equals(lang.getLanguage()) ? "Speaking (HI)" : "Speaking (EN)";
                OverlayBanner.show(this, tag, speech, 0xFF38BDF8, 7000);
                speakOutLoud(speech, lang, token, chatId);
                break;
            }

            case "/alert": {
                String msgText = arg.isEmpty() ? "ATTENTION!" : trimLen(arg, 120);
                String headline = msgText;
                String sub = "Press any button on the remote to dismiss";
                int nl = msgText.indexOf('\n');
                if (nl > 0) {
                    headline = msgText.substring(0, nl).trim();
                    sub = msgText.substring(nl + 1).trim();
                }
                DropStore.addItem(DropItem.alert(headline, sub), null);
                bringTvDropToFront();
                reply(token, chatId, "Full-screen alert sent to TV!");
                break;
            }

            case "/hud": {
                if (arg.isEmpty() || "on".equalsIgnoreCase(arg)) {
                    boolean ok = HudOverlay.show(this, "", 0L);
                    reply(token, chatId, ok ? "Corner clock HUD ON!" : "Overlay permission is OFF on the TV.");
                    return;
                }
                if ("weather".equalsIgnoreCase(arg)) {
                    WeatherFetcher.Report rep = WeatherFetcher.fetch(this);
                    if (rep == null) {
                        reply(token, chatId, "Set your city first with /city <name> (e.g. /city Mumbai).");
                        return;
                    }
                    boolean ok = HudOverlay.show(this, rep.shortHud, 0L);
                    reply(token, chatId, ok ? ("Corner HUD: " + HudOverlay.getStatus()) : "Overlay permission is OFF on the TV.");
                    return;
                }
                if ("off".equalsIgnoreCase(arg) || "hide".equalsIgnoreCase(arg) || "stop".equalsIgnoreCase(arg)) {
                    HudOverlay.hide();
                    reply(token, chatId, "Corner HUD turned OFF.");
                    return;
                }
                String[] hp = arg.split("\\s+", 2);
                long durSec = parseDurationSeconds(hp[0]);
                boolean ok;
                if (durSec > 0 && hp[0].matches("\\d+[smh]?")) {
                    String hLabel = hp.length > 1 ? hp[1].trim() : "";
                    ok = HudOverlay.show(this, hLabel, durSec * 1000L);
                    reply(token, chatId, ok ? ("HUD countdown started: " + HudOverlay.getStatus()) : "Overlay permission is OFF on the TV.");
                } else {
                    ok = HudOverlay.show(this, arg, 0L);
                    reply(token, chatId, ok ? ("HUD updated: " + HudOverlay.getStatus()) : "Overlay permission is OFF on the TV.");
                }
                break;
            }

            case "/snap": {
                if (!SnapService.isConnected()) {
                    reply(token, chatId, "Screenshot service is not enabled on the TV yet (Settings → Accessibility → TV Drop Snapshot).");
                    return;
                }
                File out = new File(getCacheDir(), "snap_" + System.currentTimeMillis() + ".jpg");
                SnapService.capture(out, new SnapService.Callback() {
                    @Override
                    public void onCaptured(File jpegFile) {
                        new Thread(() -> {
                            boolean sent = uploadTelegramPhoto(token, chatId, jpegFile, "Live TV snapshot");
                            if (!sent) reply(token, chatId, "Captured screenshot, but upload to Telegram failed.");
                            //noinspection ResultOfMethodCallIgnored
                            jpegFile.delete();
                        }, "tvdrop-snap-upload").start();
                    }

                    @Override
                    public void onFailed(String reason) {
                        replyAsync(token, chatId, reason);
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                    }
                });
                break;
            }

            case "/walladd": {
                DropItem cur = DropStore.getCurrent();
                if (cur != null && cur.type == DropItem.Type.PHOTO && cur.photoPath != null) {
                    File src = new File(cur.photoPath);
                    if (src.exists() && addLauncherGalleryWallpaper(src)) {
                        saveLastWallpaperCopy(src);
                        int mins = getGalleryRotationMinutes();
                        ensureGalleryConfig(mins);
                        openHomeForWallpaper();
                        sendWallpaperRotationPicker(token, chatId,
                                "Added current photo to rotating gallery (" + countGalleryWallpapers() + " photos). Choose rotation interval:");
                        return;
                    }
                }
                reply(token, chatId, "Send a photo with caption /walladd (or open a photo in TV Drop and send /walladd).");
                break;
            }

            case "/walltime": {
                if (!arg.matches("\\d+")) {
                    reply(token, chatId, "Usage: /walltime 15  (minutes between wallpaper changes, 1–1440)");
                    return;
                }
                int mins = Math.max(1, Math.min(1440, Integer.parseInt(arg)));
                if (ensureGalleryConfig(mins)) {
                    openHomeForWallpaper();
                    reply(token, chatId, "Gallery rotation interval set to every " + mins + " minute(s).");
                } else {
                    reply(token, chatId, "Could not update gallery rotation config.");
                }
                break;
            }

            case "/walllist": {
                int n = countGalleryWallpapers();
                int mins = getGalleryRotationMinutes();
                reply(token, chatId, "Rotating Home Gallery: " + n + " photo(s), every " + mins + " min.\nSend a photo with caption /walladd to add more, or /wallclear to reset.");
                break;
            }

            case "/wallclear": {
                if (clearGalleryWallpapers()) {
                    openHomeForWallpaper();
                    OverlayBanner.show(this, "Gallery", "Cleared back to pitch black", 0xFF6EB2FF, 4000);
                    reply(token, chatId, "Cleared rotating wallpaper gallery & reset Home to pitch black!");
                } else {
                    reply(token, chatId, "Could not clear gallery (check WRITE_SECURE_SETTINGS).");
                }
                break;
            }

            case "/vol":
            case "/volume":
                handleVolume(token, chatId, arg);
                break;

            case "/mute": {
                AudioManager am = getSystemService(AudioManager.class);
                if (am != null) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                    boolean muted = am.isStreamMute(AudioManager.STREAM_MUSIC);
                    OverlayBanner.show(this, "Audio", muted ? "Muted" : "Unmuted", 0xFFFBBF24, 3000);
                    reply(token, chatId, muted ? "TV muted." : "TV unmuted.");
                } else {
                    reply(token, chatId, "Audio service unavailable.");
                }
                break;
            }

            case "/app":
                if (arg.isEmpty()) {
                    reply(token, chatId, "Usage: /app youtube  (send /apps to see all names)");
                } else {
                    launchAppByName(token, chatId, arg);
                }
                break;

            case "/apps":
                reply(token, chatId, listLeanbackApps());
                break;

            case "/timer": {
                if (arg.isEmpty()) {
                    reply(token, chatId, "Usage: /timer 15 Label  (or /timer 30s Label)");
                    return;
                }
                String[] tp = arg.split("\\s+", 2);
                long durationSec = parseDurationSeconds(tp[0]);
                if (durationSec < 5 || durationSec > 12 * 3600L) {
                    reply(token, chatId, "Set a timer between 5s and 12h (e.g. /timer 10 Dinner).");
                    return;
                }
                String label = tp.length > 1 ? trimLen(tp[1], 60) : "Timer";
                ParsedMood parsed = extractMood(label, DropStore.getMood());
                String finalLabel = parsed.text.isEmpty() ? "Timer" : parsed.text;
                DropStore.addItem(DropItem.timer(finalLabel, durationSec * 1000L, parsed.mood),
                        "Timer started: " + finalLabel);
                bringTvDropToFront();
                reply(token, chatId, "Timer started: " + finalLabel + " (" + tp[0] + ")");
                break;
            }

            case "/sleep": {
                if ("off".equalsIgnoreCase(arg) || "cancel".equalsIgnoreCase(arg)) {
                    sleepEndMs = 0L;
                    sleepWarned = false;
                    OverlayBanner.show(this, "Sleep Timer", "Cancelled", 0xFF4ADE80, 3500);
                    reply(token, chatId, "Sleep timer cancelled.");
                    return;
                }
                long sec = parseDurationSeconds(arg);
                if (sec < 30 || sec > 8 * 3600L) {
                    reply(token, chatId, "Usage: /sleep 30  (minutes), /sleep 90s, or /sleep off");
                    return;
                }
                sleepEndMs = System.currentTimeMillis() + sec * 1000L;
                sleepWarned = false;
                OverlayBanner.show(this, "Sleep Timer", "Media pauses in " + arg + (arg.matches("\\d+") ? " min" : ""),
                        0xFFA78BFA, 5000);
                reply(token, chatId, "Sleep timer set for " + arg
                        + ". At 1 min left a banner appears; when done, media pauses and TV Drop notifies you.");
                break;
            }

            case "/slideshow": {
                String[] sp = arg.split("\\s+");
                String mode = sp.length > 0 ? sp[0].toLowerCase(Locale.US) : "on";
                if ("off".equals(mode) || "stop".equals(mode)) {
                    DropStore.setSlideshow(false, 0);
                    reply(token, chatId, "Slideshow stopped.");
                } else {
                    int secs = 10;
                    if (sp.length > 1 && sp[1].matches("\\d+")) secs = Integer.parseInt(sp[1]);
                    else if (mode.matches("\\d+")) secs = Integer.parseInt(mode);
                    int photos = DropStore.countPhotos();
                    if (photos == 0) {
                        reply(token, chatId, "Send at least one photo first, then /slideshow on!");
                        return;
                    }
                    DropStore.setSlideshow(true, secs);
                    bringTvDropToFront();
                    reply(token, chatId, "Slideshow ON (" + DropStore.getSlideshowSec() + "s per photo, " + photos + " photos).");
                }
                break;
            }

            case "/pin":
                if (DropStore.pinCurrent(this)) {
                    reply(token, chatId, "Current item pinned! It will survive TV restarts.");
                } else {
                    reply(token, chatId, "Show a note or photo first, then send /pin.");
                }
                break;

            case "/unpin":
                if (DropStore.unpinCurrent(this)) {
                    reply(token, chatId, "Current item unpinned.");
                } else {
                    reply(token, chatId, "Current item is not pinned.");
                }
                break;

            case "/pins":
                reply(token, chatId, DropStore.listPinsSummary());
                break;

            case "/wallpaper":
            case "/wall": {
                if ("reset".equalsIgnoreCase(arg) || "off".equalsIgnoreCase(arg) || "clear".equalsIgnoreCase(arg)) {
                    if (resetLauncherWallpaper()) {
                        openHomeForWallpaper();
                        OverlayBanner.show(this, "Wallpaper", "Reset to pitch black", 0xFF6EB2FF, 4000);
                        reply(token, chatId, "Home wallpaper reset to pitch black!");
                    } else {
                        reply(token, chatId, "Could not reset wallpaper (check WRITE_SECURE_SETTINGS grant).");
                    }
                    return;
                }
                DropItem cur = DropStore.getCurrent();
                if (cur != null && cur.type == DropItem.Type.PHOTO && cur.photoPath != null) {
                    File src = new File(cur.photoPath);
                    if (src.exists() && setLauncherWallpaper(src)) {
                        saveLastWallpaperCopy(src);
                        openHomeForWallpaper();
                        OverlayBanner.show(this, "Wallpaper", "Home screen wallpaper updated!", 0xFF4ADE80, 4500);
                        sendWallpaperRotationPicker(token, chatId, "Current photo set as TV Home wallpaper! Pick rotation or orientation:");
                        return;
                    }
                }
                reply(token, chatId, "Send a photo with caption /wallpaper, or open a photo in TV Drop and send /wallpaper.\nSend /wallpaper reset to go back to pitch black.");
                break;
            }

            case "/wifi": {
                if (arg.isEmpty()) {
                    String[] saved = DropStore.loadGuestWifi(this);
                    if (saved == null) {
                        reply(token, chatId, "Usage: /wifi MyWiFiName MyPassword\n(Saves locally so next time just send /wifi)");
                        return;
                    }
                    DropStore.addItem(DropItem.wifi(saved[0], saved[1], DropStore.getMood()), "Guest Wi-Fi QR");
                    bringTvDropToFront();
                    reply(token, chatId, "Showing saved Guest Wi-Fi QR for " + saved[0] + ".");
                    return;
                }
                String[] wp = arg.split("\\s+", 2);
                String ssid = wp[0];
                String pass = wp.length > 1 ? wp[1] : "";
                DropStore.saveGuestWifi(this, ssid, pass);
                DropStore.addItem(DropItem.wifi(ssid, pass, DropStore.getMood()), "Guest Wi-Fi QR");
                bringTvDropToFront();
                reply(token, chatId, "Showing Guest Wi-Fi QR for " + ssid + " (saved for quick /wifi reuse).");
                break;
            }

            case "/lock":
                DropStore.setGuestsLocked(this, true);
                reply(token, chatId, "Guest local Wi-Fi drops LOCKED. Only your Telegram bot works now.");
                break;

            case "/unlock":
                DropStore.setGuestsLocked(this, false);
                reply(token, chatId, "Guest local Wi-Fi drops UNLOCKED.");
                break;

            case "/remind":
                scheduleReminder(token, chatId, arg, false);
                break;

            case "/daily":
                scheduleReminder(token, chatId, arg, true);
                break;

            case "/reminders":
                reply(token, chatId, ReminderStore.formatList(this));
                break;

            case "/delremind": {
                if ("all".equalsIgnoreCase(arg)) {
                    ReminderStore.clearAll(this);
                    reply(token, chatId, "All reminders deleted.");
                } else if (arg.matches("\\d+")) {
                    int id = Integer.parseInt(arg);
                    reply(token, chatId, ReminderStore.delete(this, id)
                            ? ("Deleted reminder #" + id + ".")
                            : ("Reminder #" + id + " not found."));
                } else {
                    reply(token, chatId, "Usage: /delremind <id>  or  /delremind all");
                }
                break;
            }

            case "/mood": {
                int m = DropItem.moodByName(arg);
                if (m < 0) {
                    reply(token, chatId, "Moods: midnight, aurora, sunset, ember, obsidian");
                    return;
                }
                DropStore.setMood(m, "Mood: " + DropItem.MOOD_NAMES[m]);
                bringTvDropToFront();
                reply(token, chatId, "Mood set to " + DropItem.MOOD_NAMES[m]);
                break;
            }

            case "/clear":
                DropStore.clearToLobby("Cleared from Telegram");
                bringTvDropToFront();
                reply(token, chatId, "Returned TV Drop to QR lobby.");
                break;

            case "/hide":
            case "/home": {
                if (DropStore.hasUi()) {
                    DropStore.requestMinimize();
                } else {
                    Intent home = new Intent(Intent.ACTION_MAIN);
                    home.addCategory(Intent.CATEGORY_HOME);
                    home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(home); } catch (Exception ignored) {}
                }
                reply(token, chatId, "TV returned to Home. Background listener stays on.");
                break;
            }

            case "/status": {
                String local = DropStore.getLastLocalUrl();
                AudioManager am = getSystemService(AudioManager.class);
                String volInfo = "";
                if (am != null) {
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int pct = max > 0 ? Math.round(cur * 100f / max) : 0;
                    volInfo = "\n• Volume: " + pct + "%" + (am.isStreamMute(AudioManager.STREAM_MUSIC) ? " (muted)" : "");
                }
                String sleepInfo = "";
                if (sleepEndMs > 0) {
                    long minsLeft = Math.max(1, (sleepEndMs - System.currentTimeMillis() + 59999L) / 60000L);
                    sleepInfo = "\n• Sleep timer: " + minsLeft + "m left";
                }
                String s = "TV Drop v3 Status\n"
                        + "• Screen: " + (DropStore.hasUi() ? "Open" : "Background") + "\n"
                        + "• Showing: " + DropStore.getSummary() + "\n"
                        + "• History: " + DropStore.getCount() + " (" + DropStore.countPins() + " pinned)\n"
                        + "• Slideshow: " + (DropStore.isSlideshowOn() ? ("ON (" + DropStore.getSlideshowSec() + "s)") : "OFF") + "\n"
                        + "• Corner HUD: " + HudOverlay.getStatus() + "\n"
                        + "• Gallery: " + countGalleryWallpapers() + " photo(s)\n"
                        + "• Snapshot: " + (SnapService.isConnected() ? "Ready" : "Off") + "\n"
                        + "• Guest Wi-Fi: " + (DropStore.isGuestsLocked() ? "LOCKED" : "Open") + "\n"
                        + "• Reminders: " + ReminderStore.load(this).size() + "\n"
                        + "• Mood: " + DropItem.MOOD_NAMES[DropStore.getMood()]
                        + volInfo
                        + sleepInfo
                        + (local.isEmpty() ? "" : ("\n• Local URL: " + local));
                reply(token, chatId, s);
                break;
            }

            default:
                reply(token, chatId, "Unknown command. Send /help for all commands.");
                break;
        }
    }

    private void handleVolume(String token, long chatId, String arg) {
        AudioManager am = getSystemService(AudioManager.class);
        if (am == null) {
            reply(token, chatId, "Audio service unavailable.");
            return;
        }
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        String a = arg.toLowerCase(Locale.US);
        if ("up".equals(a) || "+".equals(a)) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
        } else if ("down".equals(a) || "-".equals(a)) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        } else if (a.matches("\\d+")) {
            int pct = Math.max(0, Math.min(100, Integer.parseInt(a)));
            int target = Math.round((pct / 100f) * max);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
        } else if (!a.isEmpty()) {
            reply(token, chatId, "Usage: /vol up | /vol down | /vol 30");
            return;
        }
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int pctNow = max > 0 ? Math.round(cur * 100f / max) : 0;
        OverlayBanner.show(this, "Volume", pctNow + "%", 0xFF6EB2FF, 2800);
        reply(token, chatId, "Volume: " + pctNow + "%");
    }

    private void launchAppByName(String token, long chatId, String query) {
        String q = query.toLowerCase(Locale.US).trim();
        PackageManager pm = getPackageManager();
        // Fast exact package aliases for common streaming apps
        String aliasPkg = null;
        if ("youtube".equals(q) || "yt".equals(q)) aliasPkg = "com.google.android.youtube.tv";
        else if ("netflix".equals(q) || "nf".equals(q)) aliasPkg = "com.netflix.ninja";
        else if ("hotstar".equals(q) || "jiohotstar".equals(q) || "hs".equals(q)) aliasPkg = "in.startv.hotstar";
        else if ("prime".equals(q) || "prime video".equals(q) || "pv".equals(q)) aliasPkg = "com.amazon.amazonvideo.livingroom";
        if (aliasPkg != null) {
            Intent direct = pm.getLeanbackLaunchIntentForPackage(aliasPkg);
            if (direct == null) direct = pm.getLaunchIntentForPackage(aliasPkg);
            if (direct != null) {
                direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(direct);
                    OverlayBanner.show(this, "Launching", query, 0xFF4ADE80, 3000);
                    reply(token, chatId, "Opened " + query + " on TV!");
                    return;
                } catch (Exception ignored) {
                }
            }
        }

        Intent leanback = new Intent(Intent.ACTION_MAIN);
        leanback.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(leanback, 0);

        ResolveInfo best = null;
        String bestLabel = "";
        for (ResolveInfo ri : apps) {
            String label = ri.loadLabel(pm).toString();
            String lLow = label.toLowerCase(Locale.US);
            String pkg = ri.activityInfo.packageName.toLowerCase(Locale.US);
            if (lLow.equals(q) || pkg.equals(q)) {
                best = ri;
                bestLabel = label;
                break;
            }
            if (best == null && (lLow.contains(q) || pkg.contains(q))) {
                best = ri;
                bestLabel = label;
            }
        }
        if (best == null) {
            reply(token, chatId, "App '" + query + "' not found. Send /apps to list installed TV apps.");
            return;
        }
        Intent launch = pm.getLeanbackLaunchIntentForPackage(best.activityInfo.packageName);
        if (launch == null) launch = pm.getLaunchIntentForPackage(best.activityInfo.packageName);
        if (launch == null) {
            reply(token, chatId, "Could not open " + bestLabel + ".");
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
            OverlayBanner.show(this, "Launching", bestLabel, 0xFF4ADE80, 3000);
            reply(token, chatId, "Opened " + bestLabel + " on TV!");
        } catch (Exception e) {
            reply(token, chatId, "Failed to launch " + bestLabel + ".");
        }
    }

    private String listLeanbackApps() {
        PackageManager pm = getPackageManager();
        Intent leanback = new Intent(Intent.ACTION_MAIN);
        leanback.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(leanback, 0);
        StringBuilder sb = new StringBuilder("TV Apps (/app <name>):\n");
        for (ResolveInfo ri : apps) {
            sb.append("• ").append(ri.loadLabel(pm)).append('\n');
        }
        return sb.toString().trim();
    }

    private void scheduleReminder(String token, long chatId, String arg, boolean daily) {
        String[] rp = arg.split("\\s+", 2);
        if (rp.length < 2 || !rp[0].matches("\\d{1,2}:\\d{2}")) {
            reply(token, chatId, "Usage: " + (daily ? "/daily" : "/remind") + " 20:30 Take medicine");
            return;
        }
        String[] hm = rp[0].split(":");
        int h = Integer.parseInt(hm[0]);
        int m = Integer.parseInt(hm[1]);
        if (h < 0 || h > 23 || m < 0 || m > 59) {
            reply(token, chatId, "Time must be 00:00 to 23:59 (24-hour format).");
            return;
        }
        ReminderStore.Reminder r = ReminderStore.add(this, h, m, daily, trimLen(rp[1], 140));
        reply(token, chatId, "Saved reminder #" + r.id + " at " + r.timeLabel()
                + (daily ? " (daily)" : " (once)") + ": " + r.message);
    }

    private void checkReminders() {
        List<ReminderStore.Reminder> due = ReminderStore.popDue(this);
        for (ReminderStore.Reminder r : due) {
            OverlayBanner.show(this, r.daily ? "Daily Reminder" : "Reminder", r.message, 0xFFFBBF24, 10000);
            playSoftChime();
            replyAsync(OwnerConfig.getToken(this), OwnerConfig.getOwnerId(this),
                    "Reminder fired on TV: " + r.message);
        }
    }

    private void checkSleepTimer() {
        if (sleepEndMs <= 0L) return;
        long left = sleepEndMs - System.currentTimeMillis();
        if (left <= 0L) {
            sleepEndMs = 0L;
            sleepWarned = false;
            pauseMediaPlayback();
            OverlayBanner.show(this, "Sleep Timer", "Time's up — media paused", 0xFFA78BFA, 9000);
            playSoftChime();
            replyAsync(OwnerConfig.getToken(this), OwnerConfig.getOwnerId(this),
                    "Sleep timer done — media paused on TV.");
        } else if (left <= 65000L && !sleepWarned) {
            sleepWarned = true;
            OverlayBanner.show(this, "Sleep Timer", "1 minute remaining", 0xFFA78BFA, 6000);
        }
    }

    private void pauseMediaPlayback() {
        AudioManager am = getSystemService(AudioManager.class);
        if (am == null) return;
        long now = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
    }

    private void playVoiceFile(File file, Runnable onDone) {
        main.post(() -> {
            releasePlayer();
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                mp.setDataSource(file.getAbsolutePath());
                mp.setOnCompletionListener(m -> {
                    releasePlayer();
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    if (onDone != null) onDone.run();
                });
                mp.setOnErrorListener((m, what, extra) -> {
                    releasePlayer();
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    return true;
                });
                mp.prepare();
                mp.start();
                activePlayer = mp;
            } catch (Exception e) {
                releasePlayer();
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        });
    }

    private void releasePlayer() {
        MediaPlayer mp = activePlayer;
        activePlayer = null;
        if (mp != null) {
            try { mp.stop(); } catch (Exception ignored) {}
            try { mp.release(); } catch (Exception ignored) {}
        }
    }

    private void playSoftChime() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 55);
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 300);
            main.postDelayed(tg::release, 500);
        } catch (Exception ignored) {
        }
    }

    private void handleCallbackQuery(String token, long ownerId, JSONObject cb) {
        try {
            JSONObject from = cb.optJSONObject("from");
            String cbId = cb.optString("id", "");
            String data = cb.optString("data", "");
            if (from == null || from.optLong("id", -1L) != ownerId) return;

            String answer = "Done";
            if (data.startsWith("rot:")) {
                int mins = Integer.parseInt(data.substring(4));
                if (mins == 0) {
                    ensureGalleryConfig(0);
                    openHomeForWallpaper();
                    answer = "Wallpaper rotation turned OFF";
                    reply(token, ownerId, "Wallpaper rotation turned OFF (static wallpaper).");
                } else {
                    ensureGalleryConfig(mins);
                    openHomeForWallpaper();
                    String label = mins >= 1440 ? "Daily" : (mins >= 60 ? ((mins / 60) + " hour(s)") : (mins + " min"));
                    answer = "Rotation set: " + label;
                    OverlayBanner.show(this, "Wallpaper", "Rotation: " + label, 0xFF4ADE80, 3500);
                    reply(token, ownerId, "Home wallpaper rotation set to " + label + "!");
                }
            } else if ("img:rot90".equals(data)) {
                if (rotateLastWallpaper90()) {
                    openHomeForWallpaper();
                    answer = "Rotated 90°!";
                    OverlayBanner.show(this, "Wallpaper", "Rotated 90°", 0xFF4ADE80, 3500);
                } else {
                    answer = "Send a photo with /wallpaper first";
                }
            } else if (data.startsWith("cmd:")) {
                String c = data.substring(4);
                switch (c) {
                    case "vup": handleCommand(token, ownerId, "/vol up"); answer = "Volume +"; break;
                    case "vdn": handleCommand(token, ownerId, "/vol down"); answer = "Volume -"; break;
                    case "mute": handleCommand(token, ownerId, "/mute"); answer = "Mute toggled"; break;
                    case "snap": handleCommand(token, ownerId, "/snap"); answer = "Capturing snapshot…"; break;
                    case "home": handleCommand(token, ownerId, "/home"); answer = "Home"; break;
                    case "clear": handleCommand(token, ownerId, "/clear"); answer = "TV Drop Lobby"; break;
                    case "yt": handleCommand(token, ownerId, "/app youtube"); answer = "YouTube"; break;
                    case "nf": handleCommand(token, ownerId, "/app netflix"); answer = "Netflix"; break;
                    case "hs": handleCommand(token, ownerId, "/app hotstar"); answer = "JioHotstar"; break;
                    case "pv": handleCommand(token, ownerId, "/app prime"); answer = "Prime Video"; break;
                    case "hud":
                        if (HudOverlay.isActive()) { HudOverlay.hide(); answer = "HUD OFF"; }
                        else { HudOverlay.show(this, "", 0L); answer = "HUD ON"; }
                        break;
                    case "brief": handleCommand(token, ownerId, "/brief"); answer = "Morning Briefing"; break;
                    case "amb": handleCommand(token, ownerId, "/ambience aurora"); answer = "Aurora Ambience"; break;
                    case "sleep": handleCommand(token, ownerId, "/sleep 30"); answer = "Sleep timer 30m"; break;
                    case "wrot": sendWallpaperRotationPicker(token, ownerId, "Pick wallpaper rotation or orientation:"); answer = "Rotation picker"; break;
                    case "dns": sendDnsPanel(token, ownerId); answer = "Private DNS"; break;
                    case "lock":
                        DropStore.setGuestsLocked(this, !DropStore.isGuestsLocked());
                        answer = DropStore.isGuestsLocked() ? "Guests LOCKED" : "Guests UNLOCKED";
                        break;
                    case "qnext": handleCommand(token, ownerId, "/next"); answer = "Playing next"; break;
                    case "qclr": handleCommand(token, ownerId, "/qclear"); answer = "Queue cleared"; break;
                    default: break;
                }
            } else if (data.startsWith("dns:")) {
                String d = data.substring(4);
                if ("auto".equals(d)) {
                    DnsHelper.resetAuto(this);
                    answer = "DNS reset to Auto";
                    reply(token, ownerId, "Private DNS reset to Automatic (opportunistic).");
                } else if ("off".equals(d)) {
                    DnsHelper.turnOff(this);
                    answer = "DNS turned OFF";
                    reply(token, ownerId, "Private DNS deleted / turned OFF.");
                } else {
                    DnsHelper.setHostname(this, d);
                    answer = "DNS: " + d;
                    reply(token, ownerId, "Private DNS updated to " + d);
                }
            }
            answerCallback(token, cbId, answer);
        } catch (Exception ignored) {
        }
    }

    private void answerCallback(String token, String cbId, String text) {
        try {
            JSONObject body = new JSONObject();
            body.put("callback_query_id", cbId);
            body.put("text", text);
            httpPostJson("https://api.telegram.org/bot" + token + "/answerCallbackQuery", body.toString());
        } catch (Exception ignored) {
        }
    }

    private JSONObject btn(String text, String data) throws Exception {
        return new JSONObject().put("text", text).put("callback_data", data);
    }

    private void sendWithKeyboard(String token, long chatId, String text, JSONArray rows) {
        try {
            JSONObject body = new JSONObject();
            body.put("chat_id", chatId);
            body.put("text", text);
            body.put("reply_markup", new JSONObject().put("inline_keyboard", rows));
            httpPostJson("https://api.telegram.org/bot" + token + "/sendMessage", body.toString());
        } catch (Exception ignored) {
        }
    }

    private void sendRemotePanel(String token, long chatId) {
        try {
            JSONArray rows = new JSONArray();
            rows.put(new JSONArray().put(btn("🔉 Vol -", "cmd:vdn")).put(btn("🔇 Mute", "cmd:mute")).put(btn("🔊 Vol +", "cmd:vup")));
            rows.put(new JSONArray().put(btn("📸 Snap", "cmd:snap")).put(btn("🏠 Home", "cmd:home")).put(btn("↩️ Lobby", "cmd:clear")));
            rows.put(new JSONArray().put(btn("YouTube", "cmd:yt")).put(btn("Netflix", "cmd:nf")).put(btn("Hotstar", "cmd:hs")).put(btn("Prime", "cmd:pv")));
            rows.put(new JSONArray().put(btn("🕒 HUD", "cmd:hud")).put(btn("🌤 Brief", "cmd:brief")).put(btn("✨ Aurora", "cmd:amb")));
            rows.put(new JSONArray().put(btn("🌙 Sleep 30m", "cmd:sleep")).put(btn("🖼 Rotate", "cmd:wrot")).put(btn("🛡 DNS", "cmd:dns")));
            rows.put(new JSONArray().put(btn("🔒 Lock/Open Guest Wi-Fi", "cmd:lock")));
            sendWithKeyboard(token, chatId, "TV Drop Remote Panel — tap any button:", rows);
        } catch (Exception ignored) {
        }
    }

    private void sendWallpaperRotationPicker(String token, long chatId, String text) {
        try {
            JSONArray rows = new JSONArray();
            rows.put(new JSONArray().put(btn("1 min", "rot:1")).put(btn("5 min", "rot:5")).put(btn("10 min", "rot:10")));
            rows.put(new JSONArray().put(btn("15 min", "rot:15")).put(btn("30 min", "rot:30")).put(btn("1 hour", "rot:60")));
            rows.put(new JSONArray().put(btn("6 hours", "rot:360")).put(btn("Daily", "rot:1440")).put(btn("No rotate", "rot:0")));
            rows.put(new JSONArray().put(btn("↻ Rotate Photo 90°", "img:rot90")));
            sendWithKeyboard(token, chatId, text, rows);
        } catch (Exception ignored) {
        }
    }

    private void sendQueuePanel(String token, long chatId, String text) {
        try {
            JSONArray rows = new JSONArray();
            rows.put(new JSONArray().put(btn("▶ Play Next", "cmd:qnext")).put(btn("🗑 Clear Queue", "cmd:qclr")));
            sendWithKeyboard(token, chatId, text, rows);
        } catch (Exception ignored) {
        }
    }

    private void saveLastWallpaperCopy(File src) {
        try {
            File dst = new File(getFilesDir(), "last_wallpaper.jpg");
            try (java.io.FileInputStream in = new java.io.FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[16 * 1024];
                int r;
                while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
                out.flush();
            }
        } catch (Exception ignored) {
        }
    }

    private void handleDnsCommand(String token, long chatId, String arg) {
        if (arg.isEmpty()) {
            sendDnsPanel(token, chatId);
            return;
        }
        String low = arg.toLowerCase(Locale.US).trim();
        if ("off".equals(low) || "delete".equals(low) || "remove".equals(low)) {
            boolean ok = DnsHelper.turnOff(this);
            reply(token, chatId, ok ? "Private DNS deleted / turned OFF." : "Could not change Private DNS (grant WRITE_SECURE_SETTINGS).");
        } else if ("reset".equals(low) || "auto".equals(low) || "opportunistic".equals(low)) {
            boolean ok = DnsHelper.resetAuto(this);
            reply(token, chatId, ok ? "Private DNS reset to Automatic (opportunistic)." : "Could not reset Private DNS.");
        } else if ("adguard".equals(low)) {
            reply(token, chatId, DnsHelper.setHostname(this, DnsHelper.ADGUARD)
                    ? ("Private DNS set to AdGuard (" + DnsHelper.ADGUARD + ").") : "Failed to set DNS.");
        } else if ("cloudflare".equals(low)) {
            reply(token, chatId, DnsHelper.setHostname(this, DnsHelper.CLOUDFLARE)
                    ? ("Private DNS set to Cloudflare (" + DnsHelper.CLOUDFLARE + ").") : "Failed to set DNS.");
        } else if ("quad9".equals(low)) {
            reply(token, chatId, DnsHelper.setHostname(this, DnsHelper.QUAD9)
                    ? ("Private DNS set to Quad9 (" + DnsHelper.QUAD9 + ").") : "Failed to set DNS.");
        } else if (!arg.contains(" ") && arg.contains(".")) {
            reply(token, chatId, DnsHelper.setHostname(this, arg.trim())
                    ? ("Private DNS set to " + arg.trim() + ".") : "Failed to set DNS.");
        } else {
            reply(token, chatId, "Usage:\n• /dns (view & pick)\n• /dns adguard | cloudflare | quad9\n• /dns <your-host>\n• /dns reset (Automatic)\n• /dns delete (OFF)");
        }
    }

    private void sendDnsPanel(String token, long chatId) {
        try {
            JSONArray rows = new JSONArray();
            rows.put(new JSONArray()
                    .put(btn("AdGuard", "dns:" + DnsHelper.ADGUARD))
                    .put(btn("Cloudflare", "dns:" + DnsHelper.CLOUDFLARE))
                    .put(btn("Quad9", "dns:" + DnsHelper.QUAD9)));
            rows.put(new JSONArray()
                    .put(btn("Reset (Auto)", "dns:auto"))
                    .put(btn("Delete / OFF", "dns:off")));
            sendWithKeyboard(token, chatId,
                    DnsHelper.formatStatus(this) + "\n\nTap a preset, or send /dns <hostname>:", rows);
        } catch (Exception ignored) {
        }
    }

    private void registerBotCommands(String token) {
        try {
            JSONArray cmds = new JSONArray()
                    .put(cmdEntry("panel", "One-tap remote control panel"))
                    .put(cmdEntry("dns", "View, change, or delete Private DNS"))
                    .put(cmdEntry("wallpaper", "Set Home wallpaper (+ rotation picker)"))
                    .put(cmdEntry("walladd", "Add photo to rotating Home gallery"))
                    .put(cmdEntry("wallrotate", "Change wallpaper rotation or rotate 90 deg"))
                    .put(cmdEntry("walllist", "List rotating Home gallery info"))
                    .put(cmdEntry("wallclear", "Clear Home wallpaper back to black"))
                    .put(cmdEntry("say", "Speak text out loud (hi: or en:)"))
                    .put(cmdEntry("toast", "Floating corner banner over any app"))
                    .put(cmdEntry("alert", "Full-screen pulsing alert + chime"))
                    .put(cmdEntry("hud", "Corner clock, weather, or countdown"))
                    .put(cmdEntry("snap", "Live TV screenshot to Telegram"))
                    .put(cmdEntry("ambience", "Rain, embers, aurora, or clock screen"))
                    .put(cmdEntry("brief", "Weather & AQI morning briefing card"))
                    .put(cmdEntry("city", "Set city for weather briefing"))
                    .put(cmdEntry("away", "Auto-expiring status note"))
                    .put(cmdEntry("timer", "Live glowing countdown timer"))
                    .put(cmdEntry("sleep", "Sleep timer (pauses media)"))
                    .put(cmdEntry("vol", "Volume up, down, or 0-100"))
                    .put(cmdEntry("mute", "Toggle TV mute"))
                    .put(cmdEntry("app", "Launch TV app by name"))
                    .put(cmdEntry("apps", "List installed TV apps"))
                    .put(cmdEntry("queue", "Party DJ YouTube link queue"))
                    .put(cmdEntry("next", "Play next link in DJ queue"))
                    .put(cmdEntry("slideshow", "Auto-cycle photo frame mode"))
                    .put(cmdEntry("pin", "Pin current note or photo"))
                    .put(cmdEntry("unpin", "Unpin current item"))
                    .put(cmdEntry("pins", "List pinned items"))
                    .put(cmdEntry("wifi", "Show Guest Wi-Fi QR card"))
                    .put(cmdEntry("lock", "Lock guest Wi-Fi drops"))
                    .put(cmdEntry("unlock", "Unlock guest Wi-Fi drops"))
                    .put(cmdEntry("remind", "One-shot reminder HH:MM msg"))
                    .put(cmdEntry("daily", "Daily reminder HH:MM msg"))
                    .put(cmdEntry("reminders", "List saved reminders"))
                    .put(cmdEntry("delremind", "Delete reminder by ID or all"))
                    .put(cmdEntry("mood", "Change ambient mood color"))
                    .put(cmdEntry("status", "Live TV Drop status"))
                    .put(cmdEntry("home", "Return TV to Home screen"))
                    .put(cmdEntry("clear", "Return TV Drop to QR lobby"))
                    .put(cmdEntry("help", "Show all commands"));
            JSONObject body = new JSONObject().put("commands", cmds);
            httpPostJson("https://api.telegram.org/bot" + token + "/setMyCommands", body.toString());
        } catch (Exception ignored) {
        }
    }

    private JSONObject cmdEntry(String command, String description) throws Exception {
        return new JSONObject().put("command", command).put("description", description);
    }

    private boolean rotateLastWallpaper90() {
        File f = new File(getFilesDir(), "last_wallpaper.jpg");
        // Fallback: if wallpaper was set earlier (before v5 or via theme.ps1), read live from ThemeProvider!
        if (!f.exists()) {
            try (InputStream in = getContentResolver().openInputStream(
                    Uri.parse("content://com.gathin.tvhome.theme/wallpaper.jpg"));
                 FileOutputStream out = new FileOutputStream(f)) {
                if (in == null) return false;
                byte[] buf = new byte[16 * 1024];
                int r;
                int total = 0;
                while ((r = in.read(buf)) >= 0) {
                    out.write(buf, 0, r);
                    total += r;
                }
                out.flush();
                if (total == 0) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                    return false;
                }
            } catch (Exception e) {
                return false;
            }
        }
        Bitmap src = null;
        Bitmap rot = null;
        try {
            src = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (src == null) return false;
            Matrix mx = new Matrix();
            mx.postRotate(90f);
            rot = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), mx, true);
            File tmp = new File(getCacheDir(), "wall_rot_" + System.currentTimeMillis() + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                rot.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                fos.flush();
            }
            saveLastWallpaperCopy(tmp);
            boolean ok = setLauncherWallpaper(tmp);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return ok;
        } catch (Throwable t) {
            return false;
        } finally {
            if (rot != null && rot != src) rot.recycle();
            if (src != null) src.recycle();
        }
    }

    private void speakOutLoud(String text, Locale lang, String token, long chatId) {
        main.post(() -> {
            if (ttsReady && tts != null) {
                try {
                    tts.setLanguage(lang);
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tvdrop_say_" + System.currentTimeMillis());
                    replyAsync(token, chatId, "Speaking on TV speakers!");
                } catch (Exception e) {
                    replyAsync(token, chatId, "TTS failed: " + e.getMessage());
                }
                return;
            }
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    ttsReady = true;
                    tts.setLanguage(lang);
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tvdrop_say_" + System.currentTimeMillis());
                    replyAsync(token, chatId, "Speaking on TV speakers!");
                } else {
                    replyAsync(token, chatId, "TV speech engine unavailable.");
                }
            });
        });
    }

    private boolean addLauncherGalleryWallpaper(File imageFile) {
        try {
            String name = "wall_" + System.currentTimeMillis() + ".jpg";
            Uri uri = Uri.parse("content://com.gathin.tvhome.theme/wallpapers/" + name);
            try (java.io.FileInputStream in = new java.io.FileInputStream(imageFile);
                 OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) return false;
                byte[] buf = new byte[16 * 1024];
                int r;
                while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
                out.flush();
            }
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            int count = p.getInt("gallery_count", 0) + 1;
            p.edit().putInt("gallery_count", count).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private int getGalleryRotationMinutes() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getInt("gallery_minutes", 10);
    }

    private int countGalleryWallpapers() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getInt("gallery_count", 0);
    }

    private boolean ensureGalleryConfig(int rotationMinutes) {
        try {
            JSONObject cfg = new JSONObject();
            cfg.put("wallpaper", true);
            cfg.put("wallpaper_rotation_minutes", rotationMinutes);
            cfg.put("wallpaper_order", "shuffle");
            Uri uri = Uri.parse("content://com.gathin.tvhome.theme/config.json");
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) return false;
                out.write(cfg.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("gallery_minutes", rotationMinutes).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean clearGalleryWallpapers() {
        try {
            getContentResolver().delete(Uri.parse("content://com.gathin.tvhome.theme/wallpapers"), null, null);
            getContentResolver().delete(Uri.parse("content://com.gathin.tvhome.theme/wallpaper.jpg"), null, null);
            getContentResolver().delete(Uri.parse("content://com.gathin.tvhome.theme/config.json"), null, null);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("gallery_count", 0).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean uploadTelegramPhoto(String token, long chatId, File jpegFile, String caption) {
        String boundary = "----TvDropSnap" + System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://api.telegram.org/bot" + token + "/sendPhoto").openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            try (OutputStream os = conn.getOutputStream();
                 java.io.FileInputStream fis = new java.io.FileInputStream(jpegFile)) {
                String head = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"chat_id\"\r\n\r\n"
                        + chatId + "\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"caption\"\r\n\r\n"
                        + caption + "\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"photo\"; filename=\"tv.jpg\"\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n";
                os.write(head.getBytes(StandardCharsets.UTF_8));
                byte[] buf = new byte[16 * 1024];
                int r;
                while ((r = fis.read(buf)) >= 0) os.write(buf, 0, r);
                os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
            int code = conn.getResponseCode();
            InputStream is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (is != null) readAll(is);
            return code >= 200 && code < 300;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean setLauncherWallpaper(File imageFile) {
        try {
            Uri uri = Uri.parse("content://com.gathin.tvhome.theme/wallpaper.jpg");
            try (java.io.FileInputStream in = new java.io.FileInputStream(imageFile);
                 OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) return false;
                byte[] buf = new byte[16 * 1024];
                int r;
                while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
                out.flush();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean resetLauncherWallpaper() {
        try {
            Uri uri = Uri.parse("content://com.gathin.tvhome.theme/wallpaper.jpg");
            getContentResolver().delete(uri, null, null);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void openHomeForWallpaper() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(home);
        } catch (Exception ignored) {
        }
    }

    private void bringTvDropToFront() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void openUrlOnTv(String url) {
        if (DropStore.hasUi()) {
            DropStore.requestOpenLink(url);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    private File downloadTelegramFile(String token, String fileId, String ext) {
        try {
            String metaRes = httpGet("https://api.telegram.org/bot" + token + "/getFile?file_id=" + Uri.encode(fileId), 15000);
            JSONObject meta = new JSONObject(metaRes);
            if (!meta.optBoolean("ok")) return null;
            JSONObject result = meta.optJSONObject("result");
            if (result == null) return null;
            String filePath = result.optString("file_path", "");
            long fileSize = result.optLong("file_size", 0);
            if (filePath.isEmpty() || fileSize > MAX_MEDIA_BYTES) return null;

            String dlUrl = "https://api.telegram.org/file/bot" + token + "/" + filePath;
            File out = new File(getCacheDir(), "drop_tg_" + System.currentTimeMillis() + "_" + mediaSeq.getAndIncrement() + ext);
            HttpURLConnection conn = (HttpURLConnection) new URL(dlUrl).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(25000);
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[16 * 1024];
                int total = 0;
                int r;
                while ((r = in.read(buf)) >= 0) {
                    total += r;
                    if (total > MAX_MEDIA_BYTES) {
                        fos.close();
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                        return null;
                    }
                    fos.write(buf, 0, r);
                }
                fos.flush();
                return out;
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void replyAsync(String token, long chatId, String text) {
        new Thread(() -> reply(token, chatId, text), "tvdrop-reply").start();
    }

    private void reply(String token, long chatId, String text) {
        try {
            JSONObject body = new JSONObject();
            body.put("chat_id", chatId);
            body.put("text", text);
            httpPostJson("https://api.telegram.org/bot" + token + "/sendMessage", body.toString());
        } catch (Exception ignored) {
        }
    }

    private static String httpGet(String urlStr, int readTimeoutMs) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(readTimeoutMs);
        conn.setRequestMethod("GET");
        try {
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (stream == null) return "";
            return readAll(stream);
        } finally {
            conn.disconnect();
        }
    }

    private static void httpPostJson(String urlStr, String json) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(12000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
            os.flush();
        }
        try {
            InputStream is = conn.getResponseCode() < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (is != null) readAll(is);
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream stream = new BufferedInputStream(in);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = stream.read(buf)) >= 0) out.write(buf, 0, r);
            return out.toString("UTF-8");
        }
    }

    private static long parseDurationSeconds(String raw) {
        String s = raw.trim().toLowerCase(Locale.US);
        try {
            if (s.endsWith("s")) return Long.parseLong(s.substring(0, s.length() - 1));
            if (s.endsWith("m")) return Long.parseLong(s.substring(0, s.length() - 1)) * 60L;
            if (s.endsWith("h")) return Long.parseLong(s.substring(0, s.length() - 1)) * 3600L;
            return Long.parseLong(s) * 60L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private static ParsedMood extractMood(String text, int fallback) {
        if (text == null || text.isEmpty()) return new ParsedMood("", fallback);
        int chosen = fallback;
        String out = text;
        for (int i = 0; i < DropItem.MOOD_NAMES.length; i++) {
            String tag = "#" + DropItem.MOOD_NAMES[i].toLowerCase(Locale.US);
            String lower = out.toLowerCase(Locale.US);
            int idx = lower.indexOf(tag);
            if (idx >= 0) {
                chosen = i;
                out = (out.substring(0, idx) + out.substring(idx + tag.length())).trim();
            }
        }
        return new ParsedMood(out.replaceAll("  +", " ").trim(), chosen);
    }

    private static String trimLen(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static void sleepQuiet(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private static final class ParsedMood {
        final String text;
        final int mood;
        ParsedMood(String text, int mood) {
            this.text = text;
            this.mood = mood;
        }
    }
}
