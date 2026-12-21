package com.limelight.proyecta;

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
 * What a phone says to a TV, over the control protocol in PROTOCOL.md: ask for its state and
 * send files to show, a timer or message, and slide keys. The same requests the Windows app makes (ReceiverClient.cs).
 * Blocking calls: run them off the main thread.
 */
final class ProyectaClient {

    /** HTTP status and JSON body of an answer. Status 0 means the TV did not answer. */
    static final class Answer {
        final int status;
        final JSONObject body;

        Answer(int status, JSONObject body) {
            this.status = status;
            this.body = body != null ? body : new JSONObject();
        }

        boolean ok() {
            return status >= 200 && status < 300;
        }

        String state() {
            return body.optString("state", "");
        }

        /** The TV's own explanation, when it gives one. */
        String message() {
            return body.optString("message", "");
        }
    }

    interface Progress {
        void onBytes(long sent);
    }

    private final String address;
    private final int port;

    ProyectaClient(String address, int port) {
        this.address = address;
        this.port = port;
    }

    private URL url(String path) throws IOException {
        return new URL("http", address, port, path);
    }

    Answer info(int timeoutMs) {
        return request("GET", "/api/v1/info", null, timeoutMs, timeoutMs);
    }

    /**
     * Asks to show files. The first time, someone accepts on the TV with the remote, so this
     * can wait up to about a minute.
     */
    Answer startShow(String sender, String token, String[] names, long[] sizes, String[] sha256s, int interval) {
        return startShow(sender, token, names, sizes, sha256s, interval, false);
    }

    /** With append, the files go at the end of this phone's slideshow on screen. */
    Answer startShow(String sender, String token, String[] names, long[] sizes, String[] sha256s, int interval,
                     boolean append) {
        JSONObject o = new JSONObject();
        try {
            if (append) {
                o.put("append", true);
            }
            o.put("sender", sender);
            o.put("interval", interval);
            if (token != null && !token.isEmpty()) {
                o.put("token", token);
            }
            org.json.JSONArray files = new org.json.JSONArray();
            for (int i = 0; i < names.length; i++) {
                JSONObject f = new JSONObject();
                f.put("name", names[i]);
                f.put("size", sizes[i]);
                if (sha256s != null && sha256s[i] != null && !sha256s[i].isEmpty()) {
                    f.put("sha256", sha256s[i]);
                }
                files.put(f);
            }
            o.put("files", files);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return request("POST", "/api/v1/show", o, 5000, 75000);
    }

    /** SHA-256 of everything in, as lowercase hex. */
    static String sha256(InputStream in) throws IOException {
        java.security.MessageDigest d;
        try {
            d = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            d.update(buf, 0, n);
        }
        return ShowCache.hex(d.digest());
    }

    Answer upload(String session, int index, InputStream in, long size, Progress progress) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) url("/api/v1/show/file?s=" + session + "&i=" + index).openConnection();
            c.setRequestMethod("PUT");
            c.setConnectTimeout(5000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(size);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            byte[] buffer = new byte[64 * 1024];
            long sent = 0;
            try (OutputStream out = c.getOutputStream()) {
                int n;
                while (sent < size && (n = in.read(buffer, 0, (int) Math.min(buffer.length, size - sent))) > 0) {
                    out.write(buffer, 0, n);
                    sent += n;
                    if (progress != null) {
                        progress.onBytes(sent);
                    }
                }
            }
            if (sent != size) {
                c.disconnect();
                return new Answer(0, error("The file changed while sending it"));
            }
            return read(c);
        } catch (IOException e) {
            return new Answer(0, error(e.getMessage()));
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    Answer control(String session, String action) {
        JSONObject o = new JSONObject();
        try {
            o.put("session", session);
            o.put("action", action);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return request("POST", "/api/v1/show/control", o, 4000, 8000);
    }

    /**
     * Puts a countdown (seconds; 0 removes it; null keeps it) and/or a message ("" removes it;
     * null keeps it) on the TV. The first time, someone accepts on the TV.
     */
    Answer overlay(String sender, String token, Integer timerSeconds, String message, int messageSeconds) {
        JSONObject o = new JSONObject();
        try {
            o.put("sender", sender);
            if (token != null && !token.isEmpty()) {
                o.put("token", token);
            }
            if (timerSeconds != null) {
                o.put("timer", timerSeconds);
            }
            if (message != null) {
                o.put("message", message);
                o.put("messageSeconds", messageSeconds);
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return request("POST", "/api/v1/overlay", o, 5000, 75000);
    }

    /** Turns the slide of the computer casting to the TV (or of the files on the TV). */
    Answer key(String token, String key) {
        JSONObject o = new JSONObject();
        try {
            o.put("key", key);
            o.put("token", token != null ? token : "");
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return request("POST", "/api/v1/keys", o, 3000, 5000);
    }

    /** Asks to show this phone's screen or camera live; the TV may ask on screen first. */
    Answer mirror(String sender, String token, String kind) {
        JSONObject o = new JSONObject();
        try {
            o.put("sender", sender != null ? sender : "");
            o.put("token", token != null ? token : "");
            o.put("kind", kind);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return request("POST", "/api/v1/mirror", o, 3000, 65000);
    }

    /** Stops what a computer is showing on the TV (the TV approved this phone before). */
    Answer stopStream(String token) {
        JSONObject o = new JSONObject();
        try {
            o.put("token", token != null ? token : "");
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return request("POST", "/api/v1/stop", o, 3000, 15000);
    }

    private Answer request(String method, String path, JSONObject body, int connectMs, int readMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) url(path).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            if (body != null) {
                if (!body.has("device")) {
                    // The TV remembers phones only as long as its "phones accepted" setting says
                    try {
                        body.put("device", "phone");
                    } catch (JSONException ignored) {
                        // cannot happen
                    }
                }
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(bytes);
                }
            }
            return read(c);
        } catch (IOException e) {
            return new Answer(0, error(e.getMessage()));
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private static Answer read(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = "";
        if (in != null) {
            try (InputStream s = in) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = s.read(b)) > 0) {
                    buf.write(b, 0, n);
                }
                text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        JSONObject o;
        try {
            o = text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (JSONException e) {
            o = error("Unexpected answer");
        }
        return new Answer(status, o);
    }

    private static JSONObject error(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("state", "error");
            o.put("message", message != null ? message : "");
        } catch (JSONException ignored) {}
        return o;
    }
}
