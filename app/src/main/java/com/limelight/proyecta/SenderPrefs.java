package com.limelight.proyecta;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

/** Phone and tablet settings: this device's name as the TV shows it, and the TVs it used. */
final class SenderPrefs {
    private static final String FILE = "proyecta_sender";
    private static final String KEY_NAME = "name";
    private static final String KEY_TVS = "tvs";

    private final Context context;
    private final SharedPreferences prefs;

    SenderPrefs(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** The name set here, else the one in Android's settings ("Galaxy de Ana"), else the model. */
    String getName() {
        String name = prefs.getString(KEY_NAME, null);
        if (name != null && !name.trim().isEmpty()) {
            return name.trim();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            String device = Settings.Global.getString(context.getContentResolver(), Settings.Global.DEVICE_NAME);
            if (device != null && !device.trim().isEmpty()) {
                return device.trim();
            }
        }
        return Build.MODEL != null ? Build.MODEL : "Android";
    }

    void setName(String name) {
        prefs.edit().putString(KEY_NAME, name.trim()).apply();
    }

    SenderTvs loadTvs() {
        return SenderTvs.parse(prefs.getString(KEY_TVS, null));
    }

    void saveTvs(SenderTvs tvs) {
        prefs.edit().putString(KEY_TVS, tvs.toJson()).apply();
    }
}
