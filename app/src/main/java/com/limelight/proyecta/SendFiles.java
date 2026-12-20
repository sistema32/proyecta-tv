package com.limelight.proyecta;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.limelight.LimeLog;
import com.limelight.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Gets the files a phone picked or shared ready to send to a TV.
 *
 * Photos are made smaller (at most 2560 pixels, which is more than a 4K TV shows at its sides
 * anyway), turned upright and saved as JPEG: a 5 MB phone photo becomes about 0.5 MB and arrives
 * in a moment over a busy school Wi-Fi, and HEIC photos, which many TVs cannot open, work too.
 * PDF files and videos go as they are.
 */
final class SendFiles {
    static final int MAX_SIDE = 2560;
    private static final long SMALL_PHOTO = 1500 * 1024;

    static final class Item {
        final String name;
        final long size;
        final Uri uri;
        final File file;

        Item(String name, long size, Uri uri, File file) {
            this.name = name;
            this.size = size;
            this.uri = uri;
            this.file = file;
        }

        InputStream open(ContentResolver resolver) throws IOException {
            if (file != null) {
                return new FileInputStream(file);
            }
            InputStream in = resolver.openInputStream(uri);
            if (in == null) {
                throw new IOException("Cannot open " + name);
            }
            return in;
        }
    }

    static final class Result {
        final List<Item> items = new ArrayList<>();
        int skipped;
        /** A string resource explaining why nothing can be sent, or 0. */
        int error;

        long totalBytes() {
            long t = 0;
            for (Item i : items) {
                t += i.size;
            }
            return t;
        }
    }

    private SendFiles() {}

    static File workDir(Context context) {
        return new File(context.getCacheDir(), "send");
    }

    /** Runs off the main thread: copies and converts. */
    static Result prepare(Context context, List<Uri> uris) {
        ContentResolver resolver = context.getContentResolver();
        File dir = workDir(context);
        ShowSession.deleteTree(dir);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();

        Result r = new Result();
        for (int i = 0; i < uris.size(); i++) {
            Uri uri = uris.get(i);
            String display = null;
            long size = -1;
            try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    display = c.isNull(0) ? null : c.getString(0);
                    size = c.isNull(1) ? -1 : c.getLong(1);
                }
            } catch (RuntimeException ignored) {
                // Some apps share files without these columns
            }
            if (display == null) {
                display = uri.getLastPathSegment();
            }
            String mime = resolver.getType(uri);
            try {
                Item item = isPicture(mime, display)
                        ? preparePhoto(context, uri, display, mime, i, dir)
                        : prepareOther(resolver, uri, display, mime, size, i, dir);
                if (item == null) {
                    r.skipped++;
                } else {
                    r.items.add(item);
                }
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                LimeLog.warning("Cannot prepare " + display + ": " + e);
                r.skipped++;
            }
        }

        if (r.items.isEmpty()) {
            r.error = R.string.send_error_none;
        } else if (r.items.size() > ShowRequest.MAX_FILES) {
            r.error = R.string.send_error_too_many;
        } else {
            for (Item item : r.items) {
                if (item.size > ShowRequest.MAX_FILE_BYTES) {
                    r.error = R.string.send_error_too_big;
                }
            }
            if (r.totalBytes() > ShowRequest.MAX_TOTAL_BYTES) {
                r.error = R.string.send_error_total;
            }
        }
        return r;
    }

    private static boolean isPicture(String mime, String name) {
        if (mime != null) {
            return mime.startsWith("image/");
        }
        return name != null && (ShowRequest.kindOf(name) == ShowRequest.Kind.IMAGE
                || name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(heic|heif)$"));
    }

    private static Item prepareOther(ContentResolver resolver, Uri uri, String display, String mime,
                                     long size, int index, File dir) throws IOException {
        String name = ShowNames.nameFor(display, mime, index);
        if (name == null) {
            return null;
        }
        if (size > 0) {
            return new Item(name, size, uri, null);
        }
        // Size unknown: copy it to learn it (and to send exactly what was measured)
        File copy = new File(dir, "file-" + index);
        long copied = copy(resolver, uri, copy);
        return copied > 0 ? new Item(name, copied, null, copy) : null;
    }

    private static Item preparePhoto(Context context, Uri uri, String display, String mime,
                                     int index, File dir) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        File source = new File(dir, "src-" + index);
        long size = copy(resolver, uri, source);
        if (size <= 0) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // Not a picture this phone can open
            return null;
        }
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try {
            orientation = new ExifInterface(source.getPath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {}

        String name = ShowNames.nameFor(display, mime, index);
        boolean upright = ExifTurn.turnOf(orientation) == null;
        boolean fits = Math.max(bounds.outWidth, bounds.outHeight) <= MAX_SIDE;
        if (name != null && upright && fits && size <= SMALL_PHOTO) {
            return new Item(name, size, null, source);
        }

        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bitmap = BitmapFactory.decodeFile(source.getPath(), opts);
        if (bitmap == null) {
            return null;
        }
        Matrix m = ExifTurn.matrix(orientation);
        if (m == null) {
            m = new Matrix();
        }
        float scale = Math.min(1f, (float) MAX_SIDE / Math.max(bitmap.getWidth(), bitmap.getHeight()));
        if (scale < 1f) {
            m.postScale(scale, scale);
        }
        if (!m.isIdentity()) {
            Bitmap turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), m, true);
            if (turned != bitmap) {
                bitmap.recycle();
                bitmap = turned;
            }
        }
        File out = new File(dir, "photo-" + index + ".jpg");
        try (OutputStream os = new FileOutputStream(out)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, os);
        } finally {
            bitmap.recycle();
        }
        //noinspection ResultOfMethodCallIgnored
        source.delete();
        return new Item(ShowNames.asJpeg(display, index), out.length(), null, out);
    }

    private static long copy(ContentResolver resolver, Uri uri, File to) throws IOException {
        long total = 0;
        try (InputStream in = resolver.openInputStream(uri); OutputStream out = new FileOutputStream(to)) {
            if (in == null) {
                return -1;
            }
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                total += n;
                if (total > ShowRequest.MAX_FILE_BYTES) {
                    // Too big to send anyway; keep the size so the limit message shows
                    return total;
                }
            }
        }
        return total;
    }
}
