package com.limelight.proyecta;

import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import com.limelight.R;

/**
 * Carries what the home screen shows from one layout to the other when the device rotates:
 * texts, their colors, what is visible, the QR picture and its frame. Only the views the
 * activity changes at run time are copied; everything else comes from the new layout.
 */
final class HomeState {

    private static final int[] TEXTS = {
            R.id.receiver_name, R.id.receiver_address, R.id.receiver_status, R.id.receiver_pin,
            R.id.receiver_status_title, R.id.receiver_ip_port, R.id.receiver_hero_sub,
            R.id.receiver_room_code,
    };

    private HomeState() {
    }

    static void copy(ViewGroup from, ViewGroup to) {
        for (int id : TEXTS) {
            TextView a = from.findViewById(id);
            TextView b = to.findViewById(id);
            if (a != null && b != null) {
                b.setText(a.getText());
                b.setTextColor(a.getCurrentTextColor());
                copyView(a, b);
            }
        }

        View netA = from.findViewById(R.id.receiver_network_icon);
        View netB = to.findViewById(R.id.receiver_network_icon);
        if (netA != null && netB != null) {
            copyView(netA, netB);
        }

        // The QR frame turns into the cast icon on a blue circle while there is no network
        View frameA = from.findViewById(R.id.receiver_qr_frame);
        View frameB = to.findViewById(R.id.receiver_qr_frame);
        if (frameA != null && frameB != null) {
            Drawable bg = frameA.getBackground();
            if (bg != null && bg.getConstantState() != null) {
                frameB.setBackground(bg.getConstantState().newDrawable(frameB.getResources()));
            }
            frameB.setPadding(frameA.getPaddingLeft(), frameA.getPaddingTop(),
                    frameA.getPaddingRight(), frameA.getPaddingBottom());
            copyView(frameA, frameB);
        }
        ImageView qrA = from.findViewById(R.id.receiver_qr);
        ImageView qrB = to.findViewById(R.id.receiver_qr);
        if (qrA != null && qrB != null && qrA.getDrawable() != null) {
            Drawable d = qrA.getDrawable();
            qrA.setImageDrawable(null);
            qrB.setImageDrawable(d);
        }
    }

    private static void copyView(View a, View b) {
        b.setVisibility(a.getVisibility());
        b.setAlpha(a.getAlpha());
    }
}
