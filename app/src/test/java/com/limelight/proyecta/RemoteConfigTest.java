package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

public class RemoteConfigTest {
    private static RemoteConfig parse(String json) throws Exception {
        return RemoteConfig.parse(new JSONObject(json));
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
    public void parsesEveryField() throws Exception {
        RemoteConfig c = parse("{\"name\":\" Sala 3 \",\"quality\":\"slow_network\",\"audio\":\"pc\",\"image\":\"fill\","
                + "\"takeover\":\"never\",\"autostart\":true,\"screensaver\":false,\"newAdminPin\":\"2468\"}");
        assertEquals("Sala 3", c.name);
        assertEquals(ReceiverPrefs.Quality.SLOW_NETWORK, c.quality);
        assertFalse(c.audioOnTv);
        assertTrue(c.fillScreen);
        assertEquals(ReceiverPrefs.TakeoverPolicy.NEVER, c.takeover);
        assertTrue(c.autostart);
        assertFalse(c.screensaver);
        assertEquals("2468", c.newAdminPin);
    }

    @Test
    public void onlyPresentFieldsChange() throws Exception {
        RemoteConfig c = parse("{\"audio\":\"tv\",\"adminPin\":\"1234\",\"sender\":\"PC\"}");
        assertTrue(c.audioOnTv);
        assertNull(c.name);
        assertNull(c.quality);
        assertNull(c.fillScreen);
        assertNull(c.takeover);
        assertNull(c.autostart);
        assertNull(c.newAdminPin);
    }

    @Test
    public void emptyNewPinRemovesIt() throws Exception {
        assertEquals("", parse("{\"newAdminPin\":\"\"}").newAdminPin);
    }

    @Test
    public void rejectsInvalidValues() throws Exception {
        assertRejected("{}");
        assertRejected("{\"adminPin\":\"1234\"}");
        assertRejected("{\"name\":\"   \"}");
        assertRejected("{\"quality\":\"ultra\"}");
        assertRejected("{\"audio\":\"both\"}");
        assertRejected("{\"image\":\"zoom\"}");
        assertRejected("{\"takeover\":\"sometimes\"}");
        assertRejected("{\"autostart\":\"yes\"}");
        assertRejected("{\"newAdminPin\":\"12\"}");
        assertRejected("{\"newAdminPin\":\"12ab\"}");
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 61; i++) {
            longName.append('x');
        }
        assertRejected("{\"name\":\"" + longName + "\"}");
    }

    @Test
    public void adminPinFormat() {
        assertTrue(ReceiverPrefs.isValidAdminPin("1234"));
        assertTrue(ReceiverPrefs.isValidAdminPin("12345678"));
        assertFalse(ReceiverPrefs.isValidAdminPin("123"));
        assertFalse(ReceiverPrefs.isValidAdminPin("123456789"));
        assertFalse(ReceiverPrefs.isValidAdminPin(null));
    }
}
