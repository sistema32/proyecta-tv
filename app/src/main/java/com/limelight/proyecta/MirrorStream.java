package com.limelight.proyecta;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * Live video from a phone to the TV (screen mirroring and the live document camera).
 *
 * The phone first asks with POST /api/v1/mirror and gets a session. It then opens a TCP
 * connection to {@link #PORT} and sends a hello (magic, version, session) followed by frames:
 *
 *   int length, byte flags, long presentation time in microseconds, length bytes
 *
 * The data is H.264 in Annex B form, as MediaCodec produces it. A FORMAT frame (width,
 * height, rotation) comes before the first video and whenever the size changes (the phone
 * turned); a CONFIG frame holds SPS and PPS for the decoder. END closes the stream.
 */
final class MirrorStream {
    static final int PORT = 47901;
    static final int MAGIC = 0x50524A4D; // "PRJM"
    static final int VERSION = 1;
    static final int SESSION_LENGTH = 32;
    /** One frame can't be larger than this (a 1080p key frame is far smaller). */
    static final int MAX_FRAME = 4 * 1024 * 1024;

    static final int FLAG_CONFIG = 1;
    static final int FLAG_KEY = 2;
    static final int FLAG_FORMAT = 4;
    static final int FLAG_END = 8;

    private static final SecureRandom RANDOM = new SecureRandom();

    private MirrorStream() {}

    static String newSession() {
        byte[] b = new byte[SESSION_LENGTH / 2];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder(SESSION_LENGTH);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xF, 16)).append(Character.forDigit(x & 0xF, 16));
        }
        return sb.toString();
    }

    static boolean isSession(String s) {
        if (s == null || s.length() != SESSION_LENGTH) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return false;
            }
        }
        return true;
    }

    static void writeHello(DataOutputStream out, String session) throws IOException {
        if (!isSession(session)) {
            throw new IllegalArgumentException("Bad session");
        }
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.write(session.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /** The session the phone gives, or an IOException if this is not a Proyecta stream. */
    static String readHello(DataInputStream in) throws IOException {
        if (in.readInt() != MAGIC) {
            throw new IOException("Not a mirror stream");
        }
        int version = in.readInt();
        if (version != VERSION) {
            throw new IOException("Unsupported mirror version " + version);
        }
        byte[] b = new byte[SESSION_LENGTH];
        in.readFully(b);
        String session = new String(b, StandardCharsets.US_ASCII);
        if (!isSession(session)) {
            throw new IOException("Bad session");
        }
        return session;
    }

    static final class Frame {
        final int flags;
        final long ptsUs;
        final byte[] data;

        Frame(int flags, long ptsUs, byte[] data) {
            this.flags = flags;
            this.ptsUs = ptsUs;
            this.data = data;
        }

        boolean is(int flag) {
            return (flags & flag) != 0;
        }
    }

    static void write(DataOutputStream out, int flags, long ptsUs, byte[] data, int offset, int length)
            throws IOException {
        out.writeInt(length);
        out.writeByte(flags);
        out.writeLong(ptsUs);
        out.write(data, offset, length);
    }

    static void write(DataOutputStream out, Frame f) throws IOException {
        write(out, f.flags, f.ptsUs, f.data, 0, f.data.length);
    }

    /** The next frame, or null at the end of the stream. */
    static Frame read(DataInputStream in) throws IOException {
        int length;
        try {
            length = in.readInt();
        } catch (EOFException e) {
            return null;
        }
        if (length < 0 || length > MAX_FRAME) {
            throw new IOException("Bad frame length " + length);
        }
        int flags = in.readUnsignedByte();
        long pts = in.readLong();
        byte[] data = new byte[length];
        in.readFully(data);
        return new Frame(flags, pts, data);
    }

    /** Payload of a FORMAT frame. rotation: degrees clockwise the TV turns the picture. */
    static byte[] format(int width, int height, int rotation) {
        byte[] b = new byte[12];
        putInt(b, 0, width);
        putInt(b, 4, height);
        putInt(b, 8, rotation);
        return b;
    }

    /** {width, height, rotation}, checked. */
    static int[] parseFormat(byte[] b) throws IOException {
        if (b.length != 12) {
            throw new IOException("Bad format frame");
        }
        int w = getInt(b, 0), h = getInt(b, 4), r = getInt(b, 8);
        if (w < 16 || h < 16 || w > 4096 || h > 4096 || (r != 0 && r != 90 && r != 180 && r != 270)) {
            throw new IOException("Bad format " + w + "x" + h + " " + r);
        }
        return new int[]{w, h, r};
    }

    /** Encoder sizes: the long side at most maxLong, both even multiples of 16, same shape. */
    static int[] fit(int width, int height, int maxLong) {
        int longSide = Math.max(width, height);
        double scale = longSide > maxLong ? (double) maxLong / longSide : 1.0;
        int w = Math.max(16, (int) Math.round(width * scale / 16.0) * 16);
        int h = Math.max(16, (int) Math.round(height * scale / 16.0) * 16);
        return new int[]{w, h};
    }

    private static void putInt(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 24);
        b[at + 1] = (byte) (v >>> 16);
        b[at + 2] = (byte) (v >>> 8);
        b[at + 3] = (byte) v;
    }

    private static int getInt(byte[] b, int at) {
        return ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
    }
}
