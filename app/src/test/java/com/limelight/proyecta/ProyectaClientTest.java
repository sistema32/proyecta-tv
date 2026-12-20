package com.limelight.proyecta;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * A phone sending files to a TV: the phone's client against the TV's real control server,
 * with a TV that accepts the first time and then knows the phone by its key.
 */
public class ProyectaClientTest {
    private ControlServer server;
    private ProyectaClient client;
    private final List<String> actions = new ArrayList<>();
    private final ByteArrayOutputStream received = new ByteArrayOutputStream();
    private volatile JSONObject lastShow;

    private final ControlServer.Handler tv = new ControlServer.Handler() {
        @Override
        public JSONObject onInfo(InetAddress sender) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", "tv-1");
                o.put("name", "Sala 3");
                o.put("state", "idle");
            } catch (JSONException ignored) {}
            return o;
        }

        @Override
        public String onWebPage() {
            return "";
        }

        @Override
        public JSONObject onStatus(String key) {
            return new JSONObject();
        }

        @Override
        public ControlServer.Response onCast(InetAddress sender, JSONObject request) {
            return ControlServer.Response.of(404, "error", null);
        }

        @Override
        public ControlServer.Response onStop(InetAddress sender) {
            return ControlServer.Response.of(404, "error", null);
        }

        @Override
        public ControlServer.Response onScreen(InetAddress sender, JSONObject request) {
            return ControlServer.Response.of(404, "error", null);
        }

        @Override
        public ControlServer.Response onConfig(InetAddress sender, JSONObject request) {
            return ControlServer.Response.of(404, "error", null);
        }

        @Override
        public ControlServer.Response onShow(InetAddress sender, JSONObject request) {
            lastShow = request;
            ShowRequest show;
            try {
                show = ShowRequest.parse(request, sender.getHostAddress());
            } catch (IllegalArgumentException e) {
                return ControlServer.Response.of(400, "error", e.getMessage());
            }
            if (show.sender.equals("Rejected")) {
                return ControlServer.Response.of(403, "error", "rejected");
            }
            JSONObject o = new JSONObject();
            try {
                o.put("state", "ready");
                o.put("session", "s1");
                if (!"key".equals(show.token)) {
                    o.put("token", "key");
                }
            } catch (JSONException ignored) {}
            return new ControlServer.Response(200, o);
        }

        @Override
        public ControlServer.Response onShowFile(InetAddress sender, String session, int index, InputStream in, long length) {
            try {
                byte[] b = new byte[(int) length];
                int read = 0;
                while (read < length) {
                    int n = in.read(b, read, (int) length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
                received.write(b, 0, read);
            } catch (IOException e) {
                return ControlServer.Response.of(400, "error", e.getMessage());
            }
            return ControlServer.Response.of(200, "received", null);
        }

        @Override
        public ControlServer.Response onShowControl(InetAddress sender, JSONObject request) {
            actions.add(request.optString("action"));
            return ControlServer.Response.of(200, "showing", null);
        }
    };

    @Before
    public void start() throws IOException {
        server = new ControlServer(0, tv);
        server.start();
        client = new ProyectaClient("127.0.0.1", server.getPort());
    }

    @After
    public void stop() {
        server.stop();
    }

    @Test
    public void info() {
        ProyectaClient.Answer a = client.info(2000);
        assertTrue(a.ok());
        assertEquals("tv-1", a.body.optString("id"));
    }

    @Test
    public void sendsPhotosAndControlsThePresentation() {
        ProyectaClient.Answer a = client.startShow("Celular de Ana", "", new String[]{"foto.jpg", "guia.pdf"},
                new long[]{5, 3}, 0);
        assertEquals(200, a.status);
        assertEquals("s1", a.body.optString("session"));
        assertEquals("key", a.body.optString("token"));
        assertEquals("Celular de Ana", lastShow.optString("sender"));
        assertEquals(2, lastShow.optJSONArray("files").length());

        long[] progress = new long[1];
        assertTrue(client.upload("s1", 0, new ByteArrayInputStream("12345".getBytes()), 5, sent -> progress[0] = sent).ok());
        assertEquals(5, progress[0]);
        assertTrue(client.upload("s1", 1, new ByteArrayInputStream("abc".getBytes()), 3, null).ok());
        assertArrayEquals("12345abc".getBytes(), received.toByteArray());

        assertTrue(client.control("s1", "start").ok());
        assertTrue(client.control("s1", "next").ok());
        assertTrue(client.control("s1", "stop").ok());
        assertEquals("[start, next, stop]", actions.toString());

        // Next time the phone shows its key and the TV does not ask again
        ProyectaClient.Answer again = client.startShow("Celular de Ana", "key", new String[]{"foto.jpg"}, new long[]{1}, 0);
        assertEquals(200, again.status);
        assertEquals("key", lastShow.optString("token"));
        assertEquals("", again.body.optString("token"));
    }

    @Test
    public void reportsRejectionAndErrors() {
        ProyectaClient.Answer a = client.startShow("Rejected", "", new String[]{"foto.jpg"}, new long[]{1}, 0);
        assertEquals(403, a.status);
        ProyectaClient.Answer bad = client.startShow("Ana", "", new String[]{"notas.docx"}, new long[]{1}, 0);
        assertEquals(400, bad.status);
        assertTrue(bad.message().contains("notas.docx"));
    }

    @Test
    public void shortFileIsNotSent() {
        ProyectaClient.Answer a = client.upload("s1", 0, new ByteArrayInputStream("12".getBytes()), 5, null);
        assertEquals(0, a.status);
    }

    @Test
    public void noTvAnswers() {
        ProyectaClient.Answer a = new ProyectaClient("127.0.0.1", 1).info(500);
        assertEquals(0, a.status);
    }
}
