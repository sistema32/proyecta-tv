package com.limelight.proyecta;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.WindowManager;

import com.limelight.LimeLog;
import com.limelight.R;

import java.io.IOException;

/**
 * Shows this phone's screen on a TV: Android's screen capture (MediaProjection) drawn into
 * the encoder of {@link MirrorSender}. A foreground service, with a notification to stop it,
 * so it keeps going while the teacher uses other apps.
 */
public class MirrorService extends Service {
    static final String EXTRA_RESULT_CODE = "resultCode";
    static final String EXTRA_RESULT_DATA = "resultData";
    static final String EXTRA_ADDRESS = "address";
    static final String EXTRA_PORT = "port";
    static final String EXTRA_SESSION = "session";
    static final String EXTRA_TV_NAME = "tvName";
    static final String ACTION_STOP = "org.proyectatv.receiver.MIRROR_STOP";
    private static final String CHANNEL = "proyecta_mirror";
    private static final int NOTIFICATION = 4701;

    /** For the phone screen: whether a mirror is running, and how the last one ended. */
    static final class State {
        static volatile boolean active;
        static volatile String tvName;
        /** String resource of why the last mirror ended, 0 if the phone ended it. */
        static volatile int ended;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler work;
    private MediaProjection projection;
    private VirtualDisplay display;
    private MirrorSender sender;
    private int width;
    private int height;
    private int dpi;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            State.ended = 0;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (sender != null) {
            // Already showing: a second start is ignored
            return START_NOT_STICKY;
        }
        String tvName = intent.getStringExtra(EXTRA_TV_NAME);
        // Android 14+: the service must be in the foreground before the capture starts
        Notification n = notification(tvName);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION, n);
        }
        State.active = true;
        State.tvName = tvName;
        State.ended = 0;

        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        try {
            projection = mpm.getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE, 0), data);
        } catch (RuntimeException e) {
            LimeLog.warning("Screen capture refused: " + e);
            projection = null;
        }
        if (projection == null) {
            finish(R.string.mirror_capture_failed);
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                // Stopped from Android (the status bar chip, or the screen was locked)
                main.post(() -> finish(0));
            }
        }, main);

        thread = new HandlerThread("Proyecta mirror");
        thread.start();
        work = new Handler(thread.getLooper());
        final String address = intent.getStringExtra(EXTRA_ADDRESS);
        final int port = intent.getIntExtra(EXTRA_PORT, MirrorStream.PORT);
        final String session = intent.getStringExtra(EXTRA_SESSION);
        sender = new MirrorSender(address, port, session, byTv -> main.post(() ->
                finish(byTv ? R.string.mirror_tv_ended : R.string.mirror_failed)));
        measure();
        final MirrorSender s = sender;
        work.post(() -> {
            try {
                s.connect();
                final Surface surface = s.start(width, height, 0);
                main.post(() -> {
                    if (projection == null || sender != s) {
                        return;
                    }
                    try {
                        display = projection.createVirtualDisplay("Proyecta", width, height, dpi,
                                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);
                    } catch (RuntimeException e) {
                        LimeLog.warning("Virtual display: " + e);
                        finish(R.string.mirror_capture_failed);
                    }
                });
            } catch (IOException e) {
                LimeLog.warning("Mirror start: " + e.getMessage());
                main.post(() -> finish(R.string.mirror_failed));
            }
        });
        return START_NOT_STICKY;
    }

    /** The phone turned: the picture keeps its shape, with a new encoder of the new size. */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (sender == null || display == null) {
            return;
        }
        int oldW = width, oldH = height;
        measure();
        if (oldW == width && oldH == height) {
            return;
        }
        final MirrorSender s = sender;
        final int w = width, h = height;
        work.post(() -> {
            try {
                final Surface surface = s.start(w, h, 0);
                main.post(() -> {
                    if (display != null && sender == s) {
                        display.resize(w, h, dpi);
                        display.setSurface(surface);
                    }
                });
            } catch (IOException e) {
                LimeLog.warning("Mirror turn: " + e.getMessage());
                main.post(() -> finish(R.string.mirror_failed));
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void measure() {
        DisplayMetrics m = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
        int[] size = MirrorStream.fit(m.widthPixels, m.heightPixels, MirrorSender.MAX_LONG_SIDE);
        width = size[0];
        height = size[1];
        dpi = m.densityDpi;
    }

    private void finish(int reason) {
        if (!State.active) {
            return;
        }
        State.ended = reason;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        State.active = false;
        if (display != null) {
            display.release();
            display = null;
        }
        final MirrorSender s = sender;
        sender = null;
        if (s != null) {
            // Network: not on the main thread
            Thread t = new Thread(s::stop, "Proyecta mirror stop");
            t.start();
        }
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            p.stop();
        }
        if (thread != null) {
            thread.quitSafely();
        }
        stopForeground(true);
    }

    private Notification notification(String tvName) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                        getString(R.string.mirror_channel), NotificationManager.IMPORTANCE_LOW));
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        int immutable = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, MirrorService.class).setAction(ACTION_STOP), immutable);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, SenderActivity.class).setAction(Intent.ACTION_MAIN), immutable);
        return b.setSmallIcon(R.drawable.proyecta_ic_tv)
                .setContentTitle(getString(R.string.mirror_notification_title, tvName != null ? tvName : ""))
                .setContentText(getString(R.string.mirror_notification_text))
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(0, getString(R.string.mirror_stop), stop).build())
                .build();
    }
}
