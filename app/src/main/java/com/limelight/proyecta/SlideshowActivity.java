package com.limelight.proyecta;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.VideoView;

import com.limelight.LimeLog;
import com.limelight.R;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows the files a computer sent: pictures, every page of a PDF, and videos, one at a time.
 * Left and right on the remote (or the computer) move between them; OK pauses the automatic
 * advance; Back ends the slideshow and deletes the files.
 */
public class SlideshowActivity extends Activity {
    private TvOverlay tvOverlay;
    private StreamMenu menu;
    private StreamMenu.Cover cover;
    public static final String ACTION_CONTROL = "org.proyectatv.receiver.SHOW_CONTROL";
    public static final String EXTRA_ACTION = "action";
    static final String EXTRA_PATHS = "paths";
    static final String EXTRA_KINDS = "kinds";
    static final String EXTRA_NAMES = "names";
    static final String EXTRA_INTERVAL = "interval";
    static final String EXTRA_DIR = "dir";
    static final String EXTRA_HOST = "host";
    static final String EXTRA_SESSION = "session";
    static final String EXTRA_INDEX = "index";
    /** Most slides one slideshow holds, files added later included. */
    static final int MAX_SLIDES = 500;

    /** What the TV is showing, for GET /api/v1/info. Written on the main thread. */
    static final class State {
        static volatile Object owner;
        static volatile String session;
        static volatile boolean active;
        static volatile String host;
        static volatile int index;
        static volatile int count;
        static volatile boolean paused;
        /** Per slide: which file, which page; and the file names. For the computer's thumbnails. */
        static volatile int[] slideFiles = new int[0];
        static volatile int[] slidePages = new int[0];
        static volatile String[] fileNames = new String[0];
    }

    /** One slide: a picture, one page of a PDF, or a video. */
    private static final class Slide {
        final int file;
        final int page;

        Slide(int file, int page) {
            this.file = file;
            this.page = page;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Slide> slides = new ArrayList<>();
    private String[] paths;
    private String[] kinds;
    private String[] names;
    private int intervalSeconds;
    private final List<File> dirs = new ArrayList<>();
    private int index;
    private boolean paused;
    private String session;

    private ImageView image;
    private VideoView video;
    private TextView caption;
    private PdfRenderer pdf;
    private int pdfFile = -1;
    private ParcelFileDescriptor pdfFd;
    private Bitmap shownBitmap;

    private final Runnable advance = () -> move(1, true);
    private final Runnable hideCaption = () -> caption.animate().alpha(0f).setDuration(400);

    private final BroadcastReceiver control = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Only orders for this slideshow: a stop for the previous one must not end this one
            if (session != null && session.equals(intent.getStringExtra(EXTRA_SESSION))) {
                handleAction(intent.getStringExtra(EXTRA_ACTION), intent);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);

        Intent in = getIntent();
        paths = in.getStringArrayExtra(EXTRA_PATHS);
        kinds = in.getStringArrayExtra(EXTRA_KINDS);
        names = in.getStringArrayExtra(EXTRA_NAMES);
        intervalSeconds = in.getIntExtra(EXTRA_INTERVAL, 0);
        session = in.getStringExtra(EXTRA_SESSION);
        String dirPath = in.getStringExtra(EXTRA_DIR);
        if (dirPath != null) {
            dirs.add(new File(dirPath));
        }
        if (paths == null || kinds == null || names == null || paths.length == 0) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(image, new FrameLayout.LayoutParams(-1, -1));
        video = new VideoView(this);
        video.setVisibility(View.GONE);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        caption = new TextView(this);
        caption.setTextColor(Color.WHITE);
        caption.setTextSize(18);
        caption.setShadowLayer(6, 0, 0, Color.BLACK);
        caption.setBackgroundColor(0x99000000);
        caption.setPadding(28, 12, 28, 12);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = 36;
        root.addView(caption, lp);
        setContentView(root);
        cover = new StreamMenu.Cover(this);
        tvOverlay = TvOverlay.attach(this);
        menu = new StreamMenu(this);
        StreamMenu.hint(this);

        buildSlides(0);
        if (slides.isEmpty()) {
            finish();
            return;
        }

        IntentFilter filter = new IntentFilter(ACTION_CONTROL);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(control, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(control, filter);
        }
        State.owner = this;
        State.session = session;
        State.active = true;
        State.paused = false;
        State.host = in.getStringExtra(EXTRA_HOST);
        publishSlides();
        show(0);
    }

    /** Every PDF page is its own slide. */
    private void buildSlides(int firstFile) {
        for (int f = firstFile; f < paths.length && slides.size() < MAX_SLIDES; f++) {
            if ("PDF".equals(kinds[f])) {
                try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(new File(paths[f]), ParcelFileDescriptor.MODE_READ_ONLY);
                     PdfRenderer r = new PdfRenderer(fd)) {
                    for (int p = 0; p < r.getPageCount() && slides.size() < MAX_SLIDES; p++) {
                        slides.add(new Slide(f, p));
                    }
                } catch (IOException | SecurityException e) {
                    LimeLog.warning("Cannot open PDF " + names[f] + ": " + e);
                }
            } else {
                slides.add(new Slide(f, 0));
            }
        }
    }

    /** What the computer that started the slideshow sees of it (see State). */
    private void publishSlides() {
        int[] files = new int[slides.size()];
        int[] pages = new int[slides.size()];
        for (int i = 0; i < slides.size(); i++) {
            files[i] = slides.get(i).file;
            pages[i] = slides.get(i).page;
        }
        State.fileNames = names.clone();
        State.slideFiles = files;
        State.slidePages = pages;
        State.count = slides.size();
    }

    /** More files from the same computer, at the end of the slideshow. */
    private void addFiles(Intent in) {
        String[] p = in.getStringArrayExtra(EXTRA_PATHS);
        String[] k = in.getStringArrayExtra(EXTRA_KINDS);
        String[] n = in.getStringArrayExtra(EXTRA_NAMES);
        String d = in.getStringExtra(EXTRA_DIR);
        if (d != null) {
            dirs.add(new File(d));
        }
        if (p == null || k == null || n == null || p.length == 0) {
            return;
        }
        int first = paths.length;
        paths = concat(paths, p);
        kinds = concat(kinds, k);
        names = concat(names, n);
        int before = slides.size();
        buildSlides(first);
        publishSlides();
        if (slides.size() > before) {
            // Straight to the first new slide: that is what was just sent
            show(before);
        }
    }

    private static String[] concat(String[] a, String[] b) {
        String[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private void handleAction(String action, Intent intent) {
        if (action == null) {
            return;
        }
        switch (action) {
            case "add":
                addFiles(intent);
                break;
            case "goto":
                int target = intent.getIntExtra(EXTRA_INDEX, -1);
                if (target >= 0 && target < slides.size()) {
                    show(target);
                }
                break;
            case "next":
                move(1, false);
                break;
            case "prev":
                move(-1, false);
                break;
            case "pause":
                setPaused(!paused);
                break;
            case "stop":
                finish();
                break;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // OK, Menu and Back open the menu (pause, black, stop) instead of ending at once
        if (menu != null && menu.onKey(event, this::fillMenu)) {
            return true;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                move(1, false);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_PAGE_UP:
                move(-1, false);
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                setPaused(!paused);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    private void setPaused(boolean p) {
        paused = p;
        State.paused = p;
        Slide s = slides.get(index);
        if ("VIDEO".equals(kinds[s.file])) {
            if (p) {
                video.pause();
            } else {
                video.start();
            }
        }
        scheduleAdvance();
        showCaption();
    }

    /** At the end, an automatic advance starts over; the remote stops at the first and last slide. */
    private void move(int delta, boolean automatic) {
        int next = index + delta;
        if (next >= slides.size()) {
            if (!automatic) {
                return;
            }
            next = 0;
        }
        if (next < 0) {
            return;
        }
        show(next);
    }

    private void show(int i) {
        index = i;
        State.index = i;
        handler.removeCallbacks(advance);
        Slide s = slides.get(i);
        String kind = kinds[s.file];
        if ("VIDEO".equals(kind)) {
            image.setImageDrawable(null);
            releaseBitmap();
            image.setVisibility(View.GONE);
            video.setVisibility(View.VISIBLE);
            video.setVideoURI(Uri.fromFile(new File(paths[s.file])));
            video.setOnCompletionListener(mp -> {
                if (intervalSeconds > 0 && !paused) {
                    move(1, true);
                }
            });
            video.setOnErrorListener((mp, what, extra) -> {
                caption.setText(getString(R.string.show_cannot_play, names[s.file]));
                caption.setAlpha(1f);
                return true;
            });
            video.start();
        } else {
            video.stopPlayback();
            video.setVisibility(View.GONE);
            image.setVisibility(View.VISIBLE);
            Bitmap b = "PDF".equals(kind) ? renderPdfPage(s.file, s.page) : decodePicture(paths[s.file]);
            image.setImageBitmap(b);
            releaseBitmap();
            shownBitmap = b;
            if (b == null) {
                caption.setText(getString(R.string.show_cannot_open, names[s.file]));
            }
            scheduleAdvance();
        }
        showCaption();
    }

    private void scheduleAdvance() {
        handler.removeCallbacks(advance);
        Slide s = slides.get(index);
        if (intervalSeconds > 0 && !paused && !"VIDEO".equals(kinds[s.file])) {
            handler.postDelayed(advance, intervalSeconds * 1000L);
        }
    }

    private void showCaption() {
        Slide s = slides.get(index);
        String text = (index + 1) + " / " + slides.size() + "  ·  " + names[s.file];
        if (paused) {
            text += "  ·  " + getString(R.string.show_paused);
        }
        caption.setText(text);
        caption.animate().cancel();
        caption.setAlpha(1f);
        handler.removeCallbacks(hideCaption);
        handler.postDelayed(hideCaption, 3000);
    }

    private int[] screenSize() {
        DisplayMetrics m = getResources().getDisplayMetrics();
        return new int[]{Math.max(m.widthPixels, 1), Math.max(m.heightPixels, 1)};
    }

    /** Decodes a picture at about the size of the screen, so large photos do not run out of memory. */
    private Bitmap decodePicture(String path) {
        int[] screen = screenSize();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= screen[0] && bounds.outHeight / (sample * 2) >= screen[1]) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        try {
            return uprightPicture(BitmapFactory.decodeFile(path, opts), path);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /**
     * Phones save most photos sideways and note how to turn them in the EXIF data;
     * without this, a portrait photo shows lying down.
     */
    private static Bitmap uprightPicture(Bitmap bitmap, String path) {
        if (bitmap == null) {
            return null;
        }
        int orientation;
        try {
            orientation = new android.media.ExifInterface(path).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException e) {
            return bitmap;
        }
        android.graphics.Matrix m = ExifTurn.matrix(orientation);
        if (m == null) {
            return bitmap;
        }
        Bitmap turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), m, true);
        if (turned != bitmap) {
            bitmap.recycle();
        }
        return turned;
    }

    /** Draws one PDF page on white, as large as fits on the screen. */
    private Bitmap renderPdfPage(int file, int page) {
        try {
            if (pdfFile != file) {
                closePdf();
                pdfFd = ParcelFileDescriptor.open(new File(paths[file]), ParcelFileDescriptor.MODE_READ_ONLY);
                pdf = new PdfRenderer(pdfFd);
                pdfFile = file;
            }
            try (PdfRenderer.Page p = pdf.openPage(page)) {
                int[] screen = screenSize();
                float scale = Math.min(screen[0] / (float) p.getWidth(), screen[1] / (float) p.getHeight());
                int w = Math.max(1, Math.round(p.getWidth() * scale));
                int h = Math.max(1, Math.round(p.getHeight() * scale));
                Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return b;
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            LimeLog.warning("Cannot render PDF page: " + e);
            return null;
        }
    }

    private void releaseBitmap() {
        // The ImageView already shows the new picture; the old one can go
        if (shownBitmap != null && !shownBitmap.isRecycled()) {
            shownBitmap.recycle();
        }
        shownBitmap = null;
    }

    private void closePdf() {
        if (pdf != null) {
            pdf.close();
            pdf = null;
        }
        if (pdfFd != null) {
            try {
                pdfFd.close();
            } catch (IOException ignored) {
                // nothing to do
            }
            pdfFd = null;
        }
        pdfFile = -1;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (menu != null && menu.onKey(event, this::fillMenu)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    /** Continue, pause or resume, black, stop. */
    private void fillMenu() {
        menu.clear();
        menu.add(R.string.stream_menu_continue, () -> { });
        menu.add(paused ? R.string.stream_menu_resume : R.string.stream_menu_pause, () -> setPaused(!paused));
        final boolean black = StreamHooks.MODE_BLACK.equals(cover.mode());
        menu.add(black ? R.string.stream_menu_show : R.string.stream_menu_black, () -> {
            if (black) {
                cover.live();
            } else {
                cover.black();
            }
        });
        menu.addStop(this::finish);
    }

    @Override
    protected void onDestroy() {
        if (menu != null) {
            menu.dismiss();
        }
        super.onDestroy();
        if (tvOverlay != null) {
            tvOverlay.detach();
        }
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(control);
        } catch (IllegalArgumentException ignored) {
            // not registered (the slideshow had nothing to show)
        }
        // A newer slideshow may already be on screen: leave its state alone
        if (State.owner == this) {
            State.owner = null;
            State.session = null;
            State.active = false;
            State.host = null;
            State.slideFiles = new int[0];
            State.slidePages = new int[0];
            State.fileNames = new String[0];
        }
        if (video != null) {
            video.stopPlayback();
        }
        closePdf();
        for (File d : dirs) {
            ShowSession.deleteTree(d);
        }
    }
}
