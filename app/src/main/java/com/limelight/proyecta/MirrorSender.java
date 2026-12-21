package com.limelight.proyecta;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;

import com.limelight.LimeLog;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Encodes what is drawn on a Surface (the phone's screen or its camera) to H.264 and sends it
 * to the TV (see {@link MirrorStream}). When the Wi-Fi can't keep up, frames waiting to go
 * out are dropped up to the next key frame and the bitrate goes down; it goes back up while
 * the network keeps up.
 */
final class MirrorSender {
    interface Listener {
        /** The stream ended: by the TV, a lost connection or an encoder error (never by stop()). */
        void onEnded(boolean byTv);
    }

    static final int MAX_LONG_SIDE = 1280;
    static final int MAX_BITRATE = 6_000_000;
    static final int MIN_BITRATE = 1_000_000;
    private static final int QUEUE = 90;
    /** Frames waiting to be sent before the sender gives up on them. */
    private static final int BACKLOG = 12;

    private final String address;
    private final int port;
    private final String session;
    private final Listener listener;
    private final BlockingQueue<MirrorStream.Frame> queue = new ArrayBlockingQueue<>(QUEUE);
    private final long startNs = System.nanoTime();

    private Socket socket;
    private DataOutputStream out;
    private Thread writer;
    private volatile boolean stopped;
    private volatile boolean ended;

    // Current encoder
    private MediaCodec encoder;
    private Thread drain;
    private volatile int bitrate = MAX_BITRATE;
    private volatile boolean skipToKey;
    private long lastLowered;
    private long calmSince;

    MirrorSender(String address, int port, String session, Listener listener) {
        this.address = address;
        this.port = port;
        this.session = session;
        this.listener = listener;
    }

    /** Opens the connection to the TV. Network: not on the main thread. */
    void connect() throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.setSendBufferSize(256 * 1024);
        s.connect(new InetSocketAddress(address, port), 5000);
        socket = s;
        out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 64 * 1024));
        MirrorStream.writeHello(out, session);
        writer = new Thread(this::writeLoop, "Proyecta mirror send");
        writer.start();
        // Nothing comes from the TV: a read only returns when it closes the connection
        Thread watch = new Thread(() -> {
            try {
                while (s.getInputStream().read() >= 0) {
                    // ignore
                }
            } catch (IOException ignored) {}
            end(true);
        }, "Proyecta mirror watch");
        watch.setDaemon(true);
        watch.start();
    }

    /**
     * Starts (or restarts, after a turn of the phone) the encoder for width x height and
     * returns the Surface to draw on. rotation: how the TV turns the picture.
     */
    synchronized Surface start(int width, int height, int rotation) throws IOException {
        stopEncoder();
        offer(new MirrorStream.Frame(MirrorStream.FLAG_FORMAT, 0, MirrorStream.format(width, height, rotation)), true);
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        // A still screen sends its picture again, so the TV keeps up and knows the phone is there
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000);
        if (Build.VERSION.SDK_INT >= 23) {
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
        }
        MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        Surface input;
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            input = c.createInputSurface();
            c.start();
        } catch (RuntimeException e) {
            c.release();
            throw new IOException("Encoder: " + e, e);
        }
        encoder = c;
        final MediaCodec mine = c;
        drain = new Thread(() -> drainLoop(mine), "Proyecta mirror encode");
        drain.start();
        return input;
    }

    /** Same picture, turned another way on the TV. */
    void turn(int width, int height, int rotation) {
        offer(new MirrorStream.Frame(MirrorStream.FLAG_FORMAT, 0, MirrorStream.format(width, height, rotation)), true);
    }

    /** Ends the stream; the TV closes its screen. */
    void stop() {
        stopped = true;
        synchronized (this) {
            stopEncoder();
        }
        queue.clear();
        queue.offer(new MirrorStream.Frame(MirrorStream.FLAG_END, 0, new byte[0]));
        Thread w = writer;
        if (w != null) {
            try {
                w.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        closeSocket();
    }

    int bitrate() {
        return bitrate;
    }

    private void stopEncoder() {
        MediaCodec c = encoder;
        Thread d = drain;
        encoder = null;
        drain = null;
        if (c == null) {
            return;
        }
        try {
            c.signalEndOfInputStream();
        } catch (RuntimeException ignored) {}
        if (d != null) {
            d.interrupt();
            try {
                d.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            c.stop();
        } catch (RuntimeException ignored) {}
        c.release();
    }

    private void drainLoop(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (!stopped && encoder == c) {
                int index = c.dequeueOutputBuffer(info, 100_000);
                if (index < 0) {
                    continue;
                }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    c.releaseOutputBuffer(index, false);
                    return;
                }
                ByteBuffer b = c.getOutputBuffer(index);
                if (b != null && info.size > 0) {
                    byte[] data = new byte[info.size];
                    b.position(info.offset);
                    b.get(data, 0, info.size);
                    int flags = 0;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        flags |= MirrorStream.FLAG_CONFIG;
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                        flags |= MirrorStream.FLAG_KEY;
                    }
                    long pts = (System.nanoTime() - startNs) / 1000;
                    send(c, new MirrorStream.Frame(flags, pts, data));
                }
                c.releaseOutputBuffer(index, false);
            }
        } catch (IllegalStateException e) {
            // Stopped while waiting: normal when the phone turns or the stream ends
            if (!stopped && encoder == c) {
                LimeLog.warning("Mirror encoder: " + e);
                end(false);
            }
        }
    }

    /** Decides what to do with an encoded frame, given how far behind the network is. */
    private void send(MediaCodec c, MirrorStream.Frame f) {
        boolean essential = f.is(MirrorStream.FLAG_CONFIG);
        long now = System.currentTimeMillis();
        if (skipToKey && !essential) {
            if (!f.is(MirrorStream.FLAG_KEY)) {
                return;
            }
            skipToKey = false;
        }
        if (!essential && queue.size() >= BACKLOG) {
            // The Wi-Fi is not keeping up: drop what waits, ask for a fresh key frame, slow down
            for (java.util.Iterator<MirrorStream.Frame> it = queue.iterator(); it.hasNext(); ) {
                MirrorStream.Frame q = it.next();
                if (!q.is(MirrorStream.FLAG_CONFIG) && !q.is(MirrorStream.FLAG_FORMAT)) {
                    it.remove();
                }
            }
            skipToKey = true;
            requestKeyFrame(c);
            if (now - lastLowered > 1000) {
                setBitrate(c, Math.max(MIN_BITRATE, bitrate * 2 / 3));
                lastLowered = now;
            }
            calmSince = now;
            return;
        }
        if (queue.size() <= 1) {
            if (calmSince == 0) {
                calmSince = now;
            } else if (now - calmSince > 5000 && bitrate < MAX_BITRATE) {
                setBitrate(c, Math.min(MAX_BITRATE, bitrate * 5 / 4));
                calmSince = now;
            }
        } else {
            calmSince = now;
        }
        offer(f, essential);
    }

    private void offer(MirrorStream.Frame f, boolean essential) {
        if (!queue.offer(f) && essential) {
            queue.clear();
            queue.offer(f);
            skipToKey = true;
        }
    }

    private void requestKeyFrame(MediaCodec c) {
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try {
            c.setParameters(b);
        } catch (IllegalStateException ignored) {}
    }

    private void setBitrate(MediaCodec c, int value) {
        bitrate = value;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, value);
        try {
            c.setParameters(b);
        } catch (IllegalStateException ignored) {}
    }

    private void writeLoop() {
        try {
            while (true) {
                MirrorStream.Frame f = queue.poll(1, TimeUnit.SECONDS);
                if (f == null) {
                    if (stopped) {
                        return;
                    }
                    continue;
                }
                MirrorStream.write(out, f);
                if (queue.isEmpty()) {
                    out.flush();
                }
                if (f.is(MirrorStream.FLAG_END)) {
                    out.flush();
                    return;
                }
            }
        } catch (IOException e) {
            if (!stopped) {
                LimeLog.warning("Mirror send: " + e.getMessage());
                end(true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void end(boolean byTv) {
        if (stopped || ended) {
            return;
        }
        ended = true;
        stopped = true;
        closeSocket();
        listener.onEnded(byTv);
    }

    private void closeSocket() {
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {}
        }
    }
}
