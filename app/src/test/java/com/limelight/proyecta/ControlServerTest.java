package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Runs the real control server on a free port and talks to it over HTTP. */
public class ControlServerTest {
    private ControlServer server;
    private volatile String lastStatusKey;
    private volatile JSONObject lastCastBody;
    private volatile String lastScreenMode;

    private final ControlServer.Handler handler = new ControlServer.Handler() {
        @Override
        public JSONObject onInfo(InetAddress sender) {
            JSONObject o = new JSONObject();
            try {
                o.put("state", "idle");
                o.put("from", sender.getHostAddress());
            } catch (JSONException ignored) {}
            return o;
        }

        @Override
        public String onWebPage() {
            return "<!DOCTYPE html><title>Proyecta</title>";
        }

        @Override
        public JSONObject onStatus(String key) {
            lastStatusKey = key;
            return new JSONObject();
        }

        @Override
        public ControlServer.Response onCast(InetAddress sender, JSONObject request) {
            lastCastBody = request;
            return ControlServer.Response.of(202, "connecting", null);
        }

        @Override
        public ControlServer.Response onStop(InetAddress sender) {
            return ControlServer.Response.of(200, "idle", null);
        }

        @Override
        public ControlServer.Response onScreen(InetAddress sender, JSONObject request) {
            lastScreenMode = request.optString("mode");
            return ControlServer.Response.of(200, "streaming", null);
        }

        @Override
        public ControlServer.Response onConfig(InetAddress sender, JSONObject request) {
            return ControlServer.Response.of(403, "error", "wrong pin");
        }
    };

    @Before
    public void start() throws IOException {
        server = new ControlServer(0, handler);
        server.start();
    }

    @After
    public void stop() {
        server.stop();
    }

    private static final class Reply {
        int status;
        String body;
        HttpURLConnection conn;
    }

    private Reply call(String method, String path, String body) throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getPort() + path);
        HttpURLConnection c = (HttpURLConnection) url.openConnection(java.net.Proxy.NO_PROXY);
        c.setRequestMethod(method);
        c.setConnectTimeout(3000);
        c.setReadTimeout(5000);
        if (body != null) {
            c.setDoOutput(true);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(bytes);
            }
        }
        Reply r = new Reply();
        r.conn = c;
        r.status = c.getResponseCode();
        InputStream in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        if (in != null) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) {
                buf.write(b, 0, n);
            }
        }
        r.body = buf.toString("UTF-8");
        return r;
    }

    @Test
    public void infoKnowsWhoAsks() throws Exception {
        Reply r = call("GET", "/api/v1/info", null);
        assertEquals(200, r.status);
        assertTrue(r.conn.getContentType().startsWith("application/json"));
        assertEquals("127.0.0.1", new JSONObject(r.body).getString("from"));
    }

    @Test
    public void castPassesBody() throws Exception {
        Reply r = call("POST", "/api/v1/cast", "{\"sender\":\"PC\",\"port\":47989}");
        assertEquals(202, r.status);
        assertEquals("PC", lastCastBody.getString("sender"));
        assertEquals("connecting", new JSONObject(r.body).getString("state"));
    }

    @Test
    public void screenAndConfigAreRouted() throws Exception {
        assertEquals(200, call("POST", "/api/v1/screen", "{\"mode\":\"freeze\"}").status);
        assertEquals("freeze", lastScreenMode);
        assertEquals(403, call("POST", "/api/v1/config", "{\"adminPin\":\"0000\"}").status);
    }

    @Test
    public void phonePageIsLockedDown() throws Exception {
        Reply r = call("GET", "/?k=abc", null);
        assertEquals(200, r.status);
        assertTrue(r.conn.getContentType().startsWith("text/html"));
        String csp = r.conn.getHeaderField("Content-Security-Policy");
        assertTrue(csp, csp.contains("default-src 'none'") && csp.contains("connect-src 'self'"));
        assertEquals("no-referrer", r.conn.getHeaderField("Referrer-Policy"));
    }

    @Test
    public void statusKeyIsSanitized() throws Exception {
        call("GET", "/api/v1/status?k=Abc123", null);
        assertEquals("Abc123", lastStatusKey);
        call("GET", "/api/v1/status?k=../../etc", null);
        assertEquals("", lastStatusKey);
        call("GET", "/api/v1/status", null);
        assertEquals("", lastStatusKey);
    }

    @Test
    public void rejectsBadRequests() throws Exception {
        assertEquals(404, call("GET", "/nothing", null).status);
        assertEquals(404, call("GET", "/api/v1/cast", null).status);
        assertEquals(400, call("POST", "/api/v1/cast", "not json").status);
        StringBuilder big = new StringBuilder("{\"x\":\"");
        for (int i = 0; i < 20000; i++) {
            big.append('a');
        }
        big.append("\"}");
        assertEquals(413, call("POST", "/api/v1/cast", big.toString()).status);
    }

    @Test
    public void requestsAreLoggedForDiagnostics() throws Exception {
        call("GET", "/api/v1/info", null);
        assertTrue(DiagnosticsLog.entries().get(0).contains("/api/v1/info"));
        // The phone page polls constantly; it stays out of the log
        call("GET", "/api/v1/status?k=x", null);
        assertTrue(DiagnosticsLog.entries().get(0).contains("/api/v1/info"));
    }
}
