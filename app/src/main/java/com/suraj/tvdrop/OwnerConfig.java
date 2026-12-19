package com.suraj.tvdrop;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Runtime-configurable owner Telegram credentials stored in private SharedPreferences.
 * Falls back to BuildConfig defaults (if compiled with telegram.local.properties).
 * Lets the owner rotate a revoked Bot Token or Owner ID directly from the local Wi-Fi
 * QR page without rebuilding or reinstalling the APK.
 */
final class OwnerConfig {
    private static final String PREFS = "tvdrop_owner_creds";
    private static final String KEY_TOKEN = "bot_token";
    private static final String KEY_OWNER_ID = "owner_id";
    private static final String KEY_OVERRIDDEN = "overridden";

    private OwnerConfig() {}

    static String getToken(Context ctx) {
        SharedPreferences p = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean(KEY_OVERRIDDEN, false)) {
            return p.getString(KEY_TOKEN, "").trim();
        }
        return BuildConfig.TG_BOT_TOKEN == null ? "" : BuildConfig.TG_BOT_TOKEN.trim();
    }

    static long getOwnerId(Context ctx) {
        SharedPreferences p = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean(KEY_OVERRIDDEN, false)) {
            return p.getLong(KEY_OWNER_ID, 0L);
        }
        return BuildConfig.TG_OWNER_ID;
    }

    static boolean isConfigured(Context ctx) {
        return !getToken(ctx).isEmpty() && getOwnerId(ctx) > 0L;
    }

    static void save(Context ctx, String token, long ownerId) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_OVERRIDDEN, true)
                .putString(KEY_TOKEN, token == null ? "" : token.trim())
                .putLong(KEY_OWNER_ID, Math.max(0L, ownerId))
                .apply();
    }

    static void clear(Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_OVERRIDDEN, true)
                .putString(KEY_TOKEN, "")
                .putLong(KEY_OWNER_ID, 0L)
                .apply();
    }

    /** Returns a masked tail (e.g. "••••••abcd") — never exposes the full token over HTTP. */
    static String getMaskedToken(Context ctx) {
        String t = getToken(ctx);
        if (t.isEmpty()) return "";
        if (t.length() <= 6) return "••••••";
        return "••••••" + t.substring(t.length() - 4);
    }
}
