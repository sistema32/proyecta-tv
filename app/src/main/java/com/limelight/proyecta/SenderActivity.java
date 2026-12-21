package com.limelight.proyecta;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.BuildConfig;
import com.limelight.R;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Proyecta on a phone or tablet: pick a TV and show photos, videos, PDF files or a photo taken
 * right now on it, then move through them from the phone. Also opens from "Share → Proyecta"
 * in other apps. Uses the same requests as the Windows app (PROTOCOL.md, "Mostrar archivos").
 */
public class SenderActivity extends Activity implements TvFinder.Listener {
    private static final int REQ_MEDIA = 1;
    private static final int REQ_PDF = 2;
    private static final int REQ_CAMERA = 3;
    /** Files added to the slideshow on screen. */
    private static final int REQ_ADD = 40;
    private static final int REQ_QR = 4;
    private static final int PERM_QR = 10;
    private static final int PERM_PHOTO = 11;
    private static final int PERM_LIVE = 12;
    private static final int PERM_NOTIFY = 13;
    private static final int REQ_MIRROR = 50;
    /** The TV's answer to a screen mirror, until Android's capture permission comes back. */
    private ProyectaClient.Answer mirrorAnswer;
    private SenderTvs.Tv mirrorTv;
    private static final long POLL_MS = 1500;

    private enum Screen { HOME, TV, SENDING, CONTROL, REMOTE }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private SenderPrefs prefs;
    private SenderTvs tvs;
    private TvFinder finder;
    private SenderUi ui;
    private LinearLayout column;
    private ScrollView scroll;
    private SettingsPanel settings;
    private View settingsButton;

    private Screen screen = Screen.HOME;
    private SenderTvs.Tv selected;
    private List<Uri> pending;
    private SenderLinks.Target connecting;
    private LinearLayout tvList;

    // Sending and controlling a presentation
    private volatile boolean cancelled;
    /** The files being sent go into the slideshow on screen. */
    private boolean appending;
    private ProyectaClient client;
    private String session;
    private TextView statusText;
    private TextView detailText;
    private ProgressBar progress;
    private TextView counterText;
    private TextView ofText;
    private View searchSpinner;
    private TextView pauseButton;
    private boolean paused;

    private final Runnable poll = this::pollShow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new SenderPrefs(this);
        tvs = prefs.loadTvs();
        ui = new SenderUi(this);
        finder = new TvFinder(this, this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(SenderUi.BACKGROUND);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout center = new LinearLayout(this);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(28));
        center.addView(column, new LinearLayout.LayoutParams(columnWidth(), ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addView(center, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        settings = new SettingsPanel(this);
        root.addView(settings, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        SenderUi.fitSystemBars(root);

        takeShared(getIntent());
        showHome();
        demo(getIntent());
    }

    /**
     * Debug builds only: opens a screen with made-up data, so CI can take screenshots of every
     * screen without a second device (adb shell am start ... --es demo tv|sending|control).
     */
    private void demo(Intent intent) {
        String which = intent != null ? intent.getStringExtra("demo") : null;
        if (!BuildConfig.DEBUG || which == null) {
            return;
        }
        if (which.equals("send")) {
            demoSend(intent.getStringExtra("tv"), intent.getStringExtra("token"));
            return;
        }
        SenderTvs.Tv tv = tvs.seen("demo", "Sala 3", "192.168.1.50", ControlServer.DEFAULT_PORT, "idle", false);
        selected = tv;
        switch (which) {
            case "tv":
                showTv();
                break;
            case "sending":
                buildSendingScreen();
                statusText.setText(getString(R.string.sender_uploading, 2, 5));
                detailText.setText("guia-fracciones.pdf");
                progress.setIndeterminate(false);
                progress.setProgress(430);
                break;
            case "remote":
                showRemote();
                break;
            case "control":
                showControl();
                counterText.setText("3");
                ofText.setText(getString(R.string.sender_of, 12));
                break;
            default:
                break;
        }
    }

    /**
     * Debug builds only, for CI: sends a picture drawn here to the TV at address (the TV app on
     * the same emulator), through the same code as a photo from the gallery.
     */
    private void demoSend(String address, String token) {
        if (address == null) {
            return;
        }
        SenderTvs.Tv tv = tvs.seen("ci", "TV de prueba", address, ControlServer.DEFAULT_PORT, "idle", false);
        tv.token = token != null ? token : "";
        selected = tv;
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        c.drawColor(0xFF1B5E20);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(72);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        c.drawText("Enviado desde el celular", 640, 380, p);
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(PhotoProvider.photoFile(this))) {
            b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
        } catch (IOException e) {
            message(e.toString());
            return;
        } finally {
            b.recycle();
        }
        List<Uri> uris = new ArrayList<>();
        uris.add(PhotoProvider.photoUri(this));
        startSend(uris);
    }

    /** At most 560dp wide, so a tablet shows a column instead of stretched cards. */
    private int columnWidth() {
        float d = getResources().getDisplayMetrics().density;
        float widthDp = getResources().getDisplayMetrics().widthPixels / d;
        return widthDp > 600 ? ui.dp(560) : ViewGroup.LayoutParams.MATCH_PARENT;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (BuildConfig.DEBUG && intent.getStringExtra("demo") != null) {
            showHome();
            demo(intent);
            return;
        }
        if (takeShared(intent) && (screen == Screen.HOME || screen == Screen.TV)) {
            if (screen == Screen.TV && selected != null) {
                sendPending();
            } else {
                showHome();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        int ended = MirrorService.State.ended;
        if (ended != 0 && !MirrorService.State.active) {
            MirrorService.State.ended = 0;
            message(getString(ended));
        }
        if (screen == Screen.TV) {
            // The "stop sharing" button follows the mirror
            showTv();
        }
        if (screen == Screen.HOME) {
            lookForTvs();
        }
        if (screen == Screen.CONTROL) {
            main.removeCallbacks(poll);
            main.post(poll);
        }
    }

    @Override
    protected void onPause() {
        finder.stop();
        main.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        finder.shutdown();
        work.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** "Share → Proyecta" from another app: keeps the files until a TV is chosen. */
    private boolean takeShared(Intent intent) {
        if (intent == null) {
            return false;
        }
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                uris.add(uri);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) {
                uris.addAll(list);
            }
        }
        if (uris.isEmpty()) {
            return false;
        }
        pending = uris;
        return true;
    }

    // ---- Home: choose a TV ----

    private void showHome() {
        screen = Screen.HOME;
        selected = null;
        main.removeCallbacks(poll);
        column.removeAllViews();
        column.addView(topBar(null), SenderUi.matchWidth(ui.dp(18)));

        String sub = pending != null
                ? getResources().getQuantityString(R.plurals.sender_home_pending, pending.size(), pending.size())
                : getString(R.string.sender_hero_subtitle);
        column.addView(ui.hero(getString(R.string.sender_home_title), sub, R.drawable.proyecta_ic_cast),
                SenderUi.matchWidth(0));

        searchSpinner = ui.spinner(SenderUi.SECONDARY, 16);
        column.addView(ui.section(getString(R.string.sender_section_nearby), searchSpinner));
        final View spinner = searchSpinner;
        main.postDelayed(() -> spinner.setVisibility(View.INVISIBLE), 12000);
        tvList = new LinearLayout(this);
        tvList.setOrientation(LinearLayout.VERTICAL);
        column.addView(tvList, SenderUi.matchWidth(0));
        renderTvs();

        column.addView(ui.section(getString(R.string.sender_section_other)));
        column.addView(ui.pair(
                ui.tile(getString(R.string.sender_scan_short), getString(R.string.sender_scan_short_detail),
                        R.drawable.proyecta_ic_qr, SenderUi.PURPLE, v -> scanQr()),
                ui.tile(getString(R.string.sender_code_short), getString(R.string.sender_code_short_detail),
                        R.drawable.proyecta_ic_keyboard, SenderUi.BLUE, v -> typeCode())),
                SenderUi.matchWidth(ui.dp(16)));
        column.addView(ui.note(getString(R.string.sender_share_tip), R.drawable.proyecta_ic_photos),
                SenderUi.matchWidth(0));

        scroll.scrollTo(0, 0);
        lookForTvs();
    }

    /** Logo and name with the settings button, or a back button on the inner screens. */
    private View topBar(View.OnClickListener back) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        if (back != null) {
            bar.addView(ui.iconButton(R.drawable.proyecta_ic_back, getString(R.string.sender_back_tvs), back));
            TextView label = ui.strong(getString(R.string.sender_back_tvs), 16, SenderUi.SECONDARY);
            label.setPadding(ui.dp(12), 0, 0, 0);
            bar.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return bar;
        }
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.proyecta_ic_cast);
        logo.setBackgroundResource(R.drawable.proyecta_logo_bg);
        logo.setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7));
        bar.addView(logo, new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));
        TextView app = ui.text(getString(R.string.sender_app_name), 20, SenderUi.WHITE);
        app.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams appLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        appLp.leftMargin = ui.dp(12);
        bar.addView(app, appLp);
        settingsButton = ui.iconButton(R.drawable.ic_settings, getString(R.string.receiver_settings), v -> openSettings());
        bar.addView(settingsButton);
        return bar;
    }

    private void lookForTvs() {
        finder.start();
        for (SenderTvs.Tv tv : tvs.ordered()) {
            if (!tv.address.isEmpty()) {
                finder.probe(tv.address, tv.port, true);
            }
        }
    }

    private void renderTvs() {
        if (tvList == null || screen != Screen.HOME) {
            return;
        }
        tvList.removeAllViews();
        List<SenderTvs.Tv> list = tvs.ordered();
        if (list.isEmpty()) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(ui.rounded(SenderUi.SURFACE, 20));
            card.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18));
            card.addView(ui.spinner(SenderUi.BLUE, 28));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(ui.strong(getString(R.string.sender_searching), 16, SenderUi.WHITE));
            TextView hint = ui.text(getString(R.string.sender_searching_hint), 14, SenderUi.SECONDARY);
            hint.setPadding(0, ui.dp(2), 0, 0);
            texts.addView(hint);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = ui.dp(16);
            card.addView(texts, lp);
            tvList.addView(card, SenderUi.matchWidth(0));
            return;
        }
        SenderTvs.Tv recent = null;
        for (SenderTvs.Tv tv : list) {
            if (tv.lastUsed > 0 && (recent == null || tv.lastUsed > recent.lastUsed)) {
                recent = tv;
            }
        }
        for (final SenderTvs.Tv tv : list) {
            LinearLayout card = new LinearLayout(this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setMinimumHeight(ui.dp(80));
            card.setPadding(ui.dp(14), ui.dp(14), ui.dp(16), ui.dp(14));
            ui.makeTouchable(card, SenderUi.SURFACE, 20, 0, v -> selectTv(tv));
            card.setOnLongClickListener(v -> {
                confirmForget(tv);
                return true;
            });
            card.addView(ui.iconBox(R.drawable.proyecta_ic_tv, tv.online ? SenderUi.GREEN : SenderUi.GRAY, 48));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(ui.strong(tv.name.isEmpty() ? tv.address : tv.name, 17, SenderUi.WHITE));
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, ui.dp(4), 0, 0);
            line.addView(tvStatus(tv));
            if (tv.online) {
                line.addView(ui.text("  ·  " + tv.address, 13, SenderUi.SECONDARY));
            }
            texts.addView(line);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = ui.dp(14);
            card.addView(texts, lp);
            if (tv == recent) {
                card.addView(ui.pill(getString(R.string.sender_last_used), SenderUi.BLUE));
            }
            card.addView(ui.chevron());
            tvList.addView(card, SenderUi.matchWidth(ui.dp(10)));
        }
    }

    private View tvStatus(SenderTvs.Tv tv) {
        if (!tv.online) {
            return ui.status(getString(R.string.sender_tv_offline), SenderUi.GRAY);
        }
        if ("streaming".equals(tv.state)) {
            return ui.status(getString(R.string.sender_tv_streaming), SenderUi.ORANGE);
        }
        if (tv.showing) {
            return ui.status(getString(R.string.sender_tv_showing), SenderUi.ORANGE);
        }
        return ui.status(getString(R.string.sender_tv_free), SenderUi.GREEN);
    }



    private void confirmForget(final SenderTvs.Tv tv) {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.sender_forget_tv, tv.name.isEmpty() ? tv.address : tv.name))
                .setPositiveButton(R.string.devices_forget_button, (d, w) -> {
                    tvs.forget(tv);
                    prefs.saveTvs(tvs);
                    renderTvs();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    public void onTv(String id, String name, String address, int port, JSONObject info) {
        SenderTvs.Tv tv = tvs.seen(id, name, address, port, info.optString("state", ""), info.has("show"));
        if (tv.lastUsed > 0) {
            prefs.saveTvs(tvs);
        }
        renderTvs();
        if (connecting != null && connecting.address.equals(address) && connecting.port == port) {
            connecting = null;
            if (screen == Screen.HOME) {
                selectTv(tv);
            }
        }
    }

    @Override
    public void onNoAnswer(String address, int port) {
        SenderTvs.Tv tv = tvs.find("", address, port);
        if (tv != null) {
            tv.online = false;
        }
        renderTvs();
        if (connecting != null && connecting.address.equals(address) && connecting.port == port) {
            connecting = null;
            message(getString(R.string.sender_no_answer, address));
        }
    }

    private void connectTo(SenderLinks.Target target) {
        connecting = target;
        Toast.makeText(this, R.string.sender_connecting, Toast.LENGTH_SHORT).show();
        finder.probe(target.address, target.port, true);
    }

    private void scanQr() {
        if (needsCamera(PERM_QR)) {
            return;
        }
        try {
            startActivityForResult(new Intent(this, QrScanActivity.class), REQ_QR);
        } catch (ActivityNotFoundException e) {
            message(getString(R.string.sender_no_camera));
        }
    }

    private void typeCode() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHint("K7-4F");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_type_code)
                .setMessage(R.string.sender_type_code_message)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String ownIp = TvFinder.localIpv4();
                    if (ownIp == null) {
                        message(getString(R.string.sender_no_network));
                        return;
                    }
                    SenderLinks.Target t = SenderLinks.fromRoomCode(input.getText().toString(), ownIp);
                    if (t == null) {
                        message(getString(R.string.sender_bad_code));
                    } else {
                        connectTo(t);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---- A TV: choose what to show ----

    private void selectTv(SenderTvs.Tv tv) {
        selected = tv;
        if (pending != null && !pending.isEmpty()) {
            sendPending();
        } else {
            showTv();
        }
    }

    private void sendPending() {
        List<Uri> uris = pending;
        pending = null;
        startSend(uris);
    }

    private void showTv() {
        screen = Screen.TV;
        main.removeCallbacks(poll);
        column.removeAllViews();
        column.addView(topBar(v -> showHome()), SenderUi.matchWidth(ui.dp(20)));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.iconBox(R.drawable.proyecta_ic_tv, selected.online ? SenderUi.GREEN : SenderUi.GRAY, 60));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = ui.title(selected.name.isEmpty() ? selected.address : selected.name);
        name.setTextSize(24);
        texts.addView(name);
        View status = tvStatus(selected);
        status.setPadding(0, ui.dp(4), 0, 0);
        texts.addView(status);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = ui.dp(16);
        head.addView(texts, lp);
        column.addView(head, SenderUi.matchWidth(0));

        column.addView(ui.section(getString(R.string.sender_section_what)));
        View media = ui.actionCard(getString(R.string.sender_media), getString(R.string.sender_media_detail),
                R.drawable.proyecta_ic_photos, SenderUi.BLUE, v -> pickMedia());
        media.setMinimumHeight(ui.dp(92));
        column.addView(media, SenderUi.matchWidth(ui.dp(12)));
        column.addView(ui.pair(
                ui.tile(getString(R.string.sender_pdf), getString(R.string.sender_pdf_detail),
                        R.drawable.proyecta_ic_pdf, SenderUi.ORANGE, v -> pickPdf()),
                ui.tile(getString(R.string.sender_photo), getString(R.string.sender_photo_detail_short),
                        R.drawable.proyecta_ic_camera, SenderUi.GREEN, v -> takePhoto())),
                SenderUi.matchWidth(ui.dp(16)));
        column.addView(ui.section(getString(R.string.sender_section_live)));
        if (MirrorService.State.active) {
            column.addView(ui.button(getString(R.string.mirror_stop_named,
                    MirrorService.State.tvName != null ? MirrorService.State.tvName : ""), SenderUi.RED, true,
                    v -> stopMirror()), SenderUi.matchWidth(ui.dp(12)));
        }
        column.addView(ui.pair(
                ui.tile(getString(R.string.sender_mirror), getString(R.string.sender_mirror_detail),
                        R.drawable.proyecta_ic_mirror, SenderUi.GREEN, v -> startMirror(MirrorActivity.KIND_SCREEN)),
                ui.tile(getString(R.string.sender_live_camera), getString(R.string.sender_live_camera_detail),
                        R.drawable.proyecta_ic_livecam, SenderUi.ORANGE, v -> startMirror(MirrorActivity.KIND_CAMERA))),
                SenderUi.matchWidth(ui.dp(16)));
        column.addView(ui.section(getString(R.string.sender_section_class)));
        column.addView(ui.pair(
                ui.tile(getString(R.string.sender_timer), getString(R.string.sender_timer_detail),
                        R.drawable.proyecta_ic_timer, SenderUi.PURPLE, v -> overlayMenu()),
                ui.tile(getString(R.string.sender_pc_slides), getString(R.string.sender_pc_slides_detail),
                        R.drawable.proyecta_ic_slides, SenderUi.BLUE, v -> showRemote())),
                SenderUi.matchWidth(ui.dp(16)));
        column.addView(ui.note(getString(R.string.sender_first_time_hint), R.drawable.proyecta_ic_tv),
                SenderUi.matchWidth(0));
        scroll.scrollTo(0, 0);
    }

    // ---- Timer and message on the TV ----

    private static final int[] TIMER_MINUTES = {1, 3, 5, 10, 15, 30};
    /** A message from the phone stays on the TV this long. */
    private static final int MESSAGE_SECONDS = 60;

    private void overlayMenu() {
        final int presets = TIMER_MINUTES.length;
        String[] items = new String[presets + 4];
        for (int i = 0; i < presets; i++) {
            items[i] = getResources().getQuantityString(R.plurals.sender_minutes, TIMER_MINUTES[i], TIMER_MINUTES[i]);
        }
        items[presets] = getString(R.string.sender_timer_other);
        items[presets + 1] = getString(R.string.sender_message_write);
        items[presets + 2] = getString(R.string.sender_timer_clear);
        items[presets + 3] = getString(R.string.sender_message_clear);
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_timer)
                .setItems(items, (d, which) -> {
                    if (which < presets) {
                        sendOverlay(TIMER_MINUTES[which] * 60, null);
                    } else if (which == presets) {
                        askMinutes();
                    } else if (which == presets + 1) {
                        askMessage();
                    } else if (which == presets + 2) {
                        sendOverlay(0, null);
                    } else {
                        sendOverlay(null, "");
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void askMinutes() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("20");
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_timer_other)
                .setMessage(R.string.sender_timer_other_hint)
                .setView(input)
                .setPositiveButton(R.string.sender_timer_start, (d, w) -> {
                    int minutes;
                    try {
                        minutes = Integer.parseInt(input.getText().toString().trim());
                    } catch (NumberFormatException e) {
                        return;
                    }
                    if (minutes >= 1 && minutes <= OverlayState.MAX_TIMER_SECONDS / 60) {
                        sendOverlay(minutes * 60, null);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void askMessage() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(OverlayState.MAX_MESSAGE_CHARS)});
        input.setHint(R.string.sender_message_example);
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_message_write)
                .setView(input)
                .setPositiveButton(R.string.sender_message_show, (d, w) -> {
                    String text = input.getText().toString().trim();
                    if (!text.isEmpty()) {
                        sendOverlay(null, text);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void sendOverlay(final Integer timerSeconds, final String text) {
        final SenderTvs.Tv tv = selected;
        if (tv == null) {
            return;
        }
        if (tv.token.isEmpty()) {
            Toast.makeText(this, R.string.sender_accept_on_tv, Toast.LENGTH_LONG).show();
        }
        final String token = tv.token;
        final String name = prefs.getName();
        work.execute(() -> {
            ProyectaClient.Answer a = new ProyectaClient(tv.address, tv.port)
                    .overlay(name, token, timerSeconds, text, MESSAGE_SECONDS);
            main.post(() -> {
                if (!a.ok()) {
                    message(a.status == 403 ? getString(R.string.overlay_rejected) : explain(a));
                    return;
                }
                String newToken = a.body.optString("token", "");
                if (!newToken.isEmpty()) {
                    tv.token = newToken;
                }
                tvs.used(tv, System.currentTimeMillis());
                prefs.saveTvs(tvs);
                Toast.makeText(this, R.string.sender_overlay_done, Toast.LENGTH_SHORT).show();
            });
        });
    }

    // ---- The computer's slides ----

    private void showRemote() {
        screen = Screen.REMOTE;
        main.removeCallbacks(poll);
        column.removeAllViews();
        column.addView(topBar(v -> showTv()), SenderUi.matchWidth(ui.dp(20)));
        TextView title = ui.title(getString(R.string.sender_pc_slides));
        title.setTextSize(24);
        column.addView(title, SenderUi.matchWidth(ui.dp(4)));
        TextView where = ui.text(selected.name.isEmpty() ? selected.address : selected.name, 15, SenderUi.SECONDARY);
        column.addView(where, SenderUi.matchWidth(ui.dp(20)));

        View prev = navButton("←", getString(R.string.sender_prev), SenderUi.SURFACE_2, v -> sendKey("left"));
        View next = navButton("→", getString(R.string.sender_next), SenderUi.BLUE, v -> sendKey("right"));
        column.addView(ui.pair(prev, next), SenderUi.matchWidth(ui.dp(12)));
        TextView up = ui.button(getString(R.string.sender_page_up), SenderUi.VALUE, false, v -> sendKey("pageup"));
        TextView down = ui.button(getString(R.string.sender_page_down), SenderUi.VALUE, false, v -> sendKey("pagedown"));
        column.addView(ui.pair(up, down), SenderUi.matchWidth(ui.dp(12)));
        column.addView(ui.button(getString(R.string.sender_stop_pc), SenderUi.RED, false, v -> confirmStopPc()),
                SenderUi.matchWidth(ui.dp(20)));

        column.addView(ui.note(getString(selected.token.isEmpty() ? R.string.sender_pc_slides_first
                : R.string.sender_pc_slides_hint), R.drawable.proyecta_ic_slides), SenderUi.matchWidth(0));
        next.requestFocus();
        scroll.scrollTo(0, 0);
    }

    // ---- Live video: this phone's screen or camera on the TV ----

    private void startMirror(final String kind) {
        final SenderTvs.Tv tv = selected;
        if (tv == null) {
            return;
        }
        if (MirrorService.State.active) {
            message(getString(R.string.mirror_already));
            return;
        }
        if (kind.equals(MirrorActivity.KIND_CAMERA)) {
            if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                message(getString(R.string.live_camera_none));
                return;
            }
            if (needsCamera(PERM_LIVE)) {
                return;
            }
        } else if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            // For the notification with "Dejar de compartir"; asked once, never required
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, PERM_NOTIFY);
        }
        message(getString(tv.token.isEmpty() ? R.string.mirror_waiting_tv : R.string.sender_connecting));
        final String token = tv.token;
        work.execute(() -> {
            final ProyectaClient.Answer a = new ProyectaClient(tv.address, tv.port).mirror(prefs.getName(), token, kind);
            main.post(() -> mirrorAnswered(tv, kind, a));
        });
    }

    private void mirrorAnswered(final SenderTvs.Tv tv, final String kind, ProyectaClient.Answer a) {
        if (a.status == 409 && "streaming".equals(a.state())) {
            // A computer is on the TV: offer to stop it (the TV approved this phone already)
            new AlertDialog.Builder(this)
                    .setTitle(R.string.mirror_pc_title)
                    .setMessage(a.message())
                    .setPositiveButton(R.string.mirror_pc_stop, (d, w) -> work.execute(() -> {
                        ProyectaClient.Answer stop = new ProyectaClient(tv.address, tv.port).stopStream(tv.token);
                        main.post(() -> {
                            if (stop.ok()) {
                                startMirror(kind);
                            } else {
                                message(stop.status == 403 && "teacher".equals(stop.state())
                                        ? getString(R.string.sender_stop_pc_teacher)
                                        : stop.status == 403 ? getString(R.string.mirror_pc_first) : explain(stop));
                            }
                        });
                    }))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        if (!a.ok()) {
            message(explain(a));
            return;
        }
        String token = a.body.optString("token", "");
        if (!token.isEmpty()) {
            tv.token = token;
        }
        tvs.used(tv, System.currentTimeMillis());
        prefs.saveTvs(tvs);
        String tvName = tv.name.isEmpty() ? tv.address : tv.name;
        if (kind.equals(MirrorActivity.KIND_CAMERA)) {
            startActivity(new Intent(this, LiveCameraActivity.class)
                    .putExtra(LiveCameraActivity.EXTRA_ADDRESS, tv.address)
                    .putExtra(LiveCameraActivity.EXTRA_PORT, a.body.optInt("port", MirrorStream.PORT))
                    .putExtra(LiveCameraActivity.EXTRA_SESSION, a.body.optString("session"))
                    .putExtra(LiveCameraActivity.EXTRA_TV_NAME, tvName));
            return;
        }
        mirrorAnswer = a;
        mirrorTv = tv;
        android.media.projection.MediaProjectionManager mpm =
                (android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MIRROR);
        } catch (ActivityNotFoundException e) {
            message(getString(R.string.mirror_capture_failed));
        }
    }

    /** Android's "start recording or casting?" came back. */
    private void mirrorCaptureAllowed(int resultCode, Intent data) {
        ProyectaClient.Answer a = mirrorAnswer;
        SenderTvs.Tv tv = mirrorTv;
        mirrorAnswer = null;
        mirrorTv = null;
        if (resultCode != RESULT_OK || data == null || a == null || tv == null) {
            return;
        }
        Intent service = new Intent(this, MirrorService.class)
                .putExtra(MirrorService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(MirrorService.EXTRA_RESULT_DATA, data)
                .putExtra(MirrorService.EXTRA_ADDRESS, tv.address)
                .putExtra(MirrorService.EXTRA_PORT, a.body.optInt("port", MirrorStream.PORT))
                .putExtra(MirrorService.EXTRA_SESSION, a.body.optString("session"))
                .putExtra(MirrorService.EXTRA_TV_NAME, tv.name.isEmpty() ? tv.address : tv.name);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(service);
        } else {
            startService(service);
        }
        message(getString(R.string.mirror_started));
        main.postDelayed(() -> {
            if (screen == Screen.TV) {
                showTv();
            }
        }, 800);
    }

    private void stopMirror() {
        startService(new Intent(this, MirrorService.class).setAction(MirrorService.ACTION_STOP));
        main.postDelayed(() -> {
            if (screen == Screen.TV) {
                showTv();
            }
        }, 500);
    }

    private void confirmStopPc() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_stop_pc)
                .setMessage(R.string.sender_stop_pc_detail)
                .setPositiveButton(R.string.sender_stop_pc_yes, (d, w) -> stopPc())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void stopPc() {
        final SenderTvs.Tv tv = selected;
        if (tv == null) {
            return;
        }
        final String token = tv.token;
        work.execute(() -> {
            ProyectaClient.Answer a = new ProyectaClient(tv.address, tv.port).stopStream(token);
            main.post(() -> {
                if (screen != Screen.REMOTE) {
                    return;
                }
                String msg;
                if (a.ok()) {
                    msg = getString(a.body.optBoolean("stopped") ? R.string.sender_stop_pc_done : R.string.sender_stop_pc_nothing);
                } else if (a.status == 403 && "teacher".equals(a.state())) {
                    msg = getString(R.string.sender_stop_pc_teacher);
                } else if (a.status == 403) {
                    msg = getString(R.string.sender_pc_slides_first);
                } else {
                    msg = explain(a);
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void sendKey(final String key) {
        final SenderTvs.Tv tv = selected;
        if (tv == null) {
            return;
        }
        final String token = tv.token;
        work.execute(() -> {
            ProyectaClient.Answer a = new ProyectaClient(tv.address, tv.port).key(token, key);
            if (!a.ok()) {
                main.post(() -> {
                    if (screen == Screen.REMOTE) {
                        Toast.makeText(this, a.status == 403 ? getString(R.string.sender_pc_slides_first)
                                : explain(a), Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }



    private void pickMedia() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= 33) {
            // Android's photo picker: photos and videos, no permission needed
            intent = new Intent("android.provider.action.PICK_IMAGES");
            intent.putExtra("android.provider.extra.PICK_IMAGES_MAX", ShowRequest.MAX_FILES);
        } else {
            intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
        }
        pick(intent, REQ_MEDIA);
    }

    /** Photos, videos or PDF for the end of the slideshow on screen. */
    private void pickMore() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*", "application/pdf"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        pick(intent, REQ_ADD);
    }

    private void pickPdf() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        pick(intent, REQ_PDF);
    }

    private void takePhoto() {
        if (needsCamera(PERM_PHOTO)) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        PhotoProvider.photoFile(this).delete();
        Uri out = PhotoProvider.photoUri(this);
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        intent.putExtra(MediaStore.EXTRA_OUTPUT, out);
        intent.setClipData(ClipData.newRawUri("", out));
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pick(intent, REQ_CAMERA);
    }

    private void pick(Intent intent, int request) {
        try {
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException e) {
            message(getString(request == REQ_CAMERA ? R.string.sender_no_camera : R.string.sender_no_picker));
        }
    }

    /** True if the camera permission is being asked for; the action continues once granted. */
    private boolean needsCamera(int request) {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, request);
            return true;
        }
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == PERM_NOTIFY) {
            // Only for the "stop" notification while mirroring: the mirror works without it
            return;
        }
        if (!granted) {
            message(getString(R.string.sender_camera_denied));
        } else if (requestCode == PERM_QR) {
            scanQr();
        } else if (requestCode == PERM_PHOTO) {
            takePhoto();
        } else if (requestCode == PERM_LIVE) {
            startMirror(MirrorActivity.KIND_CAMERA);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MIRROR) {
            mirrorCaptureAllowed(resultCode, data);
            return;
        }
        if (resultCode != RESULT_OK) {
            return;
        }
        if (requestCode == REQ_QR) {
            SenderLinks.Target t = SenderLinks.parseQr(data != null ? data.getStringExtra(QrScanActivity.EXTRA_TEXT) : null);
            if (t == null) {
                message(getString(R.string.sender_bad_qr));
            } else {
                connectTo(t);
            }
            return;
        }
        if (selected == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (requestCode == REQ_CAMERA) {
            if (PhotoProvider.photoFile(this).length() > 0) {
                uris.add(PhotoProvider.photoUri(this));
            }
        } else if (data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    if (clip.getItemAt(i).getUri() != null) {
                        uris.add(clip.getItemAt(i).getUri());
                    }
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }
        if (!uris.isEmpty()) {
            // Chosen from the presentation controls: added to the slideshow on screen
            startSend(uris, requestCode == REQ_ADD);
        }
    }

    // ---- Sending ----

    private void startSend(final List<Uri> uris) {
        startSend(uris, false);
    }

    private void startSend(final List<Uri> uris, final boolean append) {
        cancelled = false;
        appending = append;
        buildSendingScreen();
        final SenderTvs.Tv tv = selected;
        work.execute(() -> send(tv, uris, append));
    }

    private void buildSendingScreen() {
        screen = Screen.SENDING;
        finder.stop();
        column.removeAllViews();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(ui.rounded(SenderUi.SURFACE, 24));
        card.setPadding(ui.dp(24), ui.dp(28), ui.dp(24), ui.dp(28));
        card.addView(ui.iconBox(R.drawable.proyecta_ic_cast, SenderUi.BLUE, 68));
        TextView title = ui.text(getString(R.string.sender_sending_to,
                selected.name.isEmpty() ? selected.address : selected.name), 22, SenderUi.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, ui.dp(18), 0, 0);
        card.addView(title);
        statusText = ui.strong(getString(R.string.sender_preparing), 17, SenderUi.VALUE);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, ui.dp(10), 0, 0);
        card.addView(statusText);
        detailText = ui.text("", 14, SenderUi.SECONDARY);
        detailText.setGravity(Gravity.CENTER);
        detailText.setPadding(0, ui.dp(6), 0, 0);
        card.addView(detailText);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setMax(1000);
        android.content.res.ColorStateList blue = android.content.res.ColorStateList.valueOf(SenderUi.BLUE);
        progress.setProgressTintList(blue);
        progress.setIndeterminateTintList(blue);
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(SenderUi.SURFACE_2));
        LinearLayout.LayoutParams lp = SenderUi.matchWidth(0);
        lp.topMargin = ui.dp(22);
        card.addView(progress, lp);

        LinearLayout.LayoutParams top = SenderUi.matchWidth(ui.dp(16));
        top.topMargin = ui.dp(32);
        column.addView(card, top);
        column.addView(ui.button(getString(android.R.string.cancel), SenderUi.SECONDARY, false, v -> cancelSend()),
                SenderUi.matchWidth(0));
    }

    private void cancelSend() {
        cancelled = true;
        if (appending) {
            // The slideshow on screen keeps going
            showControl();
            return;
        }
        final ProyectaClient c = client;
        final String s = session;
        if (c != null && s != null) {
            work.execute(() -> c.control(s, "stop"));
        }
        showTv();
    }

    /** Background thread. */
    private void send(SenderTvs.Tv tv, List<Uri> uris, boolean append) {
        SendFiles.Result r = SendFiles.prepare(this, uris);
        if (cancelled) {
            return;
        }
        if (r.error != 0) {
            failSend(getString(r.error));
            return;
        }
        int n = r.items.size();
        String[] names = new String[n];
        long[] sizes = new long[n];
        String[] shas = new String[n];
        for (int i = 0; i < n; i++) {
            names[i] = r.items.get(i).name;
            sizes[i] = r.items.get(i).size;
            // The TV keeps recent files by fingerprint: the same photo is not sent twice
            try (InputStream in = r.items.get(i).open(getContentResolver())) {
                shas[i] = ProyectaClient.sha256(in);
            } catch (IOException | SecurityException e) {
                shas[i] = "";
            }
        }
        final boolean firstTime = tv.token.isEmpty();
        main.post(() -> {
            statusText.setText(firstTime ? R.string.sender_waiting_approval : R.string.sender_connecting);
            detailText.setText(firstTime ? getString(R.string.sender_waiting_approval_detail) : "");
        });

        ProyectaClient c = new ProyectaClient(tv.address, tv.port);
        client = c;
        ProyectaClient.Answer a = c.startShow(prefs.getName(), tv.token, names, sizes, shas, 0, append);
        if (cancelled) {
            return;
        }
        if (!a.ok()) {
            failSend(explain(a));
            return;
        }
        String token = a.body.optString("token", "");
        session = a.body.optString("session", "");
        main.post(() -> {
            if (!token.isEmpty()) {
                tv.token = token;
            }
            tvs.used(tv, System.currentTimeMillis());
            prefs.saveTvs(tvs);
        });

        final java.util.Set<Integer> have = new java.util.HashSet<>();
        org.json.JSONArray haveJson = a.body.optJSONArray("have");
        for (int i = 0; haveJson != null && i < haveJson.length(); i++) {
            have.add(haveJson.optInt(i, -1));
        }
        final long total = r.totalBytes();
        long done = 0;
        for (int i = 0; i < n; i++) {
            if (cancelled) {
                return;
            }
            if (have.contains(i)) {
                // Already on the TV
                done += r.items.get(i).size;
                continue;
            }
            final int index = i;
            final long before = done;
            main.post(() -> {
                statusText.setText(getString(R.string.sender_uploading, index + 1, n));
                detailText.setText(names[index]);
                progress.setIndeterminate(false);
            });
            SendFiles.Item item = r.items.get(i);
            ProyectaClient.Answer up;
            try (InputStream in = item.open(getContentResolver())) {
                up = c.upload(session, i, in, item.size, sent -> {
                    final int permille = total > 0 ? (int) ((before + sent) * 1000 / total) : 0;
                    main.post(() -> progress.setProgress(permille));
                });
            } catch (IOException | SecurityException e) {
                up = new ProyectaClient.Answer(0, null);
            }
            if (!up.ok()) {
                if (!cancelled) {
                    failSend(up.status == 0 ? getString(R.string.sender_upload_failed) : explain(up));
                }
                return;
            }
            done += item.size;
        }
        ProyectaClient.Answer start = c.control(session, "start");
        if (cancelled) {
            return;
        }
        if (!start.ok()) {
            failSend(explain(start));
            return;
        }
        ShowSession.deleteTree(SendFiles.workDir(this));
        main.post(this::showControl);
    }

    private String explain(ProyectaClient.Answer a) {
        if (a.status == 0) {
            return getString(R.string.sender_no_answer, selected != null ? selected.address : "");
        }
        if (a.status == 403) {
            return getString(R.string.sender_rejected);
        }
        String m = a.message();
        return m.isEmpty() ? getString(R.string.sender_failed, a.status) : m;
    }

    private void failSend(final String text) {
        main.post(() -> {
            if (screen != Screen.SENDING) {
                return;
            }
            if (appending) {
                showControl();
            } else {
                showTv();
            }
            message(text);
        });
    }

    // ---- Controlling the presentation ----

    private void showControl() {
        screen = Screen.CONTROL;
        paused = false;
        column.removeAllViews();

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), 0);
        head.addView(ui.status(getString(R.string.sender_live), SenderUi.GREEN));
        TextView where = ui.strong("  " + (selected.name.isEmpty() ? selected.address : selected.name), 15,
                SenderUi.WHITE);
        head.addView(where);
        column.addView(head, SenderUi.matchWidth(ui.dp(16)));

        LinearLayout counter = new LinearLayout(this);
        counter.setOrientation(LinearLayout.VERTICAL);
        counter.setGravity(Gravity.CENTER_HORIZONTAL);
        counter.setBackground(ui.rounded(SenderUi.SURFACE, 24));
        counter.setPadding(ui.dp(20), ui.dp(22), ui.dp(20), ui.dp(24));
        TextView label = ui.text(getString(R.string.sender_slide).toUpperCase(java.util.Locale.getDefault()),
                12, SenderUi.SECONDARY);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setLetterSpacing(0.1f);
        label.setGravity(Gravity.CENTER);
        counter.addView(label);
        counterText = ui.text("1", 76, SenderUi.WHITE);
        counterText.setTypeface(Typeface.DEFAULT_BOLD);
        counterText.setIncludeFontPadding(false);
        counterText.setPadding(0, ui.dp(8), 0, 0);
        counterText.setGravity(Gravity.CENTER);
        counter.addView(counterText);
        ofText = ui.text("", 17, SenderUi.SECONDARY);
        ofText.setGravity(Gravity.CENTER);
        counter.addView(ofText);
        column.addView(counter, SenderUi.matchWidth(ui.dp(14)));

        View prev = navButton("←", getString(R.string.sender_prev), SenderUi.SURFACE_2, v -> control("prev"));
        View next = navButton("→", getString(R.string.sender_next), SenderUi.BLUE, v -> control("next"));
        column.addView(ui.pair(prev, next), SenderUi.matchWidth(ui.dp(12)));

        pauseButton = ui.button(getString(R.string.sender_pause), SenderUi.VALUE, false, v -> control("pause"));
        TextView stop = ui.button(getString(R.string.sender_stop), SenderUi.RED, false, v -> control("stop"));
        column.addView(ui.pair(pauseButton, stop), SenderUi.matchWidth(ui.dp(20)));

        TextView add = ui.button(getString(R.string.sender_add_files), SenderUi.BLUE, false, v -> pickMore());
        column.addView(add, SenderUi.matchWidth(ui.dp(20)));

        TextView hint = ui.text(getString(R.string.sender_volume_hint), 14, SenderUi.SECONDARY);
        hint.setGravity(Gravity.CENTER);
        column.addView(hint, SenderUi.matchWidth(0));
        next.requestFocus();
        main.removeCallbacks(poll);
        main.post(poll);
    }

    /** Big Previous / Next button: an arrow over its label. */
    private View navButton(String arrow, String label, int color, View.OnClickListener click) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setMinimumHeight(ui.dp(128));
        ui.makeTouchable(b, color, 24, 0, click);
        TextView a = ui.text(arrow, 36, SenderUi.WHITE);
        a.setIncludeFontPadding(false);
        a.setGravity(Gravity.CENTER);
        b.addView(a);
        TextView t = ui.strong(label, 16, SenderUi.WHITE);
        t.setPadding(0, ui.dp(6), 0, 0);
        t.setGravity(Gravity.CENTER);
        b.addView(t);
        b.setContentDescription(label);
        return b;
    }

    private void control(final String action) {
        final ProyectaClient c = client;
        final String s = session;
        if (c == null || s == null) {
            return;
        }
        if (action.equals("stop")) {
            showTv();
        }
        work.execute(() -> {
            ProyectaClient.Answer a = c.control(s, action);
            if (!action.equals("stop")) {
                if (a.status == 409 || a.status == 404) {
                    main.post(this::presentationEnded);
                } else {
                    main.post(poll);
                }
            }
        });
    }

    /** Asks the TV where the presentation is, every 1.5 s while the controls show. */
    private void pollShow() {
        main.removeCallbacks(poll);
        if (screen != Screen.CONTROL || client == null) {
            return;
        }
        final ProyectaClient c = client;
        work.execute(() -> {
            ProyectaClient.Answer a = c.info(3000);
            main.post(() -> {
                if (screen != Screen.CONTROL) {
                    return;
                }
                if (a.ok()) {
                    JSONObject show = a.body.optJSONObject("show");
                    if (show == null || !show.optBoolean("mine", false)) {
                        presentationEnded();
                        return;
                    }
                    counterText.setText(String.valueOf(show.optInt("index", 0) + 1));
                    ofText.setText(getString(R.string.sender_of, show.optInt("count", 1)));
                    paused = show.optBoolean("paused", false);
                    pauseButton.setText(paused ? R.string.sender_resume : R.string.sender_pause);
                }
                main.postDelayed(poll, POLL_MS);
            });
        });
    }

    private void presentationEnded() {
        if (screen != Screen.CONTROL) {
            return;
        }
        showTv();
        Toast.makeText(this, R.string.sender_ended, Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (screen == Screen.REMOTE) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_VOLUME_UP:
                case KeyEvent.KEYCODE_PAGE_DOWN:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (event.getRepeatCount() == 0) {
                        sendKey("right");
                    }
                    return true;
                case KeyEvent.KEYCODE_VOLUME_DOWN:
                case KeyEvent.KEYCODE_PAGE_UP:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (event.getRepeatCount() == 0) {
                        sendKey("left");
                    }
                    return true;
                default:
                    break;
            }
        }
        if (screen == Screen.CONTROL) {
            // The volume buttons work as a presentation clicker
            switch (keyCode) {
                case KeyEvent.KEYCODE_VOLUME_UP:
                case KeyEvent.KEYCODE_PAGE_DOWN:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    control("next");
                    return true;
                case KeyEvent.KEYCODE_VOLUME_DOWN:
                case KeyEvent.KEYCODE_PAGE_UP:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    control("prev");
                    return true;
                default:
                    break;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (settings.isOpen()) {
            settings.close();
            return;
        }
        switch (screen) {
            case CONTROL:
                new AlertDialog.Builder(this)
                        .setMessage(R.string.sender_stop_confirm)
                        .setPositiveButton(R.string.sender_stop, (d, w) -> control("stop"))
                        .setNegativeButton(R.string.sender_keep_showing, null)
                        .show();
                return;
            case SENDING:
                cancelSend();
                return;
            case REMOTE:
                showTv();
                return;
            case TV:
                showHome();
                return;
            default:
                super.onBackPressed();
        }
    }

    // ---- Settings ----

    private void openSettings() {
        if (settings.isOpen()) {
            settings.refresh();
        } else {
            settings.open(this::fillSettings, settingsButton);
        }
    }

    private void fillSettings(SettingsPanel p) {
        p.section(getString(R.string.sender_section_device));
        p.row(getString(R.string.sender_name), getString(R.string.sender_name_hint), prefs.getName(), true,
                this::renameDevice);
        p.row(getString(R.string.sender_saved_tvs), getString(R.string.sender_saved_tvs_hint),
                String.valueOf(tvs.size()), true, this::forgetAll);
        p.section(getString(R.string.sender_section_mode));
        p.row(getString(R.string.sender_use_as_screen), getString(R.string.sender_use_as_screen_hint), null, true,
                this::useAsScreen);
        p.section(getString(R.string.section_info));
        p.row(getString(R.string.about_title), null, "v" + BuildConfig.VERSION_NAME, true, () ->
                new AlertDialog.Builder(this)
                        .setTitle(R.string.about_title)
                        .setMessage(getString(R.string.about_message, BuildConfig.VERSION_NAME))
                        .setPositiveButton(android.R.string.ok, null)
                        .show());
    }

    private void renameDevice() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setText(prefs.getName());
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_name)
                .setMessage(R.string.sender_name_hint)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        prefs.setName(name);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> settings.refresh())
                .show();
    }

    private void forgetAll() {
        if (tvs.size() == 0) {
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage(R.string.sender_forget_all)
                .setPositiveButton(R.string.devices_forget_button, (d, w) -> {
                    tvs.forgetAll();
                    prefs.saveTvs(tvs);
                    renderTvs();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> settings.refresh())
                .show();
    }

    private void useAsScreen() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.sender_use_as_screen)
                .setMessage(R.string.sender_use_as_screen_confirm)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    DeviceMode.set(this, DeviceMode.Mode.SCREEN);
                    startActivity(new Intent(this, ReceiverActivity.class));
                    finish();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void message(String text) {
        new AlertDialog.Builder(this)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
