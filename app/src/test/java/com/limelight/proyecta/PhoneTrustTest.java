package com.limelight.proyecta;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Calendar;
import java.util.TimeZone;

import org.junit.Test;

public class PhoneTrustTest {
    private static final TimeZone CHILE = TimeZone.getTimeZone("America/Santiago");

    private static long at(int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(CHILE);
        c.clear();
        c.set(2026, Calendar.DECEMBER, day, hour, minute);
        return c.getTimeInMillis();
    }

    @Test
    public void untilTheEndOfTheDay() {
        long accepted = at(21, 8, 15);
        assertTrue(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.DAY, accepted, at(21, 17, 59), true, CHILE));
        assertTrue(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.DAY, accepted, at(21, 23, 59), true, CHILE));
        assertFalse(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.DAY, accepted, at(22, 0, 1), true, CHILE));
        assertFalse(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.DAY, accepted, at(22, 9, 0), false, CHILE));
        // A clock set back does not make an old key new
        assertFalse(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.DAY, accepted, at(21, 8, 0), true, CHILE));
    }

    @Test
    public void askEveryTimeOnlyServesWhatIsAlreadyOnScreen() {
        long accepted = at(21, 10, 0);
        assertFalse(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.ASK, accepted, at(21, 10, 1), true, CHILE));
        // Stop or slide keys from the phone showing now still work
        assertTrue(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.ASK, accepted, at(21, 10, 1), false, CHILE));
        assertFalse(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.ASK, accepted, at(22, 10, 1), false, CHILE));
    }

    @Test
    public void rememberAlways() {
        long accepted = at(1, 10, 0);
        assertTrue(ReceiverPrefs.phoneKeyValid(ReceiverPrefs.PhoneTrust.ALWAYS, accepted, at(21, 10, 0), true, CHILE));
    }
}
