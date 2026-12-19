package com.suraj.tvdrop;

/**
 * A single item beamed to the TV: note, photo, live countdown timer, or Guest Wi-Fi QR card.
 */
final class DropItem {
    enum Type { NOTE, PHOTO, TIMER, WIFI, ALERT, AMBIENCE }

    static final String[] MOOD_NAMES = { "Midnight", "Aurora", "Sunset", "Ember", "Obsidian" };
    // [baseBg, glowPrimary, glowSecondary, accent]
    static final int[][] MOODS = {
            { 0xFF070C18, 0xFF2858B8, 0xFF4A2C8A, 0xFF6EB2FF }, // Midnight
            { 0xFF041316, 0xFF0D7C72, 0xFF3E3B92, 0xFF4FD1C5 }, // Aurora
            { 0xFF180914, 0xFFB83A5E, 0xFFD97B2E, 0xFFFF9E7D }, // Sunset
            { 0xFF160906, 0xFFB5411F, 0xFF6E1E14, 0xFFFF8C5A }, // Ember
            { 0xFF050507, 0xFF24262E, 0xFF14161C, 0xFFE6EAF2 }, // Obsidian
    };

    final Type type;
    final String title;
    final String subtitle;
    final String photoPath;   // non-null for PHOTO
    final String wifiPayload; // non-null for WIFI (WIFI:T:WPA;S:...;P:...;;)
    final long durationMs;    // for TIMER
    final long endTimeMs;     // for TIMER (epoch ms)
    final long expiresAtMs;   // for auto-expiring NOTE (/away), 0 = never
    final int mood;
    final long createdAtMs;
    boolean pinned;

    private DropItem(Type type, String title, String subtitle, String photoPath,
                     String wifiPayload, long durationMs, long endTimeMs, long expiresAtMs,
                     int mood, boolean pinned) {
        this.type = type;
        this.title = title == null ? "" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.photoPath = photoPath;
        this.wifiPayload = wifiPayload;
        this.durationMs = durationMs;
        this.endTimeMs = endTimeMs;
        this.expiresAtMs = expiresAtMs;
        this.mood = clampMood(mood);
        this.createdAtMs = System.currentTimeMillis();
        this.pinned = pinned;
    }

    static DropItem note(String title, String subtitle, int mood) {
        return new DropItem(Type.NOTE, title, subtitle, null, null, 0, 0, 0, mood, false);
    }

    static DropItem expiringNote(String title, String subtitle, long durationMs, int mood) {
        return new DropItem(Type.NOTE, title, subtitle, null, null, durationMs, 0,
                System.currentTimeMillis() + durationMs, mood, false);
    }

    static DropItem pinnedNote(String title, String subtitle, int mood) {
        return new DropItem(Type.NOTE, title, subtitle, null, null, 0, 0, 0, mood, true);
    }

    static DropItem photo(String path, String caption, int mood) {
        return new DropItem(Type.PHOTO, caption, "", path, null, 0, 0, 0, mood, false);
    }

    static DropItem pinnedPhoto(String path, String caption, int mood) {
        return new DropItem(Type.PHOTO, caption, "", path, null, 0, 0, 0, mood, true);
    }

    static DropItem timer(String label, long durationMs, int mood) {
        long now = System.currentTimeMillis();
        return new DropItem(Type.TIMER, label, "", null, null, durationMs, now + durationMs, 0, mood, false);
    }

    static DropItem alert(String headline, String subtitle) {
        return new DropItem(Type.ALERT, headline, subtitle, null, null, 0, 0, 0, 3, false);
    }

    static DropItem ambience(String scene) {
        return new DropItem(Type.AMBIENCE, scene, "", null, null, 0, 0, 0, 0, false);
    }

    static DropItem wifi(String ssid, String password, int mood) {
        String enc = (password == null || password.isEmpty()) ? "nopass" : "WPA";
        String payload = "WIFI:T:" + enc + ";S:" + escapeWifi(ssid) + ";"
                + ("WPA".equals(enc) ? "P:" + escapeWifi(password) + ";" : "") + ";";
        String sub = ("WPA".equals(enc) ? "Password: " + password : "Open Wi-Fi (no password)");
        return new DropItem(Type.WIFI, ssid, sub, null, payload, 0, 0, 0, mood, false);
    }

    private static String escapeWifi(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:");
    }

    static int clampMood(int m) {
        if (m < 0 || m >= MOODS.length) return 0;
        return m;
    }

    static int moodByName(String name) {
        if (name == null) return -1;
        for (int i = 0; i < MOOD_NAMES.length; i++) {
            if (MOOD_NAMES[i].equalsIgnoreCase(name.trim())) return i;
        }
        return -1;
    }
}
