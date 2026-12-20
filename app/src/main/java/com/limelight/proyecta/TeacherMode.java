package com.limelight.proyecta;

/**
 * Teacher mode: one computer in the room (the teacher's) decides who shows their screen on the
 * TV. Students' requests wait for the teacher instead of being asked on the TV. The mode ends
 * when the teacher gives it up, or when their computer stops checking in for a while (closed,
 * or left the room).
 */
final class TeacherMode {
    /** The teacher's computer checks in every few seconds; after this long without it the mode ends. */
    static final long EXPIRY_MS = 90_000;

    private String host;
    private String name;
    private long seen;

    synchronized boolean isActive(long now) {
        if (host != null && now - seen > EXPIRY_MS) {
            host = null;
            name = null;
        }
        return host != null;
    }

    synchronized boolean isTeacher(String h, long now) {
        return isActive(now) && host.equals(h);
    }

    /** The teacher's name, or null when there is no teacher. */
    synchronized String teacherName(long now) {
        return isActive(now) ? name : null;
    }

    /** True if h may become (or stays) the teacher: nobody else is. */
    synchronized boolean claim(String h, String n, long now) {
        if (isActive(now) && !host.equals(h)) {
            return false;
        }
        host = h;
        name = n;
        seen = now;
        return true;
    }

    synchronized void seen(String h, long now) {
        if (isTeacher(h, now)) {
            seen = now;
        }
    }

    synchronized boolean release(String h, long now) {
        if (!isTeacher(h, now)) {
            return false;
        }
        host = null;
        name = null;
        return true;
    }
}
