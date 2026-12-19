package com.suraj.tvdrop;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Persists scheduled one-shot (/remind HH:MM msg) and daily (/daily HH:MM msg) reminders
 * in SharedPreferences so they survive TV reboots.
 */
final class ReminderStore {
    static final class Reminder {
        final int id;
        final int hour;
        final int minute;
        final boolean daily;
        final String message;
        String lastFiredDay; // yyyy-MM-dd so we never double-fire in the same minute/day

        Reminder(int id, int hour, int minute, boolean daily, String message, String lastFiredDay) {
            this.id = id;
            this.hour = hour;
            this.minute = minute;
            this.daily = daily;
            this.message = message;
            this.lastFiredDay = lastFiredDay == null ? "" : lastFiredDay;
        }

        String timeLabel() {
            return String.format(Locale.US, "%02d:%02d", hour, minute);
        }
    }

    private static final String PREFS = "tvdrop_reminders";
    private static final String KEY_LIST = "list";
    private static final String KEY_NEXT_ID = "next_id";

    private ReminderStore() {}

    static synchronized Reminder add(Context ctx, int hour, int minute, boolean daily, String message) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int id = p.getInt(KEY_NEXT_ID, 1);
        List<Reminder> list = load(ctx);
        Reminder r = new Reminder(id, hour, minute, daily, message, "");
        list.add(r);
        save(ctx, list, id + 1);
        return r;
    }

    static synchronized List<Reminder> load(Context ctx) {
        List<Reminder> out = new ArrayList<>();
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = p.getString(KEY_LIST, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Reminder(
                        o.getInt("id"),
                        o.getInt("hour"),
                        o.getInt("minute"),
                        o.optBoolean("daily", false),
                        o.optString("message", ""),
                        o.optString("lastFiredDay", "")
                ));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static synchronized boolean delete(Context ctx, int id) {
        List<Reminder> list = load(ctx);
        boolean removed = list.removeIf(r -> r.id == id);
        if (removed) {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            save(ctx, list, p.getInt(KEY_NEXT_ID, 1));
        }
        return removed;
    }

    static synchronized void clearAll(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        save(ctx, new ArrayList<>(), p.getInt(KEY_NEXT_ID, 1));
    }

    /** Returns reminders due right now and updates/removes them atomically. */
    static synchronized List<Reminder> popDue(Context ctx) {
        Calendar cal = Calendar.getInstance();
        int h = cal.get(Calendar.HOUR_OF_DAY);
        int m = cal.get(Calendar.MINUTE);
        String today = String.format(Locale.US, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));

        List<Reminder> list = load(ctx);
        List<Reminder> due = new ArrayList<>();
        List<Reminder> keep = new ArrayList<>();
        boolean dirty = false;

        for (Reminder r : list) {
            if (r.hour == h && r.minute == m && !today.equals(r.lastFiredDay)) {
                due.add(r);
                dirty = true;
                if (r.daily) {
                    r.lastFiredDay = today;
                    keep.add(r);
                }
            } else {
                keep.add(r);
            }
        }
        if (dirty) {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            save(ctx, keep, p.getInt(KEY_NEXT_ID, 1));
        }
        return due;
    }

    static String formatList(Context ctx) {
        List<Reminder> list = load(ctx);
        if (list.isEmpty()) return "No reminders set.\nUse /remind 20:30 Medicine or /daily 08:00 Good morning";
        StringBuilder sb = new StringBuilder("Saved Reminders:\n");
        for (Reminder r : list) {
            sb.append("#").append(r.id).append(" · ")
                    .append(r.timeLabel())
                    .append(r.daily ? " (daily)" : " (once)")
                    .append(" — ").append(r.message).append('\n');
        }
        sb.append("\nDelete: /delremind <id>  or  /delremind all");
        return sb.toString().trim();
    }

    private static void save(Context ctx, List<Reminder> list, int nextId) {
        JSONArray arr = new JSONArray();
        for (Reminder r : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("hour", r.hour);
                o.put("minute", r.minute);
                o.put("daily", r.daily);
                o.put("message", r.message);
                o.put("lastFiredDay", r.lastFiredDay);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LIST, arr.toString())
                .putInt(KEY_NEXT_ID, nextId)
                .apply();
    }
}
