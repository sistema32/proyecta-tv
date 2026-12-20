package com.limelight.proyecta;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * Files shown recently, kept by their SHA-256 for a while so that showing the same presentation
 * again does not send them again over the Wi-Fi. Lives in the app's cache: Android may also
 * clear it when storage runs low.
 */
final class ShowCache {
    static final long MAX_BYTES = 400L * 1024 * 1024;
    static final long MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000;

    private final File dir;

    ShowCache(File dir) {
        this.dir = dir;
    }

    static boolean isSha256(String s) {
        return s != null && s.matches("[0-9a-f]{64}");
    }

    /** The cached file with this fingerprint and size, or null. */
    synchronized File find(String sha256, long size) {
        if (!isSha256(sha256)) {
            return null;
        }
        File f = new File(dir, sha256);
        if (!f.isFile() || f.length() != size) {
            return null;
        }
        //noinspection ResultOfMethodCallIgnored
        f.setLastModified(System.currentTimeMillis());
        return f;
    }

    /** Keeps a copy of a file that was just received and checked against its fingerprint. */
    synchronized void store(File source, String sha256) {
        if (!isSha256(sha256) || source.length() > MAX_BYTES / 2) {
            return;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        File target = new File(dir, sha256);
        if (target.isFile() && target.length() == source.length()) {
            //noinspection ResultOfMethodCallIgnored
            target.setLastModified(System.currentTimeMillis());
            return;
        }
        File part = new File(dir, sha256 + ".part");
        try {
            link(source, part);
            if (!part.renameTo(target)) {
                throw new IOException("rename failed");
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return;
        }
        prune(System.currentTimeMillis());
    }

    /** Drops files not used for MAX_AGE_MS, then the oldest ones beyond MAX_BYTES. */
    synchronized void prune(long now) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        long total = 0;
        for (File f : files) {
            boolean keep = isSha256(f.getName()) && now - f.lastModified() < MAX_AGE_MS
                    && total + f.length() <= MAX_BYTES;
            if (keep) {
                total += f.length();
            } else {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    /** A second name for the same file where possible (no extra space), a copy otherwise. */
    static void link(File from, File to) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        to.delete();
        try {
            android.system.Os.link(from.getAbsolutePath(), to.getAbsolutePath());
            if (to.isFile()) {
                return;
            }
        } catch (Throwable ignored) {
            // Not on this file system (or not on Android at all): copy instead
        }
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    static String hex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }
}
