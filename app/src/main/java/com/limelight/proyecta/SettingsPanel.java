package com.limelight.proyecta;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen settings page drawn over the home screen, styled like it: one centered column,
 * settings grouped under section headings, each row a card that lights up with the remote,
 * and the current value on the right. Back closes it.
 *
 * The page does not hold settings itself: {@link Content#fill} adds the rows every time the
 * page opens or {@link #refresh()} is called after a change, so values are always current.
 */
final class SettingsPanel extends FrameLayout {

    interface Content {
        void fill(SettingsPanel panel);
    }

    private static final int BACKGROUND = 0xFF0E1217;
    private static final int TITLE = 0xFFFFFFFF;
    private static final int SECONDARY = 0xFF7D8894;
    private static final int VALUE = 0xFF8FC1F5;

    private final float density;
    private final LinearLayout list;
    private final ScrollView scroll;
    private final List<View> rows = new ArrayList<>();
    private Content content;
    private View returnFocus;

    SettingsPanel(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setBackgroundColor(BACKGROUND);
        setVisibility(GONE);
        // Swallow touches so the home screen underneath never reacts
        setClickable(true);

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(0, dp(36), 0, dp(12));
        TextView title = text(context.getString(R.string.settings_title), 30, TITLE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);
        header.addView(text(context.getString(R.string.settings_back_hint), 15, SECONDARY));
        column.addView(header);

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(48));
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        // Room for the focus border on the cards' edges
        list.setPadding(dp(4), 0, dp(4), 0);
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int screenDp = Math.round(getResources().getDisplayMetrics().widthPixels / density);
        int widthDp = Math.min(760, screenDp - 64);
        addView(column, new FrameLayout.LayoutParams(dp(widthDp),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
    }

    boolean isOpen() {
        return getVisibility() == VISIBLE;
    }

    /** Opens the page; focus goes back to {@code from} when it closes. */
    void open(Content content, View from) {
        this.content = content;
        this.returnFocus = from;
        rebuild(0);
        scroll.scrollTo(0, 0);
        setVisibility(VISIBLE);
        bringToFront();
        if (!rows.isEmpty()) {
            rows.get(0).requestFocus();
        }
    }

    void close() {
        setVisibility(GONE);
        list.removeAllViews();
        rows.clear();
        if (returnFocus != null) {
            returnFocus.requestFocus();
        }
    }

    /** Redraws the rows with current values, keeping the remote on the same row. */
    void refresh() {
        if (!isOpen() || content == null) {
            return;
        }
        int focused = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).hasFocus()) {
                focused = i;
                break;
            }
        }
        rebuild(focused);
    }

    private void rebuild(int focusIndex) {
        list.removeAllViews();
        rows.clear();
        content.fill(this);
        if (isOpen() && !rows.isEmpty()) {
            rows.get(Math.min(focusIndex, rows.size() - 1)).requestFocus();
        }
    }

    /** A heading over a group of rows. */
    void section(String title) {
        TextView view = text(title.toUpperCase(java.util.Locale.getDefault()), 13, SECONDARY);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(list.getChildCount() == 0 ? 8 : 26);
        lp.bottomMargin = dp(8);
        lp.leftMargin = dp(6);
        list.addView(view, lp);
    }

    /**
     * A setting. {@code hint} is an optional gray line under the title, {@code value} the current
     * value shown on the right, and {@code opens} adds a chevron for rows that open another
     * screen rather than switching the value in place.
     */
    void row(String title, String hint, String value, boolean opens, Runnable action) {
        Context context = getContext();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.proyecta_tile);
        row.setFocusable(true);
        row.setClickable(true);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(22), dp(12), dp(20), dp(12));
        row.setOnClickListener(v -> action.run());

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 18, TITLE));
        if (hint != null && !hint.isEmpty()) {
            texts.addView(text(hint, 13, SECONDARY));
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (value != null && !value.isEmpty()) {
            TextView valueView = text(value, 16, VALUE);
            valueView.setGravity(Gravity.END);
            valueView.setMaxWidth(dp(300));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(16);
            row.addView(valueView, lp);
        }
        if (opens) {
            TextView chevron = text("\u203A", 26, SECONDARY);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(14);
            row.addView(chevron, lp);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        list.addView(row, lp);
        rows.add(row);
    }

    int rowCount() {
        return rows.size();
    }

    private TextView text(String s, float sp, int color) {
        TextView view = new TextView(getContext());
        view.setText(s);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * density);
    }
}
