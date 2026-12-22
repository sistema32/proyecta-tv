package com.limelight.proyecta;

import com.limelight.LimeLog;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Minimal HTTP/1.1 control server that lets a sender PC ask this TV to start
 * or stop showing its screen. See PROTOCOL.md for the wire format.
 *
 * Endpoints:
 *   GET  /               -> page for phones, opened from the QR code on the TV
 *   GET  /api/v1/status  -> live state for that page; includes the PIN only
 *                           with the current key from the QR code (?k=...)
 *   GET  /api/v1/info    -> receiver name, id and state (as seen by the requesting PC)
 *   POST /api/v1/cast    -> connect back to the requesting PC and show its screen
 *   POST /api/v1/mirror  -> a phone shows its screen or camera live (video on TCP 47901)
 *   POST /api/v1/stop    -> stop the current stream ({token} from a phone the TV approved)
 *   POST /api/v1/screen  -> black out or freeze the TV picture (current sender only)
 *   POST /api/v1/apps    -> the apps the TV may ask the casting computer to open (current sender only)
 *   POST /api/v1/config  -> change the TV's settings (administrator PIN or approval on the TV)
 *   POST /api/v1/show    -> ask to show files (pictures, PDF, videos); approval on the TV the first time
 *   PUT  /api/v1/show/file?s=SESSION&i=INDEX -> the bytes of one file (raw body)
 *   POST /api/v1/show/control -> start, next, prev, pause or stop the slideshow
 *
 * The TV always connects to the IP address the request came from, never to an
 * address taken from the request body, so a sender cannot point the TV at a
 * third machine.
 */
public class ControlServer {
    public static final int DEFAULT_PORT = 47900;

    private static final int MAX_HEADER_BYTES = 8 * 1024;
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 5000;
    // Uploads can stall for a moment on busy Wi-Fi
    private static final int UPLOAD_TIMEOUT_MS = 30000;
    /** How long a request for slide keys is held open when there are none. */
    public static final int KEYS_WAIT_MS = 25000;

    public interface Handler {
        JSONObject onInfo(InetAddress sender);
        String onWebPage();
        JSONObject onStatus(String key);
        Response onCast(InetAddress sender, JSONObject request);
        Response onStop(InetAddress sender);
        /** {"token"} lets a phone the TV already approved stop what a PC shows. */
        default Response onStop(InetAddress sender, JSONObject request) {
            return onStop(sender);
        }
        Response onScreen(InetAddress sender, JSONObject request);
        Response onConfig(InetAddress sender, JSONObject request);

        default Response onShow(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }

        /** Reads exactly length bytes of one file from in. */
        default Response onShowFile(InetAddress sender, String session, int index, InputStream in, long length) {
            return Response.of(404, "error", "Not found");
        }

        default Response onShowControl(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }

        /** Countdown and message on the TV. */
        default Response onOverlay(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }

        /** The casting computer waits here, up to KEYS_WAIT_MS, for slide keys to press. */
        default Response onKeysWait(InetAddress sender) {
            return Response.of(404, "error", "Not found");
        }

        /** Teacher mode: the teacher's computer checks for students' requests. */
        default JSONObject onTeacherStatus(InetAddress sender) {
            return new JSONObject();
        }

        /** Teacher mode: claim, release, accept or reject. */
        default Response onTeacher(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }

        /** "Stop" on the phone page from the QR code, with the page's key. */
        default Response onWebStop(InetAddress sender, String key) {
            return Response.of(404, "error", "Not found");
        }

        /** A phone sends a slide key for the casting computer. */
        default Response onKeyPress(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }

        /** A phone asks to show its screen or camera live: {sender, token, kind}. */
        default Response onMirror(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }

        /**
         * The casting computer lists the apps its IT allowed to open from the TV, and reports the
         * request it handled: {apps: [names], done: id}.
         */
        default Response onApps(InetAddress sender, JSONObject request) {
            return Response.of(404, "error", "Not found");
        }
    }

    public static class Response {
        public final int status;
        public final JSONObject body;
        public final String html;

        public Response(int status, JSONObject body) {
            this.status = status;
            this.body = body;
            this.html = null;
        }

        private Response(String html) {
            this.status = 200;
            this.body = null;
            this.html = html;
        }

        public static Response html(String html) {
            return new Response(html);
        }

        public static Response of(int status, String state, String message) {
            JSONObject o = new JSONObject();
            try {
                o.put("state", state);
                if (message != null) {
                    o.put("message", message);
                }
            } catch (JSONException ignored) {}
            return new Response(status, o);
        }
    }

    private final int port;
    private final Handler handler;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    public ControlServer(int port, Handler handler) {
        this.port = port;
        this.handler = handler;
    }

    public int getPort() {
        return serverSocket != null ? serverSocket.getLocalPort() : port;
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new java.net.InetSocketAddress(port));
        running = true;

        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "ProyectaControlServer");
        acceptThread.start();
        LimeLog.info("Proyecta control server listening on port " + getPort());
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {}
            serverSocket = null;
        }
        if (acceptThread != null) {
            acceptThread.interrupt();
            acceptThread = null;
        }
    }

    private void acceptLoop() {
        while (running) {
            final Socket client;
            try {
                client = serverSocket.accept();
            } catch (SocketException e) {
                // Closed by stop()
                break;
            } catch (IOException e) {
                LimeLog.warning("Control server accept failed: " + e.getMessage());
                continue;
            }

            new Thread(new Runnable() {
                @Override
                public void run() {
                    handleClient(client);
                }
            }, "ProyectaControlClient").start();
        }
    }

    /**
     * Reads a body sent with "Transfer-Encoding: chunked": hexadecimal sizes, each followed by
     * that many bytes, until a size of 0. Null if it is longer than max or malformed.
     */
    static byte[] readChunked(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) {
                return null;
            }
            int semicolon = sizeLine.indexOf(';');
            String hex = (semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine).trim();
            int size;
            try {
                size = Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                return null;
            }
            if (size < 0 || body.size() + size > max) {
                return null;
            }
            if (size == 0) {
                // Trailers, up to the empty line
                String line;
                do {
                    line = readLine(in);
                } while (line != null && !line.isEmpty());
                return body.toByteArray();
            }
            byte[] chunk = new byte[size];
            int got = 0;
            while (got < size) {
                int r = in.read(chunk, got, size - got);
                if (r < 0) {
                    return null;
                }
                got += r;
            }
            body.write(chunk);
            if (readLine(in) == null) {
                return null;
            }
        }
    }

    /** One line ending in CRLF (or LF), without it; null at the end of the stream or if over 256 bytes. */
    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') {
                int n = sb.length();
                return n > 0 && sb.charAt(n - 1) == '\r' ? sb.substring(0, n - 1) : sb.toString();
            }
            if (sb.length() > 256) {
                return null;
            }
            sb.append((char) c);
        }
        return null;
    }

    private void handleClient(Socket client) {
        try {
            client.setSoTimeout(SOCKET_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();

            String head = readHead(in);
            if (head == null) {
                writeResponse(out, Response.of(400, "error", "Malformed request"));
                return;
            }

            String[] lines = head.split("\r\n");
            String[] requestLine = lines[0].split(" ");
            if (requestLine.length < 2) {
                writeResponse(out, Response.of(400, "error", "Malformed request line"));
                return;
            }
            String method = requestLine[0].toUpperCase(Locale.ROOT);
            String path = requestLine[1];
            String query = "";
            int queryIdx = path.indexOf('?');
            if (queryIdx >= 0) {
                query = path.substring(queryIdx + 1);
                path = path.substring(0, queryIdx);
            }

            long contentLength = 0;
            boolean expectContinue = false;
            boolean chunked = false;
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0 && lines[i].substring(0, colon).trim().equalsIgnoreCase("Expect")
                        && lines[i].substring(colon + 1).trim().equalsIgnoreCase("100-continue")) {
                    expectContinue = true;
                }
                if (colon > 0 && lines[i].substring(0, colon).trim().equalsIgnoreCase("Transfer-Encoding")
                        && lines[i].substring(colon + 1).trim().toLowerCase(Locale.ROOT).contains("chunked")) {
                    // .NET's PostAsJsonAsync (Proyecta PC) sends JSON this way, with no length
                    chunked = true;
                }
                if (colon > 0 && lines[i].substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    try {
                        contentLength = Long.parseLong(lines[i].substring(colon + 1).trim());
                    } catch (NumberFormatException e) {
                        writeResponse(out, Response.of(400, "error", "Bad Content-Length"));
                        return;
                    }
                }
            }
            InetAddress sender = client.getInetAddress();
            // A file for the slideshow: the body is the file itself, read straight to storage
            if (path.equals("/api/v1/show/file") && method.equals("PUT")) {
                Response response;
                String index = queryParam(query, "i");
                if (contentLength <= 0 || !index.matches("[0-9]{1,3}")) {
                    response = Response.of(400, "error", "Needs ?s=SESSION&i=INDEX and a body");
                } else {
                    client.setSoTimeout(UPLOAD_TIMEOUT_MS);
                    if (expectContinue) {
                        // Some clients wait for this before sending a large body
                        out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                    }
                    response = handler.onShowFile(sender, queryParam(query, "s"), Integer.parseInt(index),
                            in, contentLength);
                }
                DiagnosticsLog.request(sender.getHostAddress(), method, path, response.status);
                writeResponse(out, response);
                return;
            }
            if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                writeResponse(out, Response.of(413, "error", "Body too large"));
                return;
            }

            byte[] bodyBytes;
            int read;
            if (chunked) {
                if (expectContinue) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                }
                bodyBytes = readChunked(in, MAX_BODY_BYTES);
                if (bodyBytes == null) {
                    writeResponse(out, Response.of(413, "error", "Body too large or malformed"));
                    return;
                }
                read = bodyBytes.length;
            } else {
                int length = (int) contentLength;
                bodyBytes = new byte[length];
                read = 0;
                while (read < length) {
                    int r = in.read(bodyBytes, read, length - read);
                    if (r < 0) {
                        break;
                    }
                    read += r;
                }
            }

            JSONObject body = new JSONObject();
            if (read > 0) {
                try {
                    body = new JSONObject(new String(bodyBytes, 0, read, StandardCharsets.UTF_8));
                } catch (JSONException e) {
                    writeResponse(out, Response.of(400, "error", "Body must be a JSON object"));
                    return;
                }
            }

            Response response;
            if (path.equals("/") && method.equals("GET")) {
                response = Response.html(handler.onWebPage());
            } else if (path.equals("/api/v1/status") && method.equals("GET")) {
                response = new Response(200, handler.onStatus(queryParam(query, "k")));
            } else if (path.equals("/api/v1/info") && method.equals("GET")) {
                response = new Response(200, handler.onInfo(sender));
            } else if (path.equals("/api/v1/cast") && method.equals("POST")) {
                response = handler.onCast(sender, body);
            } else if (path.equals("/api/v1/stop") && method.equals("POST")) {
                response = handler.onStop(sender, body);
            } else if (path.equals("/api/v1/screen") && method.equals("POST")) {
                response = handler.onScreen(sender, body);
            } else if (path.equals("/api/v1/config") && method.equals("POST")) {
                response = handler.onConfig(sender, body);
            } else if (path.equals("/api/v1/show") && method.equals("POST")) {
                response = handler.onShow(sender, body);
            } else if (path.equals("/api/v1/show/control") && method.equals("POST")) {
                response = handler.onShowControl(sender, body);
            } else if (path.equals("/api/v1/teacher") && method.equals("GET")) {
                response = new Response(200, handler.onTeacherStatus(sender));
            } else if (path.equals("/api/v1/teacher") && method.equals("POST")) {
                response = handler.onTeacher(sender, body);
            } else if (path.equals("/api/v1/web/stop") && method.equals("POST")) {
                response = handler.onWebStop(sender, queryParam(query, "k"));
            } else if (path.equals("/api/v1/overlay") && method.equals("POST")) {
                response = handler.onOverlay(sender, body);
            } else if (path.equals("/api/v1/keys") && method.equals("GET")) {
                // Held open until a key arrives: the socket must outlive the wait
                client.setSoTimeout(KEYS_WAIT_MS + SOCKET_TIMEOUT_MS);
                response = handler.onKeysWait(sender);
            } else if (path.equals("/api/v1/keys") && method.equals("POST")) {
                response = handler.onKeyPress(sender, body);
            } else if (path.equals("/api/v1/mirror") && method.equals("POST")) {
                response = handler.onMirror(sender, body);
            } else if (path.equals("/api/v1/apps") && method.equals("POST")) {
                response = handler.onApps(sender, body);
            } else {
                response = Response.of(404, "error", "Not found");
            }
            // Logged before answering, so the entry is there as soon as the sender has the reply.
            // The status page polls constantly; leave it out of the log
            if (!path.equals("/api/v1/status") && !(path.equals("/api/v1/keys") && method.equals("GET"))
                    && !(path.equals("/api/v1/teacher") && method.equals("GET"))) {
                DiagnosticsLog.request(sender.getHostAddress(), method, path, response.status);
            }
            writeResponse(out, response);
        } catch (IOException e) {
            LimeLog.warning("Control client error: " + e.getMessage());
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {}
        }
    }

    /** Reads up to the blank line that ends the HTTP headers. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int state = 0; // counts progress through "\r\n\r\n"
        while (buf.size() < MAX_HEADER_BYTES) {
            int b = in.read();
            if (b < 0) {
                return null;
            }
            buf.write(b);
            if ((state == 0 || state == 2) && b == '\r') {
                state++;
            } else if ((state == 1 || state == 3) && b == '\n') {
                state++;
                if (state == 4) {
                    String s = buf.toString("ISO-8859-1");
                    return s.substring(0, s.length() - 4);
                }
            } else {
                state = (b == '\r') ? 1 : 0;
            }
        }
        return null;
    }

    /** Returns a query parameter made only of letters and digits, or "" if absent. */
    static String queryParam(String query, String name) {
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                String value = pair.substring(eq + 1);
                return value.matches("[A-Za-z0-9]{1,64}") ? value : "";
            }
        }
        return "";
    }

    private static void writeResponse(OutputStream out, Response response) throws IOException {
        boolean isHtml = response.html != null;
        byte[] body = (isHtml ? response.html : (response.body != null ? response.body.toString() : "{}"))
                .getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + response.status + " " + reason(response.status) + "\r\n" +
                (isHtml
                        ? "Content-Type: text/html; charset=utf-8\r\n" +
                          // Self-contained page: nothing is loaded from elsewhere and the
                          // key in the URL is never sent to another site
                          "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; " +
                          "style-src 'unsafe-inline'; img-src data: blob:; connect-src 'self'; " +
                          "base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n" +
                          "Referrer-Policy: no-referrer\r\n" +
                          "X-Content-Type-Options: nosniff\r\n"
                        : "Content-Type: application/json; charset=utf-8\r\n") +
                "Cache-Control: no-store\r\n" +
                "Content-Length: " + body.length + "\r\n" +
                "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static String reason(int status) {
        switch (status) {
            case 200: return "OK";
            case 202: return "Accepted";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 409: return "Conflict";
            case 413: return "Payload Too Large";
            case 429: return "Too Many Requests";
            case 500: return "Internal Server Error";
            case 503: return "Service Unavailable";
            default: return "Status";
        }
    }
}
