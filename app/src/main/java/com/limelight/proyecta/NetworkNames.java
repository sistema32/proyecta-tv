package com.limelight.proyecta;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;

/** Reads the name of the Wi-Fi network the TV is on. */
public final class NetworkNames {
    private NetworkNames() {}

    /**
     * Returns the Wi-Fi network name (SSID), or null if Android does not
     * share it. Since Android 8.1 that needs the location permission, and on
     * some TVs location services to be on as well.
     */
    @SuppressWarnings("deprecation")
    public static String wifiName(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
            if (info == null) {
                return null;
            }
            return cleanSsid(info.getSSID());
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String cleanSsid(String ssid) {
        if (ssid == null) {
            return null;
        }
        if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
            ssid = ssid.substring(1, ssid.length() - 1);
        }
        // What Android returns when it will not tell
        if (ssid.isEmpty() || ssid.equals("<unknown ssid>") || ssid.equals("0x")) {
            return null;
        }
        return ssid;
    }
}
