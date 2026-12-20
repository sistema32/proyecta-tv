package com.limelight.proyecta;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.limelight.R;

/**
 * Building blocks for the phone and tablet screens, in the colors of the TV screens:
 * dark surfaces with rounded corners, icons on a tinted square, a touch ripple, and a white
 * border when a remote or keyboard moves the focus (Android boxes and tablets with keyboards).
 */
final class SenderUi {
    static final int BACKGROUND = 0xFF0E1217;
    static final int SURFACE = 0xFF171E26;
    static final int SURFACE_2 = 0xFF222C37;
    static final int STROKE = 0xFF2A3440;
    static final int WHITE = 0xFFFFFFFF;
    static final int SECONDARY = 0xFF8A96A3;
    static final int VALUE = 0xFF8FC1F5;
    static final int BLUE = 0xFF3D8BFD;
    static final int GREEN = 0xFF34C77B;
    static final int ORANGE = 0xFFFF9F43;
    static final int PURPLE = 0xFF9B7BFF;
    static final int RED = 0xFFFF5D5D;
    static final int GRAY = 0xFF6B7684;

    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private final Context context;
    private final float density;

    SenderUi(Context context) {
        this.context = context;
        this.density = context.getResources().getDisplayMetrics().density;
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    /** Keeps the content out from under the status and navigation bars (edge to edge on Android 15+). */
    static void fitSystemBars(final View view) {
        final int left = view.getPaddingLeft();
        final int top = view.getPaddingTop();
        final int right = view.getPaddingRight();
        final int bottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(left + insets.getSystemWindowInsetLeft(), top + insets.getSystemWindowInsetTop(),
                    right + insets.getSystemWindowInsetRight(), bottom + insets.getSystemWindowInsetBottom());
            return insets;
        });
        view.requestApplyInsets();
    }

    static int alpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ---- Text ----

    TextView text(CharSequence s, float sp, int color) {
        TextView view = new TextView(context);
        view.setText(s);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    TextView title(CharSequence s) {
        TextView view = text(s, 28, WHITE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(0, 1.05f);
        return view;
    }

    TextView strong(CharSequence s, float sp, int color) {
        TextView view = text(s, sp, color);
        view.setTypeface(MEDIUM);
        return view;
    }

    /** Small gray heading over a group, with an optional view (a spinner) at its right. */
    LinearLayout section(CharSequence s, View trailing) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(24), dp(4), dp(10));
        TextView view = text(s.toString().toUpperCase(java.util.Locale.getDefault()), 12, SECONDARY);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(0.1f);
        row.addView(view, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (trailing != null) {
            row.addView(trailing);
        }
        return row;
    }

    LinearLayout section(CharSequence s) {
        return section(s, null);
    }

    // ---- Surfaces ----

    GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** A touchable background: ripple on touch, white border on focus. */
    Drawable touchable(int color, float radiusDp, int border) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = rounded(color, radiusDp);
        focused.setStroke(dp(2.5f), WHITE);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        GradientDrawable normal = rounded(color, radiusDp);
        if (border != 0) {
            normal.setStroke(dp(1), border);
        }
        states.addState(new int[]{}, normal);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), states, rounded(0xFFFFFFFF, radiusDp));
    }

    void makeTouchable(View v, int color, float radiusDp, int border, View.OnClickListener click) {
        v.setBackground(touchable(color, radiusDp, border));
        v.setFocusable(true);
        v.setClickable(true);
        v.setOnClickListener(click);
    }

    /** An icon in its color on a square of the same color, faint. */
    FrameLayout iconBox(int icon, int color, int sizeDp) {
        FrameLayout box = new FrameLayout(context);
        box.setBackground(rounded(alpha(color, 0x2E), sizeDp * 0.3f));
        ImageView iv = new ImageView(context);
        iv.setImageResource(icon);
        iv.setColorFilter(color);
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int inner = Math.round(sizeDp * 0.5f);
        box.addView(iv, new FrameLayout.LayoutParams(dp(inner), dp(inner), Gravity.CENTER));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return box;
    }

    /** A round button with only an icon (settings, back). */
    ImageView iconButton(int icon, String description, View.OnClickListener click) {
        ImageView b = new ImageView(context);
        b.setImageResource(icon);
        b.setContentDescription(description);
        b.setPadding(dp(11), dp(11), dp(11), dp(11));
        makeTouchable(b, SURFACE_2, 23, 0, click);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
        return b;
    }

    /** A colored dot and a short state, such as "● Disponible". */
    LinearLayout status(String label, int color) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(context);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        dot.setBackground(d);
        row.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView t = strong(label, 13, color);
        t.setPadding(dp(6), 0, 0, 0);
        row.addView(t);
        return row;
    }

    /** A small rounded label, such as "Última usada". */
    TextView pill(String label, int color) {
        TextView t = strong(label, 12, color);
        t.setBackground(rounded(alpha(color, 0x26), 10));
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        return t;
    }

    ProgressBar spinner(int color, int sizeDp) {
        ProgressBar p = new ProgressBar(context, null, android.R.attr.progressBarStyleSmall);
        p.setIndeterminateTintList(ColorStateList.valueOf(color));
        p.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return p;
    }

    /** The gradient card at the top of a screen, as on the TV's home screen. */
    LinearLayout hero(String title, String subtitle, int icon) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.proyecta_hero_bg);
        card.setPadding(dp(22), dp(22), dp(18), dp(22));
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 24, WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        if (subtitle != null) {
            TextView s = text(subtitle, 15, 0xFFD6E4F0);
            s.setPadding(0, dp(6), 0, 0);
            s.setLineSpacing(0, 1.1f);
            texts.addView(s);
        }
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (icon != 0) {
            ImageView iv = new ImageView(context);
            iv.setImageResource(icon);
            iv.setAlpha(0.35f);
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(64));
            lp.leftMargin = dp(12);
            card.addView(iv, lp);
        }
        return card;
    }

    /** A wide card: icon square, title and gray line, and a chevron. */
    LinearLayout actionCard(String title, String detail, int icon, int color, View.OnClickListener click) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(dp(76));
        card.setPadding(dp(14), dp(14), dp(16), dp(14));
        makeTouchable(card, SURFACE, 20, 0, click);
        card.addView(iconBox(icon, color, 48));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(strong(title, 17, WHITE));
        if (detail != null && !detail.isEmpty()) {
            TextView d = text(detail, 14, SECONDARY);
            d.setPadding(0, dp(2), 0, 0);
            texts.addView(d);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(14);
        card.addView(texts, lp);
        card.addView(chevron());
        return card;
    }

    TextView chevron() {
        TextView c = text("\u203A", 28, GRAY);
        c.setPadding(dp(8), 0, 0, dp(3));
        return c;
    }

    /** A square tile for two side by side: icon square on top, title and a gray line. */
    LinearLayout tile(String title, String detail, int icon, int color, View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(16), dp(16), dp(16), dp(16));
        makeTouchable(tile, SURFACE, 20, 0, click);
        tile.addView(iconBox(icon, color, 44));
        TextView t = strong(title, 16, WHITE);
        t.setPadding(0, dp(14), 0, 0);
        tile.addView(t);
        if (detail != null) {
            TextView d = text(detail, 13, SECONDARY);
            d.setPadding(0, dp(2), 0, 0);
            tile.addView(d);
        }
        return tile;
    }

    /** Two views side by side with a gap. */
    LinearLayout pair(View left, View right) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        a.rightMargin = dp(6);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        b.leftMargin = dp(6);
        row.addView(left, a);
        row.addView(right, b);
        return row;
    }

    /** A plain card for text: tips, explanations. */
    LinearLayout note(String text, int icon) {
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(rounded(SURFACE, 16));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (icon != 0) {
            ImageView iv = new ImageView(context);
            iv.setImageResource(icon);
            iv.setColorFilter(SECONDARY);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(20), dp(20));
            lp.rightMargin = dp(12);
            card.addView(iv, lp);
        }
        TextView t = text(text, 14, SECONDARY);
        t.setLineSpacing(0, 1.1f);
        card.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return card;
    }

    /** A rounded button: solid for the main action, faint colored for the rest. */
    TextView button(String label, int color, boolean solid, View.OnClickListener click) {
        TextView b = strong(label, 16, solid ? WHITE : color);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(54));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        makeTouchable(b, solid ? color : alpha(color, 0x24), 16, 0, click);
        return b;
    }

    /** Compatibility with screens that pass only a color: solid button. */
    TextView button(String label, int color, View.OnClickListener click) {
        return button(label, color, true, click);
    }

    static LinearLayout.LayoutParams matchWidth(int bottomMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomMargin;
        return lp;
    }
}
