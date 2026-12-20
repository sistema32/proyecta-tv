package com.limelight.proyecta;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class ShowCacheTest {
    private static final byte[] PHOTO = "12345".getBytes(StandardCharsets.UTF_8);

    private static String sha(byte[] b) throws Exception {
        return ProyectaClient.sha256(new ByteArrayInputStream(b));
    }

    @Test
    public void sameFileIsNotReceivedTwice() throws Exception {
        File root = Files.createTempDirectory("cache").toFile();
        ShowCache cache = new ShowCache(new File(root, "cache"));
        String hash = sha(PHOTO);
        assertEquals("5994471abb01112afcc18159f6cc74b4f511b99806da59b3caf5a9c173cacfc5", hash);
        String json = "{\"files\":[{\"name\":\"a.jpg\",\"size\":5,\"sha256\":\"" + hash.toUpperCase() + "\"}]}";

        ShowSession first = new ShowSession("h", ShowRequest.parse(new JSONObject(json), "x"), new File(root, "show"), 0);
        assertNull(cache.find(hash, 5));
        first.receive(0, new ByteArrayInputStream(PHOTO), 5);
        cache.store(first.fileFor(0), hash);
        first.delete();

        ShowSession second = new ShowSession("h", ShowRequest.parse(new JSONObject(json), "x"), new File(root, "show"), 0);
        File cached = cache.find(hash, 5);
        assertNotNull(cached);
        assertNull(cache.find(hash, 6));
        second.useCached(0, cached);
        assertTrue(second.isComplete());
        assertEquals("[0]", second.receivedIndexes().toString());
        assertArrayEquals(PHOTO, Files.readAllBytes(second.fileFor(0).toPath()));
        // Deleting the session keeps the cached copy
        second.delete();
        assertNotNull(cache.find(hash, 5));
    }

    @Test
    public void wrongContentIsRefused() throws Exception {
        File root = Files.createTempDirectory("cache").toFile();
        String json = "{\"files\":[{\"name\":\"a.jpg\",\"size\":5,\"sha256\":\"" + sha("abcde".getBytes()) + "\"}]}";
        ShowSession s = new ShowSession("h", ShowRequest.parse(new JSONObject(json), "x"), root, 0);
        try {
            s.receive(0, new ByteArrayInputStream(PHOTO), 5);
            fail();
        } catch (IllegalArgumentException expected) {
            // ok
        }
        assertFalse(s.isComplete());
        assertFalse(s.fileFor(0).exists());
        try {
            ShowRequest.parse(new JSONObject("{\"files\":[{\"name\":\"a.jpg\",\"size\":5,\"sha256\":\"xyz\"}]}"), "x");
            fail();
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void oldAndExtraFilesArePruned() throws Exception {
        File dir = Files.createTempDirectory("cache").toFile();
        ShowCache cache = new ShowCache(dir);
        File src = new File(dir.getParentFile(), "src-" + System.nanoTime());
        Files.write(src.toPath(), PHOTO);
        String a = sha(PHOTO);
        cache.store(src, a);
        File stray = new File(dir, "notes.txt");
        Files.write(stray.toPath(), PHOTO);
        long now = System.currentTimeMillis();
        cache.prune(now);
        assertFalse(stray.exists());
        assertNotNull(cache.find(a, 5));
        cache.prune(now + ShowCache.MAX_AGE_MS + 60_000);
        assertNull(cache.find(a, 5));
    }
}
