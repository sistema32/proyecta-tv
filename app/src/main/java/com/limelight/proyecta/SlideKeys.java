package com.limelight.proyecta;

import android.view.KeyEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Slide keys for the computer that is casting: the TV remote's arrows (and a phone) put keys
 * here, and Proyecta on the computer collects them with a waiting request and presses them.
 * The computer opens the connection, so no port has to be opened in its firewall.
 */
public final class SlideKeys {
    /** A computer counts as listening for this long after its last request. */
    static final long LISTENER_MS = 60_000;
    private static final int MAX_QUEUED = 20;

    private static final Object lock = new Object();
    private static final ArrayDeque<String> queue = new ArrayDeque<>();
    private static String listenerHost;
    private static long listenerSeen;
    private static int waiters;

    private SlideKeys() {}

    /** The key a remote button stands for, or null when it is not a slide key. */
    public static String keyFor(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                return "left";
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                return "right";
            case KeyEvent.KEYCODE_DPAD_UP:
                return "up";
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return "down";
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                return "pageup";
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                return "pagedown";
            default:
                return null;
        }
    }

    public static boolean isKey(String key) {
        return key.equals("left") || key.equals("right") || key.equals("up") || key.equals("down")
                || key.equals("pageup") || key.equals("pagedown");
    }

    /** True while the computer at host (or any computer, for null) collects keys. */
    public static boolean hasListener(String host) {
        synchronized (lock) {
            if (listenerHost == null || (host != null && !host.equals(listenerHost))) {
                return false;
            }
            return waiters > 0 || now() - listenerSeen < LISTENER_MS;
        }
    }

    /** Queues a key for the listening computer; false when nobody listens. */
    public static boolean push(String key) {
        synchronized (lock) {
            if (!hasListener(null)) {
                return false;
            }
            if (queue.size() >= MAX_QUEUED) {
                queue.pollFirst();
            }
            queue.addLast(key);
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Waits up to waitMs for keys on behalf of the computer at host and returns them, or an
     * empty list. A new computer takes over and old keys are dropped.
     */
    public static List<String> await(String host, long waitMs) throws InterruptedException {
        synchronized (lock) {
            if (!host.equals(listenerHost)) {
                listenerHost = host;
                queue.clear();
            }
            listenerSeen = now();
            waiters++;
            try {
                long end = now() + waitMs;
                while (queue.isEmpty() && host.equals(listenerHost)) {
                    long left = end - now();
                    if (left <= 0) {
                        break;
                    }
                    lock.wait(left);
                }
                List<String> keys = new ArrayList<>();
                if (host.equals(listenerHost)) {
                    keys.addAll(queue);
                    queue.clear();
                }
                return keys;
            } finally {
                waiters--;
                listenerSeen = now();
            }
        }
    }

    /** Forgets the listener, for example when the computer stops casting. */
    public static void reset() {
        synchronized (lock) {
            listenerHost = null;
            queue.clear();
            lock.notifyAll();
        }
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }
}
