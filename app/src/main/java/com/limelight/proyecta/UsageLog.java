package com.limelight.proyecta;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * How much the TV is used, per day, kept only on the TV (nothing is sent to the Internet): how
 * many times a computer cast, for how many minutes, and how many presentations of files.
 * For IT to decide where more TVs are needed. Days older than MAX_DAYS are dropped.
 */
final class UsageLog {
    static final int MAX_DAYS = 60;

    static final class Day {
        int casts;
        int minutes;
        int shows;
    }

    private final JSONObject days;

    UsageLog(String json) {
        JSONObject o;
        try {
            o = json == null || json.isEmpty() ? new JSONObject() : new JSONObject(json);
        } catch (JSONException e) {
            o = new JSONObject();
        }
        days = o;
    }

    private JSONObject day(String date) {
        JSONObject d = days.optJSONObject(date);
        if (d == null) {
            d = new JSONObject();
            try {
                days.put(date, d);
            } catch (JSONException ignored) {}
            trim();
        }
        return d;
    }

    private static void add(JSONObject d, String key, int n) {
        try {
            d.put(key, d.optInt(key, 0) + n);
        } catch (JSONException ignored) {}
    }

    synchronized void cast(String date) {
        add(day(date), "casts", 1);
    }

    synchronized void minutes(String date, int minutes) {
        if (minutes > 0) {
            add(day(date), "minutes", minutes);
        }
    }

    synchronized void show(String date) {
        add(day(date), "shows", 1);
    }

    /** Totals over the given dates (yyyy-MM-dd). */
    synchronized Day total(List<String> dates) {
        Day t = new Day();
        for (String date : dates) {
            JSONObject d = days.optJSONObject(date);
            if (d != null) {
                t.casts += d.optInt("casts", 0);
                t.minutes += d.optInt("minutes", 0);
                t.shows += d.optInt("shows", 0);
            }
        }
        return t;
    }

    private void trim() {
        List<String> keys = new ArrayList<>();
        java.util.Iterator<String> it = days.keys();
        while (it.hasNext()) {
            keys.add(it.next());
        }
        Collections.sort(keys);
        for (int i = 0; i < keys.size() - MAX_DAYS; i++) {
            days.remove(keys.get(i));
        }
    }

    synchronized String toJson() {
        return days.toString();
    }

    static String date(long millis) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date(millis));
    }

    /** The last n dates up to and including today's. */
    static List<String> lastDays(long now, int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(date(now - i * 86_400_000L));
        }
        return out;
    }
}
