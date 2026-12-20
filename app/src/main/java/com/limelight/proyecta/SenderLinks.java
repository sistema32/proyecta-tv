package com.limelight.proyecta;

import java.util.Locale;

/**
 * Reads what a phone gets from a TV: the link in its QR code, or a room code typed by hand.
 * Kept free of Android classes so it can be tested.
 */
final class SenderLinks {
    private SenderLinks() {}

    /** Address and port of a TV. */
    static final class Target {
        final String address;
        final int port;

        Target(String address, int port) {
            this.address = address;
            this.port = port;
        }
    }

    /**
     * The TV's QR code holds "http://<ipv4>:<port>/?k=…". Anything else, such as some other QR
     * code or a link to a web site, gives null.
     */
    static Target parseQr(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim();
        if (!t.toLowerCase(Locale.ROOT).startsWith("http://")) {
            return null;
        }
        String rest = t.substring(7);
        int slash = rest.indexOf('/');
        String hostPort = slash < 0 ? rest : rest.substring(0, slash);
        int colon = hostPort.lastIndexOf(':');
        String host = colon < 0 ? hostPort : hostPort.substring(0, colon);
        int port = ControlServer.DEFAULT_PORT;
        if (colon >= 0) {
            try {
                port = Integer.parseInt(hostPort.substring(colon + 1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (port <= 0 || port > 65535 || !isIpv4(host)) {
            return null;
        }
        return new Target(host, port);
    }

    /** A room code ("K7-4F") with this device's address gives the TV, or null if mistyped. */
    static Target fromRoomCode(String code, String ownIp) {
        String ip = RoomCode.toIpv4(code, ownIp);
        return ip == null ? null : new Target(ip, ControlServer.DEFAULT_PORT);
    }

    static boolean isIpv4(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3) {
                return false;
            }
            for (char c : p.toCharArray()) {
                if (c < '0' || c > '9') {
                    return false;
                }
            }
            if (Integer.parseInt(p) > 255) {
                return false;
            }
        }
        return true;
    }
}
