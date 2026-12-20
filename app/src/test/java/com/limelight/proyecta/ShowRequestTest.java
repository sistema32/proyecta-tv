package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

public class ShowRequestTest {
    private static ShowRequest parse(String json) throws Exception {
        return ShowRequest.parse(new JSONObject(json), "10.0.0.9");
    }

    private static void assertRejected(String json) throws Exception {
        try {
            parse(json);
            fail("Accepted " + json);
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void parsesFiles() throws Exception {
        ShowRequest r = parse("{\"sender\":\"AULA-PC\",\"interval\":10,\"token\":\"t\",\"files\":["
                + "{\"name\":\"Clase 1.PDF\",\"size\":1000},{\"name\":\"C:\\\\fotos\\\\patio.jpg\",\"size\":20},"
                + "{\"name\":\"video.mp4\",\"size\":30}]}");
        assertEquals("AULA-PC", r.sender);
        assertEquals(10, r.intervalSeconds);
        assertEquals(3, r.items.size());
        assertEquals(ShowRequest.Kind.PDF, r.items.get(0).kind);
        assertEquals("pdf", r.items.get(0).extension);
        // Only the name is kept, never the path
        assertEquals("patio.jpg", r.items.get(1).name);
        assertEquals(ShowRequest.Kind.VIDEO, r.items.get(2).kind);
    }

    @Test
    public void appendIsOptional() throws Exception {
        String files = "\"files\":[{\"name\":\"a.png\",\"size\":1}]";
        assertFalse(ShowRequest.parse(new JSONObject("{" + files + "}"), "x").append);
        assertTrue(ShowRequest.parse(new JSONObject("{\"append\":true," + files + "}"), "x").append);
    }

    @Test
    public void senderDefaultsToAddress() throws Exception {
        assertEquals("10.0.0.9", parse("{\"files\":[{\"name\":\"a.png\",\"size\":1}]}").sender);
    }

    @Test
    public void kinds() {
        assertEquals(ShowRequest.Kind.IMAGE, ShowRequest.kindOf("a.JPEG"));
        assertEquals(ShowRequest.Kind.IMAGE, ShowRequest.kindOf("a.webp"));
        assertNull(ShowRequest.kindOf("a.exe"));
        assertNull(ShowRequest.kindOf("a.pdf.exe"));
        assertNull(ShowRequest.kindOf("sin-extension"));
        assertNull(ShowRequest.kindOf("punto."));
    }

    @Test
    public void rejectsBadRequests() throws Exception {
        assertRejected("{}");
        assertRejected("{\"files\":[]}");
        assertRejected("{\"files\":[{\"name\":\"a.exe\",\"size\":1}]}");
        assertRejected("{\"files\":[{\"name\":\"a.png\",\"size\":0}]}");
        assertRejected("{\"files\":[{\"name\":\"a.png\"}]}");
        assertRejected("{\"files\":[{\"name\":\"a.png\",\"size\":" + (ShowRequest.MAX_FILE_BYTES + 1) + "}]}");
        assertRejected("{\"interval\":1,\"files\":[{\"name\":\"a.png\",\"size\":1}]}");
        assertRejected("{\"files\":[{\"name\":\"/\",\"size\":1}]}");
        StringBuilder many = new StringBuilder("{\"files\":[");
        for (int i = 0; i <= ShowRequest.MAX_FILES; i++) {
            many.append(i > 0 ? "," : "").append("{\"name\":\"a.png\",\"size\":1}");
        }
        assertRejected(many.append("]}").toString());
        long big = ShowRequest.MAX_FILE_BYTES;
        assertRejected("{\"files\":[{\"name\":\"a.mp4\",\"size\":" + big + "},{\"name\":\"b.mp4\",\"size\":" + big
                + "},{\"name\":\"c.mp4\",\"size\":" + big + "}]}");
    }
}
