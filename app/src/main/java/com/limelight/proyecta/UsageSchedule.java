package com.limelight.proyecta;

import java.util.Locale;

/**
 * When the TV accepts casts and files: for example 07:30 to 18:30, Monday to Friday.
 * Kept as "07:30-18:30/12345" (days 1 = Monday … 7 = Sunday); "" means always.
 */
final class UsageSchedule {
    final int fromMinute;
    final int toMinute;
    /** Bit d (1-7) set when day d is a school day. */
    final int days;

    private UsageSchedule(int from, int to, int days) {
        this.fromMinute = from;
        this.toMinute = to;
        this.days = days;
    }

    /** Null for "" (no schedule). Throws IllegalArgumentException for anything malformed. */
    static UsageSchedule parse(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        String[] parts = s.trim().split("/");
        String[] times = parts[0].split("-");
        if (times.length != 2) {
            throw new IllegalArgumentException("schedule must look like 07:30-18:30/12345");
        }
        int from = minute(times[0]);
        int to = minute(times[1]);
        if (from >= to) {
            throw new IllegalArgumentException("The schedule must end after it starts");
        }
        int days = 0;
        String dayText = parts.length > 1 ? parts[1] : "12345";
        if (parts.length > 2 || dayText.isEmpty()) {
            throw new IllegalArgumentException("schedule must look like 07:30-18:30/12345");
        }
        for (char c : dayText.toCharArray()) {
            if (c < '1' || c > '7') {
                throw new IllegalArgumentException("Days go from 1 (Monday) to 7 (Sunday)");
            }
            days |= 1 << (c - '0');
        }
        return new UsageSchedule(from, to, days);
    }

    private static int minute(String hhmm) {
        String t = hhmm.trim();
        if (!t.matches("\\d{1,2}:\\d{2}")) {
            throw new IllegalArgumentException("Times are written as 07:30");
        }
        int h = Integer.parseInt(t.substring(0, t.indexOf(':')));
        int m = Integer.parseInt(t.substring(t.indexOf(':') + 1));
        if (h > 24 || m > 59 || (h == 24 && m > 0)) {
            throw new IllegalArgumentException("Times are written as 07:30");
        }
        return h * 60 + m;
    }

    /** isoDay: 1 = Monday … 7 = Sunday. */
    boolean allows(int isoDay, int minuteOfDay) {
        return (days & (1 << isoDay)) != 0 && minuteOfDay >= fromMinute && minuteOfDay < toMinute;
    }

    boolean allowsNow() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int day = c.get(java.util.Calendar.DAY_OF_WEEK); // Sunday = 1
        int iso = day == java.util.Calendar.SUNDAY ? 7 : day - 1;
        return allows(iso, c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE));
    }

    /** "07:30–18:30". */
    String hours() {
        return String.format(Locale.ROOT, "%02d:%02d–%02d:%02d", fromMinute / 60, fromMinute % 60, toMinute / 60, toMinute % 60);
    }

    /** "07:30–18:30, lunes a viernes" in the TV's language. */
    static String describe(android.content.Context ctx, UsageSchedule s) {
        int weekdays = 0b111110;
        String days = s.days == weekdays ? ctx.getString(com.limelight.R.string.schedule_weekdays)
                : s.days == (weekdays | 0b10000000) ? ctx.getString(com.limelight.R.string.schedule_every_day)
                : ctx.getString(com.limelight.R.string.schedule_some_days);
        return s.hours() + ", " + days;
    }

    @Override
    public String toString() {
        StringBuilder d = new StringBuilder();
        for (int i = 1; i <= 7; i++) {
            if ((days & (1 << i)) != 0) {
                d.append(i);
            }
        }
        return String.format(Locale.ROOT, "%02d:%02d-%02d:%02d/%s", fromMinute / 60, fromMinute % 60,
                toMinute / 60, toMinute % 60, d);
    }
}
