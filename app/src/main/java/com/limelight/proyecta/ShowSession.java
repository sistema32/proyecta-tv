package com.limelight.proyecta;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Files a computer is sending to show on the TV. They are kept in their own folder of the app's
 * cache and deleted when the slideshow ends or another session replaces this one.
 */
final class ShowSession {
    private static final SecureRandom RANDOM = new SecureRandom();
    /** A session whose files are not all sent within this time is dropped. */
    static final long UPLOAD_TIMEOUT_MS = 15 * 60 * 1000;

    final String id;
    final String host;
    final ShowRequest request;
    final File dir;
    final long createdAt;
    /** The slideshow opened: from then on it owns the files and deletes them when it ends. */
    volatile boolean started;
    private final boolean[] received;

    ShowSession(String host, ShowRequest request, File parentDir, long now) {
        this.id = randomHex(16);
        this.host = host;
        this.request = request;
        this.dir = new File(parentDir, id);
        this.createdAt = now;
        this.received = new boolean[request.items.size()];
    }

    static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    File fileFor(int index) {
        return new File(dir, index + "." + request.items.get(index).extension);
    }

    boolean isExpired(long now) {
        return now - createdAt > UPLOAD_TIMEOUT_MS;
    }

    synchronized boolean isComplete() {
        for (boolean r : received) {
            if (!r) {
                return false;
            }
        }
        return true;
    }

    /**
     * Saves file number index from the request body. The body must be exactly the size the computer
     * announced; anything else is refused and nothing is kept.
     */
    void receive(int index, InputStream in, long length) throws IOException {
        if (index < 0 || index >= received.length) {
            throw new IllegalArgumentException("Bad file index");
        }
        long expected = request.items.get(index).size;
        if (length != expected) {
            throw new IllegalArgumentException("Size does not match the announced size");
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        File target = fileFor(index);
        byte[] buf = new byte[64 * 1024];
        long done = 0;
        boolean ok = false;
        MessageDigest sha = sha256();
        try (OutputStream out = new FileOutputStream(target)) {
            while (done < expected) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, expected - done));
                if (r < 0) {
                    throw new IOException("Upload ended early");
                }
                out.write(buf, 0, r);
                sha.update(buf, 0, r);
                done += r;
            }
            String announced = request.items.get(index).sha256;
            if (!announced.isEmpty() && !announced.equals(ShowCache.hex(sha.digest()))) {
                throw new IllegalArgumentException("The file does not match its sha256");
            }
            ok = true;
        } finally {
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
        synchronized (this) {
            received[index] = true;
        }
    }

    /** Takes file number index from the cache of recent files instead of receiving it. */
    void useCached(int index, File cached) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        ShowCache.link(cached, fileFor(index));
        synchronized (this) {
            received[index] = true;
        }
    }

    /** Indexes of the files already here (from the cache), for the answer to the computer. */
    synchronized java.util.List<Integer> receivedIndexes() {
        java.util.List<Integer> have = new java.util.ArrayList<>();
        for (int i = 0; i < received.length; i++) {
            if (received[i]) {
                have.add(i);
            }
        }
        return have;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Deletes the session's files. */
    void delete() {
        deleteTree(dir);
    }

    static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteTree(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
