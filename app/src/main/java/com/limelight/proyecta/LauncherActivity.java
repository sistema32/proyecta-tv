package com.limelight.proyecta;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.R;

/**
 * The app's entry point: opens the TV screen or the sending screen, depending on the device
 * ({@link DeviceMode}). When that is unclear, it asks once.
 */
public class LauncherActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DeviceMode.Mode mode = DeviceMode.get(this);
        if (mode != DeviceMode.Mode.ASK) {
            open(mode);
            return;
        }
        showChoice();
    }

    private void open(DeviceMode.Mode mode) {
        Intent intent = new Intent(this, mode == DeviceMode.Mode.SCREEN ? ReceiverActivity.class : SenderActivity.class);
        startActivity(intent);
        finish();
        overridePendingTransition(0, 0);
    }

    private void showChoice() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Math.round(28 * d);
        column.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.mode_title);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        column.addView(title);

        TextView sub = new TextView(this);
        sub.setText(R.string.mode_subtitle);
        sub.setTextColor(0xFF7D8894);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, Math.round(6 * d), 0, Math.round(20 * d));
        column.addView(sub);

        View screen = card(getString(R.string.mode_screen), getString(R.string.mode_screen_detail),
                R.drawable.proyecta_ic_tv, v -> choose(DeviceMode.Mode.SCREEN));
        column.addView(screen);
        column.addView(card(getString(R.string.mode_sender), getString(R.string.mode_sender_detail),
                R.drawable.proyecta_ic_cast, v -> choose(DeviceMode.Mode.SENDER)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF0E1217);
        LinearLayout center = new LinearLayout(this);
        center.setGravity(Gravity.CENTER);
        center.addView(column, new LinearLayout.LayoutParams(Math.round(Math.min(560,
                getResources().getDisplayMetrics().widthPixels / d) * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(center, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(scroll);
        SenderUi.fitSystemBars(scroll);
        screen.requestFocus();
    }

    private void choose(DeviceMode.Mode mode) {
        DeviceMode.set(this, mode);
        open(mode);
    }

    private View card(String title, String detail, int icon, View.OnClickListener click) {
        SenderUi ui = new SenderUi(this);
        View card = ui.actionCard(title, detail, icon, 0xFF1E88E5, click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Math.round(12 * getResources().getDisplayMetrics().density);
        card.setLayoutParams(lp);
        return card;
    }
}
