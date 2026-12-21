package com.limelight.proyecta;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.LimeLog;
import com.limelight.R;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;

/**
 * Shows the live video a phone sends: its screen (mirroring) or its camera (live document
 * camera). Back ends it; so does the phone, or losing the connection.
 */
public class MirrorActivity extends Activity {
    static final String KIND_SCREEN = "screen";
    static final String KIND_CAMERA = "camera";

    /** The accepted connection, handed over by the TV screen (a socket can't go in an Intent). */
    static final class Incoming {
        final String session;
        final String host;
        final String sender;
        final String kind;
        final Socket socket;
        final DataInputStream in;

        Incoming(String session, String host, String sender, String kind, Socket socket, DataInputStream in) {
            this.session = session;
            this.host = host;
            this.sender = sender;
            this.kind = kind;
            this.socket = socket;
            this.in = in;
        }
    }

    /** What the TV shows, for GET /api/v1/info and the stop requests. */
    static final class State {
        static volatile MirrorActivity owner;
        static volatile boolean active;
        static volatile String host;
        static volatile String sender;
        static volatile String kind;
        private static Incoming incoming;
        private static int endedMinutes;

        static synchronized void hand(Incoming i) {
            if (incoming != null && incoming != i) {
                closeQuietly(incoming.socket);
            }
            incoming = i;
        }

        static synchronized Incoming take(String session) {
            Incoming i = incoming;
            if (i == null || !i.session.equals(session)) {
                return null;
            }
            incoming = null;
            return i;
        }

        /** Minutes of mirroring that ended since the last call, for the usage log. */
        static synchronized int takeEndedMinutes() {
            int m = endedMinutes;
            endedMinutes = 0;
            return m;
        }

        static synchronized void ended(int minutes) {
            endedMinutes += minutes;
        }
    }

    static final String EXTRA_SESSION = "session";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object surfaceLock = new Object();
    private TextureView view;
    private TextView caption;
    private TvOverlay tvOverlay;
    private StreamMenu menu;
    private StreamMenu.Cover cover;
    private Surface surface;
    private Incoming link;
    private volatile boolean closing;
    private long startedAt;

    // Decoder thread only
    private MediaCodec decoder;
    private int decoderWidth;
    private int decoderHeight;
    private boolean pictureShown;

    // Main thread
    private int videoWidth;
    private int videoHeight;
    private int rotation;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        link = State.take(getIntent().getStringExtra(EXTRA_SESSION));
        if (link == null) {
            finish();
            return;
        }
        // One phone at a time: a mirror already on screen ends
        MirrorActivity previous = State.owner;
        if (previous != null && previous != this) {
            previous.end();
        }
        State.owner = this;
        State.active = true;
        State.host = link.host;
        State.sender = link.sender;
        State.kind = link.kind;
        startedAt = System.currentTimeMillis();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        view = new TextureView(this);
        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                synchronized (surfaceLock) {
                    surface = new Surface(st);
                    surfaceLock.notifyAll();
                }
                applyTransform();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                applyTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                end();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        caption = new TextView(this);
        caption.setTextColor(Color.WHITE);
        caption.setTextSize(18);
        caption.setShadowLayer(6, 0, 0, Color.BLACK);
        caption.setBackgroundColor(0x99000000);
        caption.setPadding(28, 12, 28, 12);
        caption.setText(getString(KIND_CAMERA.equals(link.kind) ? R.string.mirror_caption_camera
                : R.string.mirror_caption_screen, link.sender));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = 36;
        root.addView(caption, lp);
        setContentView(root);
        cover = new StreamMenu.Cover(this);
        tvOverlay = TvOverlay.attach(this);
        menu = new StreamMenu(this);
        StreamMenu.hint(this);

        final Incoming l = link;
        Thread t = new Thread(() -> run(l), "Proyecta mirror");
        t.setDaemon(true);
        t.start();
        DiagnosticsLog.event("Mirroring " + link.kind + " from " + link.sender + " (" + link.host + ")");
    }

    /** Ends this mirror from any thread: closing the connection stops the decoder thread. */
    void end() {
        closing = true;
        Incoming l = link;
        if (l != null) {
            closeQuietly(l.socket);
        }
        main.post(() -> {
            if (!isFinishing()) {
                finish();
            }
        });
    }

    /** Ends what is on screen (stop from the phone, the QR page or a computer). */
    static void stopCurrent() {
        MirrorActivity a = State.owner;
        if (a != null) {
            a.end();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (menu != null && menu.onKey(event, this::fillMenu)) {
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            end();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (menu != null && menu.onKey(event, this::fillMenu)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /** Continue, freeze, black or stop: the picture keeps arriving underneath a freeze or black. */
    private void fillMenu() {
        menu.clear();
        menu.add(R.string.stream_menu_continue, () -> { });
        final boolean frozen = StreamHooks.MODE_FREEZE.equals(cover.mode());
        final boolean black = StreamHooks.MODE_BLACK.equals(cover.mode());
        menu.add(frozen ? R.string.stream_menu_live : R.string.stream_menu_freeze, () -> {
            if (frozen) {
                cover.live();
            } else {
                cover.freeze(view.isAvailable() ? view.getBitmap() : null);
            }
        });
        menu.add(black ? R.string.stream_menu_show : R.string.stream_menu_black, () -> {
            if (black) {
                cover.live();
            } else {
                cover.black();
            }
        });
        menu.addStop(this::end);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        closing = true;
        main.removeCallbacksAndMessages(null);
        if (menu != null) {
            menu.dismiss();
        }
        if (tvOverlay != null) {
            tvOverlay.detach();
        }
        if (link != null) {
            closeQuietly(link.socket);
            State.ended((int) ((System.currentTimeMillis() - startedAt) / 60000));
        }
        if (State.owner == this) {
            State.owner = null;
            State.active = false;
            State.host = null;
            State.sender = null;
            State.kind = null;
        }
    }

    // ---- Decoding (its own thread) ----

    private void run(Incoming l) {
        int message = 0;
        try {
            // The phone sends frames all the time (a still screen repeats its last one)
            l.socket.setSoTimeout(15000);
            while (!closing) {
                MirrorStream.Frame f = MirrorStream.read(l.in);
                if (f == null || f.is(MirrorStream.FLAG_END)) {
                    message = R.string.mirror_ended;
                    break;
                }
                if (f.is(MirrorStream.FLAG_FORMAT)) {
                    format(MirrorStream.parseFormat(f.data));
                    continue;
                }
                if (decoder != null) {
                    decode(f);
                }
            }
        } catch (IOException e) {
            if (!closing) {
                LimeLog.warning("Mirror connection: " + e.getMessage());
                message = R.string.mirror_lost;
            }
        } catch (RuntimeException e) {
            // MediaCodec errors: this TV can't play what the phone sends
            LimeLog.warning("Mirror decoder: " + e);
            message = R.string.mirror_decoder_failed;
        } finally {
            releaseDecoder();
            closeQuietly(l.socket);
            final int m = message;
            main.post(() -> {
                if (m != 0 && !closing) {
                    Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                }
                if (!isFinishing()) {
                    finish();
                }
            });
        }
    }

    private void format(int[] fmt) throws IOException {
        final int w = fmt[0], h = fmt[1], r = fmt[2];
        main.post(() -> {
            videoWidth = w;
            videoHeight = h;
            rotation = r;
            applyTransform();
        });
        if (decoder != null && w == decoderWidth && h == decoderHeight) {
            return;
        }
        releaseDecoder();
        Surface s = waitForSurface();
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(w * h, 256 * 1024));
        if (Build.VERSION.SDK_INT >= 30) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
        }
        if (Build.VERSION.SDK_INT >= 23) {
            format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        }
        MediaCodec c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            c.configure(format, s, null, 0);
            c.start();
        } catch (RuntimeException e) {
            c.release();
            throw e;
        }
        decoder = c;
        decoderWidth = w;
        decoderHeight = h;
    }

    private Surface waitForSurface() throws IOException {
        synchronized (surfaceLock) {
            long until = System.currentTimeMillis() + 5000;
            while (surface == null && !closing) {
                long left = until - System.currentTimeMillis();
                if (left <= 0) {
                    throw new IOException("No surface to show the video");
                }
                try {
                    surfaceLock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted");
                }
            }
            if (surface == null) {
                throw new IOException("Closed");
            }
            return surface;
        }
    }

    private void decode(MirrorStream.Frame f) {
        int index = -1;
        // A short wait for a free input buffer; showing frames frees them
        for (int tries = 0; tries < 5 && index < 0; tries++) {
            index = decoder.dequeueInputBuffer(10_000);
            if (index < 0) {
                render();
            }
        }
        if (index < 0) {
            // The TV can't keep up: this frame is lost (the picture recovers at the next key frame)
            return;
        }
        ByteBuffer buffer = decoder.getInputBuffer(index);
        if (buffer == null || buffer.capacity() < f.data.length) {
            decoder.queueInputBuffer(index, 0, 0, f.ptsUs, 0);
            return;
        }
        buffer.clear();
        buffer.put(f.data);
        int flags = f.is(MirrorStream.FLAG_CONFIG) ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                : f.is(MirrorStream.FLAG_KEY) ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
        decoder.queueInputBuffer(index, 0, f.data.length, f.ptsUs, flags);
        render();
    }

    /** Shows every decoded picture right away: the newest matters, not smoothness. */
    private void render() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int out = decoder.dequeueOutputBuffer(info, 0);
            if (out >= 0) {
                decoder.releaseOutputBuffer(out, info.size > 0);
                if (!pictureShown && info.size > 0) {
                    pictureShown = true;
                    main.postDelayed(() -> caption.animate().alpha(0f).setDuration(400), 4000);
                }
            } else if (out != MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && out != MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                return;
            }
        }
    }

    private void releaseDecoder() {
        MediaCodec c = decoder;
        decoder = null;
        decoderWidth = 0;
        decoderHeight = 0;
        if (c != null) {
            try {
                c.stop();
            } catch (RuntimeException ignored) {}
            c.release();
        }
    }

    // ---- Picture size and turn (main thread) ----

    private void applyTransform() {
        if (view == null || videoWidth == 0 || videoHeight == 0) {
            return;
        }
        int vw = view.getWidth(), vh = view.getHeight();
        if (vw == 0 || vh == 0) {
            return;
        }
        float[] box = fitBox(vw, vh, videoWidth, videoHeight, rotation);
        Matrix m = new Matrix();
        m.setScale(box[0] / vw, box[1] / vh, vw / 2f, vh / 2f);
        m.postRotate(rotation, vw / 2f, vh / 2f);
        view.setTransform(m);
    }

    /**
     * Size of the unturned picture on a view of vw x vh so that, once turned by rotation
     * degrees, it fits whole and keeps its shape.
     */
    static float[] fitBox(int vw, int vh, int w, int h, int rotation) {
        boolean sideways = rotation == 90 || rotation == 270;
        float cw = sideways ? h : w;
        float ch = sideways ? w : h;
        float scale = Math.min(vw / cw, vh / ch);
        float dw = cw * scale, dh = ch * scale;
        return sideways ? new float[]{dh, dw} : new float[]{dw, dh};
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {}
        }
    }
}
