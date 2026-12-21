package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class TvUpdaterTest {
    private static final String RELEASE = "{\"tag_name\":\"v0.6.0\",\"assets\":["
            + "{\"name\":\"ProyectaPC-Setup.exe\",\"browser_download_url\":\"https://x/s.exe\",\"size\":9},"
            + "{\"name\":\"ProyectaTV-v0.6.0-debug.apk\",\"browser_download_url\":\"https://x/d.apk\",\"size\":5},"
            + "{\"name\":\"app-nonRoot-release.apk\",\"browser_download_url\":\"https://x/r.apk\",\"size\":7}]}";

    @Test
    public void picksTheApkSignedLikeThisOne() throws Exception {
        TvUpdater.Update release = TvUpdater.newer(new JSONObject(RELEASE), "0.5.0", false);
        assertEquals("0.6.0", release.version);
        assertEquals("https://x/r.apk", release.apkUrl);
        assertEquals(7, release.size);
        assertEquals("https://x/d.apk", TvUpdater.newer(new JSONObject(RELEASE), "0.5.0", true).apkUrl);
        assertNull(TvUpdater.newer(new JSONObject(RELEASE), "0.6.0", false));
        assertNull(TvUpdater.newer(new JSONObject("{\"tag_name\":\"v9.0.0\",\"prerelease\":true}"), "0.5.0", false));
    }

    @Test
    public void comparesVersions() {
        assertTrue(TvUpdater.compare("0.10.0", "0.9.9") > 0);
        assertEquals(0, TvUpdater.compare("1.0", "1.0.0"));
        assertTrue(TvUpdater.compare("0.5.0", "0.5.1-beta") < 0);
    }
}
