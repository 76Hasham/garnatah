package site.garnatah.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Full-screen photo viewer: zoom, swipe through the folder in the drive's sort order. */
public class PhotoActivity extends Activity {
    /** Set by the drive just before opening (same process). */
    public static List<Item> playlist = new ArrayList<>();
    public static int startIndex = 0;

    private List<Item> list;
    private int index;
    private ZoomImageView image;
    private TextView title, counter, status;
    private ProgressBar spinner;
    private LinearLayout top, bottom;
    private boolean chrome = true;
    private boolean[] current = null;
    private int loadSeq = 0;
    private ThumbLoader thumbs;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        list = new ArrayList<>(playlist);
        if (list.isEmpty()) { finish(); return; }
        index = Math.max(0, Math.min(startIndex, list.size() - 1));
        thumbs = new ThumbLoader(this);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF000000);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        image = new ZoomImageView(this);
        image.setListener(new ZoomImageView.Listener() {
            @Override public void onSwipe(boolean next) { go(next ? 1 : -1); }
            @Override public void onTap() { setChrome(!chrome); }
        });
        root.addView(image, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        root.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.CENTER));
        status = Ui.text(this, "", 13, 0xFFDDDDDD);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER);
        sl.topMargin = Ui.dp(this, 52);
        root.addView(status, sl);

        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xCC000000, 0x00000000}));
        int p = Ui.dp(this, 6);
        top.setPadding(p, Ui.dp(this, 28), p, Ui.dp(this, 22));
        ImageButton back = Ui.iconButton(this, R.drawable.ic_back, "Back");
        back.setOnClickListener(v -> finish());
        top.addView(back);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(Ui.dp(this, 8), 0, 0, 0);
        title = Ui.bold(this, "", 16, 0xFFFFFFFF);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        counter = Ui.text(this, "", 12, 0xFFCCCCCC);
        titles.addView(title);
        titles.addView(counter);
        top.addView(titles, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        ImageButton more = Ui.iconButton(this, R.drawable.ic_more, "More");
        more.setOnClickListener(this::menu);
        top.addView(more);
        root.addView(top, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP));

        bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER);
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xCC000000, 0x00000000}));
        bottom.setPadding(p, Ui.dp(this, 24), p, Ui.dp(this, 22));
        ImageButton prev = Ui.iconButton(this, R.drawable.ic_prev, "Previous photo");
        prev.setOnClickListener(v -> go(-1));
        ImageButton dl = Ui.iconButton(this, R.drawable.ic_download, "Download");
        dl.setOnClickListener(v -> Files.download(this, list.get(index)));
        ImageButton share = Ui.iconButton(this, R.drawable.ic_link, "Share link");
        share.setOnClickListener(v -> Files.shareLink(this, list.get(index), null));
        ImageButton next = Ui.iconButton(this, R.drawable.ic_next, "Next photo");
        next.setOnClickListener(v -> go(1));
        for (View v : new View[]{prev, dl, share, next}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52));
            lp.leftMargin = lp.rightMargin = Ui.dp(this, 12);
            bottom.addView(v, lp);
        }
        root.addView(bottom, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM));
        setContentView(root);
        show();
    }

    private void setChrome(boolean on) {
        chrome = on;
        top.animate().alpha(on ? 1 : 0).setDuration(180).start();
        bottom.animate().alpha(on ? 1 : 0).setDuration(180).start();
        top.setVisibility(View.VISIBLE);
        bottom.setVisibility(View.VISIBLE);
        if (!on) { top.postDelayed(() -> { if (!chrome) { top.setVisibility(View.GONE); bottom.setVisibility(View.GONE); } }, 200); }
        //noinspection deprecation
        getWindow().getDecorView().setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                : View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void go(int step) {
        int n = index + step;
        if (n < 0 || n >= list.size()) { Ui.toast(this, step > 0 ? "That's the last photo in this folder" : "That's the first photo"); return; }
        index = n;
        float dir = step > 0 ? -1 : 1;
        image.animate().translationX(dir * image.getWidth() * 0.3f).alpha(0f).setDuration(140).withEndAction(() -> {
            show();
            image.setTranslationX(-dir * image.getWidth() * 0.3f);
            image.animate().translationX(0).alpha(1f).setDuration(180).start();
        }).start();
    }

    private void show() {
        final int seq = ++loadSeq;
        if (current != null) current[0] = true;   // stop any download for the previous photo
        final boolean[] myCancel = {false};
        current = myCancel;
        Item it = list.get(index);
        title.setText(it.name);
        counter.setText((index + 1) + " of " + list.size() + " · " + Ui.size(it.size));
        image.setImageDrawable(null);
        if (it.thumb) thumbs.load(it.id, image);   // blurry preview first
        spinner.setVisibility(View.VISIBLE);
        status.setText("");
        Files.fetch(this, it, myCancel, (got, total) -> { if (seq == loadSeq) status.setText(total > 0 ? (got * 100 / total) + "%" : Ui.size(got)); },
                (file, err) -> {
                    if (seq != loadSeq) return;
                    if (err != null) { spinner.setVisibility(View.GONE); status.setText(Api.message(err)); return; }
                    decode(file, seq);
                });
        preloadNext();
    }

    private void decode(File f, int seq) {
        int maxSide = Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels) * 2;
        new Thread(() -> {
            Drawable d = null;
            try {
                if (Build.VERSION.SDK_INT >= 28) {
                    d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(f), (dec, info, src) -> {
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                        float s = Math.min(1f, maxSide / (float) Math.max(w, h));
                        if (s < 1f) dec.setTargetSize(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)));
                    });
                } else {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getPath(), o);
                    int sample = 1;
                    while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2;
                    o = new BitmapFactory.Options();
                    o.inSampleSize = sample;
                    Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
                    if (b != null) d = new BitmapDrawable(getResources(), b);
                }
            } catch (Exception ignored) {}
            final Drawable fd = d;
            runOnUiThread(() -> {
                if (seq != loadSeq) return;
                spinner.setVisibility(View.GONE);
                if (fd == null) { status.setText("This photo format can't be shown here. Use ⋮ → Open with another app."); return; }
                status.setText("");
                image.setTag(null);                    // a late thumbnail must not replace the full photo
                image.setImageTintList(null);
                image.setImageDrawable(fd);
                if (Build.VERSION.SDK_INT >= 28 && fd instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) fd).start();
            });
        }).start();
    }

    private void preloadNext() {
        if (index + 1 < list.size()) {
            Item n = list.get(index + 1);
            if (n.size < 30L * 1024 * 1024) Files.fetch(this, n, null, null, (f, e) -> {});
        }
    }

    private void menu(View anchor) {
        Item it = list.get(index);
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Download to phone");
        m.getMenu().add(0, 2, 0, "Share link");
        m.getMenu().add(0, 3, 0, "Open with another app");
        m.setOnMenuItemClickListener(mi -> {
            if (mi.getItemId() == 1) Files.download(this, it);
            else if (mi.getItemId() == 2) Files.shareLink(this, it, null);
            else Files.fetch(this, it, null, null, (f, e) -> { if (f != null) Files.openWith(this, it, f); else Ui.toast(this, Api.message(e)); });
            return true;
        });
        m.show();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        if (req == Files.REQ_STORAGE && r.length > 0 && r[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) Files.download(this, list.get(index));
    }

    @Override protected void onDestroy() { super.onDestroy(); if (current != null) current[0] = true; loadSeq++; }
}
