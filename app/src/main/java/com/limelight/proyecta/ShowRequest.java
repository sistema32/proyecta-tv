package com.limelight.proyecta;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * A computer asks to show files on the TV (POST /api/v1/show):
 *
 * {"sender": "AULA-PC", "interval": 0, "token": "…",
 *  "files": [{"name": "clase.pdf", "size": 123456, "sha256": "…"}, {"name": "foto.jpg", "size": 2345}]}
 *
 * interval: 0 to move on with the remote control or from the PC, or 3–600 seconds between slides.
 * Only pictures, PDF files and videos are accepted; the kind comes from the file name.
 */
final class ShowRequest {
    static final int MAX_FILES = 50;
    static final long MAX_FILE_BYTES = 200L * 1024 * 1024;
    static final long MAX_TOTAL_BYTES = 500L * 1024 * 1024;

    enum Kind { IMAGE, PDF, VIDEO }

    static final class Item {
        final String name;
        final String extension;
        final Kind kind;
        final long size;
        /** SHA-256 of the file in lowercase hex, or "" when the sender did not say. */
        final String sha256;

        Item(String name, String extension, Kind kind, long size) {
            this(name, extension, kind, size, "");
        }

        Item(String name, String extension, Kind kind, long size, String sha256) {
            this.name = name;
            this.extension = extension;
            this.kind = kind;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    final String sender;
    final int intervalSeconds;
    /** Adds the files to this computer's slideshow on screen instead of starting a new one. */
    final boolean append;
    final String token;
    final List<Item> items;

    private ShowRequest(String sender, int intervalSeconds, String token, List<Item> items, boolean append) {
        this.append = append;
        this.sender = sender;
        this.intervalSeconds = intervalSeconds;
        this.token = token;
        this.items = Collections.unmodifiableList(items);
    }

    /** The lower-case extension of a file name, or "" when it has none. */
    static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** Pictures Android can decode, PDF files, and the video formats TVs play; null for anything else. */
    static Kind kindOf(String name) {
        switch (extensionOf(name)) {
            case "jpg":
            case "jpeg":
            case "png":
            case "webp":
            case "gif":
            case "bmp":
                return Kind.IMAGE;
            case "pdf":
                return Kind.PDF;
            case "mp4":
            case "m4v":
            case "webm":
            case "mkv":
            case "3gp":
                return Kind.VIDEO;
            default:
                return null;
        }
    }

    static ShowRequest parse(JSONObject o, String fallbackSender) {
        String sender = o.optString("sender", "").trim();
        if (sender.isEmpty()) {
            sender = fallbackSender;
        }
        if (sender.length() > 60) {
            sender = sender.substring(0, 60);
        }
        int interval = o.optInt("interval", 0);
        if (interval != 0 && (interval < 3 || interval > 600)) {
            throw new IllegalArgumentException("interval must be 0 or 3-600 seconds");
        }
        String token = o.optString("token", "");

        JSONArray files = o.optJSONArray("files");
        if (files == null || files.length() == 0) {
            throw new IllegalArgumentException("files must list at least one file");
        }
        if (files.length() > MAX_FILES) {
            throw new IllegalArgumentException("At most " + MAX_FILES + " files");
        }
        List<Item> items = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) {
                throw new IllegalArgumentException("Each file must be an object");
            }
            String name = f.optString("name", "").trim();
            // Only the name is kept: never a path
            name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
            if (name.isEmpty() || name.length() > 120) {
                throw new IllegalArgumentException("Bad file name");
            }
            Kind kind = kindOf(name);
            if (kind == null) {
                throw new IllegalArgumentException("Unsupported file type: " + name);
            }
            long size = f.optLong("size", -1);
            if (size <= 0 || size > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("Each file must be 1 byte to 200 MB: " + name);
            }
            total += size;
            if (total > MAX_TOTAL_BYTES) {
                throw new IllegalArgumentException("At most 500 MB in total");
            }
            String sha = f.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
            if (!sha.isEmpty() && !ShowCache.isSha256(sha)) {
                throw new IllegalArgumentException("sha256 must be 64 hexadecimal characters: " + name);
            }
            items.add(new Item(name, extensionOf(name), kind, size, sha));
        }
        return new ShowRequest(sender, interval, token, items, o.optBoolean("append", false));
    }
}
