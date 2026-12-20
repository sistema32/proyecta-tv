package com.limelight.proyecta;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.file.Files;

/** Sends files through the real control server into a ShowSession. */
public class ShowUploadTest {
    private ControlServer server;
    private ShowSession session;
    private File dir;

    @Before
    public void start() throws Exception {
        dir = Files.createTempDirectory("show").toFile();
        ShowRequest request = ShowRequest.parse(new JSONObject(
                "{\"files\":[{\"name\":\"a.png\",\"size\":5},{\"name\":\"b.pdf\",\"size\":200000}]}"), "x");
        session = new ShowSession("127.0.0.1", request, dir, System.currentTimeMillis());
        server = new ControlServer(0, new ControlServer.Handler() {
            @Override public JSONObject onInfo(InetAddress sender) { return new JSONObject(); }
            @Override public String onWebPage() { return ""; }
            @Override public JSONObject onStatus(String key) { return new JSONObject(); }
            @Override public ControlServer.Response onCast(InetAddress s, JSONObject r) { return null; }
            @Override public ControlServer.Response onStop(InetAddress s) { return null; }
            @Override public ControlServer.Response onScreen(InetAddress s, JSONObject r) { return null; }
            @Override public ControlServer.Response onConfig(InetAddress s, JSONObject r) { return null; }

            @Override
            public ControlServer.Response onShowFile(InetAddress s, String id, int index, InputStream in, long length) {
                if (!id.equals(session.id)) {
                    return ControlServer.Response.of(404, "error", "no session");
                }
                try {
                    session.receive(index, in, length);
                } catch (IllegalArgumentException e) {
                    return ControlServer.Response.of(400, "error", e.getMessage());
                } catch (IOException e) {
                    return ControlServer.Response.of(500, "error", e.getMessage());
                }
                return ControlServer.Response.of(200, "received", null);
            }
        });
        server.start();
    }

    @After
    public void stop() {
        server.stop();
        ShowSession.deleteTree(dir);
    }

    private int put(String query, byte[] body) throws IOException {
        URL url = new URL("http://127.0.0.1:" + server.getPort() + "/api/v1/show/file" + query);
        HttpURLConnection c = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("PUT");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.length);
        try (OutputStream out = c.getOutputStream()) {
            out.write(body);
        }
        return c.getResponseCode();
    }

    @Test
    public void receivesLargeFiles() throws Exception {
        byte[] small = {1, 2, 3, 4, 5};
        byte[] big = new byte[200000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) i;
        }
        assertEquals(200, put("?s=" + session.id + "&i=0", small));
        assertFalse(session.isComplete());
        assertEquals(200, put("?s=" + session.id + "&i=1", big));
        assertTrue(session.isComplete());
        assertArrayEquals(small, Files.readAllBytes(session.fileFor(0).toPath()));
        assertArrayEquals(big, Files.readAllBytes(session.fileFor(1).toPath()));
        assertTrue(session.fileFor(1).getName().endsWith(".pdf"));
        session.delete();
        assertFalse(session.dir.exists());
    }

    @Test
    public void refusesWrongSizeIndexOrSession() throws Exception {
        assertEquals(400, put("?s=" + session.id + "&i=0", new byte[4]));
        assertFalse(session.fileFor(0).exists());
        assertEquals(400, put("?s=" + session.id + "&i=7", new byte[5]));
        assertEquals(400, put("?s=" + session.id + "&i=x", new byte[5]));
        assertEquals(404, put("?s=nope&i=0", new byte[5]));
    }
}
