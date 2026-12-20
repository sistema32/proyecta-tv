package com.limelight.proyecta;

/**
 * Short code shown on the TV, such as "K7-4F", that a computer on the same
 * network turns back into the TV's IP address. It holds the last two parts of
 * the IPv4 address plus a 4-bit check, so most typing mistakes are caught;
 * the computer takes the first two parts from its own address.
 *
 * The same encoding is implemented in sender-windows (Services/RoomCode.cs);
 * keep both in step.
 */
public final class RoomCode {
    static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    private RoomCode() {}

    /** Returns the code for an IPv4 address, or null if it is not one. */
    public static String fromIpv4(String ip) {
        if (ip == null) {
            return null;
        }
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            return null;
        }
        int a;
        int b;
        try {
            a = Integer.parseInt(parts[2]);
            b = Integer.parseInt(parts[3]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (a < 0 || a > 255 || b < 0 || b > 255) {
            return null;
        }
        int value = (a << 12) | (b << 4) | check(a, b);
        StringBuilder sb = new StringBuilder();
        for (int i = 3; i >= 0; i--) {
            sb.append(ALPHABET.charAt((value >> (i * 5)) & 31));
            if (i == 2) {
                sb.append('-');
            }
        }
        return sb.toString();
    }

    /** Removes spaces and dashes and uppercases: "k7 4f" and "K7-4F" are the same code. */
    static String normalize(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.trim().toUpperCase(java.util.Locale.ROOT).toCharArray()) {
            if (c != '-' && c != ' ') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Turns a code back into the TV's address, taking the first two parts from this device's
     * own IPv4 address. Returns null when the code is mistyped (the check bits catch most
     * mistakes) or this device has no address. Same as ToIp in RoomCode.cs.
     */
    public static String toIpv4(String code, String ownIp) {
        if (code == null || ownIp == null) {
            return null;
        }
        String t = normalize(code);
        if (t.length() != 4) {
            return null;
        }
        int value = 0;
        for (int i = 0; i < 4; i++) {
            int digit = ALPHABET.indexOf(t.charAt(i));
            if (digit < 0) {
                return null;
            }
            value = (value << 5) | digit;
        }
        int a = (value >> 12) & 255;
        int b = (value >> 4) & 255;
        if ((value & 15) != check(a, b)) {
            return null;
        }
        String[] parts = ownIp.split("\\.");
        if (parts.length != 4) {
            return null;
        }
        return parts[0] + "." + parts[1] + "." + a + "." + b;
    }

    static int check(int a, int b) {
        return (a * 31 + b * 17 + 11) & 15;
    }
}
