package com.suraj.tvdrop;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Fetches live weather & US AQI from Open-Meteo (free, no API key required) for /brief and /hud weather.
 */
final class WeatherFetcher {
    private static final String PREFS = "tvdrop_weather";
    private static final String KEY_CITY = "city";
    private static final String KEY_LAT = "lat";
    private static final String KEY_LON = "lon";

    static final class Report {
        final String city;
        final String headline;   // e.g. "29°C · Partly Cloudy"
        final String details;    // e.g. "Feels 31° · High 32° / Low 21° · US AQI 74 (Moderate)"
        final String shortHud;   // e.g. "29°C · AQI 74"

        Report(String city, String headline, String details, String shortHud) {
            this.city = city;
            this.headline = headline;
            this.details = details;
            this.shortHud = shortHud;
        }
    }

    private WeatherFetcher() {}

    static boolean setCity(Context ctx, String cityQuery) {
        try {
            String url = "https://geocoding-api.open-meteo.com/v1/search?name="
                    + Uri.encode(cityQuery.trim()) + "&count=1&language=en&format=json";
            JSONObject json = new JSONObject(httpGet(url));
            JSONArray results = json.optJSONArray("results");
            if (results == null || results.length() == 0) return false;
            JSONObject first = results.getJSONObject(0);
            String name = first.optString("name", cityQuery.trim());
            String country = first.optString("country", "");
            double lat = first.getDouble("latitude");
            double lon = first.getDouble("longitude");
            String label = country.isEmpty() ? name : (name + ", " + country);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_CITY, label)
                    .putString(KEY_LAT, String.valueOf(lat))
                    .putString(KEY_LON, String.valueOf(lon))
                    .apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static String getSavedCity(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CITY, "");
    }

    static Report fetch(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String city = p.getString(KEY_CITY, "");
        String lat = p.getString(KEY_LAT, "");
        String lon = p.getString(KEY_LON, "");
        if (city.isEmpty() || lat.isEmpty() || lon.isEmpty()) return null;
        try {
            String wUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                    + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code"
                    + "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1";
            JSONObject w = new JSONObject(httpGet(wUrl));
            JSONObject cur = w.getJSONObject("current");
            int temp = (int) Math.round(cur.getDouble("temperature_2m"));
            int feels = (int) Math.round(cur.getDouble("apparent_temperature"));
            int hum = (int) Math.round(cur.optDouble("relative_humidity_2m", 0));
            String cond = describeCode(cur.optInt("weather_code", 0));

            String hl = temp + "°C · " + cond;
            StringBuilder det = new StringBuilder();
            det.append("Feels ").append(feels).append("°");
            if (hum > 0) det.append(" · Humidity ").append(hum).append("%");

            JSONObject daily = w.optJSONObject("daily");
            if (daily != null) {
                JSONArray mx = daily.optJSONArray("temperature_2m_max");
                JSONArray mn = daily.optJSONArray("temperature_2m_min");
                if (mx != null && mn != null && mx.length() > 0 && mn.length() > 0) {
                    det.append(" · H ").append((int) Math.round(mx.getDouble(0)))
                            .append("° / L ").append((int) Math.round(mn.getDouble(0))).append("°");
                }
            }

            String shortAqi = "";
            try {
                String aUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + lat
                        + "&longitude=" + lon + "&current=us_aqi";
                JSONObject aq = new JSONObject(httpGet(aUrl));
                int aqi = aq.getJSONObject("current").getInt("us_aqi");
                det.append(" · US AQI ").append(aqi).append(" (").append(aqiLabel(aqi)).append(")");
                shortAqi = " · AQI " + aqi;
            } catch (Exception ignored) {
            }

            return new Report(city, hl, det.toString(), temp + "°C " + cond + shortAqi);
        } catch (Exception e) {
            return null;
        }
    }

    private static String aqiLabel(int aqi) {
        if (aqi <= 50) return "Good";
        if (aqi <= 100) return "Moderate";
        if (aqi <= 150) return "Sensitive";
        if (aqi <= 200) return "Unhealthy";
        if (aqi <= 300) return "Very Unhealthy";
        return "Hazardous";
    }

    private static String describeCode(int code) {
        if (code == 0) return "Clear";
        if (code == 1 || code == 2) return "Partly Cloudy";
        if (code == 3) return "Cloudy";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code >= 61 && code <= 67) return "Rain";
        if (code >= 71 && code <= 77) return "Snow";
        if (code >= 80 && code <= 82) return "Showers";
        if (code >= 95) return "Thunderstorm";
        return String.format(Locale.US, "Code %d", code);
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        conn.setRequestMethod("GET");
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
            return out.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }
}
