package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;

import org.json.JSONArray;
import org.junit.Test;

public class AppNamesTest {
    @Test
    public void keepsCleanUniqueNames() throws Exception {
        assertEquals(Arrays.asList("GeoGebra", "Presentación de hoy"),
                AppNames.parse(new JSONArray("[\" GeoGebra \",\"Presentación de hoy\",\"GeoGebra\"]")));
        assertTrue(AppNames.parse(null).isEmpty());
    }

    @Test
    public void refusesEmptyOrLongNamesAndLongLists() throws Exception {
        for (String bad : new String[]{"[\"\"]", "[\"" + new String(new char[61]).replace('\0', 'a') + "\"]"}) {
            try {
                AppNames.parse(new JSONArray(bad));
                fail(bad);
            } catch (IllegalArgumentException expected) {
                // refused
            }
        }
        JSONArray many = new JSONArray();
        for (int i = 0; i < 31; i++) {
            many.put("App " + i);
        }
        try {
            AppNames.parse(many);
            fail("31 apps");
        } catch (IllegalArgumentException expected) {
            // refused
        }
    }
}
