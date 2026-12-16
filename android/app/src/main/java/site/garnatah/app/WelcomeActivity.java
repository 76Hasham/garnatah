package site.garnatah.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** First screen: the onboarding tour (swipe through), then Sign in / Create account. */
public class WelcomeActivity extends Activity {
    private static final int[][] ICONS = {{R.drawable.logo, 0}, {R.drawable.ic_shield, 1}, {R.drawable.ic_upload, 1}, {R.drawable.ic_link, 1}};
    private static final String[] TITLES = {
            "Your private cloud",
            "Within the walls of the Alhambra",
            "Upload from anywhere",
            "Share with a link",
    };
    private static final String[] BODIES = {
            "Photos, videos and documents, kept on a server you own. No ads, no tracking, no Google.",
            "Encrypted connections, two-factor sign-in with an authenticator app, and a log of every sign-in.",
            "Uploads keep going in the background and pick up where they left off if the connection drops.",
            "Send anyone a download link, and switch it off whenever you like.",
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout stage;
    private LinearLayout dots;
    private int page = 0;
    private final Runnable auto = new Runnable() {
        @Override public void run() { show((page + 1) % TITLES.length, true); main.postDelayed(this, 6000); }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (Api.signedIn(this)) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        setContentView(build());
        show(0, false);
    }

    @Override protected void onResume() { super.onResume(); main.postDelayed(auto, 6000); }
    @Override protected void onPause() { super.onPause(); main.removeCallbacks(auto); }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF1A0E15, Ui.BG, Ui.BG}));
        int side = Ui.dp(this, 24);
        root.setPadding(side, Ui.dp(this, 20), side, Ui.dp(this, 18));

        root.addView(new GoldText(this, "ولا غالب إلا الله", 30), new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));

        stage = new FrameLayout(this);
        root.addView(stage, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) < Math.abs(vy)) return false;
                boolean rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                boolean next = (vx < 0) != rtl;
                show(next ? Math.min(TITLES.length - 1, page + 1) : Math.max(0, page - 1), true);
                main.removeCallbacks(auto);
                main.postDelayed(auto, 9000);
                return true;
            }
        });
        stage.setOnTouchListener((v, e) -> gd.onTouchEvent(e));

        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < TITLES.length; i++) {
            View d = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 8), Ui.dp(this, 8));
            lp.leftMargin = lp.rightMargin = Ui.dp(this, 4);
            final int idx = i;
            d.setOnClickListener(v -> show(idx, true));
            dots.addView(d, lp);
        }
        root.addView(dots, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 4));

        android.widget.Button signIn = Ui.primary(this, "Sign in");
        signIn.setOnClickListener(v -> startActivity(new Intent(this, AuthActivity.class).putExtra("mode", "login")));
        root.addView(signIn, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 52), 26));
        android.widget.Button create = Ui.secondary(this, "Create account");
        create.setOnClickListener(v -> startActivity(new Intent(this, AuthActivity.class).putExtra("mode", "signup")));
        root.addView(create, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 52), 12));

        root.addView(Ui.memorial(this), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 24));
        return root;
    }

    private View slide(int i) {
        LinearLayout s = new LinearLayout(this);
        s.setOrientation(LinearLayout.VERTICAL);
        s.setGravity(Gravity.CENTER);
        s.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);

        FrameLayout art = new FrameLayout(this);
        View halo = new View(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setGradientType(android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(Ui.dp(this, 100));
        g.setColors(new int[]{0x55C9367F, 0x1AC9367F, 0x00C9367F});
        halo.setBackground(g);
        art.addView(halo, new FrameLayout.LayoutParams(Ui.dp(this, 200), Ui.dp(this, 200), Gravity.CENTER));
        ImageView img = new ImageView(this);
        img.setImageResource(ICONS[i][0]);
        boolean tinted = ICONS[i][1] == 1;
        if (tinted) {
            img.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT_TEXT));
            img.setBackground(Ui.box(this, 0xFF1B1418, 0x66C9367F, 40));
            int p = Ui.dp(this, 26);
            img.setPadding(p, p, p, p);
        }
        int sz = Ui.dp(this, tinted ? 112 : 190);
        art.addView(img, new FrameLayout.LayoutParams(sz, sz, Gravity.CENTER));
        s.addView(art, new LinearLayout.LayoutParams(Ui.dp(this, 200), Ui.dp(this, 200)));

        if (i == 0) {
            TextView brand = Ui.bold(this, "Garnatah", 34, Ui.TEXT);
            brand.setLetterSpacing(0.04f);
            s.addView(brand, Ui.lpm(this, Ui.WRAP, Ui.WRAP, 6));
            TextView ar = Ui.text(this, "غرناطة", 26, Ui.ACCENT_TEXT);
            try { ar.setTypeface(getResources().getFont(R.font.uthman_taha_naskh)); } catch (Exception ignored) {}
            ar.setGravity(Gravity.CENTER);
            ar.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            ar.setTextDirection(View.TEXT_DIRECTION_RTL);
            s.addView(ar, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        }
        TextView t = Ui.bold(this, i == 0 ? "Your private cloud. Your files, kept safe within the walls of the Alhambra." : TITLES[i],
                i == 0 ? 16 : 23, i == 0 ? Ui.MUTED : Ui.TEXT);
        if (i == 0) t.setTypeface(Typeface.DEFAULT);
        t.setGravity(Gravity.CENTER);
        s.addView(t, Ui.lpm(this, Ui.MATCH, Ui.WRAP, i == 0 ? 8 : 18));
        if (i > 0) {
            TextView b = Ui.text(this, BODIES[i], 15, Ui.MUTED);
            b.setGravity(Gravity.CENTER);
            b.setLineSpacing(0, 1.2f);
            s.addView(b, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        }
        return s;
    }

    private void show(int i, boolean animate) {
        boolean forward = i >= page;
        page = i;
        View old = stage.getChildCount() > 0 ? stage.getChildAt(0) : null;
        View neu = slide(i);
        stage.addView(neu, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        if (animate && old != null) {
            float w = stage.getWidth() * 0.25f * (forward ? 1 : -1);
            neu.setAlpha(0f);
            neu.setTranslationX(w);
            neu.animate().alpha(1f).translationX(0).setDuration(320).start();
            old.animate().alpha(0f).translationX(-w).setDuration(260).withEndAction(() -> stage.removeView(old)).start();
        } else if (old != null) stage.removeView(old);
        for (int k = 0; k < dots.getChildCount(); k++) {
            boolean on = k == i;
            View d = dots.getChildAt(k);
            d.setBackground(Ui.box(this, on ? Ui.ACCENT : 0xFF3A3237, 0, 4));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) d.getLayoutParams();
            lp.width = Ui.dp(this, on ? 22 : 8);
            d.setLayoutParams(lp);
        }
    }
}
