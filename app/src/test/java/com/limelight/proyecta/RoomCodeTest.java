package com.limelight.proyecta;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public class RoomCodeTest {
    /** The vectors are shared with the PC app's tests so both encodings stay the same. */
    static File vectors() {
        for (String path : new String[]{"../tests/roomcode-vectors.txt", "tests/roomcode-vectors.txt"}) {
            File f = new File(path);
            if (f.exists()) {
                return f;
            }
        }
        throw new AssertionError("tests/roomcode-vectors.txt not found");
    }

    @Test
    public void matchesSharedVectors() throws Exception {
        List<String> lines = Files.readAllLines(vectors().toPath(), StandardCharsets.UTF_8);
        int checked = 0;
        for (String line : lines) {
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split(" ");
            assertEquals(line, parts[1], RoomCode.fromIpv4(parts[0]));
            checked++;
        }
        assertTrue(checked >= 5);
    }

    @Test
    public void rejectsNonIpv4() {
        assertNull(RoomCode.fromIpv4(null));
        assertNull(RoomCode.fromIpv4("fe80::1"));
        assertNull(RoomCode.fromIpv4("1.2.3"));
        assertNull(RoomCode.fromIpv4("1.2.3.256"));
        assertNull(RoomCode.fromIpv4("1.2.x.4"));
    }

    @Test
    public void codeHasReadableShape() {
        String code = RoomCode.fromIpv4("192.168.10.77");
        assertTrue(code, code.matches("[2-9A-HJ-NP-Z]{2}-[2-9A-HJ-NP-Z]{2}"));
    }
}
