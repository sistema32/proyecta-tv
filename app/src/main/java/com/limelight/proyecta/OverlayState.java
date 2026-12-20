package com.limelight.proyecta;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * What the TV shows on top of everything else: a countdown and a short message for the room.
 * Plain state with no Android views, so it can be tested; TvOverlay draws it.
 */
public final class OverlayState {
    public static final int MAX_TIMER_SECONDS = 3 * 60 * 60;
    public static final int MAX_MESSAGE_CHARS = 140;
    public static final int DEFAULT_MESSAGE_SECONDS = 15;
    public static final int MAX_MESSAGE_SECONDS = 60 * 60;
    /** "Time is up" stays on screen this long. */
    public static final long TIME_UP_MS = 15_000;

    /** Countdown end, in now() milliseconds; 0 when there is none. */
    private long timerEnd;
    private String message = "";
    private long messageUntil;
    private boolean beeped;

    /** A change asked for over the network; null fields stay as they are. */
    public static final class Change {
        public final Integer timerSeconds;
        public final String message;
        public final int messageSeconds;

        Change(Integer timerSeconds, String message, int messageSeconds) {
            this.timerSeconds = timerSeconds;
            this.message = message;
            this.messageSeconds = messageSeconds;
        }

        public static Change parse(JSONObject o) {
            Integer timer = null;
            if (o.has("timer")) {
                Object t = o.opt("timer");
                if (!(t instanceof Number)) {
                    throw new IllegalArgumentException("timer must be a number of seconds");
                }
                double seconds = ((Number) t).doubleValue();
                if (seconds < 0 || seconds > MAX_TIMER_SECONDS) {
                    throw new IllegalArgumentException("timer must be 0 to " + MAX_TIMER_SECONDS + " seconds");
                }
                timer = (int) seconds;
            }
            String message = null;
            if (o.has("message")) {
                Object m = o.opt("message");
                if (!(m instanceof String)) {
                    throw new IllegalArgumentException("message must be text");
                }
                message = clean((String) m);
                if (message.length() > MAX_MESSAGE_CHARS) {
                    throw new IllegalArgumentException("message is longer than " + MAX_MESSAGE_CHARS + " characters");
                }
            }
            if (timer == null && message == null) {
                throw new IllegalArgumentException("Needs timer or message");
            }
            int messageSeconds = o.optInt("messageSeconds", DEFAULT_MESSAGE_SECONDS);
            if (messageSeconds < 1 || messageSeconds > MAX_MESSAGE_SECONDS) {
                throw new IllegalArgumentException("messageSeconds must be 1 to " + MAX_MESSAGE_SECONDS);
            }
            return new Change(timer, message, messageSeconds);
        }

        /** One line of printable text: new lines and control characters become spaces. */
        static String clean(String s) {
            StringBuilder b = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                b.append(Character.isISOControl(c) ? ' ' : c);
            }
            return b.toString().replaceAll(" {2,}", " ").trim();
        }
    }

    public synchronized void apply(Change c, long now) {
        if (c.timerSeconds != null) {
            timerEnd = c.timerSeconds > 0 ? now + c.timerSeconds * 1000L : 0;
            beeped = false;
        }
        if (c.message != null) {
            message = c.message;
            messageUntil = message.isEmpty() ? 0 : now + c.messageSeconds * 1000L;
        }
    }

    /** Whole seconds left, rounded up; 0 once time is up; -1 with no countdown. */
    public synchronized int secondsLeft(long now) {
        if (timerEnd == 0) {
            return -1;
        }
        long left = timerEnd - now;
        return left <= 0 ? 0 : (int) ((left + 999) / 1000);
    }

    /** True for a while after the countdown reached zero. */
    public synchronized boolean timeUp(long now) {
        return timerEnd != 0 && now >= timerEnd && now < timerEnd + TIME_UP_MS;
    }

    /** True once per countdown, the first time it is asked after reaching zero. */
    public synchronized boolean takeBeep(long now) {
        if (timerEnd == 0 || now < timerEnd || beeped) {
            return false;
        }
        beeped = true;
        return now < timerEnd + TIME_UP_MS;
    }

    public synchronized String message(long now) {
        return now < messageUntil ? message : "";
    }

    /** True while there is anything to draw. */
    public synchronized boolean visible(long now) {
        return secondsLeft(now) > 0 || timeUp(now) || !message(now).isEmpty();
    }

    public synchronized JSONObject toJson(long now) {
        JSONObject o = new JSONObject();
        try {
            o.put("timerLeft", Math.max(secondsLeft(now), 0));
            o.put("message", message(now));
        } catch (JSONException ignored) {}
        return o;
    }

    /** "4:05", or "1:02:03" past an hour. */
    public static String format(int seconds) {
        int h = seconds / 3600;
        int m = (seconds / 60) % 60;
        int s = seconds % 60;
        return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(java.util.Locale.ROOT, "%d:%02d", m, s);
    }
}
