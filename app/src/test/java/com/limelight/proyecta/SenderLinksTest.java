package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class SenderLinksTest {
    @Test
    public void readsTheTvQrCode() {
        SenderLinks.Target t = SenderLinks.parseQr("http://192.168.1.50:47900/?k=abc123");
        assertEquals("192.168.1.50", t.address);
        assertEquals(47900, t.port);
        t = SenderLinks.parseQr("  HTTP://10.0.0.7:48000  ");
        assertEquals("10.0.0.7", t.address);
        assertEquals(48000, t.port);
        t = SenderLinks.parseQr("http://10.0.0.7/");
        assertEquals(ControlServer.DEFAULT_PORT, t.port);
    }

    @Test
    public void ignoresOtherCodes() {
        assertNull(SenderLinks.parseQr(null));
        assertNull(SenderLinks.parseQr("https://192.168.1.50:47900/"));
        assertNull(SenderLinks.parseQr("http://example.com:47900/"));
        assertNull(SenderLinks.parseQr("http://192.168.1.500:47900/"));
        assertNull(SenderLinks.parseQr("http://192.168.1.50:99999/"));
        assertNull(SenderLinks.parseQr("http://192.168.1.50:abc/"));
        assertNull(SenderLinks.parseQr("WIFI:S:Sala;T:WPA;P:secret;;"));
    }

    @Test
    public void roomCodeGivesTheTv() {
        SenderLinks.Target t = SenderLinks.fromRoomCode("26-TE", "192.168.7.20");
        assertEquals("192.168.1.50", t.address);
        assertEquals(ControlServer.DEFAULT_PORT, t.port);
        assertNull(SenderLinks.fromRoomCode("26-TF", "192.168.7.20"));
    }
}
