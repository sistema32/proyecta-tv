package com.limelight.proyecta;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.preference.PreferenceManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import java.util.UUID;

/**
 * Receiver settings (room name, stable id) and the one-time switch of the
 * stream settings from gaming defaults to presentation/productivity defaults.
 */
public class ReceiverPrefs {
    private static final String FILE = "proyecta_receiver";
    private static final String KEY_NAME = "receiver_name";
    private static final String KEY_ID = "receiver_id";
    private static final String KEY_DEFAULTS_APPLIED = "productivity_defaults_v1";

    private final Context context;
    private final SharedPreferences prefs;

    public ReceiverPrefs(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public String getName() {
        String name = prefs.getString(KEY_NAME, null);
        if (name == null || name.trim().isEmpty()) {
            name = Build.MODEL != null ? Build.MODEL : "Android TV";
        }
        return name;
    }

    public void setName(String name) {
        prefs.edit().putString(KEY_NAME, name.trim()).apply();
    }

    public synchronized String getReceiverId() {
        String id = prefs.getString(KEY_ID, null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_ID, id).apply();
        }
        return id;
    }

    /**
     * Applies productivity-oriented stream settings once, on first launch.
     * Users can still change them afterwards in the advanced settings.
     *
     * Text and still images matter more than input latency here, so we stream
     * at the TV's native resolution (no scaling blur on text), use a generous
     * bitrate, and prefer smooth frame pacing over minimum latency.
     */
    public void applyProductivityDefaultsOnce() {
        if (prefs.getBoolean(KEY_DEFAULTS_APPLIED, false)) {
            return;
        }

        SharedPreferences stream = PreferenceManager.getDefaultSharedPreferences(context);
        String resolution = nativeResolution();
        int bitrateKbps = resolution.equals("3840x2160") ? 40000 : 20000;

        stream.edit()
                .putString("list_resolution", resolution)
                .putString("list_fps", "60")
                .putInt("seekbar_bitrate_kbps", bitrateKbps)
                .putString("frame_pacing", "balanced")
                // Game-specific options that make no sense for a desktop
                .putBoolean("checkbox_enable_sops", false)
                .putBoolean("checkbox_show_onscreen_controls", false)
                // Play audio on the TV (videos in presentations), not on the PC
                .putBoolean("checkbox_host_audio", false)
                // Avoid "poor connection" toasts covering slides
                .putBoolean("checkbox_disable_warnings", true)
                .apply();

        prefs.edit().putBoolean(KEY_DEFAULTS_APPLIED, true).apply();
    }

    private String nativeResolution() {
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            Display display = wm.getDefaultDisplay();
            int w;
            int h;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // Physical mode, not the (often 1080p) UI size
                Display.Mode mode = display.getMode();
                w = mode.getPhysicalWidth();
                h = mode.getPhysicalHeight();
            } else {
                DisplayMetrics m = new DisplayMetrics();
                display.getRealMetrics(m);
                w = m.widthPixels;
                h = m.heightPixels;
            }
            int longSide = Math.max(w, h);
            if (longSide >= 3840) {
                return "3840x2160";
            } else if (longSide >= 2560) {
                return "2560x1440";
            } else if (longSide >= 1920) {
                return "1920x1080";
            } else {
                return "1280x720";
            }
        } catch (RuntimeException e) {
            return "1920x1080";
        }
    }
}
