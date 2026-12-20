package com.limelight.proyecta;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.IBinder;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import com.limelight.LimeLog;
import com.limelight.PcView;
import com.limelight.R;
import com.limelight.binding.PlatformBinding;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.StreamSettings;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.UiHelper;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Home screen of the receiver: shows the room name and address, waits for a
 * sender PC to ask for a cast through {@link ControlServer}, pairs with that PC
 * the first time (showing a PIN on the TV), and then opens the stream.
 */
public class ReceiverActivity extends Activity implements ControlServer.Handler {
    public static final String ACTION_STOP_STREAM = "com.limelight.proyecta.STOP_STREAM";

    private static final String[] DESKTOP_APP_NAMES = {"Desktop", "Escritorio"};

    private enum State { IDLE, CONNECTING, PAIRING, STREAMING }

    private ReceiverPrefs receiverPrefs;
    private ControlServer controlServer;
    private ReceiverAdvertiser advertiser;

    private TextView nameView;
    private TextView addressView;
    private TextView statusView;
    private TextView pinView;
    private TextView pinLabelView;
    private TextView step3View;
    private View stepsView;
    private View pinPanel;
    private View networkDot;
    private ImageView qrView;
    private String qrContent;

    private final Object stateLock = new Object();
    private State state = State.IDLE;
    private String streamingHost;
    private String lastError;
    private volatile boolean resumed;

    private ComputerManagerService.ComputerManagerBinder managerBinder;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName className, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder =
                    (ComputerManagerService.ComputerManagerBinder) binder;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    localBinder.waitForReady();
                    managerBinder = localBinder;
                }
            }).start();
        }

        @Override
        public void onServiceDisconnected(ComponentName className) {
            managerBinder = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.setLocale(this);
        setContentView(R.layout.activity_receiver);
        UiHelper.notifyNewRootView(this);

        // A receiver sitting on a wall should not let the TV go to sleep
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        receiverPrefs = new ReceiverPrefs(this);
        receiverPrefs.applyProductivityDefaultsOnce();

        nameView = findViewById(R.id.receiver_name);
        addressView = findViewById(R.id.receiver_address);
        statusView = findViewById(R.id.receiver_status);
        pinView = findViewById(R.id.receiver_pin);
        pinLabelView = findViewById(R.id.receiver_pin_label);
        step3View = findViewById(R.id.receiver_step3);
        stepsView = findViewById(R.id.receiver_steps);
        pinPanel = findViewById(R.id.receiver_pin_panel);
        networkDot = findViewById(R.id.receiver_network_dot);
        qrView = findViewById(R.id.receiver_qr);

        Button renameButton = findViewById(R.id.receiver_rename);
        Button settingsButton = findViewById(R.id.receiver_settings);
        Button advancedButton = findViewById(R.id.receiver_advanced);

        renameButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showRenameDialog();
            }
        });
        settingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettingsDialog();
            }
        });
        advancedButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(ReceiverActivity.this, PcView.class));
            }
        });

        bindService(new Intent(this, ComputerManagerService.class), serviceConnection,
                BIND_AUTO_CREATE);

        advertiser = new ReceiverAdvertiser(this);
        controlServer = new ControlServer(ControlServer.DEFAULT_PORT, this);
        try {
            controlServer.start();
            advertiser.start(receiverPrefs.getName(), receiverPrefs.getReceiverId(), controlServer.getPort());
        } catch (java.io.IOException e) {
            LimeLog.severe("Unable to start control server: " + e.getMessage());
            controlServer = null;
        }

        updateName(receiverPrefs.getName());
        refreshAddress();
        showIdle();
        renameButton.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refreshAddress();

        // Coming back to the foreground while "streaming" means the stream ended
        synchronized (stateLock) {
            if (state == State.STREAMING) {
                state = State.IDLE;
                streamingHost = null;
                stateLock.notifyAll();
            }
            if (state == State.IDLE) {
                showIdle();
            }
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (advertiser != null) {
            advertiser.stop();
        }
        if (controlServer != null) {
            controlServer.stop();
        }
        try {
            unbindService(serviceConnection);
        } catch (IllegalArgumentException ignored) {}
        super.onDestroy();
    }

    // ---- ControlServer.Handler (called on network threads) ----

    @Override
    public JSONObject onInfo() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", receiverPrefs.getName());
            o.put("id", receiverPrefs.getReceiverId());
            o.put("protocol", ReceiverAdvertiser.PROTOCOL_VERSION);
            synchronized (stateLock) {
                o.put("state", state.name().toLowerCase(java.util.Locale.ROOT));
                if (lastError != null) {
                    o.put("lastError", lastError);
                }
            }
        } catch (JSONException ignored) {}
        return o;
    }

    @Override
    public String onWebPage() {
        String name = html(receiverPrefs.getName());
        String state;
        synchronized (stateLock) {
            state = this.state.name().toLowerCase(java.util.Locale.ROOT);
        }
        String address = html(qrContent != null ? qrContent : "");
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>" + html(getString(R.string.web_title, receiverPrefs.getName())) + "</title>" +
                "<style>body{font-family:system-ui,sans-serif;background:#101418;color:#e6e9ec;" +
                "margin:0;padding:24px;line-height:1.5}h1{color:#fff;font-size:1.6em}" +
                "ol{padding-left:1.2em}li{margin:.6em 0}.m{color:#9aa4ae}</style></head><body>" +
                "<h1>" + html(getString(R.string.web_title, receiverPrefs.getName())) + "</h1>" +
                "<p>" + html(getString(R.string.web_intro)) + "</p><ol>" +
                "<li>" + html(getString(R.string.web_step1)) +
                " <a style=\"color:#6ea8ff\" href=\"https://github.com/LizardByte/Sunshine/releases\">Sunshine</a></li>" +
                "<li>" + html(getString(R.string.web_step2)) + "</li>" +
                "<li>" + html(getString(R.string.web_step3, receiverPrefs.getName())) + "</li></ol>" +
                "<p class=\"m\">" + html(getString(R.string.web_address, address)) + "<br>" +
                html(getString(R.string.web_state, state)) + "</p></body></html>";
    }

    private static String html(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    @Override
    public ControlServer.Response onCast(InetAddress sender, JSONObject request) {
        if (!(sender instanceof Inet4Address) && sender.isLinkLocalAddress()) {
            return ControlServer.Response.of(400, "error", "Link-local IPv6 senders are not supported");
        }
        final String host = sender.getHostAddress();
        final int httpPort = request.optInt("port", NvHTTP.DEFAULT_HTTP_PORT);
        final String appName = request.optString("app", "");
        final String senderName = request.optString("sender", host);

        if (httpPort <= 0 || httpPort > 65535) {
            return ControlServer.Response.of(400, "error", "Invalid port");
        }
        if (managerBinder == null) {
            return ControlServer.Response.of(503, "error", "Receiver is still starting");
        }

        final boolean takeOver;
        synchronized (stateLock) {
            if (state == State.CONNECTING || state == State.PAIRING) {
                return ControlServer.Response.of(409, "busy", "Another sender is connecting");
            }
            takeOver = state == State.STREAMING;
            if (takeOver && !receiverPrefs.isTakeoverAllowed()
                    && !host.equals(streamingHost)) {
                return ControlServer.Response.of(409, "busy", getString(R.string.receiver_status_busy));
            }
            state = State.CONNECTING;
            lastError = null;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                if (takeOver) {
                    stopStreamAndWait();
                }
                runCast(host, httpPort, appName, senderName);
            }
        }, "ProyectaCast").start();

        return ControlServer.Response.of(202, "connecting", null);
    }

    @Override
    public ControlServer.Response onStop(InetAddress sender) {
        synchronized (stateLock) {
            if (state != State.STREAMING) {
                return ControlServer.Response.of(200, state.name().toLowerCase(java.util.Locale.ROOT), null);
            }
            // Only the PC that is being shown may stop it
            if (streamingHost != null && !streamingHost.equals(sender.getHostAddress())) {
                return ControlServer.Response.of(403, "error", "Only the current sender can stop the stream");
            }
        }
        stopStreamAndWait();
        return ControlServer.Response.of(200, "idle", null);
    }

    // ---- Cast flow (worker thread) ----

    private void runCast(String host, int httpPort, String appName, String senderName) {
        String failure;
        try {
            showStatus(getString(R.string.receiver_status_connecting, senderName), null);

            ComputerDetails pc = addOrRefresh(host, httpPort);
            if (pc == null) {
                finishWithError(getString(R.string.receiver_error_unreachable, host));
                return;
            }

            NvHTTP http = new NvHTTP(pc.activeAddress, pc.httpsPort, managerBinder.getUniqueId(),
                    pc.serverCert, PlatformBinding.getCryptoProvider(this));
            String serverInfo = http.getServerInfo(true);

            if (http.getPairState(serverInfo) != PairingManager.PairState.PAIRED) {
                synchronized (stateLock) {
                    state = State.PAIRING;
                }
                String pin = PairingManager.generatePinString();
                showStatus(getString(R.string.receiver_status_pairing, senderName), pin);

                PairingManager pm = http.getPairingManager();
                PairingManager.PairState result = pm.pair(serverInfo, pin);
                if (result != PairingManager.PairState.PAIRED) {
                    finishWithError(pairFailureMessage(result));
                    return;
                }

                pc.serverCert = pm.getPairedCert();
                managerBinder.invalidateStateForComputer(pc.uuid);

                // Poll again so the pinned certificate is saved to the database
                ComputerDetails refreshed = addOrRefresh(host, httpPort);
                if (refreshed != null) {
                    pc = refreshed;
                }
                if (pc.serverCert == null) {
                    pc.serverCert = pm.getPairedCert();
                }
                http = new NvHTTP(pc.activeAddress, pc.httpsPort, managerBinder.getUniqueId(),
                        pc.serverCert, PlatformBinding.getCryptoProvider(this));
            }

            NvApp app = pickApp(http.getAppList(), appName);
            if (app == null) {
                finishWithError(getString(R.string.receiver_error_no_desktop));
                return;
            }

            final Intent intent = ServerHelper.createStartIntent(this, app, pc, managerBinder);
            synchronized (stateLock) {
                state = State.STREAMING;
                streamingHost = host;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    pinPanel.setVisibility(View.GONE);
                    stepsView.setVisibility(View.VISIBLE);
                    startActivity(intent);
                }
            });
            return;
        } catch (Exception e) {
            LimeLog.warning("Cast failed: " + e);
            failure = e.getMessage() != null ? e.getMessage() : e.toString();
        }
        finishWithError(getString(R.string.receiver_error_generic, failure));
    }

    /** Adds the PC (or refreshes an existing entry) and returns the managed details. */
    private ComputerDetails addOrRefresh(String host, int httpPort) throws InterruptedException {
        ComputerDetails details = new ComputerDetails();
        details.manualAddress = new ComputerDetails.AddressTuple(host, httpPort);
        if (!managerBinder.addComputerBlocking(details)) {
            return null;
        }
        ComputerDetails managed = managerBinder.getComputer(details.uuid);
        if (managed == null) {
            return details;
        }
        if (managed.activeAddress == null) {
            managed.activeAddress = details.activeAddress;
        }
        if (managed.httpsPort == 0) {
            managed.httpsPort = details.httpsPort;
        }
        return managed;
    }

    private static NvApp pickApp(List<NvApp> apps, String requested) {
        if (apps == null || apps.isEmpty()) {
            return null;
        }
        if (requested != null && !requested.isEmpty()) {
            for (NvApp app : apps) {
                if (app.getAppName().equalsIgnoreCase(requested)) {
                    return app;
                }
            }
        }
        for (String name : DESKTOP_APP_NAMES) {
            for (NvApp app : apps) {
                if (app.getAppName().equalsIgnoreCase(name)) {
                    return app;
                }
            }
        }
        // Sunshine always ships "Desktop" first, so this is a sane fallback
        return apps.get(0);
    }

    private String pairFailureMessage(PairingManager.PairState result) {
        if (result == PairingManager.PairState.PIN_WRONG) {
            return getString(R.string.receiver_error_wrong_pin);
        } else if (result == PairingManager.PairState.ALREADY_IN_PROGRESS) {
            return getString(R.string.pair_already_in_progress);
        }
        return getString(R.string.receiver_error_pair_failed);
    }

    private void stopStreamAndWait() {
        Intent stop = new Intent(ACTION_STOP_STREAM);
        stop.setPackage(getPackageName());
        sendBroadcast(stop);

        // Wait for onResume() to tell us the stream activity is gone
        synchronized (stateLock) {
            long deadline = System.currentTimeMillis() + 5000;
            while (!resumed && System.currentTimeMillis() < deadline) {
                try {
                    stateLock.wait(250);
                } catch (InterruptedException e) {
                    break;
                }
            }
            if (state == State.STREAMING) {
                state = State.IDLE;
                streamingHost = null;
            }
        }
    }

    // ---- UI helpers ----

    private void finishWithError(final String message) {
        synchronized (stateLock) {
            lastError = message;
            state = State.IDLE;
            streamingHost = null;
        }
        showStatus(message, null, true);
    }

    private void showIdle() {
        showStatus(getString(R.string.receiver_status_idle), null, false);
    }

    private void showStatus(final String status, final String pin) {
        showStatus(status, pin, false);
    }

    /** With a PIN the instructions are replaced by the PIN panel; otherwise the steps are shown. */
    private void showStatus(final String status, final String pin, final boolean isError) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (pin != null) {
                    pinLabelView.setText(status);
                    pinView.setText(pin);
                    pinPanel.setVisibility(View.VISIBLE);
                    stepsView.setVisibility(View.GONE);
                    statusView.setVisibility(View.GONE);
                } else {
                    pinPanel.setVisibility(View.GONE);
                    stepsView.setVisibility(View.VISIBLE);
                    statusView.setVisibility(View.VISIBLE);
                    statusView.setText(status);
                    statusView.setTextColor(isError ? 0xFFFF8A80 : 0xFF9AA4AE);
                }
            }
        });
    }

    private void updateName(String name) {
        nameView.setText(name);
        step3View.setText(getString(R.string.receiver_step3, name));
    }

    private void refreshAddress() {
        String ip = localIpv4Address();
        if (ip == null) {
            addressView.setText(R.string.receiver_no_network);
            networkDot.setVisibility(View.INVISIBLE);
            qrContent = null;
            qrView.setImageDrawable(null);
        } else {
            int port = controlServer != null ? controlServer.getPort() : ControlServer.DEFAULT_PORT;
            addressView.setText(getString(R.string.receiver_address, ip + ":" + port));
            networkDot.setVisibility(View.VISIBLE);
            String content = "http://" + ip + ":" + port + "/";
            if (!content.equals(qrContent)) {
                qrContent = content;
                qrView.setImageBitmap(createQr(content, 360));
            }
        }
    }

    private static Bitmap createQr(String content, int size) {
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN, 0);
            BitMatrix m = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints);
            int w = m.getWidth();
            int h = m.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    pixels[y * w + x] = m.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.RGB_565);
        } catch (WriterException | IllegalArgumentException e) {
            LimeLog.warning("QR generation failed: " + e.getMessage());
            return null;
        }
    }

    private static String localIpv4Address() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) {
                    continue;
                }
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void showRenameDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setText(receiverPrefs.getName());
        input.setSelectAllOnFocus(true);

        new AlertDialog.Builder(this)
                .setTitle(R.string.receiver_rename_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        receiverPrefs.setName(name);
                        updateName(name);
                        if (controlServer != null) {
                            advertiser.start(name, receiverPrefs.getReceiverId(), controlServer.getPort());
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSettingsDialog() {
        ReceiverPrefs.Quality q = receiverPrefs.getQuality();
        String qualityLabel = getString(q == ReceiverPrefs.Quality.SMOOTH ? R.string.quality_smooth
                : q == ReceiverPrefs.Quality.SLOW_NETWORK ? R.string.quality_slow_network
                : R.string.quality_sharp);
        String[] items = {
                getString(R.string.settings_quality, qualityLabel),
                getString(R.string.settings_audio, getString(receiverPrefs.isAudioOnTv() ? R.string.audio_tv : R.string.audio_pc)),
                getString(R.string.settings_takeover, getString(receiverPrefs.isTakeoverAllowed() ? R.string.takeover_yes : R.string.takeover_no)),
                getString(R.string.settings_image_advanced),
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_title)
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            showQualityDialog();
                            break;
                        case 1:
                            receiverPrefs.setAudioOnTv(!receiverPrefs.isAudioOnTv());
                            showSettingsDialog();
                            break;
                        case 2:
                            receiverPrefs.setTakeoverAllowed(!receiverPrefs.isTakeoverAllowed());
                            showSettingsDialog();
                            break;
                        case 3:
                            startActivity(new Intent(ReceiverActivity.this, StreamSettings.class));
                            break;
                    }
                })
                .show();
    }

    private void showQualityDialog() {
        final ReceiverPrefs.Quality[] values = ReceiverPrefs.Quality.values();
        String[] labels = {
                getString(R.string.quality_sharp),
                getString(R.string.quality_smooth),
                getString(R.string.quality_slow_network),
        };
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.settings_quality, "").replace(":", "").trim())
                .setSingleChoiceItems(labels, receiverPrefs.getQuality().ordinal(), (dialog, which) -> {
                    receiverPrefs.setQuality(values[which]);
                    dialog.dismiss();
                    showSettingsDialog();
                })
                .show();
    }
}
