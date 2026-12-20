package com.limelight.proyecta;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.limelight.R;

import java.util.HashSet;
import java.util.Set;

/**
 * Draws the countdown and the room message on top of whatever the TV shows: the home
 * screen, a computer's stream and the slideshow. Every screen attaches one; they all show
 * the same OverlayState.
 */
public final class TvOverlay {
    public static final OverlayState STATE = new OverlayState();

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Set<TvOverlay> attached = new HashSet<>();

    private final Activity activity;
    private final FrameLayout root;
    private final TextView timer;
    private final TextView message;
    private final Runnable tick = this::refresh;

    public static long now() {
        return System.nanoTime() / 1_000_000;
    }

    /** Applies a change from the network and redraws every screen. */
    public static void apply(OverlayState.Change change) {
        STATE.apply(change, now());
        main.post(() -> {
            for (TvOverlay o : new HashSet<>(attached)) {
                o.refresh();
            }
        });
    }

    public static TvOverlay attach(Activity activity) {
        TvOverlay o = new TvOverlay(activity);
        attached.add(o);
        o.refresh();
        return o;
    }

    public void detach() {
        attached.remove(this);
        main.removeCallbacks(tick);
    }

    private TvOverlay(Activity activity) {
        this.activity = activity;
        root = new FrameLayout(activity);
        root.setFocusable(false);
        root.setClickable(false);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        // Above the black / frozen picture and the screensaver
        root.setElevation(dp(40));
        root.setTranslationZ(dp(40));

        timer = new TextView(activity);
        timer.setTextColor(Color.WHITE);
        timer.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        timer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        timer.setPadding(dp(22), dp(8), dp(22), dp(8));
        timer.setVisibility(View.GONE);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        tp.setMargins(dp(24), dp(24), dp(24), dp(24));
        root.addView(timer, tp);

        message = new TextView(activity);
        message.setTextColor(Color.WHITE);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(28), dp(14), dp(28), dp(14));
        message.setBackground(pill(0xE6171E26, 0xFF3D8BFD));
        message.setVisibility(View.GONE);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mp.setMargins(dp(24), dp(24), dp(24), dp(24));
        root.addView(message, mp);

        activity.addContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int max = (int) ((r - l) * 0.6f);
            if (max > 0 && message.getMaxWidth() != max) {
                message.setMaxWidth(max);
            }
        });
    }

    private void refresh() {
        main.removeCallbacks(tick);
        long now = now();
        int left = STATE.secondsLeft(now);
        if (left > 0) {
            timer.setText(OverlayState.format(left));
            timer.setBackground(pill(left <= 60 ? 0xF0E8590C : 0xE6171E26, 0x33FFFFFF));
            timer.setVisibility(View.VISIBLE);
        } else if (STATE.timeUp(now)) {
            timer.setText(R.string.overlay_time_up);
            timer.setBackground(pill(0xF0D63333, 0x33FFFFFF));
            timer.setVisibility(View.VISIBLE);
            if (STATE.takeBeep(now)) {
                beep();
            }
        } else {
            timer.setVisibility(View.GONE);
        }
        String text = STATE.message(now);
        message.setText(text);
        message.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        if (STATE.visible(now)) {
            root.bringToFront();
            // On the next whole second of the countdown
            main.postDelayed(tick, 1000 - (now % 1000) + 5);
        }
    }

    private static void beep() {
        try {
            final ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 700);
            main.postDelayed(tone::release, 1500);
        } catch (RuntimeException ignored) {
            // No audio on this device
        }
    }

    private GradientDrawable pill(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(18));
        d.setStroke(dp(2), stroke);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}
