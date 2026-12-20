package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DeviceModeTest {
    @Test
    public void tvsAreScreens() {
        assertEquals(DeviceMode.Mode.SCREEN, DeviceMode.decide(null, true, true, false));
        assertEquals(DeviceMode.Mode.SCREEN, DeviceMode.decide(null, false, true, false));
        assertEquals(DeviceMode.Mode.SCREEN, DeviceMode.decide(null, true, false, true));
    }

    @Test
    public void phonesAndTabletsSend() {
        assertEquals(DeviceMode.Mode.SENDER, DeviceMode.decide(null, false, false, true));
    }

    @Test
    public void unclearDevicesAsk() {
        // An Android box that does not say it is a TV and has no touchscreen
        assertEquals(DeviceMode.Mode.ASK, DeviceMode.decide(null, false, false, false));
    }

    @Test
    public void choiceWins() {
        assertEquals(DeviceMode.Mode.SENDER, DeviceMode.decide("sender", true, true, false));
        assertEquals(DeviceMode.Mode.SCREEN, DeviceMode.decide("screen", false, false, true));
        assertEquals(DeviceMode.Mode.SENDER, DeviceMode.decide("other", false, false, true));
    }
}
