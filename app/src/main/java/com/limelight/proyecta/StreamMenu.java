package com.limelight.proyecta;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import com.limelight.R;

import java.util.ArrayList;
import java.util.List;

/**
 * The menu the TV remote opens on top of whatever is being shown (a computer, a phone or files):
 * keep going, freeze or black out the picture, or stop. It opens with OK, Menu or Back, so a
 * stray Back no longer ends a class; stopping asks once more, with "keep showing" chosen.
 */
final class StreamMenu {
    /** The room's teacher mode, set by the TV home screen: then only the teacher stops what is shown. */
    static volatile TeacherMode teacher;

    static final class Item {
        final String label;
        final Runnable action;

        Item(String label, Runnable action) {
            this.label = label;
            this.action = action;
        }
    }

    private final Activity activity;
    private final List<Item> items = new ArrayList<>();
    private int downKey = -1;
    private AlertDialog dialog;

    StreamMenu(Activity activity) {
        this.activity = activity;
    }

    StreamMenu add(int label, Runnable action) {
        return add(activity.getString(label), action);
    }

    StreamMenu add(String label, Runnable action) {
        items.add(new Item(label, action));
        return this;
    }

    /** True for the remote keys that open the menu: OK, Menu and Back (not a mouse's back button). */
    static boolean isMenuKey(KeyEvent event) {
        int k = event.getKeyCode();
        if (k != KeyEvent.KEYCODE_BACK && k != KeyEvent.KEYCODE_MENU && k != KeyEvent.KEYCODE_DPAD_CENTER) {
            return false;
        }
        int source = event.getSource();
        if ((source & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                || (source & InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE) {
            return false;
        }
        // A real keyboard's keys (Enter included) belong to what is shown; OK is a remote's key
        InputDevice device = event.getDevice();
        return k == KeyEvent.KEYCODE_BACK || device == null
                || device.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC;
    }

    /**
     * Opens the menu when a menu key is let go (so the key that closed a dialog does not open
     * it again). True when the key was the menu's, also on its way down.
     */
    boolean onKey(KeyEvent event, Runnable rebuild) {
        if (!isMenuKey(event)) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                downKey = event.getKeyCode();
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP && downKey == event.getKeyCode()) {
            downKey = -1;
            rebuild.run();
            show();
        }
        return true;
    }

    void clear() {
        items.clear();
    }

    void show() {
        if (activity.isFinishing() || items.isEmpty()) {
            return;
        }
        dismiss();
        String[] labels = new String[items.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = items.get(i).label;
        }
        final List<Item> shown = new ArrayList<>(items);
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.stream_menu_title)
                .setItems(labels, (d, which) -> shown.get(which).action.run())
                .create();
        dialog.show();
        // "Continuar" chosen, so a second OK just closes the menu
        android.widget.ListView list = dialog.getListView();
        if (list != null) {
            list.requestFocus();
            list.setSelection(0);
        }
    }

    void dismiss() {
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
        }
        dialog = null;
    }

    /**
     * The "Stop" entry: asks first, with "keep showing" chosen; in teacher mode it only says
     * that the teacher decides.
     */
    void addStop(final Runnable stop) {
        TeacherMode t = teacher;
        if (t != null && t.isActive(System.currentTimeMillis())) {
            add(R.string.stream_menu_stop_teacher, () ->
                    Toast.makeText(activity, R.string.stream_menu_teacher_decides, Toast.LENGTH_LONG).show());
            return;
        }
        add(R.string.stream_menu_stop, () -> {
            AlertDialog confirm = new AlertDialog.Builder(activity)
                    .setTitle(R.string.stream_menu_stop_title)
                    .setMessage(R.string.stream_menu_stop_message)
                    .setPositiveButton(R.string.stream_menu_stop_yes, (d, w) -> stop.run())
                    .setNegativeButton(R.string.stream_menu_keep, null)
                    .create();
            confirm.show();
            confirm.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
        });
    }

    /** "OK: menu" for a few seconds when something starts on the TV. */
    static void hint(Activity activity) {
        Toast.makeText(activity, R.string.stream_menu_hint, Toast.LENGTH_LONG).show();
    }

    /**
     * Black or a still picture on top of what is shown, while it keeps running underneath, so
     * going back to live is instant. Remote keys keep going to the activity.
     */
    static final class Cover {
        private final FrameLayout layer;
        private final ImageView still;
        private String mode = StreamHooks.MODE_LIVE;

        Cover(Activity activity) {
            layer = new FrameLayout(activity);
            layer.setBackgroundColor(Color.BLACK);
            layer.setVisibility(View.GONE);
            layer.setFocusable(false);
            layer.setClickable(false);
            still = new ImageView(activity);
            still.setScaleType(ImageView.ScaleType.FIT_CENTER);
            layer.addView(still, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            activity.addContentView(layer, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        String mode() {
            return mode;
        }

        void black() {
            still.setImageDrawable(null);
            layer.setVisibility(View.VISIBLE);
            mode = StreamHooks.MODE_BLACK;
        }

        /** Shows this picture, or black when there is none. */
        void freeze(Bitmap picture) {
            if (picture == null) {
                black();
                return;
            }
            still.setImageBitmap(picture);
            layer.setVisibility(View.VISIBLE);
            mode = StreamHooks.MODE_FREEZE;
        }

        void live() {
            layer.setVisibility(View.GONE);
            still.setImageDrawable(null);
            mode = StreamHooks.MODE_LIVE;
        }
    }
}
