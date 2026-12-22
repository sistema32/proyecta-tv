package com.limelight.proyecta;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.limelight.LimeLog;
import com.limelight.R;

/**
 * What Proyecta adds to Moonlight's stream screen (Game): ending the stream
 * when the sender asks, blacking out or freezing the picture, and asking
 * whoever is at the TV whether another computer may take over.
 *
 * The receiver home screen talks to it with app-private broadcasts, so Game
 * only needs to create and release one of these.
 */
public class StreamHooks {
    public static final String ACTION_STOP = "com.limelight.proyecta.STOP_STREAM";
    public static final String ACTION_SCREEN = "com.limelight.proyecta.SCREEN_MODE";
    public static final String ACTION_ASK_TAKEOVER = "com.limelight.proyecta.ASK_TAKEOVER";
    public static final String ACTION_TAKEOVER_RESULT = "com.limelight.proyecta.TAKEOVER_RESULT";

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_SENDER = "sender";
    public static final String EXTRA_REQUEST_ID = "request_id";
    public static final String EXTRA_ACCEPTED = "accepted";

    public static final String MODE_LIVE = "live";
    public static final String MODE_BLACK = "black";
    public static final String MODE_FREEZE = "freeze";

    /**
     * What the TV shows of the computer now (live, black or freeze), set by the computer or by
     * the menu on the TV, and reported in /api/v1/info so the computer's buttons follow it.
     */
    public static volatile String screenMode = MODE_LIVE;

    /** Apps the casting computer lets the TV open on it (its IT's list), or empty. */
    public static volatile java.util.List<String> apps = java.util.Collections.emptyList();

    /** An app asked for from the TV's menu, until the computer reports it opened: id and name. */
    public static volatile long appRequestId;
    public static volatile String appRequestName;

    /** Forgets the apps and any request when a stream ends or starts. */
    public static void resetApps() {
        apps = java.util.Collections.emptyList();
        appRequestName = null;
    }

    /** How long the takeover question stays on screen before it counts as "no". */
    public static final int APPROVAL_TIMEOUT_MS = 30000;

    private final Activity activity;
    private final SurfaceView videoView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FrameLayout overlay;
    private final ImageView frozenFrame;
    private AlertDialog approvalDialog;
    private final TvOverlay tvOverlay;
    private final StreamMenu menu;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_STOP.equals(action)) {
                activity.finish();
            } else if (ACTION_SCREEN.equals(action)) {
                setMode(intent.getStringExtra(EXTRA_MODE));
            } else if (ACTION_ASK_TAKEOVER.equals(action)) {
                askTakeover(intent.getStringExtra(EXTRA_SENDER), intent.getLongExtra(EXTRA_REQUEST_ID, 0));
            }
        }
    };

    public StreamHooks(Activity activity, SurfaceView videoView) {
        this.activity = activity;
        this.videoView = videoView;

        overlay = new FrameLayout(activity);
        overlay.setBackgroundColor(Color.BLACK);
        overlay.setVisibility(View.GONE);
        // Remote and keyboard input keeps going to the stream underneath
        overlay.setFocusable(false);
        overlay.setClickable(false);
        frozenFrame = new ImageView(activity);
        frozenFrame.setScaleType(ImageView.ScaleType.FIT_CENTER);
        overlay.addView(frozenFrame, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        activity.addContentView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_STOP);
        filter.addAction(ACTION_SCREEN);
        filter.addAction(ACTION_ASK_TAKEOVER);
        register(activity, receiver, filter);
        // Countdown and message, above the black / frozen picture
        tvOverlay = TvOverlay.attach(activity);
        menu = new StreamMenu(activity);
        handler.postDelayed(() -> {
            if (!activity.isFinishing()) {
                StreamMenu.hint(activity);
            }
        }, 2500);
    }

    /**
     * Sends a TV remote's arrow and page keys to the computer as slide keys while
     * Proyecta on that computer collects them. True when the key was taken.
     */
    public boolean onKey(android.view.KeyEvent event) {
        // OK, Menu and Back open the menu instead of ending the stream at once
        if (menu.onKey(event, this::fillMenu)) {
            return true;
        }
        String key = SlideKeys.keyFor(event.getKeyCode());
        if (key == null || !SlideKeys.hasListener(null)) {
            return false;
        }
        // Real keyboards already reach the computer when it allows input
        if (event.getDevice() != null && event.getDevice().getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
            return false;
        }
        if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            SlideKeys.push(key);
        }
        return true;
    }

    private void fillMenu() {
        menu.clear();
        menu.add(R.string.stream_menu_continue, () -> { });
        menu.add(MODE_FREEZE.equals(screenMode) ? R.string.stream_menu_live : R.string.stream_menu_freeze,
                () -> setMode(MODE_FREEZE.equals(screenMode) ? MODE_LIVE : MODE_FREEZE));
        menu.add(MODE_BLACK.equals(screenMode) ? R.string.stream_menu_show : R.string.stream_menu_black,
                () -> setMode(MODE_BLACK.equals(screenMode) ? MODE_LIVE : MODE_BLACK));
        if (!apps.isEmpty()) {
            menu.add(R.string.stream_menu_open_app, this::chooseApp);
        }
        menu.addStop(activity::finish);
    }

    /** The computer opens the app on its screen within a few seconds (it checks every 3 s). */
    private void chooseApp() {
        final java.util.List<String> list = new java.util.ArrayList<>(apps);
        TeacherMode t = StreamMenu.teacher;
        if (t != null && t.isActive(System.currentTimeMillis())) {
            android.widget.Toast.makeText(activity, R.string.stream_menu_teacher_decides, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.stream_menu_open_app)
                .setItems(list.toArray(new String[0]), (d, which) -> {
                    appRequestName = list.get(which);
                    appRequestId = System.currentTimeMillis();
                    android.widget.Toast.makeText(activity,
                            activity.getString(R.string.stream_menu_opening_app, list.get(which)),
                            android.widget.Toast.LENGTH_LONG).show();
                })
                .show();
    }

    public void release() {
        handler.removeCallbacksAndMessages(null);
        menu.dismiss();
        tvOverlay.detach();
        if (approvalDialog != null && approvalDialog.isShowing()) {
            approvalDialog.dismiss();
        }
        try {
            activity.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {}
    }

    /** Registers an app-private receiver on every Android version. */
    public static void register(Context context, BroadcastReceiver receiver, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
    }

    // ---- Black / freeze ----

    private void setMode(String mode) {
        screenMode = MODE_BLACK.equals(mode) || MODE_FREEZE.equals(mode) ? mode : MODE_LIVE;
        if (MODE_BLACK.equals(mode)) {
            frozenFrame.setImageDrawable(null);
            overlay.setVisibility(View.VISIBLE);
        } else if (MODE_FREEZE.equals(mode)) {
            freeze();
        } else {
            overlay.setVisibility(View.GONE);
            frozenFrame.setImageDrawable(null);
        }
    }

    /** Copies the current video frame and shows it on top of the live picture. */
    private void freeze() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || videoView.getWidth() == 0 || videoView.getHeight() == 0) {
            // No way to copy the frame: black is the safe fallback
            setMode(MODE_BLACK);
            return;
        }
        final Bitmap bitmap = Bitmap.createBitmap(videoView.getWidth(), videoView.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(videoView, bitmap, result -> {
                if (result == PixelCopy.SUCCESS) {
                    frozenFrame.setImageBitmap(bitmap);
                    overlay.setVisibility(View.VISIBLE);
                } else {
                    LimeLog.warning("PixelCopy failed: " + result);
                    setMode(MODE_BLACK);
                }
            }, handler);
        } catch (IllegalArgumentException e) {
            LimeLog.warning("PixelCopy unavailable: " + e.getMessage());
            setMode(MODE_BLACK);
        }
    }

    // ---- Takeover approval ----

    private void askTakeover(String sender, final long requestId) {
        if (approvalDialog != null && approvalDialog.isShowing()) {
            approvalDialog.dismiss();
        }
        final boolean[] answered = {false};
        approvalDialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.takeover_ask_title)
                .setMessage(activity.getString(R.string.takeover_ask_message, sender))
                .setPositiveButton(R.string.takeover_ask_accept, (d, w) -> {
                    answered[0] = true;
                    sendResult(activity, requestId, true);
                })
                .setNegativeButton(R.string.takeover_ask_reject, (d, w) -> {
                    answered[0] = true;
                    sendResult(activity, requestId, false);
                })
                .setOnDismissListener(d -> {
                    if (!answered[0]) {
                        answered[0] = true;
                        sendResult(activity, requestId, false);
                    }
                })
                .create();
        approvalDialog.show();
        // Default to "Reject" so a stray click does not end the current class
        approvalDialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();

        final AlertDialog dialog = approvalDialog;
        handler.postDelayed(() -> {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        }, APPROVAL_TIMEOUT_MS);
    }

    private static void sendResult(Context context, long requestId, boolean accepted) {
        Intent result = new Intent(ACTION_TAKEOVER_RESULT);
        result.setPackage(context.getPackageName());
        result.putExtra(EXTRA_REQUEST_ID, requestId);
        result.putExtra(EXTRA_ACCEPTED, accepted);
        context.sendBroadcast(result);
    }
}
