package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PcHistoryTest {
    @Test
    public void recordsAndReloads() {
        PcHistory h = new PcHistory(null, null);
        h.recordConnection("pc-1", "AULA-PC", 1000);
        PcHistory again = new PcHistory(h.pcsJson(), h.forgottenJson());
        PcHistory.Entry e = again.get("pc-1");
        assertEquals("AULA-PC", e.sender);
        assertEquals(1000, e.lastConnected);
        assertNull(again.get("pc-2"));
    }

    @Test
    public void forgottenUntilItConnectsAgain() {
        PcHistory h = new PcHistory(null, null);
        h.recordConnection("pc-1", "AULA-PC", 1000);
        h.forget("pc-1");
        assertNull(h.get("pc-1"));
        PcHistory reloaded = new PcHistory(h.pcsJson(), h.forgottenJson());
        assertTrue(reloaded.isForgotten("pc-1"));
        reloaded.recordConnection("pc-1", "AULA-PC", 2000);
        assertFalse(reloaded.isForgotten("pc-1"));
        assertFalse(new PcHistory(reloaded.pcsJson(), reloaded.forgottenJson()).isForgotten("pc-1"));
    }

    @Test
    public void survivesBadData() {
        PcHistory h = new PcHistory("not json", "{");
        assertNull(h.get("x"));
        assertFalse(h.isForgotten("x"));
        assertFalse(h.isForgotten(null));
        h.recordConnection(null, "x", 1);
        h.forget(null);
    }
}
