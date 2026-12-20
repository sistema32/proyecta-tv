package com.limelight.proyecta;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import com.limelight.LimeLog;

/**
 * Opens Proyecta TV when the TV turns on, if enabled in Settings.
 *
 * Android 10 and later only let an app open a screen from the background if
 * it may "display over other apps"; Settings explains how to grant that.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }
        if (!new ReceiverPrefs(context).isAutostart() || DeviceMode.get(context) == DeviceMode.Mode.SENDER) {
            return;
        }
        if (!canStartFromBackground(context)) {
            LimeLog.warning("Autostart is on but the app may not open from the background");
            return;
        }
        Intent launch = new Intent(context, ReceiverActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(launch);
        } catch (RuntimeException e) {
            LimeLog.warning("Autostart failed: " + e.getMessage());
        }
    }

    public static boolean canStartFromBackground(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(context);
    }
}
