package com.limelight.proyecta;

import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

/**
 * Whether this device is a screen that receives (a TV, a projector box) or a device that sends
 * to a TV (a phone or tablet). The same app does both; it opens one or the other.
 *
 * Android TV devices are screens and phones and tablets send. Some devices are unclear, such as
 * cheap Android boxes that do not say they are TVs, or devices without a touchscreen, so the
 * app asks once. The choice can be changed later in settings.
 */
public final class DeviceMode {
    public enum Mode { SCREEN, SENDER, ASK }

    private static final String FILE = "proyecta_receiver";
    private static final String KEY = "device_mode";

    private DeviceMode() {}

    /** The decision itself, kept apart from Android so it can be tested. */
    static Mode decide(String saved, boolean television, boolean leanback, boolean touchscreen) {
        if ("screen".equals(saved)) {
            return Mode.SCREEN;
        }
        if ("sender".equals(saved)) {
            return Mode.SENDER;
        }
        if (television || leanback) {
            return Mode.SCREEN;
        }
        return touchscreen ? Mode.SENDER : Mode.ASK;
    }

    public static Mode get(Context context) {
        PackageManager pm = context.getPackageManager();
        return decide(prefs(context).getString(KEY, null), isTelevision(context),
                pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
                pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN));
    }

    public static void set(Context context, Mode mode) {
        if (mode == Mode.ASK) {
            prefs(context).edit().remove(KEY).apply();
        } else {
            prefs(context).edit().putString(KEY, mode == Mode.SCREEN ? "screen" : "sender").apply();
        }
    }

    /** True on Android TV: switching it to sending is not offered there. */
    public static boolean isTelevision(Context context) {
        UiModeManager ui = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
        return ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }
}
