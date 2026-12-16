package site.garnatah.app;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Video / audio player: streams from the server (seeking works without downloading everything),
 * quality menu (Auto / Original / 1080p / 720p / 480p), -5s / +5s, previous / next in the folder's
 * sort order, repeat this video (default) or play the folder in order, speed, rotate, picture-in-picture.
 */
public class PlayerActivity extends Activity implements TextureView.SurfaceTextureListener {
    public static List<Item> playlist = new ArrayList<>();
    public static int startIndex = 0;

    private static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final String[] REPEAT_NAMES = {"Repeat this video", "Play the folder in order", "Stop at the end"};

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private List<Item> list;
    private int index;
    private Item item;
    private MediaPlayer mp;
    private Surface surface;
    private TextureView video;
    private FrameLayout stage;
    private ImageView audioArt;
    private boolean prepared, userPaused, inPip;
    private int pendingSeek = -1, videoW, videoH;
    private float speed = 1f;
    private int repeat = 0;                // index into REPEAT_NAMES
    private String qualityPref = "auto";   // auto | orig | 1080 | 720 | 480
    private int playingQ = 0;              // 0 = original file, else height of the version playing
    private JSONObject info;
    private int playSeq = 0;
    private boolean triedFallback;

    private FrameLayout controls;
    private LinearLayout topBar, bottomBar;
    private TextView title, subtitle, timeNow, timeTotal, qualityBtn, speedBtn, repeatBtn, bubble, note;
    private ImageButton playBtn;
    private SeekBar seek;
    private ProgressBar spinner;
    private boolean dragging;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (mp != null && prepared && !dragging) {
                try {
                    int pos = mp.getCurrentPosition(), dur = mp.getDuration();
                    seek.setMax(Math.max(1, dur));
                    seek.setProgress(pos);
                    timeNow.setText(fmt(pos));
                    timeTotal.setText(fmt(dur));
                } catch (IllegalStateException ignored) {}
            }
            main.postDelayed(this, 250);
        }
    };
    private final Runnable hide = () -> showControls(false);
    private final Runnable poll = new Runnable() { @Override public void run() { fetchInfo(false); } };

    // ------------------------------------------------------------------ setup
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        list = new ArrayList<>(playlist);
        if (list.isEmpty()) { finish(); return; }
        index = Math.max(0, Math.min(startIndex, list.size() - 1));
        prefs = getSharedPreferences("garnatah", MODE_PRIVATE);
        qualityPref = prefs.getString("quality", "auto");
        repeat = prefs.getInt("repeat", 0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF000000);
        setContentView(build());
        main.post(tick);
        play(index, 0);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);                  // opened again while the player (or its PiP window) was running
        if (playlist.isEmpty()) return;
        list = new ArrayList<>(playlist);
        userPaused = false;
        play(Math.max(0, Math.min(startIndex, list.size() - 1)), 0);
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        video = new TextureView(this);
        video.setSurfaceTextureListener(this);
        stage.addView(video, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER));
        audioArt = Ui.icon(this, R.drawable.ic_music, Ui.ACCENT_TEXT, 120);
        audioArt.setBackground(Ui.box(this, 0xFF1B1418, 0x66C9367F, 40));
        int ap = Ui.dp(this, 36);
        audioArt.setPadding(ap, ap, ap, ap);
        stage.addView(audioArt, new FrameLayout.LayoutParams(Ui.dp(this, 190), Ui.dp(this, 190), Gravity.CENTER));
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (r - l != or - ol || b - t != ob - ot) v.post(this::fit); });

        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        root.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52), Gravity.CENTER));
        note = Ui.text(this, "", 14, 0xFFEEEEEE);
        note.setGravity(Gravity.CENTER);
        note.setBackground(Ui.box(this, 0xAA000000, 0, 12));
        note.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        note.setVisibility(View.GONE);
        FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER);
        nl.topMargin = Ui.dp(this, 90);
        nl.leftMargin = nl.rightMargin = Ui.dp(this, 24);
        root.addView(note, nl);
        bubble = Ui.bold(this, "", 18, 0xFFFFFFFF);
        bubble.setBackground(Ui.box(this, 0x88000000, 0, 30));
        bubble.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        bubble.setAlpha(0f);
        root.addView(bubble, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));

        // ---- controls overlay ----
        controls = new FrameLayout(this);
        root.addView(controls, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xDD000000, 0x00000000}));
        int p = Ui.dp(this, 6);
        topBar.setPadding(p, p, p, Ui.dp(this, 26));
        ImageButton back = whiteButton(R.drawable.ic_back, "Back", 44);
        back.setOnClickListener(v -> finish());
        topBar.addView(back);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(Ui.dp(this, 8), 0, 0, 0);
        title = Ui.bold(this, "", 16, 0xFFFFFFFF);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        subtitle = Ui.text(this, "", 12, 0xFFCCCCCC);
        titles.addView(title);
        titles.addView(subtitle);
        topBar.addView(titles, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        ImageButton more = whiteButton(R.drawable.ic_more, "More", 44);
        more.setOnClickListener(this::moreMenu);
        topBar.addView(more);
        controls.addView(topBar, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP));

        LinearLayout center = new LinearLayout(this);
        center.setGravity(Gravity.CENTER);
        ImageButton prev = whiteButton(R.drawable.ic_prev, "Previous video", 52);
        prev.setOnClickListener(v -> step(-1));
        View back5 = skipButton(R.drawable.ic_rewind, "Back 5 seconds", -5000);
        playBtn = whiteButton(R.drawable.ic_pause, "Play or pause", 76);
        playBtn.setBackground(Ui.box(this, 0x55000000, 0, 38));
        int pp = Ui.dp(this, 18);
        playBtn.setPadding(pp, pp, pp, pp);
        playBtn.setOnClickListener(v -> togglePlay());
        View fwd5 = skipButton(R.drawable.ic_forward, "Forward 5 seconds", 5000);
        ImageButton next = whiteButton(R.drawable.ic_next, "Next video", 52);
        next.setOnClickListener(v -> step(1));
        for (View v : new View[]{prev, back5, playBtn, fwd5, next}) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            lp.leftMargin = lp.rightMargin = Ui.dp(this, 8);
            center.addView(v, lp);
        }
        controls.addView(center, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));

        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xDD000000, 0x00000000}));
        bottomBar.setPadding(Ui.dp(this, 14), Ui.dp(this, 30), Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        timeNow = Ui.text(this, "0:00", 12, 0xFFFFFFFF);
        timeNow.setTypeface(Typeface.MONOSPACE);
        seekRow.addView(timeNow);
        seek = new SeekBar(this);
        seek.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT_TEXT));
        seek.setSecondaryProgressTintList(ColorStateList.valueOf(0x88FFFFFF));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x55FFFFFF));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean fromUser) { if (fromUser) timeNow.setText(fmt(v)); }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; main.removeCallbacks(hide); }
            @Override public void onStopTrackingTouch(SeekBar s) { dragging = false; seekTo(s.getProgress()); scheduleHide(); }
        });
        seekRow.addView(seek, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        timeTotal = Ui.text(this, "0:00", 12, 0xFFFFFFFF);
        timeTotal.setTypeface(Typeface.MONOSPACE);
        seekRow.addView(timeTotal);
        bottomBar.addView(seekRow);

        LinearLayout opts = new LinearLayout(this);
        opts.setGravity(Gravity.CENTER_VERTICAL);
        repeatBtn = chip(R.drawable.ic_repeat, "");
        repeatBtn.setOnClickListener(v -> { repeat = (repeat + 1) % REPEAT_NAMES.length; prefs.edit().putInt("repeat", repeat).apply(); applyRepeat(); flash(REPEAT_NAMES[repeat]); });
        speedBtn = chip(0, "1x");
        speedBtn.setOnClickListener(this::speedMenu);
        qualityBtn = chip(0, "Auto");
        qualityBtn.setOnClickListener(this::qualityMenu);
        TextView rotate = chip(R.drawable.ic_fullscreen, "");
        rotate.setContentDescription("Rotate");
        rotate.setOnClickListener(v -> rotate());
        opts.addView(repeatBtn);
        opts.addView(speedBtn);
        View gap = new View(this);
        opts.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
        opts.addView(qualityBtn);
        opts.addView(rotate);
        bottomBar.addView(opts, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 4));
        controls.addView(bottomBar, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));

        // taps: single = show/hide controls, double on left/right = -5s / +5s
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { showControls(controls.getVisibility() != View.VISIBLE); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                float x = e.getX() / root.getWidth();
                if (x < 0.4f) skip(-5000); else if (x > 0.6f) skip(5000); else togglePlay();
                return true;
            }
        });
        View touch = new View(this);
        touch.setOnTouchListener((v, e) -> gd.onTouchEvent(e));
        root.addView(touch, 1, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        applyRepeat();
        return root;
    }

    private ImageButton whiteButton(int icon, String desc, int sizeDp) {
        ImageButton b = Ui.iconButton(this, icon, desc);
        b.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, sizeDp), Ui.dp(this, sizeDp)));
        return b;
    }

    /** Circular-arrow button with a "5" in the middle. */
    private View skipButton(int icon, String desc, int ms) {
        FrameLayout f = new FrameLayout(this);
        ImageButton b = whiteButton(icon, desc, 52);
        b.setOnClickListener(v -> skip(ms));
        f.addView(b, new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        TextView five = Ui.bold(this, "5", 11, 0xFFFFFFFF);
        five.setClickable(false);
        f.addView(five, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        return f;
    }

    private TextView chip(int icon, String label) {
        TextView t = Ui.text(this, label, 13, 0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        if (icon != 0) {
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
            t.setCompoundDrawableTintList(ColorStateList.valueOf(0xFFFFFFFF));
            t.setCompoundDrawablePadding(label.isEmpty() ? 0 : Ui.dp(this, 6));
        }
        t.setBackground(Ui.ripple(this, 0x33FFFFFF, 0, 18));
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.dp(this, 36));
        lp.rightMargin = Ui.dp(this, 8);
        t.setLayoutParams(lp);
        return t;
    }

    // ------------------------------------------------------------------ playback
    private boolean isVideo(Item it) {
        return it.mime.startsWith("video/") || it.name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|mkv|webm|mov|3gp|avi|ts)$");
    }

    private void play(int i, int startAt) {
        index = i;
        item = list.get(i);
        info = null;
        triedFallback = false;
        main.removeCallbacks(poll);
        title.setText(item.name);
        boolean vid = isVideo(item);
        audioArt.setVisibility(vid ? View.GONE : View.VISIBLE);
        video.setVisibility(vid ? View.VISIBLE : View.INVISIBLE);
        videoW = videoH = 0;
        if (vid) fetchInfo(true);
        waitForVersion = false;
        int q = 0;
        if (vid && !"auto".equals(qualityPref) && !"orig".equals(qualityPref)) q = -1;   // decided once we know which versions exist
        if (q == 0) start(0, startAt);
        else { pendingSeek = startAt; spinner.setVisibility(View.VISIBLE); }
        updateSubtitle();
        showControls(true);
    }

    /** Builds a new player for the original (q = 0) or a quality version. */
    private void start(int q, int startAt) {
        final int seq = ++playSeq;
        releasePlayer();
        playingQ = q;
        prepared = false;
        pendingSeek = startAt;
        spinner.setVisibility(View.VISIBLE);
        hideNote();
        String url = q == 0 ? Files.url(item) : Api.BASE + "/api/files/" + item.id + "/stream?q=" + q;
        mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(isVideo(item) ? AudioAttributes.CONTENT_TYPE_MOVIE : AudioAttributes.CONTENT_TYPE_MUSIC).build());
        try {
            mp.setDataSource(this, Uri.parse(url), Files.headers(this));
        } catch (Exception e) { showNote("Can't play this: " + e.getMessage()); return; }
        if (surface != null) mp.setSurface(surface);
        mp.setLooping(repeat == 0);
        mp.setOnPreparedListener(m -> {
            if (seq != playSeq) return;
            prepared = true;
            spinner.setVisibility(View.GONE);
            if (pendingSeek > 0) m.seekTo(pendingSeek);
            pendingSeek = -1;
            applySpeed();
            if (!userPaused) m.start();
            updatePlayIcon();
            updateSubtitle();
            scheduleHide();
        });
        mp.setOnVideoSizeChangedListener((m, w, h) -> { videoW = w; videoH = h; fit(); });
        mp.setOnBufferingUpdateListener((m, pct) -> { if (prepared) try { seek.setSecondaryProgress((int) ((long) m.getDuration() * pct / 100)); } catch (Exception ignored) {} });
        mp.setOnInfoListener((m, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) spinner.setVisibility(View.VISIBLE);
            else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) spinner.setVisibility(View.GONE);
            return false;
        });
        mp.setOnCompletionListener(m -> {
            if (seq != playSeq) return;
            if (repeat == 1) step(1);
            else { userPaused = true; updatePlayIcon(); showControls(true); }
        });
        mp.setOnErrorListener((m, what, extra) -> {
            if (seq != playSeq) return true;
            spinner.setVisibility(View.GONE);
            int at = prepared ? safePos() : Math.max(0, pendingSeek);
            if (!triedFallback && playingQ == 0 && isVideo(item)) {     // the phone can't play the original: use a compatible version
                triedFallback = true;
                int best = bestReady(10000);
                if (best > 0) { flash("Switching to " + best + "p (this phone can't play the original)"); start(best, at); return true; }
                showNote("This phone can't play the original format. A compatible version is being prepared on the server…");
                waitForVersion = true;
                fetchInfo(true);
                return true;
            }
            showNote("Playback stopped (" + what + "/" + extra + "). Check the connection, or use ⋮ → Open with another app.");
            return true;
        });
        mp.prepareAsync();
    }

    private boolean waitForVersion;

    private void releasePlayer() {
        if (mp != null) {
            try { mp.reset(); } catch (Exception ignored) {}
            mp.release();
            mp = null;
        }
        prepared = false;
    }

    private int safePos() { try { return mp != null && prepared ? mp.getCurrentPosition() : 0; } catch (Exception e) { return 0; } }

    private void togglePlay() {
        if (mp == null || !prepared) return;
        if (mp.isPlaying()) { mp.pause(); userPaused = true; }
        else { mp.start(); userPaused = false; }
        updatePlayIcon();
        scheduleHide();
    }

    private void updatePlayIcon() {
        boolean playing = mp != null && prepared && mp.isPlaying();
        playBtn.setImageResource(playing || (!userPaused && !prepared) ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    private void skip(int ms) {
        if (mp == null || !prepared) return;
        int to = Math.max(0, Math.min(mp.getDuration(), mp.getCurrentPosition() + ms));
        seekTo(to);
        flash(ms > 0 ? "+5 s" : "−5 s");
    }

    private void seekTo(int ms) {
        if (mp == null || !prepared) { pendingSeek = ms; return; }
        mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST_SYNC);
        timeNow.setText(fmt(ms));
    }

    private void step(int dir) {
        int n = index + dir;
        if (n >= list.size()) { if (repeat == 1) n = 0; else { Ui.toast(this, "That's the last one in this folder"); return; } }
        if (n < 0) { Ui.toast(this, "That's the first one in this folder"); return; }
        userPaused = false;
        play(n, 0);
    }

    private void applyRepeat() {
        if (mp != null) mp.setLooping(repeat == 0);
        repeatBtn.setText(repeat == 0 ? "1" : repeat == 1 ? "All" : "Off");
        repeatBtn.setCompoundDrawablePadding(Ui.dp(this, 6));
        repeatBtn.setAlpha(repeat == 2 ? 0.6f : 1f);
    }

    private void applySpeed() {
        if (mp == null || !prepared) return;
        try {
            boolean wasPlaying = mp.isPlaying();
            PlaybackParams pp = mp.getPlaybackParams();
            mp.setPlaybackParams(pp.setSpeed(speed));
            if (!wasPlaying) mp.pause();
        } catch (Exception ignored) {}
        speedBtn.setText((speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(speed)) + "x");
    }

    // ------------------------------------------------------------------ quality
    private void fetchInfo(boolean first) {
        final Item it = item;
        io.execute(() -> {
            try {
                JSONObject r = Api.get(this, "/api/files/" + it.id + "/media");
                main.post(() -> { if (it == item) gotInfo(r, first); });
            } catch (Exception e) {
                main.post(() -> { if (it == item && first && playingQ == 0 && mp == null) start(0, Math.max(0, pendingSeek)); });
            }
        });
    }

    private void gotInfo(JSONObject r, boolean first) {
        info = r;
        boolean pending = false;
        JSONArray vs = r.optJSONArray("variants");
        for (int i = 0; vs != null && i < vs.length(); i++) { JSONObject v = vs.optJSONObject(i); if (!v.optBoolean("ready") && !v.optBoolean("failed")) pending = true; }
        if (pending) main.postDelayed(poll, 3000);
        if (waitForVersion) {
            int best = bestReady(10000);
            if (best > 0) { waitForVersion = false; hideNote(); start(best, 0); }
            else { int pr = progressOf(firstPending()); showNote("Preparing a version this phone can play… " + pr + "%"); }
        } else if (first) {
            int want = resolveQuality();
            if (mp == null || want != playingQ) start(want, Math.max(safePos(), Math.max(0, pendingSeek)));
        }
        updateSubtitle();
    }

    /** What "Auto" or the saved choice means for this video right now. */
    private int resolveQuality() {
        if ("orig".equals(qualityPref)) return 0;
        if ("auto".equals(qualityPref)) {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            boolean metered = cm != null && cm.isActiveNetworkMetered();
            if (!metered) return 0;                        // Wi-Fi: the best print, the original
            int v = bestReady(720);                        // mobile data: 720p or lower if ready
            return v > 0 ? v : 0;
        }
        int want = Integer.parseInt(qualityPref);
        int v = bestReady(want);
        return v > 0 ? v : 0;
    }

    /** Highest ready version at or below maxQ (0 if none). */
    private int bestReady(int maxQ) {
        if (info == null) return 0;
        JSONArray vs = info.optJSONArray("variants");
        int best = 0;
        for (int i = 0; vs != null && i < vs.length(); i++) {
            JSONObject v = vs.optJSONObject(i);
            int q = v.optInt("q");
            if (v.optBoolean("ready") && q <= maxQ && q > best) best = q;
        }
        return best;
    }

    private JSONObject firstPending() {
        JSONArray vs = info == null ? null : info.optJSONArray("variants");
        for (int i = 0; vs != null && i < vs.length(); i++) { JSONObject v = vs.optJSONObject(i); if (!v.optBoolean("ready") && !v.optBoolean("failed")) return v; }
        return null;
    }
    private int progressOf(JSONObject v) { return v == null ? 0 : v.optInt("progress"); }

    private String origLabel() {
        int q = info == null ? 0 : info.optInt("quality");
        return q > 0 ? "Original · " + q + "p" : "Original";
    }

    private void updateSubtitle() {
        String q = playingQ > 0 ? playingQ + "p" : (info != null && info.optInt("quality") > 0 ? info.optInt("quality") + "p" : "");
        subtitle.setText((index + 1) + " of " + list.size() + (q.isEmpty() || !isVideo(item) ? "" : " · " + q) + " · " + Ui.size(item.size));
        String pref = "auto".equals(qualityPref) ? "Auto" : "orig".equals(qualityPref) ? "Original" : qualityPref + "p";
        qualityBtn.setText(isVideo(item) ? (q.isEmpty() ? pref : ("auto".equals(qualityPref) ? "Auto · " + q : q)) : "Audio");
    }

    private void qualityMenu(View anchor) {
        if (!isVideo(item)) return;
        main.removeCallbacks(hide);
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, ("auto".equals(qualityPref) ? "● " : "") + "Auto (best on Wi-Fi, lighter on mobile data)");
        m.getMenu().add(0, 2, 0, ("orig".equals(qualityPref) ? "● " : "") + origLabel());
        JSONArray vs = info == null ? null : info.optJSONArray("variants");
        for (int i = 0; vs != null && i < vs.length(); i++) {
            JSONObject v = vs.optJSONObject(i);
            int q = v.optInt("q");
            String state = v.optBoolean("ready") ? "" : v.optBoolean("failed") ? " (not available)" : " (preparing " + v.optInt("progress") + "%)";
            m.getMenu().add(0, 100 + q, 0, (String.valueOf(q).equals(qualityPref) ? "● " : "") + q + "p" + (v.optBoolean("compat") ? " (compatible)" : "") + state);
        }
        if (info == null) m.getMenu().add(0, 3, 0, "Checking which qualities exist…").setEnabled(false);
        else if (vs == null || vs.length() == 0) m.getMenu().add(0, 3, 0, "No smaller versions (already low resolution)").setEnabled(false);
        m.setOnMenuItemClickListener(mi -> {
            int id = mi.getItemId();
            if (id == 1) qualityPref = "auto";
            else if (id == 2) qualityPref = "orig";
            else if (id >= 100) {
                int q = id - 100;
                JSONObject v = null;
                for (int i = 0; vs != null && i < vs.length(); i++) if (vs.optJSONObject(i).optInt("q") == q) v = vs.optJSONObject(i);
                if (v == null || !v.optBoolean("ready")) {
                    Ui.toast(this, v != null && v.optBoolean("failed") ? q + "p couldn't be made for this video." : q + "p is still being prepared on the server (" + progressOf(v) + "%). Try again in a little while.");
                    return true;
                }
                qualityPref = String.valueOf(q);
            }
            prefs.edit().putString("quality", qualityPref).apply();
            int want = resolveQuality();
            if (want != playingQ) start(want, safePos());
            updateSubtitle();
            scheduleHide();
            return true;
        });
        m.setOnDismissListener(x -> scheduleHide());
        m.show();
        fetchInfo(false);
    }

    private void speedMenu(View anchor) {
        main.removeCallbacks(hide);
        PopupMenu m = new PopupMenu(this, anchor);
        for (int i = 0; i < SPEEDS.length; i++) m.getMenu().add(0, i, 0, (SPEEDS[i] == speed ? "● " : "") + SPEEDS[i] + "x" + (SPEEDS[i] == 1f ? " (normal)" : ""));
        m.setOnMenuItemClickListener(mi -> { speed = SPEEDS[mi.getItemId()]; applySpeed(); return true; });
        m.setOnDismissListener(x -> scheduleHide());
        m.show();
    }

    private void moreMenu(View anchor) {
        main.removeCallbacks(hide);
        PopupMenu m = new PopupMenu(this, anchor);
        for (int i = 0; i < REPEAT_NAMES.length; i++) m.getMenu().add(0, 10 + i, 0, (repeat == i ? "● " : "") + REPEAT_NAMES[i]);
        m.getMenu().add(0, 1, 0, "Download to phone");
        m.getMenu().add(0, 2, 0, "Share link");
        m.getMenu().add(0, 3, 0, "Open with another app");
        m.setOnMenuItemClickListener(mi -> {
            int id = mi.getItemId();
            if (id >= 10) { repeat = id - 10; prefs.edit().putInt("repeat", repeat).apply(); applyRepeat(); }
            else if (id == 1) Files.download(this, item);
            else if (id == 2) Files.shareLink(this, item, null);
            else {
                Ui.toast(this, "Downloading " + Ui.size(item.size) + " to open it…");
                Item it = item;
                Files.fetch(this, it, null, null, (f, e) -> { if (f != null) Files.openWith(this, it, f); else Ui.toast(this, Api.message(e)); });
            }
            return true;
        });
        m.setOnDismissListener(x -> scheduleHide());
        m.show();
    }

    // ------------------------------------------------------------------ screen
    private void fit() {
        if (videoW <= 0 || videoH <= 0 || stage.getWidth() == 0) return;
        float s = Math.min(stage.getWidth() / (float) videoW, stage.getHeight() / (float) videoH);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) video.getLayoutParams();
        lp.width = Math.round(videoW * s);
        lp.height = Math.round(videoH * s);
        lp.gravity = Gravity.CENTER;
        video.setLayoutParams(lp);
    }

    private void rotate() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        scheduleHide();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        stage.post(this::fit);
    }

    private void showControls(boolean on) {
        controls.setVisibility(on && !inPip ? View.VISIBLE : View.GONE);
        //noinspection deprecation
        getWindow().getDecorView().setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                : View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        if (on) scheduleHide();
    }

    private void scheduleHide() {
        main.removeCallbacks(hide);
        if (mp != null && prepared && mp.isPlaying()) main.postDelayed(hide, 3500);
    }

    private void flash(String s) {
        bubble.setText(s);
        bubble.animate().cancel();
        bubble.setAlpha(1f);
        bubble.animate().alpha(0f).setStartDelay(700).setDuration(400).start();
    }

    private void showNote(String s) { note.setText(s); note.setVisibility(View.VISIBLE); spinner.setVisibility(View.GONE); }
    private void hideNote() { note.setVisibility(View.GONE); }

    private static String fmt(int ms) {
        int s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ surface / lifecycle
    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { surface = new Surface(st); if (mp != null) mp.setSurface(surface); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        if (mp != null) try { mp.setSurface(null); } catch (Exception ignored) {}
        if (surface != null) surface.release();
        surface = null;
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (mp != null && prepared && mp.isPlaying() && isVideo(item) && videoW > 0) {
            float r = Math.max(1 / 2.3f, Math.min(2.3f, videoW / (float) videoH));
            try {
                enterPictureInPictureMode(new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(Math.round(r * 1000), 1000)).build());
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean pip, Configuration c) {
        super.onPictureInPictureModeChanged(pip, c);
        inPip = pip;
        showControls(!pip);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!isInPictureInPictureMode() && mp != null && prepared && mp.isPlaying()) mp.pause();
        updatePlayIcon();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mp != null && prepared && !userPaused && !mp.isPlaying()) { mp.start(); updatePlayIcon(); }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (inPip && mp != null && prepared && mp.isPlaying()) { mp.pause(); userPaused = true; }   // PiP window closed
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacksAndMessages(null);
        playSeq++;
        releasePlayer();
        io.shutdownNow();
    }
}
