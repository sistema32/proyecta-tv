package com.limelight.proyecta;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/** The last requests the control server received, for Settings → Diagnostics. */
public final class DiagnosticsLog {
    private static final int MAX = 20;
    private static final LinkedList<String> entries = new LinkedList<>();
    private static String lastEvent;

    private DiagnosticsLog() {}

    public static synchronized void request(String ip, String method, String path, int status) {
        add(String.format(Locale.ROOT, "%s  %s  %s %s → %d", now(), ip, method, path, status));
    }

    /** A notable event, such as a failed mDNS registration or a cast error. */
    public static synchronized void event(String text) {
        lastEvent = now() + "  " + text;
        add(lastEvent);
    }

    public static synchronized List<String> entries() {
        return new ArrayList<>(entries);
    }

    public static synchronized String lastEvent() {
        return lastEvent;
    }

    private static void add(String line) {
        entries.addFirst(line);
        while (entries.size() > MAX) {
            entries.removeLast();
        }
    }

    private static String now() {
        return new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
    }
}
