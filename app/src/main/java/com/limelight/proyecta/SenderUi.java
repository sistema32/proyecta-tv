package com.limelight.proyecta;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

/**
 * Building blocks for the phone and tablet screens, in the same colors as the TV screens:
 * dark background, cards that light up when pressed or focused, a blue main button.
 */
final class SenderUi {
    static final int BACKGROUND = 0xFF0E1217;
    static final int WHITE = 0xFFFFFFFF;
    static final int SECONDARY = 0xFF7D8894;
    static final int VALUE = 0xFF8FC1F5;
    static final int BLUE = 0xFF1E88E5;
    static final int GREEN = 0xFF2E9D5B;
    static final int ORANGE = 0xFFEF7B22;
    static final int PURPLE = 0xFF7E57C2;
    static final int RED = 0xFFD9534F;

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

    TextView text(CharSequence s, float sp, int color) {
        TextView view = new TextView(context);
        view.setText(s);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    TextView title(CharSequence s) {
        TextView view = text(s, 26, WHITE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    TextView section(CharSequence s) {
        TextView view = text(s.toString().toUpperCase(java.util.Locale.getDefault()), 13, SECONDARY);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLetterSpacing(0.08f);
        view.setPadding(dp(4), dp(20), 0, dp(8));
        return view;
    }

    /** A card with a colored round icon, a title and a gray line under it. */
    LinearLayout actionCard(String title, String detail, int icon, int color, View.OnClickListener click) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.proyecta_tile);
        card.setFocusable(true);
        card.setClickable(true);
        card.setMinimumHeight(dp(72));
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setOnClickListener(click);

        ImageView iconView = new ImageView(context);
        iconView.setImageResource(icon);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color);
        iconView.setBackground(circle);
        iconView.setPadding(dp(11), dp(11), dp(11), dp(11));
        iconView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(iconView, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 17, WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        if (detail != null && !detail.isEmpty()) {
            texts.addView(text(detail, 14, SECONDARY));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(14);
        card.addView(texts, lp);
        return card;
    }

    /** A rounded button: blue for the main action, gray for the rest, red to stop. */
    TextView button(String label, int color, View.OnClickListener click) {
        TextView b = text(label, 16, WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(52));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setFocusable(true);
        b.setClickable(true);
        b.setOnClickListener(click);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(darker(color), 0));
        states.addState(new int[]{android.R.attr.state_focused}, rounded(color, WHITE));
        states.addState(new int[]{-android.R.attr.state_enabled}, rounded(0xFF2A3440, 0));
        states.addState(new int[]{}, rounded(color, 0));
        b.setBackground(states);
        return b;
    }

    private GradientDrawable rounded(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(14));
        if (stroke != 0) {
            d.setStroke(dp(3), stroke);
        }
        return d;
    }

    private static int darker(int color) {
        int r = ((color >> 16) & 0xFF) * 3 / 4;
        int g = ((color >> 8) & 0xFF) * 3 / 4;
        int b = (color & 0xFF) * 3 / 4;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static LinearLayout.LayoutParams matchWidth(int bottomMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomMargin;
        return lp;
    }
}
