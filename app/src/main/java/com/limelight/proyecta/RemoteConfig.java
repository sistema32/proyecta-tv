package com.limelight.proyecta;

import android.content.Context;

import com.limelight.R;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Settings sent by a computer to POST /api/v1/config. Every field is
 * optional; only the ones present are changed.
 *
 * {"name": "Sala 3", "quality": "sharp|smooth|slow_network", "audio": "tv|pc", "image": "fit|fill",
 *  "takeover": "never|ask|always", "autostart": true, "screensaver": true, "schedule": "07:30-18:30/12345",
 *  "newAdminPin": "1234" (or "" to remove it), "adminPin": "current PIN"}
 */
final class RemoteConfig {
    String name;
    ReceiverPrefs.Quality quality;
    Boolean audioOnTv;
    Boolean fillScreen;
    ReceiverPrefs.TakeoverPolicy takeover;
    Boolean autostart;
    Boolean screensaver;
    /** "07:30-18:30/12345"; "" removes the schedule; null leaves it. */
    String schedule;
    /** New administrator PIN; "" removes it; null leaves it as it is. */
    String newAdminPin;

    static RemoteConfig parse(JSONObject o) {
        RemoteConfig c = new RemoteConfig();
        if (o.has("name")) {
            String name = o.optString("name", "").trim();
            if (name.isEmpty() || name.length() > 60) {
                throw new IllegalArgumentException("name must have 1 to 60 characters");
            }
            c.name = name;
        }
        if (o.has("quality")) {
            try {
                c.quality = ReceiverPrefs.Quality.valueOf(o.optString("quality").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("quality must be sharp, smooth or slow_network");
            }
        }
        if (o.has("image")) {
            String image = o.optString("image");
            if (!image.equals("fit") && !image.equals("fill")) {
                throw new IllegalArgumentException("image must be fit or fill");
            }
            c.fillScreen = image.equals("fill");
        }
        if (o.has("audio")) {
            String audio = o.optString("audio");
            if (!audio.equals("tv") && !audio.equals("pc")) {
                throw new IllegalArgumentException("audio must be tv or pc");
            }
            c.audioOnTv = audio.equals("tv");
        }
        if (o.has("takeover")) {
            try {
                c.takeover = ReceiverPrefs.TakeoverPolicy.valueOf(o.optString("takeover").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("takeover must be never, ask or always");
            }
        }
        c.autostart = optBoolean(o, "autostart");
        c.screensaver = optBoolean(o, "screensaver");
        if (o.has("schedule")) {
            UsageSchedule sch = UsageSchedule.parse(o.optString("schedule", ""));
            c.schedule = sch == null ? "" : sch.toString();
        }
        if (o.has("newAdminPin")) {
            String pin = o.optString("newAdminPin", "");
            if (!pin.isEmpty() && !ReceiverPrefs.isValidAdminPin(pin)) {
                throw new IllegalArgumentException("newAdminPin must have 4 to 8 digits");
            }
            c.newAdminPin = pin;
        }
        if (c.isEmpty()) {
            throw new IllegalArgumentException("Nothing to change");
        }
        return c;
    }

    private static Boolean optBoolean(JSONObject o, String key) {
        if (!o.has(key)) {
            return null;
        }
        Object v = o.opt(key);
        if (!(v instanceof Boolean)) {
            throw new IllegalArgumentException(key + " must be true or false");
        }
        return (Boolean) v;
    }

    boolean isEmpty() {
        return name == null && quality == null && audioOnTv == null && fillScreen == null && takeover == null
                && autostart == null && screensaver == null && newAdminPin == null && schedule == null;
    }

    /** One line per change, in the TV's language, for the on-screen confirmation. */
    String describe(Context ctx) {
        StringBuilder sb = new StringBuilder();
        if (name != null) {
            sb.append(ctx.getString(R.string.diag_name)).append(": ").append(name).append('\n');
        }
        if (quality != null) {
            int label = quality == ReceiverPrefs.Quality.SMOOTH ? R.string.quality_smooth
                    : quality == ReceiverPrefs.Quality.SLOW_NETWORK ? R.string.quality_slow_network
                    : R.string.quality_sharp;
            sb.append(ctx.getString(R.string.settings_quality, ctx.getString(label))).append('\n');
        }
        if (audioOnTv != null) {
            sb.append(ctx.getString(R.string.settings_audio,
                    ctx.getString(audioOnTv ? R.string.audio_tv : R.string.audio_pc))).append('\n');
        }
        if (fillScreen != null) {
            sb.append(ctx.getString(R.string.settings_image,
                    ctx.getString(fillScreen ? R.string.image_fill : R.string.image_fit))).append('\n');
        }
        if (takeover != null) {
            int label = takeover == ReceiverPrefs.TakeoverPolicy.NEVER ? R.string.takeover_never
                    : takeover == ReceiverPrefs.TakeoverPolicy.ALWAYS ? R.string.takeover_always
                    : R.string.takeover_ask;
            sb.append(ctx.getString(R.string.settings_takeover, ctx.getString(label))).append('\n');
        }
        if (autostart != null) {
            sb.append(ctx.getString(R.string.settings_autostart,
                    ctx.getString(autostart ? R.string.value_on : R.string.value_off))).append('\n');
        }
        if (screensaver != null) {
            sb.append(ctx.getString(R.string.settings_screensaver,
                    ctx.getString(screensaver ? R.string.value_on : R.string.value_off))).append('\n');
        }
        if (schedule != null) {
            UsageSchedule sch = UsageSchedule.parse(schedule);
            sb.append(ctx.getString(R.string.settings_schedule,
                    sch == null ? ctx.getString(R.string.schedule_always) : UsageSchedule.describe(ctx, sch))).append('\n');
        }
        if (newAdminPin != null) {
            sb.append(ctx.getString(newAdminPin.isEmpty()
                    ? R.string.config_admin_pin_removed : R.string.config_admin_pin_set)).append('\n');
        }
        return sb.toString().trim();
    }
}
