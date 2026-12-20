package com.limelight.proyecta;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import com.limelight.LimeLog;
import com.limelight.R;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the QR code on a TV with the camera and returns its text (EXTRA_TEXT). The caller asks
 * for the camera permission first. Uses the old camera API on purpose: it works the same on
 * every Android version the app supports and needs no extra library; ZXing decodes the frames.
 */
@SuppressWarnings("deprecation")
public class QrScanActivity extends Activity implements SurfaceHolder.Callback {
    static final String EXTRA_TEXT = "text";

    private SurfaceView preview;
    private Camera camera;
    private HandlerThread decodeThread;
    private Handler decoder;
    private volatile boolean done;
    private final QRCodeReader reader = new QRCodeReader();
    private final Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        preview = new SurfaceView(this);
        root.addView(preview, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        SenderUi ui = new SenderUi(this);
        TextView hint = ui.text(getString(R.string.qr_hint), 17, 0xFFFFFFFF);
        hint.setTypeface(Typeface.DEFAULT_BOLD);
        hint.setGravity(Gravity.CENTER);
        hint.setBackgroundColor(0xAA000000);
        hint.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16));
        root.addView(hint, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
        SenderUi.fitSystemBars(root);
        preview.getHolder().addCallback(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        decodeThread = new HandlerThread("qr-decode");
        decodeThread.start();
        decoder = new Handler(decodeThread.getLooper());
        if (preview.getHolder().getSurface().isValid()) {
            startCamera(preview.getHolder());
        }
    }

    @Override
    protected void onPause() {
        stopCamera();
        if (decodeThread != null) {
            decodeThread.quitSafely();
            decodeThread = null;
        }
        super.onPause();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        startCamera(holder);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        stopCamera();
    }

    private void startCamera(SurfaceHolder holder) {
        if (camera != null) {
            return;
        }
        int id = backCamera();
        try {
            camera = Camera.open(id);
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(id, info);
            camera.setDisplayOrientation(displayOrientation(info));
            Camera.Parameters p = camera.getParameters();
            List<String> modes = p.getSupportedFocusModes();
            if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            } else if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
            Camera.Size size = previewSize(p.getSupportedPreviewSizes());
            if (size != null) {
                p.setPreviewSize(size.width, size.height);
            }
            camera.setParameters(p);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            requestFrame();
        } catch (Exception e) {
            LimeLog.warning("Camera failed: " + e);
            stopCamera();
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    private void stopCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
            } catch (RuntimeException ignored) {}
            camera.release();
            camera = null;
        }
    }

    private void requestFrame() {
        if (camera == null || done) {
            return;
        }
        camera.setOneShotPreviewCallback((data, cam) -> {
            final Camera.Size size;
            try {
                size = cam.getParameters().getPreviewSize();
            } catch (RuntimeException e) {
                return;
            }
            final Handler h = decoder;
            if (h == null) {
                return;
            }
            h.post(() -> decode(data, size.width, size.height));
        });
    }

    private void decode(byte[] data, int width, int height) {
        String text = null;
        try {
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(data, width, height, 0, 0,
                    width, height, false);
            Result r = reader.decode(new BinaryBitmap(new HybridBinarizer(source)), hints);
            text = r.getText();
        } catch (Exception ignored) {
            // No code in this frame
        } finally {
            reader.reset();
        }
        final String found = text;
        runOnUiThread(() -> {
            if (found != null && !done) {
                done = true;
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_TEXT, found));
                finish();
            } else {
                requestFrame();
            }
        });
    }

    private static int backCamera() {
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                return i;
            }
        }
        return 0;
    }

    private int displayOrientation(Camera.CameraInfo info) {
        int degrees;
        switch (getWindowManager().getDefaultDisplay().getRotation()) {
            case Surface.ROTATION_90: degrees = 90; break;
            case Surface.ROTATION_180: degrees = 180; break;
            case Surface.ROTATION_270: degrees = 270; break;
            default: degrees = 0;
        }
        if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
            return (360 - (info.orientation + degrees) % 360) % 360;
        }
        return (info.orientation - degrees + 360) % 360;
    }

    /** About 1280x720: enough to read a QR code across a classroom, light enough to decode quickly. */
    private static Camera.Size previewSize(List<Camera.Size> sizes) {
        if (sizes == null) {
            return null;
        }
        Camera.Size best = null;
        for (Camera.Size s : sizes) {
            int pixels = s.width * s.height;
            if (pixels <= 1280 * 720 && (best == null || pixels > best.width * best.height)) {
                best = s;
            }
        }
        return best;
    }
}
