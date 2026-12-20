package com.limelight.proyecta;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import com.limelight.LimeLog;
import com.limelight.PcView;
import com.limelight.R;
import com.limelight.BuildConfig;
import com.limelight.binding.PlatformBinding;
import com.limelight.computers.ComputerDatabaseManager;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.StreamSettings;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.UiHelper;


import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;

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
    private TextView statusTitleView;
    private TextView ipPortView;
    private View networkIcon;
    private TextView heroSubView;

    /** IPv4 address of this TV, or null while it has no network. */
    private String currentIp;
    private boolean addressShown;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback networkCallback;
    private BroadcastReceiver legacyNetworkReceiver;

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
        statusTitleView = findViewById(R.id.receiver_status_title);
        ipPortView = findViewById(R.id.receiver_ip_port);
        networkIcon = findViewById(R.id.receiver_network_icon);
        heroSubView = findViewById(R.id.receiver_hero_sub);
        ((TextView) findViewById(R.id.receiver_version)).setText("v" + BuildConfig.VERSION_NAME);

        View castTile = findViewById(R.id.tile_cast);
        // Without a network, the main tile takes the user straight to the network settings
        setupTile(castTile, v -> {
            if (currentIp == null) {
                openNetworkSettings();
            } else {
                showCastHelpDialog();
            }
        });
        setupTile(findViewById(R.id.tile_devices), v -> showDevicesDialog());
        setupTile(findViewById(R.id.tile_quality), v -> showQualityDialog());
        setupTile(findViewById(R.id.tile_rename), v -> showRenameDialog());
        setupTile(findViewById(R.id.tile_settings), v -> showSettingsDialog());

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
        castTile.requestFocus();
        registerNetworkListener();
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
        unregisterNetworkListener();
        mainHandler.removeCallbacksAndMessages(null);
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
            showConnecting(getString(R.string.receiver_status_connecting, senderName));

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
                showPairing(getString(R.string.receiver_status_pairing, senderName), pin);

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
                    pinView.setVisibility(View.GONE);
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
        showStatus(getString(R.string.status_error), message, null, true);
    }

    private void showIdle() {
        if (currentIp == null) {
            showStatus(getString(R.string.status_offline), getString(R.string.receiver_status_offline), null, true);
        } else {
            showStatus(getString(R.string.status_ready), getString(R.string.receiver_status_idle), null, false);
        }
    }

    private void showConnecting(String detail) {
        showStatus(getString(R.string.status_connecting), detail, null, false);
    }

    private void showPairing(String detail, String pin) {
        showStatus(getString(R.string.status_pairing), detail, pin, false);
    }

    /** Updates the status panel on the banner: a title, a detail line and, while pairing, the PIN. */
    private void showStatus(final String title, final String detail, final String pin, final boolean isError) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                statusTitleView.setText(title);
                statusTitleView.setTextColor(isError ? 0xFFFFB4A9 : 0xFFFFFFFF);
                statusView.setText(detail);
                if (pin != null) {
                    pinView.setText(pin);
                    pinView.setVisibility(View.VISIBLE);
                } else {
                    pinView.setVisibility(View.GONE);
                }
            }
        });
    }

    private void updateName(String name) {
        nameView.setText(name);
        heroSubView.setText(getString(R.string.receiver_hero_sub, name));
    }

    /** Tiles grow slightly when focused so it is obvious where the remote is. */
    private static void setupTile(View tile, View.OnClickListener listener) {
        tile.setOnClickListener(listener);
        tile.setOnFocusChangeListener((v, hasFocus) -> {
            float scale = hasFocus ? 1.05f : 1f;
            v.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
        });
    }

    /**
     * Reads the current IPv4 address and updates the screen. Called at start,
     * on resume and whenever Android reports a network change, so connecting
     * Wi-Fi with the app open is picked up without restarting it.
     */
    private void refreshAddress() {
        String ip = localIpv4Address();
        boolean changed = !addressShown || (ip == null ? currentIp != null : !ip.equals(currentIp));
        currentIp = ip;
        addressShown = true;

        int port = controlServer != null ? controlServer.getPort() : ControlServer.DEFAULT_PORT;
        if (ip == null) {
            addressView.setText(R.string.receiver_no_network);
            networkIcon.setAlpha(0.35f);
            ipPortView.setText(R.string.receiver_no_network_hint);
        } else {
            addressView.setText(getString(isEthernet() ? R.string.net_ethernet : R.string.net_wifi));
            networkIcon.setAlpha(1f);
            ipPortView.setText(getString(R.string.receiver_ip_port, ip, port));
        }

        if (changed) {
            // Announce again on the new network so computers can find this TV
            if (ip != null && controlServer != null) {
                advertiser.start(receiverPrefs.getName(), receiverPrefs.getReceiverId(), port);
            }
            synchronized (stateLock) {
                if (state == State.IDLE) {
                    showIdle();
                }
            }
        }
    }

    private void scheduleRefreshAddress() {
        // Give the new network a moment to get its IP address
        mainHandler.removeCallbacks(refreshRunnable);
        mainHandler.postDelayed(refreshRunnable, 800);
    }

    private final Runnable refreshRunnable = this::refreshAddress;

    private void registerNetworkListener() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    scheduleRefreshAddress();
                }

                @Override
                public void onLost(Network network) {
                    scheduleRefreshAddress();
                }

                @Override
                public void onLinkPropertiesChanged(Network network, android.net.LinkProperties lp) {
                    scheduleRefreshAddress();
                }
            };
            try {
                cm.registerDefaultNetworkCallback(networkCallback);
            } catch (RuntimeException e) {
                networkCallback = null;
            }
        } else {
            legacyNetworkReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    scheduleRefreshAddress();
                }
            };
            registerReceiver(legacyNetworkReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        }
    }

    private void unregisterNetworkListener() {
        try {
            if (networkCallback != null) {
                ((ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE))
                        .unregisterNetworkCallback(networkCallback);
            }
            if (legacyNetworkReceiver != null) {
                unregisterReceiver(legacyNetworkReceiver);
            }
        } catch (RuntimeException ignored) {}
        networkCallback = null;
        legacyNetworkReceiver = null;
    }

    private void openNetworkSettings() {
        for (String action : new String[]{Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_SETTINGS}) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (android.content.ActivityNotFoundException ignored) {}
        }
    }

    private boolean isEthernet() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network active = cm.getActiveNetwork();
            NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (RuntimeException e) {
            return false;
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
                getString(R.string.receiver_advanced),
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
                        case 4:
                            startActivity(new Intent(ReceiverActivity.this, PcView.class));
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
                .setTitle(R.string.tile_quality)
                .setSingleChoiceItems(labels, receiverPrefs.getQuality().ordinal(), (dialog, which) -> {
                    receiverPrefs.setQuality(values[which]);
                    dialog.dismiss();
                })
                .show();
    }

    private void showCastHelpDialog() {
        String name = receiverPrefs.getName();
        String message = "1.  " + getString(R.string.receiver_step1) + "\n\n" +
                "2.  " + getString(R.string.receiver_step2) + "\n\n" +
                "3.  " + getString(R.string.receiver_step3, name);
        new AlertDialog.Builder(this)
                .setTitle(R.string.cast_help_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /** Lists the computers paired with this TV and lets the user forget one. */
    private void showDevicesDialog() {
        final List<ComputerDetails> computers;
        ComputerDatabaseManager db = new ComputerDatabaseManager(this);
        try {
            computers = db.getAllComputers();
        } finally {
            db.close();
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.devices_title)
                .setPositiveButton(android.R.string.ok, null);
        if (computers.isEmpty()) {
            builder.setMessage(R.string.devices_empty);
        } else {
            String[] names = new String[computers.size()];
            for (int i = 0; i < names.length; i++) {
                ComputerDetails c = computers.get(i);
                String address = c.manualAddress != null ? c.manualAddress.address
                        : c.localAddress != null ? c.localAddress.address : "";
                names[i] = address.isEmpty() ? c.name : c.name + "  (" + address + ")";
            }
            builder.setItems(names, (dialog, which) -> confirmForget(computers.get(which)));
        }
        builder.show();
    }

    private void confirmForget(final ComputerDetails computer) {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.devices_forget, computer.name))
                .setPositiveButton(R.string.devices_forget_button, (dialog, which) -> {
                    if (managerBinder != null) {
                        managerBinder.removeComputer(computer);
                    } else {
                        ComputerDatabaseManager db = new ComputerDatabaseManager(this);
                        try {
                            db.deleteComputer(computer);
                        } finally {
                            db.close();
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
