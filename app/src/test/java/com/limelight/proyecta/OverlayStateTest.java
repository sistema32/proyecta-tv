package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.view.KeyEvent;

import org.json.JSONObject;
import org.junit.Test;

public class OverlayStateTest {
    private static OverlayState.Change change(String json) throws Exception {
        return OverlayState.Change.parse(new JSONObject(json));
    }

    @Test
    public void countsDownAndBeepsOnce() throws Exception {
        OverlayState s = new OverlayState();
        assertEquals(-1, s.secondsLeft(0));
        assertFalse(s.visible(0));
        s.apply(change("{\"timer\":90}"), 1000);
        assertEquals(90, s.secondsLeft(1000));
        assertEquals(90, s.secondsLeft(1001));
        assertEquals(1, s.secondsLeft(90_500));
        assertFalse(s.takeBeep(90_500));
        assertEquals(0, s.secondsLeft(91_000));
        assertTrue(s.timeUp(91_000));
        assertTrue(s.takeBeep(91_000));
        assertFalse(s.takeBeep(92_000));
        assertTrue(s.visible(100_000));
        assertFalse(s.visible(91_000 + OverlayState.TIME_UP_MS));
        // 0 cancels
        s.apply(change("{\"timer\":60}"), 0);
        s.apply(change("{\"timer\":0}"), 10);
        assertEquals(-1, s.secondsLeft(10));
    }

    @Test
    public void messageExpiresAndKeepsTheTimer() throws Exception {
        OverlayState s = new OverlayState();
        s.apply(change("{\"timer\":600,\"message\":\" Página\\n42 \",\"messageSeconds\":20}"), 0);
        assertEquals("Página 42", s.message(19_999));
        assertEquals("", s.message(20_000));
        s.apply(change("{\"message\":\"\"}"), 1000);
        assertEquals("", s.message(1000));
        assertEquals(599, s.secondsLeft(1000));
        assertEquals(599, s.toJson(1000).getInt("timerLeft"));
    }

    @Test
    public void rejectsBadRequests() {
        for (String bad : new String[]{"{}", "{\"timer\":\"5\"}", "{\"timer\":-1}", "{\"timer\":99999}",
                "{\"message\":5}", "{\"message\":\"a\",\"messageSeconds\":0}",
                "{\"message\":\"" + new String(new char[141]).replace('\0', 'x') + "\"}"}) {
            try {
                change(bad);
                fail(bad);
            } catch (IllegalArgumentException expected) {
                // ok
            } catch (Exception e) {
                fail(e.toString());
            }
        }
    }

    @Test
    public void formatsTime() {
        assertEquals("0:05", OverlayState.format(5));
        assertEquals("4:05", OverlayState.format(245));
        assertEquals("1:02:03", OverlayState.format(3723));
    }

    @Test
    public void slideKeysFromTheRemote() throws Exception {
        assertEquals("right", SlideKeys.keyFor(KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals("left", SlideKeys.keyFor(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        assertEquals("pagedown", SlideKeys.keyFor(KeyEvent.KEYCODE_CHANNEL_DOWN));
        assertNull(SlideKeys.keyFor(KeyEvent.KEYCODE_DPAD_CENTER));
        assertTrue(SlideKeys.isKey("pageup"));
        assertFalse(SlideKeys.isKey("enter"));

        SlideKeys.reset();
        assertFalse(SlideKeys.push("right"));
        assertEquals(0, SlideKeys.await("10.0.0.2", 1).size());
        assertTrue(SlideKeys.hasListener("10.0.0.2"));
        assertFalse(SlideKeys.hasListener("10.0.0.3"));
        assertTrue(SlideKeys.push("right"));
        assertTrue(SlideKeys.push("left"));
        assertEquals("[right, left]", SlideKeys.await("10.0.0.2", 1).toString());
        // Another computer takes over: old keys are dropped
        assertTrue(SlideKeys.push("right"));
        assertEquals(0, SlideKeys.await("10.0.0.3", 1).size());
        SlideKeys.reset();
        assertFalse(SlideKeys.hasListener(null));
    }
}
