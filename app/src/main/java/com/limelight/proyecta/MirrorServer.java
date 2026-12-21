package com.limelight.proyecta;

import com.limelight.LimeLog;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Takes the video connections of phones on TCP {@link MirrorStream#PORT}. A connection is kept
 * only if its hello names a session the TV handed to that same phone (same IP) a moment ago.
 */
final class MirrorServer {
    /** Decides what happens with a connection; returns false to close it. */
    interface Sessions {
        boolean accept(String session, String host, Socket socket, DataInputStream in);
    }

    private final int port;
    private final Sessions sessions;
    private volatile ServerSocket server;
    private Thread thread;

    MirrorServer(int port, Sessions sessions) {
        this.port = port;
        this.sessions = sessions;
    }

    void start() throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(port));
        server = s;
        thread = new Thread(this::loop, "Proyecta mirror server");
        thread.setDaemon(true);
        thread.start();
    }

    int getPort() {
        ServerSocket s = server;
        return s != null ? s.getLocalPort() : port;
    }

    void stop() {
        ServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {}
        }
    }

    private void loop() {
        while (server != null) {
            final Socket client;
            try {
                client = server.accept();
            } catch (IOException e) {
                if (server != null) {
                    LimeLog.warning("Mirror server: " + e.getMessage());
                }
                continue;
            }
            Thread t = new Thread(() -> handshake(client), "Proyecta mirror hello");
            t.setDaemon(true);
            t.start();
        }
    }

    private void handshake(Socket client) {
        boolean kept = false;
        try {
            client.setSoTimeout(5000);
            client.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(client.getInputStream(), 64 * 1024));
            String session = MirrorStream.readHello(in);
            String host = client.getInetAddress().getHostAddress();
            kept = sessions.accept(session, host, client, in);
        } catch (IOException e) {
            LimeLog.warning("Mirror hello failed: " + e.getMessage());
        } finally {
            if (!kept) {
                try {
                    client.close();
                } catch (IOException ignored) {}
            }
        }
    }
}
