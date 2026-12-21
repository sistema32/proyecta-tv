package com.limelight.proyecta;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class MirrorStreamTest {
    @Test
    public void helloAndFramesGoThrough() throws IOException {
        String session = MirrorStream.newSession();
        assertTrue(MirrorStream.isSession(session));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        MirrorStream.writeHello(out, session);
        MirrorStream.write(out, MirrorStream.FLAG_FORMAT, 0, MirrorStream.format(1280, 720, 90), 0, 12);
        byte[] video = {0, 0, 0, 1, 0x67, 1, 2, 3};
        MirrorStream.write(out, MirrorStream.FLAG_CONFIG, 5, video, 0, video.length);
        MirrorStream.write(out, MirrorStream.FLAG_KEY, 33_000, video, 4, 4);
        out.flush();

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(session, MirrorStream.readHello(in));
        MirrorStream.Frame f = MirrorStream.read(in);
        assertTrue(f.is(MirrorStream.FLAG_FORMAT));
        assertArrayEquals(new int[]{1280, 720, 90}, MirrorStream.parseFormat(f.data));
        f = MirrorStream.read(in);
        assertTrue(f.is(MirrorStream.FLAG_CONFIG));
        assertFalse(f.is(MirrorStream.FLAG_KEY));
        assertEquals(5, f.ptsUs);
        assertArrayEquals(video, f.data);
        f = MirrorStream.read(in);
        assertTrue(f.is(MirrorStream.FLAG_KEY));
        assertEquals(33_000, f.ptsUs);
        assertArrayEquals(new byte[]{0x67, 1, 2, 3}, f.data);
        // The end of the connection
        assertNull(MirrorStream.read(in));
    }

    @Test
    public void strangeStreamsAreRefused() throws IOException {
        assertFalse(MirrorStream.isSession("abc"));
        assertFalse(MirrorStream.isSession("ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ"));
        try {
            MirrorStream.readHello(new DataInputStream(new ByteArrayInputStream("GET / HTTP/1.1\r\n\r\n".getBytes())));
            fail("An HTTP request is not a mirror stream");
        } catch (IOException expected) {
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new DataOutputStream(bytes).writeInt(MirrorStream.MAX_FRAME + 1);
        try {
            MirrorStream.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
            fail("Frame too large");
        } catch (IOException expected) {
        }
        for (int[] bad : new int[][]{{8, 720, 0}, {1280, 720, 45}, {9000, 720, 0}}) {
            try {
                MirrorStream.parseFormat(MirrorStream.format(bad[0], bad[1], bad[2]));
                fail("Bad format accepted");
            } catch (IOException expected) {
            }
        }
    }

    @Test
    public void sizesKeepTheShapeInSixteens() {
        assertArrayEquals(new int[]{576, 1280}, MirrorStream.fit(1080, 2400, 1280));
        assertArrayEquals(new int[]{1280, 720}, MirrorStream.fit(1920, 1080, 1280));
        assertArrayEquals(new int[]{720, 1280}, MirrorStream.fit(720, 1280, 1280));
        int[] small = MirrorStream.fit(800, 600, 1280);
        assertEquals(800, small[0]);
        assertEquals(608, small[1]);
    }

    @Test
    public void picturesFitTheTvTurnedOrNot() {
        // A phone upright on a 1920x1080 TV: tall in the middle
        float[] box = MirrorActivity.fitBox(1920, 1080, 576, 1280, 0);
        assertEquals(486, box[0], 1);
        assertEquals(1080, box[1], 1);
        // The camera's landscape picture turned a quarter: before turning it is 1080 wide
        box = MirrorActivity.fitBox(1920, 1080, 1280, 720, 90);
        assertEquals(1080, box[0], 1);
        assertEquals(607.5, box[1], 1);
        box = MirrorActivity.fitBox(1920, 1080, 1280, 720, 180);
        assertEquals(1920, box[0], 1);
        assertEquals(1080, box[1], 1);
    }

    @Test
    public void onlyTheSessionGivenToThatPhoneIsKept() throws Exception {
        final String good = MirrorStream.newSession();
        final AtomicReference<String> seen = new AtomicReference<>();
        final CountDownLatch done = new CountDownLatch(2);
        MirrorServer server = new MirrorServer(0, (session, host, socket, in) -> {
            boolean ok = session.equals(good) && host.equals("127.0.0.1");
            if (ok) {
                try {
                    MirrorStream.Frame f = MirrorStream.read(in);
                    seen.set(f != null ? new String(f.data, "UTF-8") : "none");
                } catch (IOException e) {
                    seen.set("error");
                }
            }
            done.countDown();
            return ok;
        });
        server.start();
        try {
            int port = server.getPort();
            try (Socket s = new Socket("127.0.0.1", port)) {
                DataOutputStream out = new DataOutputStream(s.getOutputStream());
                MirrorStream.writeHello(out, MirrorStream.newSession());
                out.flush();
                // Refused: the TV closes the connection
                s.setSoTimeout(3000);
                assertEquals(-1, s.getInputStream().read());
            }
            try (Socket s = new Socket("127.0.0.1", port)) {
                DataOutputStream out = new DataOutputStream(s.getOutputStream());
                MirrorStream.writeHello(out, good);
                byte[] hi = "hola".getBytes("UTF-8");
                MirrorStream.write(out, 0, 0, hi, 0, hi.length);
                out.flush();
                assertTrue(done.await(5, TimeUnit.SECONDS));
            }
            assertEquals("hola", seen.get());
        } finally {
            server.stop();
        }
    }
}
