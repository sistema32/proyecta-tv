package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class NetworkNamesTest {
    @Test
    public void removesQuotes() {
        assertEquals("Colegio-Docentes", NetworkNames.cleanSsid("\"Colegio-Docentes\""));
        assertEquals("Sin comillas", NetworkNames.cleanSsid("Sin comillas"));
    }

    @Test
    public void hiddenNamesAreNull() {
        assertNull(NetworkNames.cleanSsid(null));
        assertNull(NetworkNames.cleanSsid("<unknown ssid>"));
        assertNull(NetworkNames.cleanSsid("\"\""));
        assertNull(NetworkNames.cleanSsid("0x"));
    }
}
