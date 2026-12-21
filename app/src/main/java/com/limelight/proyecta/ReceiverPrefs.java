package com.limelight.proyecta;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.preference.PreferenceManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.UUID;

/**
 * Receiver settings (room name, stable id) and the one-time switch of the
 * stream settings from gaming defaults to presentation/productivity defaults.
 */
public class ReceiverPrefs {
    private static final String FILE = "proyecta_receiver";
    private static final String KEY_NAME = "receiver_name";
    private static final String KEY_ID = "receiver_id";
    private static final String KEY_DEFAULTS_APPLIED = "productivity_defaults_v1";

    private final Context context;
    private final SharedPreferences prefs;

    public ReceiverPrefs(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public String getName() {
        String name = prefs.getString(KEY_NAME, null);
        if (name == null || name.trim().isEmpty()) {
            name = Build.MODEL != null ? Build.MODEL : "Android TV";
        }
        return name;
    }

    public void setName(String name) {
        prefs.edit().putString(KEY_NAME, name.trim()).apply();
    }

    public synchronized String getReceiverId() {
        String id = prefs.getString(KEY_ID, null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_ID, id).apply();
        }
        return id;
    }

    public enum Quality { SHARP, SMOOTH, SLOW_NETWORK }

    private static final String KEY_QUALITY = "quality";
    private static final String KEY_ALLOW_TAKEOVER = "allow_takeover";
    private static final String KEY_TAKEOVER_POLICY = "takeover_policy";
    private static final String KEY_AUTOSTART = "autostart";
    private static final String KEY_SCREENSAVER = "screensaver";
    private static final String KEY_SCHEDULE = "usage_schedule";
    private static final String KEY_USAGE = "usage_log";
    private static final String KEY_LOCATION_ASKED = "location_asked";
    private static final String KEY_PC_HISTORY = "pc_history";
    private static final String KEY_PC_FORGOTTEN = "pc_forgotten";
    private static final String KEY_SHOW_TOKENS = "show_tokens";
    /** When each phone's key was given ({token: millis}); computers' keys are not listed. */
    private static final String KEY_PHONE_TOKENS = "phone_token_issued";
    private static final String KEY_PHONE_TRUST = "phone_trust";
    private static final String KEY_TOKENS_V2 = "show_tokens_v2";
    private static final String KEY_ADMIN_HASH = "admin_pin_hash";
    private static final String KEY_ADMIN_SALT = "admin_pin_salt";

    public Quality getQuality() {
        try {
            return Quality.valueOf(prefs.getString(KEY_QUALITY, Quality.SHARP.name()));
        } catch (IllegalArgumentException e) {
            return Quality.SHARP;
        }
    }

    /**
     * Writes a quality preset into Moonlight's stream settings. The user can
     * still fine-tune them afterwards in the advanced picture settings.
     */
    public void setQuality(Quality quality) {
        SharedPreferences stream = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor e = stream.edit();
        switch (quality) {
            case SMOOTH:
                e.putString("list_resolution", "1920x1080")
                        .putString("list_fps", "60")
                        .putInt("seekbar_bitrate_kbps", 30000)
                        .putString("frame_pacing", "smoothness");
                break;
            case SLOW_NETWORK:
                e.putString("list_resolution", "1280x720")
                        .putString("list_fps", "30")
                        .putInt("seekbar_bitrate_kbps", 6000)
                        .putString("frame_pacing", "balanced");
                break;
            case SHARP:
            default:
                // Native resolution avoids scaling blur on text
                String resolution = nativeResolution();
                e.putString("list_resolution", resolution)
                        .putString("list_fps", "60")
                        .putInt("seekbar_bitrate_kbps", resolution.equals("3840x2160") ? 40000 : 20000)
                        .putString("frame_pacing", "balanced");
                break;
        }
        e.apply();
        prefs.edit().putString(KEY_QUALITY, quality.name()).apply();
    }

    /** True when sound plays on the TV, false when it stays on the computer. */
    public boolean isAudioOnTv() {
        return !PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("checkbox_host_audio", false);
    }

    public void setAudioOnTv(boolean onTv) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean("checkbox_host_audio", !onTv).apply();
    }

    /** True: the picture fills the whole TV (it may stretch); false: it keeps its shape, with borders if needed. */
    public boolean isFillScreen() {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("checkbox_stretch_video", false);
    }

    public void setFillScreen(boolean fill) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean("checkbox_stretch_video", fill).apply();
    }

    /** What happens when a second computer asks to cast while another one is being shown. */
    public enum TakeoverPolicy { NEVER, ASK, ALWAYS }

    public TakeoverPolicy getTakeoverPolicy() {
        String v = prefs.getString(KEY_TAKEOVER_POLICY, null);
        if (v == null) {
            // Older versions had an on/off switch; "off" becomes "ask", which is the new default
            return prefs.getBoolean(KEY_ALLOW_TAKEOVER, false) ? TakeoverPolicy.ALWAYS : TakeoverPolicy.ASK;
        }
        try {
            return TakeoverPolicy.valueOf(v);
        } catch (IllegalArgumentException e) {
            return TakeoverPolicy.ASK;
        }
    }

    public void setTakeoverPolicy(TakeoverPolicy policy) {
        prefs.edit().putString(KEY_TAKEOVER_POLICY, policy.name()).apply();
    }

    /** Open Proyecta TV when the TV turns on. */
    public boolean isAutostart() {
        return prefs.getBoolean(KEY_AUTOSTART, false);
    }

    public void setAutostart(boolean on) {
        prefs.edit().putBoolean(KEY_AUTOSTART, on).apply();
    }

    /** Dim and move the home screen after a while without use, to protect OLED panels. */
    public boolean isScreensaverEnabled() {
        return prefs.getBoolean(KEY_SCREENSAVER, true);
    }

    public void setScreensaverEnabled(boolean on) {
        prefs.edit().putBoolean(KEY_SCREENSAVER, on).apply();
    }

    /** Hours when casting and files are accepted, as UsageSchedule writes it; "" for always. */
    public String getSchedule() {
        return prefs.getString(KEY_SCHEDULE, "");
    }

    public void setSchedule(String schedule) {
        prefs.edit().putString(KEY_SCHEDULE, schedule).apply();
    }

    public String getUsageLog() {
        return prefs.getString(KEY_USAGE, "");
    }

    public void setUsageLog(String json) {
        prefs.edit().putString(KEY_USAGE, json).apply();
    }

    public boolean wasLocationAsked() {
        return prefs.getBoolean(KEY_LOCATION_ASKED, false);
    }

    public void setLocationAsked() {
        prefs.edit().putBoolean(KEY_LOCATION_ASKED, true).apply();
    }

    // ---- PCs that used this TV ----

    public synchronized PcHistory getPcHistory() {
        return new PcHistory(prefs.getString(KEY_PC_HISTORY, null), prefs.getString(KEY_PC_FORGOTTEN, null));
    }

    public synchronized void savePcHistory(PcHistory history) {
        prefs.edit()
                .putString(KEY_PC_HISTORY, history.pcsJson())
                .putString(KEY_PC_FORGOTTEN, history.forgottenJson())
                .apply();
    }

    // ---- Computers allowed to show files without asking (after the first approval) ----

    private org.json.JSONObject showTokens() {
        if (!prefs.getBoolean(KEY_TOKENS_V2, false)) {
            // Keys from 0.6 and older do not say whether they went to a phone, so a phone accepted
            // back then would be remembered forever: everyone is asked once more instead
            prefs.edit().putString(KEY_SHOW_TOKENS, "{}").putBoolean(KEY_TOKENS_V2, true).apply();
        }
        try {
            return new org.json.JSONObject(prefs.getString(KEY_SHOW_TOKENS, "{}"));
        } catch (org.json.JSONException e) {
            return new org.json.JSONObject();
        }
    }

    /** Gives a computer a key so it can show files again without asking on the TV. */
    public synchronized String issueShowToken(String sender) {
        org.json.JSONObject tokens = showTokens();
        String token = ShowSession.randomHex(24);
        try {
            tokens.put(token, sender);
        } catch (org.json.JSONException ignored) {
            // cannot happen
        }
        prefs.edit().putString(KEY_SHOW_TOKENS, tokens.toString()).apply();
        return token;
    }

    /** The computer a key was given to, or null when the key is unknown or has run out. */
    public synchronized String showTokenSender(String token) {
        return tokenSender(token, false);
    }

    /**
     * Like {@link #showTokenSender}, for starting something new on the TV (files, a phone's
     * screen or camera): with "ask every time" a phone's key never skips the question.
     */
    public synchronized String startTokenSender(String token) {
        return tokenSender(token, true);
    }

    private String tokenSender(String token, boolean forStart) {
        if (token == null || !token.matches("[0-9a-f]{48}")) {
            return null;
        }
        String sender = showTokens().optString(token, "");
        if (sender.isEmpty()) {
            return null;
        }
        long issued = phoneTokens().optLong(token, -1);
        if (issued >= 0 && !phoneKeyValid(getPhoneTrust(), issued, System.currentTimeMillis(), forStart,
                java.util.TimeZone.getDefault())) {
            return null;
        }
        return sender;
    }

    // ---- Phones accepted on the TV ----

    /** How long the TV remembers a phone someone accepted with the remote. */
    public enum PhoneTrust { ASK, DAY, ALWAYS }

    public PhoneTrust getPhoneTrust() {
        try {
            return PhoneTrust.valueOf(prefs.getString(KEY_PHONE_TRUST, PhoneTrust.DAY.name()));
        } catch (IllegalArgumentException e) {
            return PhoneTrust.DAY;
        }
    }

    public void setPhoneTrust(PhoneTrust trust) {
        prefs.edit().putString(KEY_PHONE_TRUST, trust.name()).apply();
    }

    /**
     * Whether a phone's key, given at {@code issued}, still counts at {@code now}. "Until the end
     * of the day" ends at midnight on the TV's clock. With "ask every time" the key still serves
     * what the phone does during the day (stop, slide keys), but never starts something new.
     */
    static boolean phoneKeyValid(PhoneTrust trust, long issued, long now, boolean forStart, java.util.TimeZone zone) {
        if (trust == PhoneTrust.ALWAYS) {
            return true;
        }
        if (trust == PhoneTrust.ASK && forStart) {
            return false;
        }
        return now >= issued && sameDay(issued, now, zone);
    }

    static boolean sameDay(long a, long b, java.util.TimeZone zone) {
        java.util.Calendar ca = java.util.Calendar.getInstance(zone);
        ca.setTimeInMillis(a);
        java.util.Calendar cb = java.util.Calendar.getInstance(zone);
        cb.setTimeInMillis(b);
        return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR)
                && ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private org.json.JSONObject phoneTokens() {
        try {
            return new org.json.JSONObject(prefs.getString(KEY_PHONE_TOKENS, "{}"));
        } catch (org.json.JSONException e) {
            return new org.json.JSONObject();
        }
    }

    /**
     * Gives a phone a key, which lasts as the "phones accepted" setting says. Keys of other days
     * are dropped here (unless phones are remembered always), so the list does not grow.
     */
    public synchronized String issuePhoneToken(String sender) {
        String token = issueShowToken(sender);
        long now = System.currentTimeMillis();
        org.json.JSONObject issued = phoneTokens();
        org.json.JSONObject tokens = showTokens();
        if (getPhoneTrust() != PhoneTrust.ALWAYS) {
            java.util.List<String> old = new java.util.ArrayList<>();
            for (java.util.Iterator<String> it = issued.keys(); it.hasNext(); ) {
                String t = it.next();
                if (!sameDay(issued.optLong(t, 0), now, java.util.TimeZone.getDefault())) {
                    old.add(t);
                }
            }
            for (String t : old) {
                issued.remove(t);
                tokens.remove(t);
            }
        }
        try {
            issued.put(token, now);
        } catch (org.json.JSONException ignored) {
            // cannot happen
        }
        prefs.edit()
                .putString(KEY_PHONE_TOKENS, issued.toString())
                .putString(KEY_SHOW_TOKENS, tokens.toString())
                .apply();
        return token;
    }

    /** Forgetting a computer also takes away its key for showing files. */
    public synchronized void removeShowTokens(String sender) {
        org.json.JSONObject tokens = showTokens();
        java.util.List<String> remove = new java.util.ArrayList<>();
        for (java.util.Iterator<String> it = tokens.keys(); it.hasNext(); ) {
            String t = it.next();
            if (tokens.optString(t, "").equalsIgnoreCase(sender)) {
                remove.add(t);
            }
        }
        for (String t : remove) {
            tokens.remove(t);
        }
        prefs.edit().putString(KEY_SHOW_TOKENS, tokens.toString()).apply();
    }

    // ---- Administrator PIN (protects settings on the TV and remote configuration) ----

    public boolean hasAdminPin() {
        return prefs.getString(KEY_ADMIN_HASH, null) != null;
    }

    /** Sets the administrator PIN, or removes it when pin is null or empty. */
    public void setAdminPin(String pin) {
        if (pin == null || pin.isEmpty()) {
            prefs.edit().remove(KEY_ADMIN_HASH).remove(KEY_ADMIN_SALT).apply();
            return;
        }
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String saltHex = toHex(salt);
        prefs.edit().putString(KEY_ADMIN_SALT, saltHex).putString(KEY_ADMIN_HASH, hashPin(saltHex, pin)).apply();
    }

    /** True when there is no administrator PIN, or when pin matches it. */
    public boolean checkAdminPin(String pin) {
        String hash = prefs.getString(KEY_ADMIN_HASH, null);
        if (hash == null) {
            return true;
        }
        if (pin == null) {
            return false;
        }
        String salt = prefs.getString(KEY_ADMIN_SALT, "");
        return MessageDigest.isEqual(hash.getBytes(StandardCharsets.US_ASCII),
                hashPin(salt, pin).getBytes(StandardCharsets.US_ASCII));
    }

    public static boolean isValidAdminPin(String pin) {
        return pin != null && pin.matches("[0-9]{4,8}");
    }

    private static String hashPin(String saltHex, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] data = (saltHex + ":" + pin).getBytes(StandardCharsets.UTF_8);
            byte[] out = data;
            // A few thousand rounds so a copied settings file is slow to brute-force
            for (int i = 0; i < 20000; i++) {
                out = md.digest(out);
            }
            return toHex(out);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format(java.util.Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    /**
     * Switches the stream settings from gaming to productivity defaults once,
     * on first launch.
     */
    public void applyProductivityDefaultsOnce() {
        if (prefs.getBoolean(KEY_DEFAULTS_APPLIED, false)) {
            return;
        }

        setQuality(Quality.SHARP);
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                // Game-specific options that make no sense for a desktop
                .putBoolean("checkbox_enable_sops", false)
                .putBoolean("checkbox_show_onscreen_controls", false)
                // Play audio on the TV (videos in presentations), not on the PC
                .putBoolean("checkbox_host_audio", false)
                // Avoid "poor connection" toasts covering slides
                .putBoolean("checkbox_disable_warnings", true)
                .apply();

        prefs.edit().putBoolean(KEY_DEFAULTS_APPLIED, true).apply();
    }

    private String nativeResolution() {
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            Display display = wm.getDefaultDisplay();
            int w;
            int h;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                // Physical mode, not the (often 1080p) UI size
                Display.Mode mode = display.getMode();
                w = mode.getPhysicalWidth();
                h = mode.getPhysicalHeight();
            } else {
                DisplayMetrics m = new DisplayMetrics();
                display.getRealMetrics(m);
                w = m.widthPixels;
                h = m.heightPixels;
            }
            int longSide = Math.max(w, h);
            if (longSide >= 3840) {
                return "3840x2160";
            } else if (longSide >= 2560) {
                return "2560x1440";
            } else if (longSide >= 1920) {
                return "1920x1080";
            } else {
                return "1280x720";
            }
        } catch (RuntimeException e) {
            return "1920x1080";
        }
    }
}
