package com.limelight.proyecta;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Color;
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
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import com.limelight.LimeLog;
import com.limelight.R;
import com.limelight.BuildConfig;
import com.limelight.binding.PlatformBinding;
import com.limelight.computers.ComputerDatabaseManager;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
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
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.Collections;
import java.util.List;

/**
 * Home screen of the receiver: shows the room name and address, waits for a
 * sender PC to ask for a cast through {@link ControlServer}, pairs with that PC
 * the first time (showing a PIN on the TV), and then opens the stream.
 */
public class ReceiverActivity extends Activity implements ControlServer.Handler {
    public static final String ACTION_STOP_STREAM = StreamHooks.ACTION_STOP;

    private static final long SCREENSAVER_DELAY_MS = 10 * 60 * 1000;
    private static final long SCREENSAVER_MOVE_MS = 30 * 1000;
    private static final long ADMIN_UNLOCK_MS = 5 * 60 * 1000;
    private static final long REJECTION_MEMORY_MS = 60 * 1000;
    private static final int REQUEST_LOCATION = 1;

    private static final String[] DESKTOP_APP_NAMES = {"Desktop", "Escritorio"};

    private enum State { IDLE, CONNECTING, PAIRING, STREAMING }

    private ReceiverPrefs receiverPrefs;
    private ControlServer controlServer;
    private MirrorServer mirrorServer;
    /** The live video a phone was allowed to send, until its connection arrives. */
    private PendingMirror pendingMirror;

    private static final class PendingMirror {
        final String session = MirrorStream.newSession();
        final String host;
        final String sender;
        final String kind;
        final long expires;

        PendingMirror(String host, String sender, String kind, long now) {
            this.host = host;
            this.sender = sender;
            this.kind = kind;
            this.expires = now + 120_000;
        }
    }
    private ReceiverAdvertiser advertiser;

    private TextView nameView;
    private TextView addressView;
    private TextView statusView;
    private TextView pinView;
    private TextView statusTitleView;
    private TextView ipPortView;
    private View networkIcon;
    private TextView heroSubView;
    private TextView roomCodeView;
    private String roomCode;
    private SettingsPanel settingsPanel;
    /** Orientation the home screen was laid out for. */
    private int orientation;
    private FrameLayout screensaver;
    private LinearLayout screensaverCard;
    private TextView screensaverName;
    private TextView screensaverDetail;
    private final Random random = new Random();
    private long adminUnlockedUntil;
    private View qrFrame;
    private ImageView qrView;
    private String qrContent;

    /**
     * Secret part of the QR code. The phone page only gets the PIN with this key,
     * so seeing the PIN needs someone who can see the TV. It changes after every
     * pairing, so an old scan cannot be used to read later PINs.
     */
    private volatile String webKey = newWebKey();
    private String webTemplate;

    /** IPv4 address of this TV, or null while it has no network. */
    private String currentIp;
    private boolean addressShown;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback networkCallback;
    private BroadcastReceiver legacyNetworkReceiver;

    private final Object stateLock = new Object();
    private State state = State.IDLE;
    private String streamingHost;
    private TvOverlay tvOverlay;
    private String lastError;
    private String currentSender;
    private String currentPin;

    // A second computer waiting for the person at the TV to accept it
    private String pendingHost;
    private long pendingRequestId;
    private Boolean approvalResult;
    private String rejectedHost;
    private long rejectedAt;
    // Who asks (for the teacher's computer), and whether the teacher decides instead of the TV
    private String pendingSender;
    private boolean pendingForTeacher;
    private final TeacherMode teacher = new TeacherMode();
    private UsageLog usage;
    private long streamStartedAt;

    // Remote configuration without an administrator PIN is approved on screen
    private int adminFailures;
    private long adminLockedUntil;

    private final BroadcastReceiver takeoverResultReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            synchronized (stateLock) {
                if (intent.getLongExtra(StreamHooks.EXTRA_REQUEST_ID, -1) == pendingRequestId) {
                    approvalResult = intent.getBooleanExtra(StreamHooks.EXTRA_ACCEPTED, false);
                    stateLock.notifyAll();
                }
            }
        }
    };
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
        // The menu on top of a stream asks whether the teacher decides
        StreamMenu.teacher = teacher;
        UiHelper.notifyNewRootView(this);

        // A receiver sitting on a wall should not let the TV go to sleep
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Files left from a slideshow that did not end normally (the app was closed)
        if (!SlideshowActivity.State.active) {
            ShowSession.deleteTree(new File(getCacheDir(), "show"));
        }

        receiverPrefs = new ReceiverPrefs(this);
        receiverPrefs.applyProductivityDefaultsOnce();

        bindHomeViews();
        tvOverlay = TvOverlay.attach(this);
        showCache = new ShowCache(new File(getCacheDir(), "showcache"));
        usage = new UsageLog(receiverPrefs.getUsageLog());
        new Thread(() -> showCache.prune(System.currentTimeMillis()), "ProyectaCachePrune").start();
        orientation = getResources().getConfiguration().orientation;
        // Phones and tablets draw under the status and navigation bars (Android 15+); TVs have none
        SenderUi.fitSystemBars(findViewById(android.R.id.content));
        // The settings page goes under the screen saver, which must cover everything
        settingsPanel = new SettingsPanel(this);
        addContentView(settingsPanel, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildScreensaver();
        View castTile = findViewById(R.id.tile_cast);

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
        mirrorServer = new MirrorServer(MirrorStream.PORT, this::acceptMirror);
        try {
            mirrorServer.start();
        } catch (java.io.IOException e) {
            LimeLog.severe("Unable to start mirror server: " + e.getMessage());
            mirrorServer = null;
        }

        updateName(receiverPrefs.getName());
        refreshAddress();
        showIdle();
        castTile.requestFocus();
        registerNetworkListener();
        StreamHooks.register(this, takeoverResultReceiver, new IntentFilter(StreamHooks.ACTION_TAKEOVER_RESULT));
        maybeAskLocationPermission();
    }

    /** Finds the home screen views and wires the tiles. Called again after a rotation. */
    private void bindHomeViews() {
        nameView = findViewById(R.id.receiver_name);
        addressView = findViewById(R.id.receiver_address);
        statusView = findViewById(R.id.receiver_status);
        pinView = findViewById(R.id.receiver_pin);
        statusTitleView = findViewById(R.id.receiver_status_title);
        ipPortView = findViewById(R.id.receiver_ip_port);
        networkIcon = findViewById(R.id.receiver_network_icon);
        heroSubView = findViewById(R.id.receiver_hero_sub);
        qrFrame = findViewById(R.id.receiver_qr_frame);
        qrView = findViewById(R.id.receiver_qr);
        roomCodeView = findViewById(R.id.receiver_room_code);
        ((TextView) findViewById(R.id.receiver_version)).setText("v" + BuildConfig.VERSION_NAME);

        // Without a network, the main tile takes the user straight to the network settings
        setupTile(findViewById(R.id.tile_cast), v -> {
            if (currentIp == null) {
                openNetworkSettings();
            } else {
                showCastHelpDialog();
            }
        });
        // With an administrator PIN, everything but casting asks for it first
        setupTile(findViewById(R.id.tile_devices), v -> requireAdmin(this::showDevicesDialog));
        setupTile(findViewById(R.id.tile_quality), v -> requireAdmin(this::showQualityDialog));
        setupTile(findViewById(R.id.tile_rename), v -> requireAdmin(this::showRenameDialog));
        setupTile(findViewById(R.id.tile_settings), v -> requireAdmin(this::showSettingsDialog));
    }

    /**
     * The activity handles rotation itself (the control server must keep running), so the
     * portrait or landscape home screen is swapped in here. What the old screen showed (status,
     * PIN, QR, network) is copied over view by view; the settings page and the screen saver,
     * which sit above it, stay as they are.
     */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation == orientation) {
            return;
        }
        orientation = newConfig.orientation;
        ViewGroup content = findViewById(android.R.id.content);
        View old = content.getChildAt(0);
        View focused = getCurrentFocus();
        int focusedId = focused != null && old instanceof ViewGroup && isDescendant((ViewGroup) old, focused)
                ? focused.getId() : View.NO_ID;
        View fresh = getLayoutInflater().inflate(R.layout.activity_receiver, content, false);
        if (old instanceof ViewGroup && fresh instanceof ViewGroup) {
            HomeState.copy((ViewGroup) old, (ViewGroup) fresh);
        }
        content.removeViewAt(0);
        content.addView(fresh, 0);
        bindHomeViews();
        if (focusedId != View.NO_ID) {
            View target = fresh.findViewById(focusedId);
            if (target != null) {
                target.requestFocus();
            }
        }
    }

    private static boolean isDescendant(ViewGroup root, View view) {
        for (android.view.ViewParent p = view.getParent(); p != null; p = p.getParent()) {
            if (p == root) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refreshAddress();
        resetScreensaverTimer();
        // Back from Android's permission screen, for example
        refreshSettings();
        int mirrored = MirrorActivity.State.takeEndedMinutes();
        if (mirrored > 0) {
            usage.minutes(UsageLog.date(System.currentTimeMillis()), mirrored);
            receiverPrefs.setUsageLog(usage.toJson());
        }

        // Coming back to the foreground while "streaming" means the stream ended
        synchronized (stateLock) {
            if (state == State.STREAMING) {
                state = State.IDLE;
                streamingHost = null;
                SlideKeys.reset();
                streamEnded();
                StreamHooks.screenMode = StreamHooks.MODE_LIVE;
                StreamHooks.resetApps();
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
        mainHandler.removeCallbacks(screensaverStart);
        hideScreensaver();
        super.onPause();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Any button wakes the screen saver without doing anything else
        if (screensaver != null && screensaver.getVisibility() == View.VISIBLE) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                hideScreensaver();
                resetScreensaverTimer();
            }
            return true;
        }
        resetScreensaverTimer();
        // Back closes the settings page and returns to the home screen
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && settingsPanel != null && settingsPanel.isOpen()) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                settingsPanel.close();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        if (tvOverlay != null) {
            tvOverlay.detach();
        }
        if (updateReceiver != null) {
            try {
                unregisterReceiver(updateReceiver);
            } catch (IllegalArgumentException ignored) {}
        }
        unregisterNetworkListener();
        try {
            unregisterReceiver(takeoverResultReceiver);
        } catch (IllegalArgumentException ignored) {}
        mainHandler.removeCallbacksAndMessages(null);
        if (advertiser != null) {
            advertiser.stop();
        }
        if (controlServer != null) {
            controlServer.stop();
        }
        if (mirrorServer != null) {
            mirrorServer.stop();
        }
        try {
            unbindService(serviceConnection);
        } catch (IllegalArgumentException ignored) {}
        super.onDestroy();
    }

    // ---- ControlServer.Handler (called on network threads) ----

    // ---- Showing files (pictures, PDF, videos) ----

    private ShowSession showSession;
    private ShowCache showCache;

    @Override
    public ControlServer.Response onShow(InetAddress sender, JSONObject request) {
        final String host = sender.getHostAddress();
        final ShowRequest show;
        try {
            show = ShowRequest.parse(request, host);
        } catch (IllegalArgumentException e) {
            return ControlServer.Response.of(400, "error", e.getMessage());
        }
        ControlServer.Response closed = outsideSchedule();
        if (closed != null) {
            return closed;
        }
        synchronized (stateLock) {
            if (state != State.IDLE) {
                return ControlServer.Response.of(409, "busy", getString(R.string.show_busy_streaming));
            }
            if (SlideshowActivity.State.active && !host.equals(SlideshowActivity.State.host)) {
                return ControlServer.Response.of(409, "busy", getString(R.string.show_busy_other));
            }
            if (show.append && !SlideshowActivity.State.active) {
                return ControlServer.Response.of(409, "idle", getString(R.string.show_not_showing));
            }
        }

        String newToken = null;
        final boolean phone = "phone".equals(request.optString("device", ""));
        // Adding files to what this sender is already showing is not something new
        final boolean known = show.append ? receiverPrefs.showTokenSender(show.token) != null
                : receiverPrefs.startTokenSender(show.token) != null;
        if (!known) {
            // First time for this computer: someone in the room accepts with the remote
            synchronized (stateLock) {
                if (!resumed) {
                    return ControlServer.Response.of(409, "busy", getString(R.string.show_needs_home));
                }
            }
            if (!askOnScreen(getString(R.string.show_ask_title),
                    getString(R.string.show_ask_message, show.sender, show.items.size()),
                    getString(R.string.show_accept), getString(R.string.show_reject))) {
                return ControlServer.Response.of(403, "error", getString(R.string.show_rejected));
            }
            newToken = phone ? receiverPrefs.issuePhoneToken(show.sender) : receiverPrefs.issueShowToken(show.sender);
        }

        ShowSession session = new ShowSession(host, show, new File(getCacheDir(), "show"),
                System.currentTimeMillis());
        // Files shown recently are not sent again
        for (int i = 0; i < show.items.size(); i++) {
            ShowRequest.Item item = show.items.get(i);
            File cached = showCache.find(item.sha256, item.size);
            if (cached != null) {
                try {
                    session.useCached(i, cached);
                } catch (IOException e) {
                    LimeLog.warning("Cached file not usable: " + e);
                }
            }
        }
        synchronized (stateLock) {
            if (showSession != null && !showSession.started) {
                showSession.delete();
            }
            showSession = session;
        }
        JSONObject o = new JSONObject();
        try {
            o.put("state", "ready");
            o.put("session", session.id);
            o.put("have", new org.json.JSONArray(session.receivedIndexes()));
            if (newToken != null) {
                o.put("token", newToken);
            }
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    /** The upload session this computer may use, or null. */
    private ShowSession sessionFor(String host, String id) {
        synchronized (stateLock) {
            ShowSession s = showSession;
            if (s == null || !s.id.equals(id) || !s.host.equals(host)) {
                return null;
            }
            if (s.isExpired(System.currentTimeMillis()) && !s.started) {
                s.delete();
                showSession = null;
                return null;
            }
            return s;
        }
    }

    @Override
    public ControlServer.Response onShowFile(InetAddress sender, String sessionId, int index, InputStream in, long length) {
        ShowSession s = sessionFor(sender.getHostAddress(), sessionId);
        if (s == null || s.started) {
            return ControlServer.Response.of(404, "error", "No upload in progress for this computer");
        }
        try {
            s.receive(index, in, length);
            showCache.store(s.fileFor(index), s.request.items.get(index).sha256);
        } catch (IllegalArgumentException e) {
            return ControlServer.Response.of(400, "error", e.getMessage());
        } catch (IOException e) {
            LimeLog.warning("Upload failed: " + e);
            return ControlServer.Response.of(500, "error", getString(R.string.show_upload_failed));
        }
        return ControlServer.Response.of(200, "received", null);
    }

    @Override
    public ControlServer.Response onShowControl(InetAddress sender, JSONObject request) {
        String host = sender.getHostAddress();
        String action = request.optString("action", "");
        if (action.equals("start")) {
            final ShowSession s = sessionFor(host, request.optString("session", ""));
            if (s == null) {
                return ControlServer.Response.of(404, "error", "No upload in progress for this computer");
            }
            if (!s.isComplete()) {
                return ControlServer.Response.of(409, "error", getString(R.string.show_missing));
            }
            synchronized (stateLock) {
                if (state != State.IDLE) {
                    return ControlServer.Response.of(409, "busy", getString(R.string.show_busy_streaming));
                }
                if (s.request.append && (!SlideshowActivity.State.active || !host.equals(SlideshowActivity.State.host))) {
                    return ControlServer.Response.of(409, "idle", getString(R.string.show_not_showing));
                }
                s.started = true;
            }
            int n = s.request.items.size();
            String[] paths = new String[n];
            String[] kinds = new String[n];
            String[] names = new String[n];
            for (int i = 0; i < n; i++) {
                paths[i] = s.fileFor(i).getAbsolutePath();
                kinds[i] = s.request.items.get(i).kind.name();
                names[i] = s.request.items.get(i).name;
            }
            if (s.request.append) {
                // Into the slideshow on screen, which then owns the files
                final String showing = SlideshowActivity.State.session;
                sendBroadcast(new Intent(SlideshowActivity.ACTION_CONTROL)
                        .setPackage(getPackageName())
                        .putExtra(SlideshowActivity.EXTRA_SESSION, showing)
                        .putExtra(SlideshowActivity.EXTRA_ACTION, "add")
                        .putExtra(SlideshowActivity.EXTRA_PATHS, paths)
                        .putExtra(SlideshowActivity.EXTRA_KINDS, kinds)
                        .putExtra(SlideshowActivity.EXTRA_NAMES, names)
                        .putExtra(SlideshowActivity.EXTRA_DIR, s.dir.getAbsolutePath()));
                DiagnosticsLog.event("Slideshow from " + s.request.sender + ": " + n + " more file(s)");
                return ControlServer.Response.of(200, "showing", null);
            }
            final Intent intent = new Intent(this, SlideshowActivity.class)
                    .putExtra(SlideshowActivity.EXTRA_PATHS, paths)
                    .putExtra(SlideshowActivity.EXTRA_KINDS, kinds)
                    .putExtra(SlideshowActivity.EXTRA_NAMES, names)
                    .putExtra(SlideshowActivity.EXTRA_INTERVAL, s.request.intervalSeconds)
                    .putExtra(SlideshowActivity.EXTRA_DIR, s.dir.getAbsolutePath())
                    .putExtra(SlideshowActivity.EXTRA_HOST, host)
                    .putExtra(SlideshowActivity.EXTRA_SESSION, s.id);
            runOnUiThread(() -> {
                stopSlideshow();
                hideScreensaver();
                closeSettings();
                startActivity(intent);
            });
            DiagnosticsLog.event("Slideshow from " + s.request.sender + ": " + n + " file(s)");
            usage.show(UsageLog.date(System.currentTimeMillis()));
            receiverPrefs.setUsageLog(usage.toJson());
            return ControlServer.Response.of(200, "showing", null);
        }
        if (!action.equals("next") && !action.equals("prev") && !action.equals("pause") && !action.equals("stop")
                && !action.equals("goto")) {
            return ControlServer.Response.of(400, "error", "action must be start, next, prev, pause, goto or stop");
        }
        if (!SlideshowActivity.State.active || !host.equals(SlideshowActivity.State.host)) {
            return ControlServer.Response.of(409, "idle", getString(R.string.show_not_showing));
        }
        if (action.equals("goto")) {
            int target = request.optInt("index", -1);
            if (target < 0 || target >= SlideshowActivity.State.count) {
                return ControlServer.Response.of(400, "error", "index must be a slide number from 0");
            }
            String showing = SlideshowActivity.State.session;
            if (showing != null) {
                sendBroadcast(new Intent(SlideshowActivity.ACTION_CONTROL)
                        .setPackage(getPackageName())
                        .putExtra(SlideshowActivity.EXTRA_SESSION, showing)
                        .putExtra(SlideshowActivity.EXTRA_ACTION, "goto")
                        .putExtra(SlideshowActivity.EXTRA_INDEX, target));
            }
            return ControlServer.Response.of(200, "showing", null);
        }
        sendSlideshowAction(action);
        return ControlServer.Response.of(200, "showing", null);
    }

    private void sendSlideshowAction(String action) {
        String session = SlideshowActivity.State.session;
        if (session == null) {
            return;
        }
        sendBroadcast(new Intent(SlideshowActivity.ACTION_CONTROL)
                .setPackage(getPackageName())
                .putExtra(SlideshowActivity.EXTRA_SESSION, session)
                .putExtra(SlideshowActivity.EXTRA_ACTION, action));
    }

    // ---- Live video from a phone (screen mirroring, live document camera) ----

    @Override
    public ControlServer.Response onMirror(InetAddress sender, JSONObject request) {
        final String host = sender.getHostAddress();
        String kind = request.optString("kind", MirrorActivity.KIND_SCREEN);
        if (!kind.equals(MirrorActivity.KIND_SCREEN) && !kind.equals(MirrorActivity.KIND_CAMERA)) {
            return ControlServer.Response.of(400, "error", "kind must be screen or camera");
        }
        String name = OverlayState.Change.clean(request.optString("sender", ""));
        if (name.isEmpty()) {
            name = host;
        } else if (name.length() > 64) {
            name = name.substring(0, 64);
        }
        ControlServer.Response closed = outsideSchedule();
        if (closed != null) {
            return closed;
        }
        if (mirrorServer == null) {
            return ControlServer.Response.of(503, "error", "Live video is not available on this TV");
        }
        synchronized (stateLock) {
            if (state == State.STREAMING) {
                // The phone offers to stop the computer first (POST /api/v1/stop with its token)
                return ControlServer.Response.of(409, "streaming", getString(R.string.mirror_busy_pc,
                        currentSender != null ? currentSender : ""));
            }
            if (state != State.IDLE) {
                return ControlServer.Response.of(409, "busy", getString(R.string.show_busy_streaming));
            }
            if (SlideshowActivity.State.active && !host.equals(SlideshowActivity.State.host)) {
                return ControlServer.Response.of(409, "busy", getString(R.string.show_busy_other));
            }
            if (MirrorActivity.State.active && !host.equals(MirrorActivity.State.host)) {
                return ControlServer.Response.of(409, "busy", getString(R.string.mirror_busy_other,
                        MirrorActivity.State.sender));
            }
        }
        String newToken = null;
        if (receiverPrefs.startTokenSender(request.optString("token", "")) == null) {
            synchronized (stateLock) {
                if (!resumed) {
                    return ControlServer.Response.of(409, "busy", getString(R.string.show_needs_home));
                }
            }
            if (!askOnScreen(getString(R.string.mirror_ask_title),
                    getString(kind.equals(MirrorActivity.KIND_CAMERA) ? R.string.mirror_ask_camera
                            : R.string.mirror_ask_screen, name),
                    getString(R.string.show_accept), getString(R.string.show_reject))) {
                return ControlServer.Response.of(403, "error", getString(R.string.mirror_rejected));
            }
            // Only phones show their screen or camera live
            newToken = receiverPrefs.issuePhoneToken(name);
        }
        PendingMirror p = new PendingMirror(host, name, kind, System.currentTimeMillis());
        synchronized (stateLock) {
            pendingMirror = p;
        }
        JSONObject o = new JSONObject();
        try {
            o.put("state", "ready");
            o.put("session", p.session);
            o.put("port", mirrorServer.getPort());
            if (newToken != null) {
                o.put("token", newToken);
            }
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    /** The video connection of a phone: kept only for the session handed to that phone. */
    private boolean acceptMirror(String session, String host, java.net.Socket socket, java.io.DataInputStream in) {
        final PendingMirror p;
        synchronized (stateLock) {
            p = pendingMirror;
            if (p == null || !p.session.equals(session) || !p.host.equals(host)
                    || System.currentTimeMillis() > p.expires) {
                return false;
            }
            pendingMirror = null;
            if (state != State.IDLE) {
                return false;
            }
        }
        MirrorActivity.State.hand(new MirrorActivity.Incoming(session, host, p.sender, p.kind, socket, in));
        runOnUiThread(() -> {
            stopSlideshow();
            hideScreensaver();
            closeSettings();
            startActivity(new Intent(this, MirrorActivity.class)
                    .putExtra(MirrorActivity.EXTRA_SESSION, session));
        });
        usage.cast(UsageLog.date(System.currentTimeMillis()));
        receiverPrefs.setUsageLog(usage.toJson());
        return true;
    }

    // ---- Countdown, message and slide keys ----

    /**
     * Who may put a countdown or message on the TV: the computer casting or showing files,
     * and anyone holding a token from an earlier accepted request. Anyone else is asked on
     * screen first. Returns a new token to hand back, "" when none is needed, or null if
     * refused (with the answer in refusal[0]).
     */
    private String allowOverlay(String host, JSONObject request, ControlServer.Response[] refusal) {
        synchronized (stateLock) {
            if (host.equals(streamingHost) || (SlideshowActivity.State.active && host.equals(SlideshowActivity.State.host))) {
                return "";
            }
        }
        if (receiverPrefs.showTokenSender(request.optString("token", "")) != null) {
            return "";
        }
        String sender = OverlayState.Change.clean(request.optString("sender", ""));
        if (sender.isEmpty()) {
            sender = host;
        } else if (sender.length() > 64) {
            sender = sender.substring(0, 64);
        }
        synchronized (stateLock) {
            if (!resumed) {
                refusal[0] = ControlServer.Response.of(409, "busy", getString(R.string.overlay_needs_home));
                return null;
            }
        }
        if (!askOnScreen(getString(R.string.overlay_ask_title),
                getString(R.string.overlay_ask_message, sender),
                getString(R.string.show_accept), getString(R.string.show_reject))) {
            refusal[0] = ControlServer.Response.of(403, "error", getString(R.string.overlay_rejected));
            return null;
        }
        return "phone".equals(request.optString("device", "")) ? receiverPrefs.issuePhoneToken(sender)
                : receiverPrefs.issueShowToken(sender);
    }

    @Override
    public ControlServer.Response onOverlay(InetAddress sender, JSONObject request) {
        final OverlayState.Change change;
        try {
            change = OverlayState.Change.parse(request);
        } catch (IllegalArgumentException e) {
            return ControlServer.Response.of(400, "error", e.getMessage());
        }
        ControlServer.Response[] refusal = new ControlServer.Response[1];
        String token = allowOverlay(sender.getHostAddress(), request, refusal);
        if (token == null) {
            return refusal[0];
        }
        TvOverlay.apply(change);
        JSONObject o = TvOverlay.STATE.toJson(TvOverlay.now());
        try {
            o.put("state", "ok");
            if (!token.isEmpty()) {
                o.put("token", token);
            }
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    @Override
    public ControlServer.Response onKeysWait(InetAddress sender) {
        String host = sender.getHostAddress();
        synchronized (stateLock) {
            if (state != State.STREAMING || !host.equals(streamingHost)) {
                return ControlServer.Response.of(409, "idle", "Only the computer casting to this TV gets its keys");
            }
        }
        java.util.List<String> keys;
        try {
            keys = SlideKeys.await(host, ControlServer.KEYS_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            keys = new java.util.ArrayList<>();
        }
        JSONObject o = new JSONObject();
        try {
            o.put("keys", new org.json.JSONArray(keys));
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    @Override
    public ControlServer.Response onKeyPress(InetAddress sender, JSONObject request) {
        String key = request.optString("key", "");
        if (!SlideKeys.isKey(key)) {
            return ControlServer.Response.of(400, "error", "key must be left, right, up, down, pageup or pagedown");
        }
        if (receiverPrefs.showTokenSender(request.optString("token", "")) == null) {
            return ControlServer.Response.of(403, "error", getString(R.string.keys_needs_token));
        }
        // Files on the TV: the key turns the page there
        if (SlideshowActivity.State.active) {
            if (key.equals("left") || key.equals("up") || key.equals("pageup")) {
                sendSlideshowAction("prev");
            } else {
                sendSlideshowAction("next");
            }
            return ControlServer.Response.of(200, "sent", null);
        }
        if (!SlideKeys.push(key)) {
            return ControlServer.Response.of(409, "idle", getString(R.string.keys_no_computer));
        }
        return ControlServer.Response.of(200, "sent", null);
    }

    /** Ends the slideshow on screen, if any (for example when a computer starts casting). */
    private void stopSlideshow() {
        if (SlideshowActivity.State.active) {
            sendSlideshowAction("stop");
        }
    }

    @Override
    public JSONObject onInfo(InetAddress sender) {
        JSONObject o = new JSONObject();
        String host = sender.getHostAddress();
        try {
            o.put("name", receiverPrefs.getName());
            o.put("id", receiverPrefs.getReceiverId());
            o.put("protocol", ReceiverAdvertiser.PROTOCOL_VERSION);
            // For the IT inventory (8.2): version, hours of use and the last week's use
            o.put("version", BuildConfig.VERSION_NAME);
            o.put("schedule", receiverPrefs.getSchedule());
            o.put("usage", usageWeek());
            JSONObject decoders = new JSONObject();
            decoders.put("avc", VideoDecoders.avc().instances);
            decoders.put("hevc", VideoDecoders.hevc().instances);
            o.put("decoders", decoders);
            if (roomCode != null) {
                o.put("roomCode", roomCode);
            }
            synchronized (stateLock) {
                if (host.equals(pendingHost)) {
                    // As seen by the computer that is waiting for approval
                    o.put("state", "waiting_approval");
                } else if (host.equals(rejectedHost)
                        && System.currentTimeMillis() - rejectedAt < REJECTION_MEMORY_MS
                        && !host.equals(streamingHost)) {
                    o.put("state", "idle");
                    o.put("lastError", getString(R.string.receiver_error_rejected));
                } else {
                    o.put("state", state.name().toLowerCase(java.util.Locale.ROOT));
                    if (lastError != null) {
                        o.put("lastError", lastError);
                    }
                    if (state == State.STREAMING) {
                        o.put("screen", StreamHooks.screenMode);
                        // An app asked for from the TV's menu, for the computer being shown
                        String appName = StreamHooks.appRequestName;
                        if (appName != null && host.equals(streamingHost)) {
                            JSONObject request = new JSONObject();
                            request.put("id", StreamHooks.appRequestId);
                            request.put("name", appName);
                            o.put("appRequest", request);
                        }
                    }
                    if (SlideshowActivity.State.active) {
                        JSONObject show = new JSONObject();
                        show.put("index", SlideshowActivity.State.index);
                        show.put("count", SlideshowActivity.State.count);
                        show.put("paused", SlideshowActivity.State.paused);
                        boolean mine = host.equals(SlideshowActivity.State.host);
                        show.put("mine", mine);
                        if (mine) {
                            // What each slide is, for thumbnails on the computer
                            int[] files = SlideshowActivity.State.slideFiles;
                            int[] pages = SlideshowActivity.State.slidePages;
                            org.json.JSONArray slides = new org.json.JSONArray();
                            for (int i = 0; i < files.length && i < pages.length; i++) {
                                slides.put(new org.json.JSONArray().put(files[i]).put(pages[i]));
                            }
                            show.put("slides", slides);
                            show.put("files", new org.json.JSONArray(java.util.Arrays.asList(SlideshowActivity.State.fileNames)));
                        }
                        o.put("show", show);
                    }
                }
            }
            o.put("overlay", TvOverlay.STATE.toJson(TvOverlay.now()));
            if (MirrorActivity.State.active) {
                JSONObject m = new JSONObject();
                m.put("sender", MirrorActivity.State.sender);
                m.put("kind", MirrorActivity.State.kind);
                m.put("mine", sender.getHostAddress().equals(MirrorActivity.State.host));
                o.put("mirror", m);
            }
        } catch (JSONException ignored) {}
        return o;
    }

    @Override
    public JSONObject onStatus(String key) {
        JSONObject o = new JSONObject();
        try {
            o.put("name", receiverPrefs.getName());
            if (roomCode != null) {
                o.put("code", roomCode);
            }
            synchronized (stateLock) {
                o.put("state", state.name().toLowerCase(java.util.Locale.ROOT));
                if (lastError != null && state == State.IDLE) {
                    o.put("lastError", lastError);
                }
                if (currentSender != null && state != State.IDLE) {
                    o.put("sender", currentSender);
                }
                if (state == State.IDLE && (SlideshowActivity.State.active || MirrorActivity.State.active)) {
                    // Files on screen: the page offers "Stop" too
                    o.put("show", true);
                }
                if (state == State.PAIRING && currentPin != null && isCurrentWebKey(key)) {
                    o.put("pin", currentPin);
                }
            }
        } catch (JSONException ignored) {}
        return o;
    }

    private static final String[] WEB_STRING_KEYS = {
            "web_page_title", "web_live", "web_state_idle", "web_state_connecting",
            "web_state_pairing", "web_state_streaming", "web_state_error", "web_state_offline",
            "web_detail_idle", "web_detail_connecting", "web_detail_pairing", "web_detail_streaming",
            "web_detail_offline", "web_pin_title", "web_pin_hint", "web_pin_rescan",
            "web_steps_title", "web_step1", "web_step2", "web_step3", "web_step4", "web_address", "web_code",
            "web_stop", "web_stop_hint", "web_stop_done", "web_stop_old_code", "web_state_show", "web_detail_show",
            "web_send_title", "web_send_hint", "web_send_pick", "web_send_name", "web_send_end", "web_send_prev", "web_send_next", "web_send_no_answer", "web_send_rejected", "web_send_failed", "web_send_default_name", "web_send_preparing", "web_send_none", "web_send_connecting", "web_send_waiting", "web_send_uploading", "web_send_showing", "web_send_ended", "web_send_ended_here",
    };
    private static final int[] WEB_STRING_IDS = {
            R.string.web_page_title, R.string.web_live, R.string.web_state_idle, R.string.web_state_connecting,
            R.string.web_state_pairing, R.string.web_state_streaming, R.string.web_state_error, R.string.web_state_offline,
            R.string.web_detail_idle, R.string.web_detail_connecting, R.string.web_detail_pairing, R.string.web_detail_streaming,
            R.string.web_detail_offline, R.string.web_pin_title, R.string.web_pin_hint, R.string.web_pin_rescan,
            R.string.web_steps_title, R.string.web_step1, R.string.web_step2, R.string.web_step3, R.string.web_step4, R.string.web_address,
            R.string.web_code,
            R.string.web_stop, R.string.web_stop_hint, R.string.web_stop_done, R.string.web_stop_old_code,
            R.string.web_state_show, R.string.web_detail_show,
            R.string.web_send_title, R.string.web_send_hint, R.string.web_send_pick, R.string.web_send_name, R.string.web_send_end, R.string.web_send_prev, R.string.web_send_next, R.string.web_send_no_answer, R.string.web_send_rejected, R.string.web_send_failed, R.string.web_send_default_name, R.string.web_send_preparing, R.string.web_send_none, R.string.web_send_connecting, R.string.web_send_waiting, R.string.web_send_uploading, R.string.web_send_showing, R.string.web_send_ended, R.string.web_send_ended_here,
    };

    /** The phone page opened from the QR code: a self-contained page that polls /api/v1/status. */
    @Override
    public String onWebPage() {
        String template;
        synchronized (this) {
            if (webTemplate == null) {
                webTemplate = readAsset("proyecta_phone.html");
            }
            template = webTemplate;
        }
        JSONObject data = new JSONObject();
        try {
            JSONObject strings = new JSONObject();
            for (int i = 0; i < WEB_STRING_KEYS.length; i++) {
                strings.put(WEB_STRING_KEYS[i], getString(WEB_STRING_IDS[i]));
            }
            data.put("strings", strings);
            data.put("name", receiverPrefs.getName());
            data.put("status", onStatus(""));
        } catch (JSONException ignored) {}
        // Escape "<" so no value can close the <script> element
        String json = data.toString().replace("<", "\\u003c");
        return template.replace("/*PROYECTA_DATA*/{}", json);
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LimeLog.warning("Missing asset " + name + ": " + e.getMessage());
            return "<!DOCTYPE html><title>Proyecta TV</title>";
        }
    }

    private boolean isCurrentWebKey(String key) {
        return key != null && !key.isEmpty() && MessageDigest.isEqual(
                key.getBytes(StandardCharsets.US_ASCII), webKey.getBytes(StandardCharsets.US_ASCII));
    }

    private static String newWebKey() {
        final String alphabet = "abcdefghijkmnpqrstuvwxyz23456789";
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    /** Invalidates the key in the QR code and shows a new one. */
    private void rotateWebKey() {
        webKey = newWebKey();
        runOnUiThread(this::updateQr);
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
        ControlServer.Response closed = outsideSchedule();
        if (closed != null) {
            return closed;
        }

        final boolean takeOver;
        synchronized (stateLock) {
            if (state == State.CONNECTING || state == State.PAIRING) {
                return ControlServer.Response.of(409, "busy", "Another sender is connecting");
            }
            if (pendingHost != null) {
                return ControlServer.Response.of(409, "busy", getString(R.string.receiver_busy_pending));
            }
            takeOver = state == State.STREAMING;
            long nowMs = System.currentTimeMillis();
            if (teacher.isActive(nowMs) && !teacher.isTeacher(host, nowMs) && !host.equals(streamingHost)) {
                // Teacher mode: the teacher's computer decides, not the TV
                pendingHost = host;
                pendingSender = senderName;
                pendingForTeacher = true;
                pendingRequestId = System.nanoTime();
                approvalResult = null;
                rejectedHost = null;
                final long requestId = pendingRequestId;
                new Thread(() -> awaitApproval(requestId, host, httpPort, appName, senderName),
                        "ProyectaApproval").start();
                return ControlServer.Response.of(202, "waiting_approval", getString(R.string.teacher_waiting));
            }
            // The teacher's computer takes over without asking
            if (takeOver && !host.equals(streamingHost) && !teacher.isTeacher(host, nowMs)) {
                switch (receiverPrefs.getTakeoverPolicy()) {
                    case NEVER:
                        return ControlServer.Response.of(409, "busy", getString(R.string.receiver_status_busy));
                    case ASK:
                        pendingHost = host;
                        pendingSender = senderName;
                        pendingForTeacher = false;
                        pendingRequestId = System.nanoTime();
                        approvalResult = null;
                        rejectedHost = null;
                        final long requestId = pendingRequestId;
                        new Thread(() -> awaitApproval(requestId, host, httpPort, appName, senderName),
                                "ProyectaApproval").start();
                        return ControlServer.Response.of(202, "waiting_approval", null);
                    case ALWAYS:
                    default:
                        break;
                }
            }
            if (host.equals(rejectedHost)) {
                rejectedHost = null;
            }
            state = State.CONNECTING;
            lastError = null;
            currentSender = senderName;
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

    /** Asks on the stream screen whether a second computer may take over, then casts or rejects. */
    private void awaitApproval(long requestId, String host, int httpPort, String appName, String senderName) {
        boolean forTeacher;
        synchronized (stateLock) {
            forTeacher = pendingForTeacher;
        }
        if (!forTeacher) {
            Intent ask = new Intent(StreamHooks.ACTION_ASK_TAKEOVER);
            ask.setPackage(getPackageName());
            ask.putExtra(StreamHooks.EXTRA_SENDER, senderName);
            ask.putExtra(StreamHooks.EXTRA_REQUEST_ID, requestId);
            sendBroadcast(ask);
        }

        boolean takeOver;
        synchronized (stateLock) {
            long deadline = System.currentTimeMillis()
                    + (forTeacher ? TEACHER_TIMEOUT_MS : StreamHooks.APPROVAL_TIMEOUT_MS + 3000);
            while (approvalResult == null && System.currentTimeMillis() < deadline) {
                try {
                    stateLock.wait(500);
                } catch (InterruptedException e) {
                    break;
                }
            }
            boolean accepted = Boolean.TRUE.equals(approvalResult);
            pendingHost = null;
            pendingSender = null;
            pendingForTeacher = false;
            approvalResult = null;
            // Something else may have happened meanwhile (the stream ended, or another cast began)
            if (!accepted || state == State.CONNECTING || state == State.PAIRING) {
                rejectedHost = host;
                rejectedAt = System.currentTimeMillis();
                DiagnosticsLog.event("Solicitud de " + senderName + " rechazada en la TV");
                return;
            }
            takeOver = state == State.STREAMING;
            state = State.CONNECTING;
            lastError = null;
            currentSender = senderName;
        }
        if (takeOver) {
            stopStreamAndWait();
        }
        runCast(host, httpPort, appName, senderName);
    }

    // ---- Usage schedule and usage log (8.3, 8.4) ----

    /** Called with stateLock held when a stream ends: adds its minutes to the usage log. */
    private void streamEnded() {
        if (streamStartedAt == 0 || usage == null) {
            return;
        }
        int minutes = (int) Math.round((System.currentTimeMillis() - streamStartedAt) / 60000.0);
        usage.minutes(UsageLog.date(streamStartedAt), minutes);
        streamStartedAt = 0;
        receiverPrefs.setUsageLog(usage.toJson());
    }

    /** The refusal outside the hours set for this TV, or null when it may be used now. */
    private ControlServer.Response outsideSchedule() {
        UsageSchedule sch;
        try {
            sch = UsageSchedule.parse(receiverPrefs.getSchedule());
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (sch == null || sch.allowsNow()) {
            return null;
        }
        return ControlServer.Response.of(409, "closed", getString(R.string.schedule_closed, UsageSchedule.describe(this, sch)));
    }

    private JSONObject usageWeek() {
        UsageLog.Day d = usage.total(UsageLog.lastDays(System.currentTimeMillis(), 7));
        JSONObject o = new JSONObject();
        try {
            o.put("casts", d.casts);
            o.put("minutes", d.minutes);
            o.put("shows", d.shows);
        } catch (JSONException ignored) {}
        return o;
    }

    private void showScheduleDialog() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setHint("07:30-18:30/12345");
        input.setText(receiverPrefs.getSchedule());
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_schedule)
                .setMessage(R.string.pref_schedule_format)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        UsageSchedule sch = UsageSchedule.parse(input.getText().toString());
                        receiverPrefs.setSchedule(sch == null ? "" : sch.toString());
                    } catch (IllegalArgumentException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                    refreshSettings();
                })
                .setNeutralButton(R.string.schedule_always, (d, w) -> {
                    receiverPrefs.setSchedule("");
                    refreshSettings();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String scheduleLabel() {
        try {
            UsageSchedule sch = UsageSchedule.parse(receiverPrefs.getSchedule());
            return sch == null ? getString(R.string.schedule_always) : UsageSchedule.describe(this, sch);
        } catch (IllegalArgumentException e) {
            return getString(R.string.schedule_always);
        }
    }

    // ---- Teacher mode ----

    /** How long a student's request waits for the teacher. */
    private static final long TEACHER_TIMEOUT_MS = 60_000;

    @Override
    public JSONObject onTeacherStatus(InetAddress sender) {
        String host = sender.getHostAddress();
        long now = System.currentTimeMillis();
        teacher.seen(host, now);
        JSONObject o = new JSONObject();
        try {
            boolean mine = teacher.isTeacher(host, now);
            o.put("teacher", mine);
            String name = teacher.teacherName(now);
            if (name != null) {
                o.put("name", name);
            }
            if (mine) {
                org.json.JSONArray requests = new org.json.JSONArray();
                synchronized (stateLock) {
                    if (pendingHost != null && pendingForTeacher) {
                        requests.put(new JSONObject().put("id", String.valueOf(pendingRequestId))
                                .put("sender", pendingSender != null ? pendingSender : pendingHost));
                    }
                    if (state == State.STREAMING && currentSender != null) {
                        o.put("showing", currentSender);
                        o.put("showingMine", host.equals(streamingHost));
                    }
                }
                o.put("requests", requests);
            }
        } catch (JSONException ignored) {}
        return o;
    }

    @Override
    public ControlServer.Response onTeacher(InetAddress sender, JSONObject request) {
        String host = sender.getHostAddress();
        long now = System.currentTimeMillis();
        String action = request.optString("action", "");
        switch (action) {
            case "claim": {
                String name = OverlayState.Change.clean(request.optString("sender", host));
                if (name.isEmpty()) {
                    name = host;
                } else if (name.length() > 60) {
                    name = name.substring(0, 60);
                }
                String other = teacher.teacherName(now);
                if (other != null && !teacher.isTeacher(host, now)) {
                    return ControlServer.Response.of(409, "busy", getString(R.string.teacher_taken, other));
                }
                String newToken = null;
                if (receiverPrefs.showTokenSender(request.optString("token", "")) == null) {
                    synchronized (stateLock) {
                        if (!resumed) {
                            return ControlServer.Response.of(409, "busy", getString(R.string.teacher_needs_home));
                        }
                    }
                    if (!askOnScreen(getString(R.string.teacher_ask_title),
                            getString(R.string.teacher_ask_message, name),
                            getString(R.string.show_accept), getString(R.string.show_reject))) {
                        return ControlServer.Response.of(403, "error", getString(R.string.teacher_rejected));
                    }
                    newToken = receiverPrefs.issueShowToken(name);
                }
                if (!teacher.claim(host, name, System.currentTimeMillis())) {
                    return ControlServer.Response.of(409, "busy", getString(R.string.teacher_taken, teacher.teacherName(now)));
                }
                DiagnosticsLog.event("Modo profesor: " + name);
                JSONObject o = new JSONObject();
                try {
                    o.put("state", "teacher");
                    if (newToken != null) {
                        o.put("token", newToken);
                    }
                } catch (JSONException ignored) {}
                return new ControlServer.Response(200, o);
            }
            case "release":
                if (!teacher.release(host, now)) {
                    return ControlServer.Response.of(403, "error", "Only the teacher's computer can end teacher mode");
                }
                DiagnosticsLog.event("Modo profesor terminado");
                return ControlServer.Response.of(200, "idle", null);
            case "accept":
            case "reject": {
                if (!teacher.isTeacher(host, now)) {
                    return ControlServer.Response.of(403, "error", "Only the teacher's computer can decide");
                }
                synchronized (stateLock) {
                    if (pendingHost == null || !pendingForTeacher
                            || !String.valueOf(pendingRequestId).equals(request.optString("id", ""))) {
                        return ControlServer.Response.of(409, "idle", getString(R.string.teacher_no_request));
                    }
                    approvalResult = action.equals("accept");
                    stateLock.notifyAll();
                }
                return ControlServer.Response.of(200, action.equals("accept") ? "accepted" : "rejected", null);
            }
            default:
                return ControlServer.Response.of(400, "error", "action must be claim, release, accept or reject");
        }
    }

    @Override
    public ControlServer.Response onStop(InetAddress sender) {
        return onStop(sender, new JSONObject());
    }

    @Override
    public ControlServer.Response onStop(InetAddress sender, JSONObject request) {
        String phone = null;
        synchronized (stateLock) {
            if (state != State.STREAMING) {
                // A phone showing its screen: it may stop itself, and so may an approved phone
                if (state == State.IDLE && MirrorActivity.State.active
                        && (sender.getHostAddress().equals(MirrorActivity.State.host)
                        || receiverPrefs.showTokenSender(request.optString("token", "")) != null)) {
                    MirrorActivity.stopCurrent();
                    ControlServer.Response r = ControlServer.Response.of(200, "idle", null);
                    try {
                        r.body.put("stopped", true);
                    } catch (JSONException ignored) {}
                    return r;
                }
                return ControlServer.Response.of(200, state.name().toLowerCase(java.util.Locale.ROOT), null);
            }
            String host = sender.getHostAddress();
            long now = System.currentTimeMillis();
            // The PC that is being shown may stop it, and in teacher mode the teacher's. A phone the
            // TV approved (show token) may free the TV too, like the QR page, unless a teacher decides.
            if (streamingHost != null && !streamingHost.equals(host) && !teacher.isTeacher(host, now)) {
                phone = receiverPrefs.showTokenSender(request.optString("token", ""));
                if (phone == null) {
                    return ControlServer.Response.of(403, "error", "Only the current sender can stop the stream");
                }
                if (teacher.isActive(now)) {
                    return ControlServer.Response.of(403, "teacher", getString(R.string.stop_teacher_decides));
                }
            }
        }
        if (phone != null) {
            DiagnosticsLog.event("Stopped from the phone " + phone + " (" + sender.getHostAddress() + ")");
        }
        stopStreamAndWait();
        ControlServer.Response r = ControlServer.Response.of(200, "idle", null);
        try {
            r.body.put("stopped", true);
        } catch (JSONException ignored) {}
        return r;
    }

    /**
     * "Stop" on the page opened from the QR code: whoever is in the room and scanned the code can
     * free the TV, without knowing which computer is showing. Needs the key from the QR code.
     */
    @Override
    public ControlServer.Response onWebStop(InetAddress sender, String key) {
        if (!isCurrentWebKey(key)) {
            return ControlServer.Response.of(403, "error", getString(R.string.web_stop_old_code));
        }
        boolean streaming;
        synchronized (stateLock) {
            streaming = state == State.STREAMING;
        }
        boolean showing = SlideshowActivity.State.active;
        boolean mirroring = MirrorActivity.State.active;
        if (!streaming && !showing && !mirroring) {
            return ControlServer.Response.of(200, "idle", null);
        }
        DiagnosticsLog.event("Stopped from the phone page (" + sender.getHostAddress() + ")");
        if (showing) {
            stopSlideshow();
        }
        if (mirroring) {
            MirrorActivity.stopCurrent();
        }
        if (streaming) {
            stopStreamAndWait();
        }
        return ControlServer.Response.of(200, "idle", null);
    }

    @Override
    public ControlServer.Response onApps(InetAddress sender, JSONObject request) {
        java.util.List<String> names;
        try {
            names = AppNames.parse(request.optJSONArray("apps"));
        } catch (IllegalArgumentException e) {
            return ControlServer.Response.of(400, "error", e.getMessage());
        }
        synchronized (stateLock) {
            if (state != State.STREAMING) {
                return ControlServer.Response.of(409, state.name().toLowerCase(java.util.Locale.ROOT), "Not streaming");
            }
            if (streamingHost != null && !streamingHost.equals(sender.getHostAddress())) {
                return ControlServer.Response.of(403, "error", "Only the current sender can list its apps");
            }
        }
        StreamHooks.apps = java.util.Collections.unmodifiableList(names);
        long done = request.optLong("done", 0);
        if (done != 0 && done == StreamHooks.appRequestId) {
            StreamHooks.appRequestName = null;
        }
        JSONObject o = new JSONObject();
        try {
            o.put("state", "streaming");
            o.put("apps", names.size());
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    @Override
    public ControlServer.Response onScreen(InetAddress sender, JSONObject request) {
        String mode = request.optString("mode", "");
        if (!mode.equals(StreamHooks.MODE_LIVE) && !mode.equals(StreamHooks.MODE_BLACK)
                && !mode.equals(StreamHooks.MODE_FREEZE)) {
            return ControlServer.Response.of(400, "error", "mode must be live, black or freeze");
        }
        synchronized (stateLock) {
            if (state != State.STREAMING) {
                return ControlServer.Response.of(409, state.name().toLowerCase(java.util.Locale.ROOT), "Not streaming");
            }
            if (streamingHost != null && !streamingHost.equals(sender.getHostAddress())) {
                return ControlServer.Response.of(403, "error", "Only the current sender can change the screen");
            }
            StreamHooks.screenMode = mode;
        }
        Intent intent = new Intent(StreamHooks.ACTION_SCREEN);
        intent.setPackage(getPackageName());
        intent.putExtra(StreamHooks.EXTRA_MODE, mode);
        sendBroadcast(intent);

        JSONObject o = new JSONObject();
        try {
            o.put("state", "streaming");
            o.put("screen", mode);
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    /**
     * Changes the TV's settings from a computer (for setting up many rooms).
     * With an administrator PIN the request must carry it; without one, the
     * person at the TV approves the change on screen.
     */
    @Override
    public ControlServer.Response onConfig(InetAddress sender, JSONObject request) {
        final RemoteConfig config;
        try {
            config = RemoteConfig.parse(request);
        } catch (IllegalArgumentException e) {
            return ControlServer.Response.of(400, "error", e.getMessage());
        }

        if (receiverPrefs.hasAdminPin()) {
            synchronized (stateLock) {
                if (System.currentTimeMillis() < adminLockedUntil) {
                    return ControlServer.Response.of(429, "error", getString(R.string.admin_locked));
                }
                if (!receiverPrefs.checkAdminPin(request.optString("adminPin", null))) {
                    if (++adminFailures >= 5) {
                        adminFailures = 0;
                        adminLockedUntil = System.currentTimeMillis() + 5 * 60 * 1000;
                    }
                    DiagnosticsLog.event("Configuración remota con PIN incorrecto desde " + sender.getHostAddress());
                    return ControlServer.Response.of(403, "error", getString(R.string.admin_wrong_remote));
                }
                adminFailures = 0;
            }
        } else {
            synchronized (stateLock) {
                if (!resumed || state != State.IDLE) {
                    return ControlServer.Response.of(409, "busy", getString(R.string.config_needs_home));
                }
            }
            String senderName = request.optString("sender", sender.getHostAddress());
            if (!askOnScreen(getString(R.string.config_ask_title),
                    getString(R.string.config_ask_message, senderName, config.describe(this)),
                    getString(R.string.config_accept), getString(R.string.config_reject))) {
                return ControlServer.Response.of(403, "error", getString(R.string.config_rejected));
            }
        }

        final CountDownLatch applied = new CountDownLatch(1);
        runOnUiThread(() -> {
            applyConfig(config);
            applied.countDown();
        });
        try {
            applied.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {}
        DiagnosticsLog.event("Configuración cambiada desde " + sender.getHostAddress());

        JSONObject o = currentConfigJson();
        try {
            o.put("state", "ok");
        } catch (JSONException ignored) {}
        return new ControlServer.Response(200, o);
    }

    private void applyConfig(RemoteConfig config) {
        if (config.name != null) {
            receiverPrefs.setName(config.name);
            updateName(config.name);
            if (controlServer != null) {
                advertiser.start(config.name, receiverPrefs.getReceiverId(), controlServer.getPort());
            }
        }
        if (config.quality != null) {
            receiverPrefs.setQuality(config.quality);
        }
        if (config.fillScreen != null) {
            receiverPrefs.setFillScreen(config.fillScreen);
        }
        if (config.audioOnTv != null) {
            receiverPrefs.setAudioOnTv(config.audioOnTv);
        }
        if (config.takeover != null) {
            receiverPrefs.setTakeoverPolicy(config.takeover);
        }
        if (config.autostart != null) {
            receiverPrefs.setAutostart(config.autostart);
        }
        if (config.screensaver != null) {
            receiverPrefs.setScreensaverEnabled(config.screensaver);
            resetScreensaverTimer();
        }
        if (config.schedule != null) {
            receiverPrefs.setSchedule(config.schedule);
        }
        if (config.newAdminPin != null) {
            receiverPrefs.setAdminPin(config.newAdminPin);
        }
    }

    private JSONObject currentConfigJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", receiverPrefs.getName());
            o.put("quality", receiverPrefs.getQuality().name().toLowerCase(java.util.Locale.ROOT));
            o.put("audio", receiverPrefs.isAudioOnTv() ? "tv" : "pc");
            o.put("image", receiverPrefs.isFillScreen() ? "fill" : "fit");
            o.put("takeover", receiverPrefs.getTakeoverPolicy().name().toLowerCase(java.util.Locale.ROOT));
            o.put("autostart", receiverPrefs.isAutostart());
            o.put("screensaver", receiverPrefs.isScreensaverEnabled());
            o.put("adminPin", receiverPrefs.hasAdminPin());
        } catch (JSONException ignored) {}
        return o;
    }

    /** Shows a yes/no question on the TV and waits up to a minute for the answer. Not on the main thread. */
    private boolean askOnScreen(final String title, final String message, final String yes, final String no) {
        final CountDownLatch answered = new CountDownLatch(1);
        final boolean[] accepted = {false};
        final AlertDialog[] dialog = new AlertDialog[1];
        runOnUiThread(() -> {
            hideScreensaver();
            dialog[0] = new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(yes, (d, w) -> accepted[0] = true)
                    .setNegativeButton(no, null)
                    .setOnDismissListener(d -> answered.countDown())
                    .show();
            dialog[0].getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
        });
        try {
            if (!answered.await(60, TimeUnit.SECONDS)) {
                runOnUiThread(() -> {
                    if (dialog[0] != null) {
                        dialog[0].dismiss();
                    }
                });
                return false;
            }
        } catch (InterruptedException e) {
            return false;
        }
        return accepted[0];
    }

    // ---- Cast flow (worker thread) ----

    private void runCast(String host, int httpPort, String appName, String senderName) {
        String failure;
        try {
            showConnecting(getString(R.string.receiver_status_connecting, senderName));
            runOnUiThread(this::stopSlideshow);

            ComputerDetails pc = addOrRefresh(host, httpPort);
            if (pc == null) {
                finishWithError(getString(R.string.receiver_error_unreachable, host));
                return;
            }

            NvHTTP http = new NvHTTP(pc.activeAddress, pc.httpsPort, managerBinder.getUniqueId(),
                    pc.serverCert, PlatformBinding.getCryptoProvider(this));
            String serverInfo = http.getServerInfo(true);

            // A PC forgotten in "Equipos conectados" pairs again with a PIN, even though its
            // Sunshine still knows this TV (Sunshine cannot be told to forget it from here)
            boolean forgotten = receiverPrefs.getPcHistory().isForgotten(pc.uuid);
            if (forgotten || http.getPairState(serverInfo) != PairingManager.PairState.PAIRED) {
                String pin = PairingManager.generatePinString();
                synchronized (stateLock) {
                    state = State.PAIRING;
                    currentPin = pin;
                }
                showPairing(getString(R.string.receiver_status_pairing, senderName), pin);

                PairingManager pm = http.getPairingManager();
                PairingManager.PairState result;
                try {
                    result = pm.pair(serverInfo, pin);
                } finally {
                    synchronized (stateLock) {
                        currentPin = null;
                    }
                    rotateWebKey();
                }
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
            PcHistory history = receiverPrefs.getPcHistory();
            history.recordConnection(pc.uuid, senderName, System.currentTimeMillis());
            receiverPrefs.savePcHistory(history);
            synchronized (stateLock) {
                state = State.STREAMING;
                streamingHost = host;
                StreamHooks.screenMode = StreamHooks.MODE_LIVE;
                StreamHooks.resetApps();
                streamStartedAt = System.currentTimeMillis();
                usage.cast(UsageLog.date(streamStartedAt));
                receiverPrefs.setUsageLog(usage.toJson());
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    pinView.setVisibility(View.GONE);
                    closeSettings();
                    // A computer takes the screen: a phone showing its screen stops
                    MirrorActivity.stopCurrent();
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
                SlideKeys.reset();
                streamEnded();
                StreamHooks.screenMode = StreamHooks.MODE_LIVE;
                StreamHooks.resetApps();
            }
        }
    }

    // ---- UI helpers ----

    private void finishWithError(final String message) {
        synchronized (stateLock) {
            lastError = message;
            DiagnosticsLog.event(message);
            state = State.IDLE;
            streamingHost = null;
            SlideKeys.reset();
            streamEnded();
            currentPin = null;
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
                // Something happened: show the home screen again
                hideScreensaver();
                resetScreensaverTimer();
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
        if (screensaverName != null) {
            screensaverName.setText(name);
        }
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
        roomCode = RoomCode.fromIpv4(ip);
        if (ip == null) {
            addressView.setText(R.string.receiver_no_network);
            networkIcon.setAlpha(0.35f);
            ipPortView.setText(R.string.receiver_no_network_hint);
            roomCodeView.setVisibility(View.GONE);
        } else {
            addressView.setText(networkLabel());
            networkIcon.setAlpha(1f);
            ipPortView.setText(getString(R.string.receiver_ip_port, ip, port));
            roomCodeView.setText(getString(R.string.receiver_room_code, roomCode));
            roomCodeView.setVisibility(View.VISIBLE);
        }
        updateScreensaverText();
        updateQr();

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

    /** Shows the QR code for phones, or the cast icon while there is no network. Main thread only. */
    private void updateQr() {
        if (currentIp == null) {
            qrContent = null;
            qrFrame.setBackgroundResource(R.drawable.proyecta_logo_bg);
            int pad = Math.round(36 * getResources().getDisplayMetrics().density);
            qrFrame.setPadding(pad, pad, pad, pad);
            qrView.setImageResource(R.drawable.proyecta_ic_cast);
            return;
        }
        int port = controlServer != null ? controlServer.getPort() : ControlServer.DEFAULT_PORT;
        String content = "http://" + currentIp + ":" + port + "/?k=" + webKey;
        if (!content.equals(qrContent)) {
            qrContent = content;
            qrFrame.setBackgroundResource(R.drawable.proyecta_qr_bg);
            int pad = Math.round(10 * getResources().getDisplayMetrics().density);
            qrFrame.setPadding(pad, pad, pad, pad);
            qrView.setImageBitmap(createQr(content, 360));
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
                .setOnDismissListener(d -> refreshSettings())
                .show();
    }

    /** Opens the settings page, or redraws it with current values if it is already open. */
    private void showSettingsDialog() {
        if (settingsPanel.isOpen()) {
            settingsPanel.refresh();
        } else {
            settingsPanel.open(this::fillSettings, findViewById(R.id.tile_settings));
        }
    }

    /** A computer took the screen: once it is done, the TV shows the home screen again. */
    private void closeSettings() {
        if (settingsPanel != null && settingsPanel.isOpen()) {
            settingsPanel.close();
        }
    }

    /** Called from dialogs opened from the home screen too: only redraws an open page. */
    private void refreshSettings() {
        if (settingsPanel != null) {
            settingsPanel.refresh();
        }
    }

    private void fillSettings(SettingsPanel p) {
        ReceiverPrefs.Quality q = receiverPrefs.getQuality();
        String quality = getString(q == ReceiverPrefs.Quality.SMOOTH ? R.string.quality_smooth_short
                : q == ReceiverPrefs.Quality.SLOW_NETWORK ? R.string.quality_slow_network_short
                : R.string.quality_sharp_short);

        p.section(getString(R.string.section_picture));
        p.row(getString(R.string.tile_quality), getString(R.string.pref_quality_hint), quality, true,
                this::showQualityDialog);
        p.row(getString(R.string.pref_image), getString(R.string.pref_image_hint),
                getString(receiverPrefs.isFillScreen() ? R.string.image_fill_short : R.string.image_fit_short), false,
                () -> {
                    receiverPrefs.setFillScreen(!receiverPrefs.isFillScreen());
                    refreshSettings();
                });
        p.row(getString(R.string.pref_audio), null,
                getString(receiverPrefs.isAudioOnTv() ? R.string.audio_tv : R.string.audio_pc), false,
                () -> {
                    receiverPrefs.setAudioOnTv(!receiverPrefs.isAudioOnTv());
                    refreshSettings();
                });

        p.section(getString(R.string.section_casting));
        p.row(getString(R.string.devices_title), getString(R.string.pref_devices_hint),
                String.valueOf(pairedComputerCount()), true, this::showDevicesDialog);
        p.row(getString(R.string.pref_takeover), null,
                takeoverLabel(receiverPrefs.getTakeoverPolicy()), true, this::showTakeoverDialog);
        p.row(getString(R.string.pref_phone_trust), getString(R.string.pref_phone_trust_hint),
                phoneTrustLabels()[receiverPrefs.getPhoneTrust().ordinal()], true, this::showPhoneTrustDialog);
        p.row(getString(R.string.pref_schedule), getString(R.string.pref_schedule_hint), scheduleLabel(), true,
                this::showScheduleDialog);

        p.section(getString(R.string.section_this_tv));
        p.row(getString(R.string.pref_name), null, receiverPrefs.getName(), true, this::showRenameDialog);
        p.row(getString(R.string.diag_autostart), getString(R.string.pref_autostart_hint),
                autostartLabel(), false, this::toggleAutostart);
        p.row(getString(R.string.pref_screensaver), getString(R.string.pref_screensaver_hint),
                getString(receiverPrefs.isScreensaverEnabled() ? R.string.value_on : R.string.value_off), false,
                () -> {
                    receiverPrefs.setScreensaverEnabled(!receiverPrefs.isScreensaverEnabled());
                    resetScreensaverTimer();
                    refreshSettings();
                });

        // A tablet or Android box set up as a screen can switch to sending (not offered on TVs)
        if (!DeviceMode.isTelevision(this)) {
            p.row(getString(R.string.pref_use_as_sender), getString(R.string.pref_use_as_sender_hint), null, true,
                    this::useAsSender);
        }

        p.section(getString(R.string.section_security));
        p.row(getString(R.string.pref_admin_pin), getString(R.string.pref_admin_pin_hint),
                getString(receiverPrefs.hasAdminPin() ? R.string.value_on : R.string.value_off), true,
                this::showAdminPinDialog);

        p.section(getString(R.string.section_info));
        p.row(getString(R.string.settings_diagnostics), getString(R.string.pref_diagnostics_hint), null, true,
                this::showDiagnosticsDialog);
        p.row(getString(R.string.about_title), null, "v" + BuildConfig.VERSION_NAME, true, this::showAboutDialog);
        p.row(getString(R.string.update_check), getString(R.string.update_check_hint),
                availableUpdate != null ? "v" + availableUpdate.version : null, true, this::checkForUpdate);
    }

    // ---- Updating without a store (8.1) ----

    private volatile TvUpdater.Update availableUpdate;
    private android.content.BroadcastReceiver updateReceiver;

    private void checkForUpdate() {
        Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            TvUpdater.Update u = TvUpdater.check(BuildConfig.VERSION_NAME, BuildConfig.DEBUG);
            runOnUiThread(() -> {
                availableUpdate = u;
                refreshSettings();
                if (u == null) {
                    new AlertDialog.Builder(this)
                            .setMessage(getString(R.string.update_none, BuildConfig.VERSION_NAME))
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle(getString(R.string.update_available, u.version))
                        .setMessage(R.string.update_message)
                        .setPositiveButton(R.string.update_install, (d, w) -> installUpdate(u))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            });
        }, "ProyectaUpdateCheck").start();
    }

    private void installUpdate(final TvUpdater.Update u) {
        if (updateReceiver == null) {
            updateReceiver = TvUpdater.listen(this, message -> new AlertDialog.Builder(this)
                    .setTitle(R.string.update_failed)
                    .setMessage(getString(R.string.update_failed_detail, message))
                    .setPositiveButton(android.R.string.ok, null)
                    .show());
        }
        final AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.update_downloading, u.version))
                .setMessage("0 %")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            try {
                TvUpdater.install(this, u, (done, total) -> {
                    if (total > 0) {
                        final int pct = (int) (done * 100 / total);
                        runOnUiThread(() -> progress.setMessage(pct + " %"));
                    }
                });
                runOnUiThread(progress::dismiss);
            } catch (IOException e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.update_failed)
                            .setMessage(getString(R.string.update_failed_detail, String.valueOf(e.getMessage())))
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                });
            }
        }, "ProyectaUpdate").start();
    }

    private void useAsSender() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_use_as_sender)
                .setMessage(R.string.pref_use_as_sender_confirm)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    DeviceMode.set(this, DeviceMode.Mode.SENDER);
                    startActivity(new Intent(this, SenderActivity.class));
                    finish();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private int pairedComputerCount() {
        ComputerDatabaseManager db = new ComputerDatabaseManager(this);
        try {
            return db.getAllComputers().size();
        } finally {
            db.close();
        }
    }

    private void showAboutDialog() {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.about_title))
                .setMessage(getString(R.string.about_message, BuildConfig.VERSION_NAME))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private String takeoverLabel(ReceiverPrefs.TakeoverPolicy policy) {
        switch (policy) {
            case NEVER:
                return getString(R.string.takeover_never);
            case ALWAYS:
                return getString(R.string.takeover_always);
            case ASK:
            default:
                return getString(R.string.takeover_ask);
        }
    }

    private String[] phoneTrustLabels() {
        return new String[]{
                getString(R.string.phone_trust_ask),
                getString(R.string.phone_trust_day),
                getString(R.string.phone_trust_always),
        };
    }

    private void showPhoneTrustDialog() {
        final ReceiverPrefs.PhoneTrust[] values = ReceiverPrefs.PhoneTrust.values();
        new AlertDialog.Builder(this)
                .setTitle(R.string.pref_phone_trust)
                .setSingleChoiceItems(phoneTrustLabels(), receiverPrefs.getPhoneTrust().ordinal(), (dialog, which) -> {
                    receiverPrefs.setPhoneTrust(values[which]);
                    dialog.dismiss();
                    showSettingsDialog();
                })
                .show();
    }

    private void showTakeoverDialog() {
        final ReceiverPrefs.TakeoverPolicy[] values = ReceiverPrefs.TakeoverPolicy.values();
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            labels[i] = takeoverLabel(values[i]);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.takeover_ask_title)
                .setSingleChoiceItems(labels, receiverPrefs.getTakeoverPolicy().ordinal(), (dialog, which) -> {
                    receiverPrefs.setTakeoverPolicy(values[which]);
                    dialog.dismiss();
                    showSettingsDialog();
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
                .setOnDismissListener(d -> refreshSettings())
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
        final PcHistory history = receiverPrefs.getPcHistory();
        // Last connected first; PCs that never showed their screen at the end
        java.util.Collections.sort(computers, (a, b) -> Long.compare(lastConnected(history, b), lastConnected(history, a)));

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.devices_title)
                .setPositiveButton(android.R.string.ok, null);
        if (computers.isEmpty()) {
            builder.setMessage(R.string.devices_empty);
        } else {
            String[] rows = new String[computers.size()];
            for (int i = 0; i < rows.length; i++) {
                rows[i] = deviceRow(computers.get(i), history);
            }
            builder.setItems(rows, (dialog, which) -> confirmForget(computers.get(which), history));
        }
        builder.setOnDismissListener(d -> refreshSettings());
        builder.show();
    }

    private static long lastConnected(PcHistory history, ComputerDetails c) {
        PcHistory.Entry e = history.get(c.uuid);
        return e != null ? e.lastConnected : 0;
    }

    /** "AULA-PC (192.168.1.20)\nEmparejado · última conexión hoy 10:32" */
    private String deviceRow(ComputerDetails c, PcHistory history) {
        PcHistory.Entry e = history.get(c.uuid);
        String name = e != null && !e.sender.isEmpty() ? e.sender : c.name;
        String address = c.manualAddress != null ? c.manualAddress.address
                : c.localAddress != null ? c.localAddress.address : "";
        String title = address.isEmpty() ? name : name + "  (" + address + ")";
        String status = getString(c.serverCert != null ? R.string.devices_paired : R.string.devices_not_paired);
        String last = e != null && e.lastConnected > 0
                ? getString(R.string.devices_last, friendlyTime(e.lastConnected))
                : getString(R.string.devices_never);
        return title + "\n" + status + " · " + last;
    }

    /** "hoy 10:32", "ayer 15:05" or the date. */
    private String friendlyTime(long millis) {
        java.util.Calendar then = java.util.Calendar.getInstance();
        then.setTimeInMillis(millis);
        java.util.Calendar today = java.util.Calendar.getInstance();
        String time = android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(millis));
        if (sameDay(then, today)) {
            return getString(R.string.devices_today, time);
        }
        today.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (sameDay(then, today)) {
            return getString(R.string.devices_yesterday, time);
        }
        return android.text.format.DateFormat.getDateFormat(this).format(new java.util.Date(millis));
    }

    private static boolean sameDay(java.util.Calendar a, java.util.Calendar b) {
        return a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
                && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private void confirmForget(final ComputerDetails computer, final PcHistory history) {
        PcHistory.Entry e = history.get(computer.uuid);
        String name = e != null && !e.sender.isEmpty() ? e.sender : computer.name;
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.devices_forget, name))
                .setPositiveButton(R.string.devices_forget_button, (dialog, which) -> {
                    history.forget(computer.uuid);
                    receiverPrefs.savePcHistory(history);
                    // Its key for showing files goes too
                    receiverPrefs.removeShowTokens(name);
                    receiverPrefs.removeShowTokens(computer.name);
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
                    DiagnosticsLog.event("Forgot PC " + name);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> refreshSettings())
                .show();
    }

    // ---- Network name ----

    /** "Cable", the Wi-Fi network name, or "Wi-Fi" when Android does not share the name. */
    private String networkLabel() {
        if (isEthernet()) {
            return getString(R.string.net_ethernet);
        }
        String ssid = NetworkNames.wifiName(this);
        return ssid != null ? ssid : getString(R.string.net_wifi);
    }

    /** The Wi-Fi name needs the location permission; explain why before Android asks. */
    private void maybeAskLocationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || receiverPrefs.wasLocationAsked()
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || isEthernet()) {
            return;
        }
        receiverPrefs.setLocationAsked();
        new AlertDialog.Builder(this)
                .setTitle(R.string.location_title)
                .setMessage(R.string.location_message)
                .setPositiveButton(R.string.location_continue, (d, w) -> requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION))
                .setNegativeButton(R.string.location_skip, null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_LOCATION) {
            refreshAddress();
        }
    }

    // ---- Screen saver ----

    private final Runnable screensaverStart = this::showScreensaver;

    private final Runnable screensaverMove = new Runnable() {
        @Override
        public void run() {
            if (screensaver.getVisibility() != View.VISIBLE) {
                return;
            }
            int maxX = Math.max(0, screensaver.getWidth() - screensaverCard.getWidth());
            int maxY = Math.max(0, screensaver.getHeight() - screensaverCard.getHeight());
            screensaverCard.animate()
                    .x(maxX == 0 ? 0 : random.nextInt(maxX))
                    .y(maxY == 0 ? 0 : random.nextInt(maxY))
                    .setDuration(2000)
                    .start();
            mainHandler.postDelayed(this, SCREENSAVER_MOVE_MS);
        }
    };

    private void buildScreensaver() {
        float d = getResources().getDisplayMetrics().density;
        screensaver = new FrameLayout(this);
        screensaver.setBackgroundColor(0xFF000000);
        screensaver.setVisibility(View.GONE);

        screensaverCard = new LinearLayout(this);
        screensaverCard.setOrientation(LinearLayout.VERTICAL);
        screensaverCard.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Math.round(24 * d);
        screensaverCard.setPadding(pad, pad, pad, pad);

        screensaverName = new TextView(this);
        screensaverName.setTextColor(0xFFB8C0C8);
        screensaverName.setTextSize(28);
        screensaverName.setTypeface(screensaverName.getTypeface(), android.graphics.Typeface.BOLD);
        screensaverCard.addView(screensaverName);

        screensaverDetail = new TextView(this);
        screensaverDetail.setTextColor(0xFF6B7580);
        screensaverDetail.setTextSize(16);
        screensaverDetail.setGravity(Gravity.CENTER_HORIZONTAL);
        screensaverCard.addView(screensaverDetail);

        screensaver.addView(screensaverCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addContentView(screensaver, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void updateScreensaverText() {
        if (screensaverDetail == null) {
            return;
        }
        String detail = getString(R.string.screensaver_hint);
        if (roomCode != null) {
            detail = getString(R.string.receiver_room_code, roomCode) + "\n" + detail;
        }
        screensaverDetail.setText(detail);
    }

    /** Restarts the countdown to the screen saver. Main thread only. */
    private void resetScreensaverTimer() {
        mainHandler.removeCallbacks(screensaverStart);
        if (resumed && receiverPrefs.isScreensaverEnabled()) {
            mainHandler.postDelayed(screensaverStart, SCREENSAVER_DELAY_MS);
        }
    }

    private void showScreensaver() {
        synchronized (stateLock) {
            if (!resumed || state != State.IDLE) {
                return;
            }
        }
        screensaverName.setText(receiverPrefs.getName());
        updateScreensaverText();
        screensaver.setVisibility(View.VISIBLE);
        screensaver.bringToFront();
        mainHandler.removeCallbacks(screensaverMove);
        mainHandler.post(screensaverMove);
    }

    private void hideScreensaver() {
        if (screensaver == null) {
            return;
        }
        mainHandler.removeCallbacks(screensaverMove);
        screensaver.setVisibility(View.GONE);
    }

    // ---- Administrator PIN ----

    /** Runs the action right away, or after the administrator PIN when one is set. */
    private void requireAdmin(final Runnable action) {
        if (!receiverPrefs.hasAdminPin() || System.currentTimeMillis() < adminUnlockedUntil) {
            action.run();
            return;
        }
        final EditText input = pinInput();
        new AlertDialog.Builder(this)
                .setTitle(R.string.admin_enter_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    if (receiverPrefs.checkAdminPin(input.getText().toString().trim())) {
                        adminUnlockedUntil = System.currentTimeMillis() + ADMIN_UNLOCK_MS;
                        action.run();
                    } else {
                        Toast.makeText(this, R.string.admin_wrong, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private EditText pinInput() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setMaxLines(1);
        return input;
    }

    private void showAdminPinDialog() {
        if (!receiverPrefs.hasAdminPin()) {
            askNewAdminPin();
            return;
        }
        String[] items = {getString(R.string.admin_change), getString(R.string.admin_remove)};
        new AlertDialog.Builder(this)
                .setTitle(R.string.admin_enter_title)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        askNewAdminPin();
                    } else {
                        receiverPrefs.setAdminPin(null);
                        showSettingsDialog();
                    }
                })
                .show();
    }

    private void askNewAdminPin() {
        final EditText input = pinInput();
        new AlertDialog.Builder(this)
                .setTitle(R.string.admin_set_title)
                .setMessage(R.string.admin_set_hint)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String pin = input.getText().toString().trim();
                    if (ReceiverPrefs.isValidAdminPin(pin)) {
                        receiverPrefs.setAdminPin(pin);
                        adminUnlockedUntil = System.currentTimeMillis() + ADMIN_UNLOCK_MS;
                        showSettingsDialog();
                    } else {
                        Toast.makeText(this, R.string.admin_invalid, Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---- Autostart ----

    private void toggleAutostart() {
        boolean on = !receiverPrefs.isAutostart();
        receiverPrefs.setAutostart(on);
        if (on && !BootReceiver.canStartFromBackground(this)) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (android.content.ActivityNotFoundException e) {
                // Many TVs leave this screen out: explain the alternative
                new AlertDialog.Builder(this)
                        .setTitle(R.string.autostart_permission_title)
                        .setMessage(getString(R.string.autostart_permission_message, getPackageName()))
                        .setPositiveButton(android.R.string.ok, (d, w) -> showSettingsDialog())
                        .show();
                return;
            }
        }
        showSettingsDialog();
    }

    private String autostartLabel() {
        if (!receiverPrefs.isAutostart()) {
            return getString(R.string.value_off);
        }
        return getString(BootReceiver.canStartFromBackground(this) ? R.string.value_on : R.string.value_on_needs_permission);
    }

    // ---- Diagnostics ----

    private void showDiagnosticsDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.diagnostics_title)
                .setMessage(diagnosticsText())
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.diagnostics_refresh, (d, w) -> {
                    refreshAddress();
                    showDiagnosticsDialog();
                })
                .show();
    }

    private String diagnosticsText() {
        int port = controlServer != null ? controlServer.getPort() : ControlServer.DEFAULT_PORT;
        String mdns;
        switch (advertiser.getStatus()) {
            case REGISTERED:
                mdns = getString(R.string.diag_mdns_registered, advertiser.getRegisteredName());
                break;
            case REGISTERING:
                mdns = getString(R.string.diag_mdns_registering);
                break;
            case FAILED:
                mdns = getString(R.string.diag_mdns_failed);
                break;
            default:
                mdns = getString(R.string.diag_mdns_stopped);
                break;
        }
        String stateName;
        synchronized (stateLock) {
            stateName = state.name().toLowerCase(java.util.Locale.ROOT);
        }
        StringBuilder sb = new StringBuilder();
        line(sb, R.string.diag_name, receiverPrefs.getName());
        line(sb, R.string.diag_network, currentIp == null ? getString(R.string.receiver_no_network) : networkLabel());
        line(sb, R.string.diag_ip, (currentIp != null ? currentIp : "-") + " : " + port);
        line(sb, R.string.diag_code, roomCode != null ? roomCode : "-");
        line(sb, R.string.diag_server, getString(controlServer != null ? R.string.diag_running : R.string.diag_stopped));
        line(sb, R.string.diag_mdns, mdns);
        line(sb, R.string.diag_state, stateName);
        line(sb, R.string.diag_autostart, autostartLabel());
        line(sb, R.string.pref_schedule, scheduleLabel());
        UsageLog.Day week = usage.total(UsageLog.lastDays(System.currentTimeMillis(), 7));
        line(sb, R.string.diag_usage, getString(R.string.diag_usage_value, week.casts, week.minutes, week.shows));
        String last = DiagnosticsLog.lastEvent();
        VideoDecoders.Support avc = VideoDecoders.avc();
        VideoDecoders.Support hevc = VideoDecoders.hevc();
        boolean busy;
        synchronized (stateLock) {
            busy = state != State.IDLE || MirrorActivity.State.active;
        }
        String tried = busy ? getString(R.string.diag_decoders_busy)
                : getString(R.string.diag_decoders_tried, VideoDecoders.tryAtOnce(4));
        line(sb, R.string.diag_decoders, getString(R.string.diag_decoders_value, avc.instances,
                avc.maxWidth, avc.maxHeight, hevc.instances, tried));
        line(sb, R.string.diag_last_event, last != null ? last : getString(R.string.diag_none));
        sb.append('\n').append(getString(R.string.diag_requests)).append(":\n");
        List<String> entries = DiagnosticsLog.entries();
        if (entries.isEmpty()) {
            sb.append(getString(R.string.diag_none));
        }
        for (String e : entries) {
            sb.append(e).append('\n');
        }
        return sb.toString();
    }

    private void line(StringBuilder sb, int label, String value) {
        sb.append(getString(label)).append(": ").append(value).append('\n');
    }
}
