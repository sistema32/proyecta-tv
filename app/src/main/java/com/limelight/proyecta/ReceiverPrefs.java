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

    public enum Quality { SHARP, SMOOTH, SLOW_NETWORK }

    private static final String KEY_QUALITY = "quality";
    private static final String KEY_ALLOW_TAKEOVER = "allow_takeover";

    public Quality getQuality() {
        try {
            return Quality.valueOf(prefs.getString(KEY_QUALITY, Quality.SHARP.name()));
        } catch (IllegalArgumentException e) {
            return Quality.SHARP;
        }
    }

    /**
     * Writes a quality preset into Moonlight's stream settings. The user can
     * still fine-tune them afterwards in the advanced picture settings.
     */
    public void setQuality(Quality quality) {
        SharedPreferences stream = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor e = stream.edit();
        switch (quality) {
            case SMOOTH:
                e.putString("list_resolution", "1920x1080")
                        .putString("list_fps", "60")
                        .putInt("seekbar_bitrate_kbps", 30000)
                        .putString("frame_pacing", "smoothness");
                break;
            case SLOW_NETWORK:
                e.putString("list_resolution", "1280x720")
                        .putString("list_fps", "30")
                        .putInt("seekbar_bitrate_kbps", 6000)
                        .putString("frame_pacing", "balanced");
                break;
            case SHARP:
            default:
                // Native resolution avoids scaling blur on text
                String resolution = nativeResolution();
                e.putString("list_resolution", resolution)
                        .putString("list_fps", "60")
                        .putInt("seekbar_bitrate_kbps", resolution.equals("3840x2160") ? 40000 : 20000)
                        .putString("frame_pacing", "balanced");
                break;
        }
        e.apply();
        prefs.edit().putString(KEY_QUALITY, quality.name()).apply();
    }

    /** True when sound plays on the TV, false when it stays on the computer. */
    public boolean isAudioOnTv() {
        return !PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("checkbox_host_audio", false);
    }

    public void setAudioOnTv(boolean onTv) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean("checkbox_host_audio", !onTv).apply();
    }

    /** Whether a new computer may replace the one currently being shown. Off by default. */
    public boolean isTakeoverAllowed() {
        return prefs.getBoolean(KEY_ALLOW_TAKEOVER, false);
    }

    public void setTakeoverAllowed(boolean allowed) {
        prefs.edit().putBoolean(KEY_ALLOW_TAKEOVER, allowed).apply();
    }

    /**
     * Switches the stream settings from gaming to productivity defaults once,
     * on first launch.
     */
    public void applyProductivityDefaultsOnce() {
        if (prefs.getBoolean(KEY_DEFAULTS_APPLIED, false)) {
            return;
        }

        setQuality(Quality.SHARP);
        PreferenceManager.getDefaultSharedPreferences(context).edit()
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
