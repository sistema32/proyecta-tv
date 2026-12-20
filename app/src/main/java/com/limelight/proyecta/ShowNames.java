package com.limelight.proyecta;

import java.util.Locale;

/**
 * Names for files a phone sends. Files picked or shared on a phone often have a name without
 * an extension, or none at all ("1000123456" from a gallery), while the TV decides what a file
 * is from its extension. Kept free of Android classes so it can be tested.
 */
final class ShowNames {
    private ShowNames() {}

    /** Extension for a MIME type the TV can show, or null. */
    static String extensionFor(String mime) {
        if (mime == null) {
            return null;
        }
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "image/jpeg":
            case "image/jpg":
                return "jpg";
            case "image/png":
                return "png";
            case "image/webp":
                return "webp";
            case "image/gif":
                return "gif";
            case "image/bmp":
            case "image/x-ms-bmp":
                return "bmp";
            case "application/pdf":
                return "pdf";
            case "video/mp4":
                return "mp4";
            case "video/webm":
                return "webm";
            case "video/x-matroska":
                return "mkv";
            case "video/3gpp":
                return "3gp";
            default:
                return null;
        }
    }

    /**
     * A name the TV accepts: the file's own name when its extension is one the TV shows, else the
     * name with the extension for its MIME type. Null when the TV cannot show it at all; pictures
     * in other formats (HEIC, for example) are turned into JPEG before this.
     */
    static String nameFor(String displayName, String mime, int index) {
        String name = displayName == null ? "" : displayName.trim();
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        if (name.isEmpty()) {
            name = "archivo-" + (index + 1);
        }
        if (name.length() > 100) {
            String ext = ShowRequest.extensionOf(name);
            name = name.substring(0, 90) + (ext.isEmpty() ? "" : "." + ext);
        }
        if (ShowRequest.kindOf(name) != null) {
            return name;
        }
        String ext = extensionFor(mime);
        return ext == null ? null : name + "." + ext;
    }

    /** The same name with a .jpg extension, for a picture turned into JPEG. */
    static String asJpeg(String name, int index) {
        String base = name == null || name.trim().isEmpty() ? "foto-" + (index + 1) : name.trim();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        if (base.length() > 90) {
            base = base.substring(0, 90);
        }
        return base + ".jpg";
    }
}
