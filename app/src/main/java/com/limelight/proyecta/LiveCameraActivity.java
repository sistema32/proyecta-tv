package com.limelight.proyecta;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaCodec;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.LimeLog;
import com.limelight.R;

import java.io.IOException;
import java.util.Arrays;

/**
 * Live document camera: the back camera in video on the TV, to show a notebook, a worksheet
 * or an experiment while it happens. Light, focus and turning the picture on the TV are on
 * the phone; Back or "Terminar" ends it.
 */
public class LiveCameraActivity extends Activity {
    static final String EXTRA_ADDRESS = "address";
    static final String EXTRA_PORT = "port";
    static final String EXTRA_SESSION = "session";
    static final String EXTRA_TV_NAME = "tvName";
    /** Set when this screen closes because of the TV or the network (string resource). */
    static volatile int endedReason;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler work;
    private SenderUi ui;
    private TextureView preview;
    private TextView status;
    private TextView torchButton;

    private MirrorSender sender;
    private CameraDevice camera;
    private CameraCaptureSession capture;
    private Surface encoderSurface;
    private Surface previewSurface;
    private Size size;
    private int sensorRotation;
    private int rotation;
    private boolean torch;
    private boolean hasFlash;
    private boolean closing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        endedReason = 0;
        ui = new SenderUi(this);
        if (checkPermission(Manifest.permission.CAMERA, android.os.Process.myPid(), android.os.Process.myUid())
                != PackageManager.PERMISSION_GRANTED) {
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(SenderUi.BACKGROUND);
        int pad = ui.dp(16);
        root.setPadding(pad, pad, pad, pad);
        TextView title = ui.title(getString(R.string.live_camera_title));
        title.setTextSize(22);
        root.addView(title, SenderUi.matchWidth(ui.dp(4)));
        status = ui.text(getString(R.string.live_camera_connecting,
                getIntent().getStringExtra(EXTRA_TV_NAME)), 15, SenderUi.SECONDARY);
        root.addView(status, SenderUi.matchWidth(ui.dp(12)));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        preview = new TextureView(this);
        preview.setOnClickListener(v -> focus());
        frame.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView hint = ui.text(getString(R.string.live_camera_hint), 13, SenderUi.SECONDARY);
        root.addView(hint, SenderUi.matchWidth(ui.dp(12)));

        torchButton = ui.button(getString(R.string.live_camera_light), SenderUi.VALUE, false, v -> toggleTorch());
        TextView turn = ui.button(getString(R.string.live_camera_turn), SenderUi.VALUE, false, v -> turn());
        root.addView(ui.pair(torchButton, turn), SenderUi.matchWidth(ui.dp(10)));
        TextView end = ui.button(getString(R.string.live_camera_end), SenderUi.RED, true, v -> finish());
        root.addView(end, SenderUi.matchWidth(0));
        setContentView(root);

        thread = new HandlerThread("Proyecta camera");
        thread.start();
        work = new Handler(thread.getLooper());

        if (!chooseCamera()) {
            Toast.makeText(this, R.string.live_camera_none, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        // The preview keeps the camera's shape, upright on the phone
        frame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitPreview(r - l, b - t));
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                st.setDefaultBufferSize(size.getWidth(), size.getHeight());
                previewSurface = new Surface(st);
                startStream();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
    }

    private void fitPreview(int fw, int fh) {
        if (size == null || fw == 0 || fh == 0) {
            return;
        }
        // The phone is upright: the camera's landscape picture shows turned, so its sides swap
        boolean sideways = sensorRotation == 90 || sensorRotation == 270;
        float cw = sideways ? size.getHeight() : size.getWidth();
        float ch = sideways ? size.getWidth() : size.getHeight();
        float scale = Math.min(fw / cw, fh / ch);
        ViewGroup.LayoutParams lp = preview.getLayoutParams();
        int w = (int) (cw * scale), h = (int) (ch * scale);
        if (lp.width != w || lp.height != h) {
            lp.width = w;
            lp.height = h;
            preview.post(() -> preview.setLayoutParams(lp));
        }
    }

    /** The back camera and a video size the encoder takes (720p if offered). */
    private boolean chooseCamera() {
        CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try {
            String chosen = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (chosen == null || (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK)) {
                    chosen = id;
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        break;
                    }
                }
            }
            if (chosen == null) {
                return false;
            }
            CameraCharacteristics c = cm.getCameraCharacteristics(chosen);
            StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                return false;
            }
            size = pickSize(map.getOutputSizes(MediaCodec.class));
            if (size == null) {
                return false;
            }
            Integer orientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorRotation = orientation != null ? orientation : 90;
            rotation = sensorRotation;
            Boolean flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            hasFlash = flash != null && flash;
            torchButton.setEnabled(hasFlash);
            torchButton.setAlpha(hasFlash ? 1f : 0.4f);
            cameraId = chosen;
            return true;
        } catch (CameraAccessException | RuntimeException e) {
            LimeLog.warning("Camera: " + e);
            return false;
        }
    }

    private String cameraId;

    /** 1280x720 if there, else the largest 16:9 (or any) size with the long side up to 1280. */
    static Size pickSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        Size best = null;
        for (Size s : sizes) {
            if (s.getWidth() == 1280 && s.getHeight() == 720) {
                return s;
            }
        }
        for (boolean wide : new boolean[]{true, false}) {
            for (Size s : sizes) {
                int longSide = Math.max(s.getWidth(), s.getHeight());
                boolean isWide = Math.abs(s.getWidth() * 9 - s.getHeight() * 16) < s.getHeight();
                if (longSide > MirrorSender.MAX_LONG_SIDE || (wide && !isWide)
                        || s.getWidth() % 16 != 0 || s.getHeight() % 16 != 0) {
                    continue;
                }
                if (best == null || s.getWidth() * s.getHeight() > best.getWidth() * best.getHeight()) {
                    best = s;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    private void startStream() {
        final String address = getIntent().getStringExtra(EXTRA_ADDRESS);
        final int port = getIntent().getIntExtra(EXTRA_PORT, MirrorStream.PORT);
        final String session = getIntent().getStringExtra(EXTRA_SESSION);
        final MirrorSender s = new MirrorSender(address, port, session, byTv -> main.post(() ->
                end(byTv ? R.string.mirror_tv_ended : R.string.mirror_failed)));
        sender = s;
        work.post(() -> {
            try {
                s.connect();
                encoderSurface = s.start(size.getWidth(), size.getHeight(), rotation);
                openCamera();
            } catch (IOException e) {
                LimeLog.warning("Live camera: " + e.getMessage());
                main.post(() -> end(R.string.mirror_failed));
            }
        });
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void openCamera() {
        CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try {
            cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice device) {
                    if (closing) {
                        device.close();
                        return;
                    }
                    camera = device;
                    createSession();
                }

                @Override
                public void onDisconnected(CameraDevice device) {
                    device.close();
                    main.post(() -> end(R.string.live_camera_lost));
                }

                @Override
                public void onError(CameraDevice device, int error) {
                    device.close();
                    main.post(() -> end(R.string.live_camera_lost));
                }
            }, work);
        } catch (CameraAccessException | RuntimeException e) {
            LimeLog.warning("Open camera: " + e);
            main.post(() -> end(R.string.live_camera_lost));
        }
    }

    @SuppressWarnings("deprecation")
    private void createSession() {
        try {
            camera.createCaptureSession(Arrays.asList(previewSurface, encoderSurface),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            capture = session;
                            repeat(false);
                            main.post(() -> status.setText(getString(R.string.live_camera_live,
                                    getIntent().getStringExtra(EXTRA_TV_NAME))));
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            main.post(() -> end(R.string.live_camera_lost));
                        }
                    }, work);
        } catch (CameraAccessException | RuntimeException e) {
            LimeLog.warning("Camera session: " + e);
            main.post(() -> end(R.string.live_camera_lost));
        }
    }

    /** The video request: continuous focus, the light as chosen; trigger = focus once now. */
    private void repeat(boolean trigger) {
        if (camera == null || capture == null) {
            return;
        }
        try {
            CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            b.addTarget(previewSurface);
            b.addTarget(encoderSurface);
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            b.set(CaptureRequest.FLASH_MODE, torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            capture.setRepeatingRequest(b.build(), null, work);
            if (trigger) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
                capture.capture(b.build(), null, work);
            }
        } catch (CameraAccessException | RuntimeException e) {
            LimeLog.warning("Camera request: " + e);
        }
    }

    private void focus() {
        work.post(() -> repeat(true));
        Toast.makeText(this, R.string.live_camera_focus, Toast.LENGTH_SHORT).show();
    }

    private void toggleTorch() {
        if (!hasFlash) {
            return;
        }
        torch = !torch;
        torchButton.setText(torch ? R.string.live_camera_light_off : R.string.live_camera_light);
        work.post(() -> repeat(false));
    }

    /** Turns the picture on the TV a quarter: the phone is often flat or sideways over the desk. */
    private void turn() {
        rotation = (rotation + 90) % 360;
        final MirrorSender s = sender;
        if (s != null) {
            s.turn(size.getWidth(), size.getHeight(), rotation);
        }
    }

    private void end(int reason) {
        if (closing) {
            return;
        }
        endedReason = reason;
        if (reason != 0) {
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // The camera is only on while this screen is: leaving it ends the live video
        release();
        if (!isFinishing()) {
            finish();
        }
    }

    private void release() {
        if (closing) {
            return;
        }
        closing = true;
        final CameraCaptureSession c = capture;
        final CameraDevice d = camera;
        final MirrorSender s = sender;
        capture = null;
        camera = null;
        sender = null;
        if (work == null) {
            return;
        }
        work.post(() -> {
            if (c != null) {
                c.close();
            }
            if (d != null) {
                d.close();
            }
            if (s != null) {
                s.stop();
            }
        });
        thread.quitSafely();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        release();
    }
}
