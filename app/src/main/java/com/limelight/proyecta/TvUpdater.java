package com.limelight.proyecta;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Updates the TV app without a store (8.1): looks at the latest published version, downloads its
 * APK and hands it to Android's installer, which asks for confirmation on screen. The new APK must
 * be signed with the same key as the installed one (see docs on signing).
 */
final class TvUpdater {
    static final String RELEASES_URL = "https://api.github.com/repos/sistema32/proyecta-tv/releases/latest";
    static final String ACTION_INSTALLED = "org.proyectatv.receiver.UPDATE_RESULT";

    static final class Update {
        final String version;
        final String apkUrl;
        final long size;

        Update(String version, String apkUrl, long size) {
            this.version = version;
            this.apkUrl = apkUrl;
            this.size = size;
        }
    }

    interface Failure {
        void onFailure(String message);
    }

    interface Progress {
        void onBytes(long done, long total);
    }

    /** The newer version in a GitHub "latest release" answer, or null. debug picks the debug APK. */
    static Update newer(JSONObject release, String current, boolean debug) {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) {
            return null;
        }
        String version = release.optString("tag_name", "").replaceFirst("^[vV]", "");
        if (compare(version, current) <= 0) {
            return null;
        }
        JSONArray assets = release.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            String name = a != null ? a.optString("name", "").toLowerCase(java.util.Locale.ROOT) : "";
            if (name.endsWith(".apk") && name.contains("debug") == debug) {
                return new Update(version, a.optString("browser_download_url"), a.optLong("size", -1));
            }
        }
        return null;
    }

    /** Compares "0.5.0"-style versions; anything after a "-" is ignored. */
    static int compare(String a, String b) {
        String[] x = a.split("-")[0].split("\\.");
        String[] y = b.split("-")[0].split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? parse(x[i]) : 0;
            int q = i < y.length ? parse(y[i]) : 0;
            if (p != q) {
                return Integer.compare(p, q);
            }
        }
        return 0;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Blocking: asks GitHub for the latest release. Null when offline or not published. */
    static Update check(String current, boolean debug) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(RELEASES_URL).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "ProyectaTV/" + current);
            if (c.getResponseCode() != 200) {
                return null;
            }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    buf.write(b, 0, n);
                }
                return newer(new JSONObject(new String(buf.toByteArray(), StandardCharsets.UTF_8)), current, debug);
            }
        } catch (IOException | JSONException e) {
            return null;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    /**
     * Blocking: downloads the APK straight into an installer session and commits it. Android then
     * shows its own confirmation (and, the first time, asks to allow installing apps from Proyecta).
     */
    static void install(Context ctx, Update u, Progress progress) throws IOException {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            HttpURLConnection c = (HttpURLConnection) new URL(u.apkUrl).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(true);
            try (InputStream in = c.getInputStream();
                 OutputStream out = session.openWrite("proyecta.apk", 0, u.size > 0 ? u.size : -1)) {
                byte[] b = new byte[64 * 1024];
                long done = 0;
                int n;
                while ((n = in.read(b)) > 0) {
                    out.write(b, 0, n);
                    done += n;
                    progress.onBytes(done, u.size);
                }
                session.fsync(out);
            } finally {
                c.disconnect();
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent result = PendingIntent.getBroadcast(ctx, id,
                    new Intent(ACTION_INSTALLED).setPackage(ctx.getPackageName()), flags);
            session.commit(result.getIntentSender());
        } catch (IOException | RuntimeException e) {
            installer.abandonSession(id);
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    /**
     * Listens for the installer's answer while the activity is open: shows Android's confirmation
     * when it asks for one, and reports failures.
     */
    static BroadcastReceiver listen(final Activity activity, final Failure onFailure) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        activity.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    }
                } else if (status != PackageInstaller.STATUS_SUCCESS) {
                    String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    onFailure.onFailure(m != null ? m : String.valueOf(status));
                }
            }
        };
        StreamHooks.register(activity, r, new IntentFilter(ACTION_INSTALLED));
        return r;
    }
}
