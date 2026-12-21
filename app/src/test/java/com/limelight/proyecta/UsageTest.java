package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

public class UsageTest {
    @Test
    public void scheduleAllowsSchoolHours() {
        UsageSchedule s = UsageSchedule.parse("07:30-18:30");
        assertEquals("07:30-18:30/12345", s.toString());
        assertTrue(s.allows(1, 7 * 60 + 30));
        assertFalse(s.allows(1, 7 * 60 + 29));
        assertFalse(s.allows(5, 18 * 60 + 30));
        assertFalse(s.allows(6, 10 * 60));
        assertTrue(UsageSchedule.parse("8:00-13:00/6").allows(6, 9 * 60));
        assertNull(UsageSchedule.parse(""));
        for (String bad : new String[]{"18:00-07:00", "7-18", "07:30-18:30/8", "25:00-26:00", "07:30-18:30/1/2"}) {
            try {
                UsageSchedule.parse(bad);
                fail(bad);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }

    @Test
    public void scheduleFromTheComputer() throws Exception {
        assertEquals("07:00-17:00/12345", RemoteConfig.parse(new JSONObject("{\"schedule\":\"7:00-17:00\"}")).schedule);
        assertEquals("", RemoteConfig.parse(new JSONObject("{\"schedule\":\"\"}")).schedule);
    }

    @Test
    public void usageAddsUpPerDay() {
        UsageLog log = new UsageLog("");
        log.cast("2026-12-01");
        log.minutes("2026-12-01", 40);
        log.cast("2026-12-02");
        log.minutes("2026-12-02", 5);
        log.show("2026-12-02");
        UsageLog again = new UsageLog(log.toJson());
        UsageLog.Day d = again.total(Arrays.asList("2026-12-01", "2026-12-02", "2026-12-03"));
        assertEquals(2, d.casts);
        assertEquals(45, d.minutes);
        assertEquals(1, d.shows);
        for (int i = 0; i < UsageLog.MAX_DAYS + 5; i++) {
            log.cast(String.format("2027-%02d-%02d", 1 + i / 28, 1 + i % 28));
        }
        assertEquals(0, log.total(Arrays.asList("2026-12-01")).casts);
        assertEquals(7, UsageLog.lastDays(System.currentTimeMillis(), 7).size());
    }
}
