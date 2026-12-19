package com.suraj.tvdrop;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared session + persistent pin store so local Wi-Fi (DropServer) and
 * owner Telegram bot (TelegramService) stay synchronized across activity opens and reboots.
 */
final class DropStore {
    interface UiListener {
        void onStoreChanged(String toastMessage, boolean isNewItem);
        void onOpenLinkRequested(String url);
        void onMinimizeRequested();
    }

    private static final int MAX_HISTORY = 16;
    private static final String PREFS = "tvdrop_state";
    private static final String KEY_PINS = "pins_json";
    private static final String KEY_GUESTS_LOCKED = "guests_locked";
    private static final String KEY_WIFI_SSID = "wifi_ssid";
    private static final String KEY_WIFI_PASS = "wifi_pass";

    private static final List<DropItem> history = new ArrayList<>();
    private static final List<String> djQueue = new ArrayList<>();
    private static int currentIndex = -1;
    private static int mood = 0;
    private static boolean showCornerQr = true;
    private static boolean timerChimed = false;
    private static boolean initialized = false;
    private static boolean guestsLocked = false;
    private static boolean slideshowOn = false;
    private static int slideshowSec = 10;
    private static UiListener uiListener;
    private static volatile String lastLocalUrl = "";

    private DropStore() {}

    static synchronized void ensureInitialized(Context ctx) {
        if (initialized) return;
        initialized = true;
        Context app = ctx.getApplicationContext();
        SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        guestsLocked = p.getBoolean(KEY_GUESTS_LOCKED, false);

        String raw = p.getString(KEY_PINS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String type = o.optString("type", "NOTE");
                int m = o.optInt("mood", 0);
                if ("PHOTO".equals(type)) {
                    String path = o.optString("photoPath", "");
                    if (!path.isEmpty() && new File(path).exists()) {
                        history.add(DropItem.pinnedPhoto(path, o.optString("title", ""), m));
                    }
                } else {
                    history.add(DropItem.pinnedNote(o.optString("title", ""), o.optString("subtitle", ""), m));
                }
            }
        } catch (Exception ignored) {
        }
        // Restore the latest pinned item straight onto the screen after a TV restart.
        if (!history.isEmpty() && currentIndex < 0) {
            currentIndex = history.size() - 1;
            mood = history.get(currentIndex).mood;
        }
    }

    static synchronized void setUiListener(UiListener listener) {
        uiListener = listener;
    }

    static void setLastLocalUrl(String url) {
        lastLocalUrl = url == null ? "" : url;
    }

    static String getLastLocalUrl() {
        return lastLocalUrl;
    }

    static synchronized boolean isGuestsLocked() {
        return guestsLocked;
    }

    static synchronized void setGuestsLocked(Context ctx, boolean locked) {
        guestsLocked = locked;
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_GUESTS_LOCKED, locked).apply();
        notifyUi(locked ? "Guest Wi-Fi drops locked" : "Guest Wi-Fi drops unlocked", false);
    }

    static synchronized boolean isSlideshowOn() {
        return slideshowOn;
    }

    static synchronized int getSlideshowSec() {
        return slideshowSec;
    }

    static synchronized void setSlideshow(boolean on, int seconds) {
        slideshowOn = on;
        if (seconds >= 3 && seconds <= 300) {
            slideshowSec = seconds;
        }
        if (on && countPhotos() > 0) {
            if (currentIndex < 0 || history.get(currentIndex).type != DropItem.Type.PHOTO) {
                stepNextPhoto();
                return;
            }
        }
        notifyUi(on ? ("Slideshow ON (" + slideshowSec + "s)") : "Slideshow OFF", false);
    }

    static synchronized int countPhotos() {
        int c = 0;
        for (DropItem d : history) {
            if (d.type == DropItem.Type.PHOTO) c++;
        }
        return c;
    }

    static synchronized boolean stepNextPhoto() {
        if (history.isEmpty() || countPhotos() == 0) return false;
        int n = history.size();
        for (int offset = 1; offset <= n; offset++) {
            int idx = ((currentIndex < 0 ? -1 : currentIndex) + offset) % n;
            if (history.get(idx).type == DropItem.Type.PHOTO) {
                currentIndex = idx;
                mood = history.get(idx).mood;
                notifyUi(null, true);
                return true;
            }
        }
        return false;
    }

    static synchronized void addItem(DropItem item, String toastMessage) {
        if (history.size() >= MAX_HISTORY) {
            // Prefer evicting the oldest NON-pinned item
            int evictIdx = -1;
            for (int i = 0; i < history.size(); i++) {
                if (!history.get(i).pinned) {
                    evictIdx = i;
                    break;
                }
            }
            if (evictIdx < 0) evictIdx = 0;
            DropItem dropped = history.remove(evictIdx);
            if (dropped.photoPath != null && !dropped.pinned) {
                //noinspection ResultOfMethodCallIgnored
                new File(dropped.photoPath).delete();
            }
        }
        history.add(item);
        currentIndex = history.size() - 1;
        mood = item.mood;
        if (item.type == DropItem.Type.TIMER) {
            timerChimed = false;
        }
        notifyUi(toastMessage, true);
    }

    static synchronized boolean pinCurrent(Context ctx) {
        DropItem cur = getCurrent();
        if (cur == null || cur.type == DropItem.Type.TIMER || cur.type == DropItem.Type.WIFI) {
            return false;
        }
        if (cur.pinned) {
            return true;
        }
        if (cur.type == DropItem.Type.PHOTO && cur.photoPath != null) {
            File pinsDir = new File(ctx.getFilesDir(), "pins");
            //noinspection ResultOfMethodCallIgnored
            pinsDir.mkdirs();
            File src = new File(cur.photoPath);
            if (!src.exists()) return false;
            File dst = new File(pinsDir, "pin_" + System.currentTimeMillis() + ".img");
            if (!copyFile(src, dst)) return false;
            DropItem replacement = DropItem.pinnedPhoto(dst.getAbsolutePath(), cur.title, cur.mood);
            history.set(currentIndex, replacement);
        } else {
            cur.pinned = true;
        }
        persistPins(ctx);
        notifyUi("Pinned across reboots", false);
        return true;
    }

    static synchronized boolean unpinCurrent(Context ctx) {
        DropItem cur = getCurrent();
        if (cur == null || !cur.pinned) return false;
        cur.pinned = false;
        if (cur.photoPath != null && cur.photoPath.contains("/pins/")) {
            // Delete from pins dir when removed later; keep readable for current session
        }
        persistPins(ctx);
        notifyUi("Unpinned", false);
        return true;
    }

    static synchronized String listPinsSummary() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (int i = 0; i < history.size(); i++) {
            DropItem d = history.get(i);
            if (d.pinned) {
                n++;
                sb.append("• ").append(d.type.name()).append(": ")
                        .append(d.title.isEmpty() ? "(photo)" : d.title).append('\n');
            }
        }
        if (n == 0) return "No pinned items yet. Send a note or photo, then send /pin.";
        return "Pinned items (" + n + "):\n" + sb.toString().trim();
    }

    static synchronized int countPins() {
        int n = 0;
        for (DropItem d : history) if (d.pinned) n++;
        return n;
    }

    private static void persistPins(Context ctx) {
        JSONArray arr = new JSONArray();
        for (DropItem d : history) {
            if (!d.pinned) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("type", d.type.name());
                o.put("title", d.title);
                o.put("subtitle", d.subtitle);
                o.put("mood", d.mood);
                if (d.photoPath != null) o.put("photoPath", d.photoPath);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PINS, arr.toString()).apply();
    }

    static synchronized void saveGuestWifi(Context ctx, String ssid, String password) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_WIFI_SSID, ssid == null ? "" : ssid)
                .putString(KEY_WIFI_PASS, password == null ? "" : password)
                .apply();
    }

    static synchronized String[] loadGuestWifi(Context ctx) {
        SharedPreferences p = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ssid = p.getString(KEY_WIFI_SSID, "");
        String pass = p.getString(KEY_WIFI_PASS, "");
        if (ssid.isEmpty()) return null;
        return new String[]{ ssid, pass };
    }

    static synchronized DropItem getCurrent() {
        if (currentIndex < 0 || currentIndex >= history.size()) return null;
        return history.get(currentIndex);
    }

    static synchronized int getCurrentIndex() {
        return currentIndex;
    }

    static synchronized int getCount() {
        return history.size();
    }

    static synchronized int getMood() {
        return mood;
    }

    static synchronized void setMood(int m, String toastMessage) {
        mood = DropItem.clampMood(m);
        notifyUi(toastMessage, false);
    }

    static synchronized int cycleMood() {
        mood = (mood + 1) % DropItem.MOODS.length;
        notifyUi("Mood: " + DropItem.MOOD_NAMES[mood], false);
        return mood;
    }

    static synchronized boolean isShowCornerQr() {
        return showCornerQr;
    }

    static synchronized void toggleCornerQr() {
        showCornerQr = !showCornerQr;
        notifyUi(null, false);
    }

    static synchronized boolean isTimerChimed() {
        return timerChimed;
    }

    static synchronized void setTimerChimed(boolean chimed) {
        timerChimed = chimed;
    }

    static synchronized void stepHistory(int delta) {
        if (history.isEmpty()) return;
        slideshowOn = false;
        if (currentIndex < 0) {
            currentIndex = history.size() - 1;
        } else {
            currentIndex = (currentIndex + delta + history.size()) % history.size();
        }
        mood = history.get(currentIndex).mood;
        notifyUi(null, false);
    }

    static synchronized void clearToLobby(String toastMessage) {
        currentIndex = -1;
        slideshowOn = false;
        showCornerQr = true;
        notifyUi(toastMessage, false);
    }

    static synchronized void requestOpenLink(String url) {
        UiListener l = uiListener;
        if (l != null) l.onOpenLinkRequested(url);
    }

    static synchronized void requestMinimize() {
        UiListener l = uiListener;
        if (l != null) l.onMinimizeRequested();
    }

    static synchronized String enqueueLink(String url) {
        if (djQueue.size() >= 30) return null;
        djQueue.add(url);
        notifyUi("Added to DJ Queue (#" + djQueue.size() + ")", false);
        return url;
    }

    static synchronized String popNextLink() {
        if (djQueue.isEmpty()) return null;
        return djQueue.remove(0);
    }

    static synchronized int getQueueSize() {
        return djQueue.size();
    }

    static synchronized void clearQueue() {
        djQueue.clear();
        notifyUi("DJ Queue cleared", false);
    }

    static synchronized String formatQueue() {
        if (djQueue.isEmpty()) return "DJ Queue is empty. Guests can queue links from the QR page, or send /queue <url>.";
        StringBuilder sb = new StringBuilder("Party DJ Queue (" + djQueue.size() + "):\n");
        for (int i = 0; i < djQueue.size(); i++) {
            sb.append(i + 1).append(". ").append(djQueue.get(i)).append('\n');
        }
        return sb.toString().trim();
    }

    static synchronized String getSummary() {
        DropItem cur = getCurrent();
        if (cur == null) return "Lobby (waiting)";
        return cur.type.name() + (cur.pinned ? " [PIN]" : "") + ": " + cur.title;
    }

    static synchronized boolean hasUi() {
        return uiListener != null;
    }

    private static void notifyUi(String toastMessage, boolean isNewItem) {
        UiListener l = uiListener;
        if (l != null) l.onStoreChanged(toastMessage, isNewItem);
    }

    private static boolean copyFile(File src, File dst) {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16 * 1024];
            int r;
            while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
            out.flush();
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
