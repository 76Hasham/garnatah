package site.garnatah.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** Small helpers to build the Garnatah look (black + raspberry) in code. */
public final class Ui {
    public static final int BG = 0xFF0A0A0B, PANEL = 0xFF141315, PANEL2 = 0xFF1B191C, LINE = 0xFF2B262A;
    public static final int TEXT = 0xFFF6EFF3, MUTED = 0xFFA79CA3, ACCENT = 0xFFC9367F, ACCENT_TEXT = 0xFFE0559A;
    public static final int DANGER = 0xFFFF5B4A, GOLD = 0xFFE9B949;
    public static final int DIALOG_THEME = android.R.style.Theme_Material_Dialog_Alert;

    private Ui() {}

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable box(Context c, int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    public static RippleDrawable ripple(Context c, int fill, int stroke, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), box(c, fill, stroke, radiusDp), null);
    }

    public static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    public static TextView bold(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static EditText input(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(0xFF6E646A);
        e.setTextColor(TEXT);
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setBackground(box(c, PANEL2, LINE, 10));
        int p = dp(c, 14);
        e.setPadding(p, dp(c, 12), p, dp(c, 12));
        return e;
    }

    public static Button primary(Context c, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        b.setBackground(ripple(c, ACCENT, 0, 12));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 50));
        return b;
    }

    public static Button secondary(Context c, String label) {
        Button b = primary(c, label);
        b.setTypeface(Typeface.DEFAULT);
        b.setTextColor(TEXT);
        b.setBackground(ripple(c, PANEL2, LINE, 12));
        return b;
    }

    public static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(color));
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return i;
    }

    public static ImageButton iconButton(Context c, int res, String description) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(res);
        b.setImageTintList(ColorStateList.valueOf(TEXT));
        b.setContentDescription(description);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, box(c, Color.WHITE, 0, 22)));
        int p = dp(c, 10);
        b.setPadding(p, p, p, p);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        return b;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    public static LinearLayout.LayoutParams lpm(Context c, int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(c, top);
        return p;
    }
    public static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    public static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }

    public static AlertDialog.Builder dialog(Context c) { return new AlertDialog.Builder(c, DIALOG_THEME); }

    /** A dialog that asks for one line of text. */
    public interface OnText { void done(String value); }
    public static void ask(Activity a, String title, String initial, String okLabel, OnText cb) {
        EditText e = input(a, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(initial);
        e.setSelectAllOnFocus(true);
        FrameLayout wrap = new FrameLayout(a);
        int p = dp(a, 20);
        wrap.setPadding(p, dp(a, 8), p, 0);
        wrap.addView(e);
        AlertDialog d = dialog(a).setTitle(title).setView(wrap)
                .setPositiveButton(okLabel, (x, w) -> {
                    String v = e.getText().toString().trim();
                    if (!v.isEmpty()) cb.done(v);
                })
                .setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            e.requestFocus();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ACCENT_TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(MUTED);
        });
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    public static void confirm(Activity a, String title, String msg, String okLabel, Runnable ok) {
        AlertDialog d = dialog(a).setTitle(title).setMessage(msg)
                .setPositiveButton(okLabel, (x, w) -> ok.run())
                .setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(DANGER);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(MUTED);
        });
        d.show();
    }

    public static String size(long b) {
        if (b < 1024) return b + " B";
        String[] u = {"KB", "MB", "GB", "TB"};
        double v = b;
        int i = -1;
        do { v /= 1024; i++; } while (v >= 1024 && i < u.length - 1);
        return String.format(Locale.US, v >= 100 ? "%.0f %s" : "%.1f %s", v, u[i]);
    }

    public static String date(long ms) {
        if (ms <= 0) return "";
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(ms));
    }

    public static int kindIcon(String kind) {
        switch (kind) {
            case "folder": return R.drawable.ic_folder;
            case "image": return R.drawable.ic_image;
            case "video": return R.drawable.ic_video;
            case "music": return R.drawable.ic_music;
            case "doc": return R.drawable.ic_doc;
            case "archive": return R.drawable.ic_archive;
            default: return R.drawable.ic_file;
        }
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(MATCH, 1));
        return v;
    }

    public static void center(LinearLayout l) { l.setGravity(Gravity.CENTER_HORIZONTAL); }

    // ---------- shared pieces used by several screens ----------

    /** Screen title bar with a back arrow (MEGA-style app bar). */
    public static LinearLayout topBar(Activity a, String title, Runnable onBack) {
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int p = dp(a, 6);
        bar.setPadding(p, p, dp(a, 16), p);
        ImageButton back = iconButton(a, R.drawable.ic_back, "Back");
        back.setOnClickListener(v -> { if (onBack != null) onBack.run(); else a.finish(); });
        bar.addView(back);
        TextView t = bold(a, title, 20, TEXT);
        t.setPadding(dp(a, 10), 0, 0, 0);
        t.setSingleLine(true);
        bar.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        bar.setTag(t);
        return bar;
    }

    /** "In the memory of Gharnata" footer with the Nasrid flag. */
    public static LinearLayout memorial(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView flag = new ImageView(c);
        flag.setImageResource(R.drawable.nasrid_flag);
        flag.setScaleType(ImageView.ScaleType.CENTER_CROP);
        flag.setBackground(box(c, PANEL2, 0, 4));
        flag.setClipToOutline(true);
        flag.setContentDescription("Flag of the Nasrid Emirate of Granada");
        row.addView(flag, new LinearLayout.LayoutParams(dp(c, 54), dp(c, 32)));
        TextView t = text(c, "In the memory of Gharnāṭa — Granada, the last city of al-Andalus (1238–1492).", 12, MUTED);
        t.setPadding(dp(c, 12), 0, 0, 0);
        t.setLineSpacing(0, 1.15f);
        row.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        return row;
    }

    /** Password box with a show/hide eye. getTag() returns the EditText. */
    public static FrameLayout password(Context c, String hint) {
        FrameLayout f = new FrameLayout(c);
        EditText e = input(c, hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setPadding(e.getPaddingLeft(), e.getPaddingTop(), dp(c, 52), e.getPaddingBottom());
        f.addView(e, new FrameLayout.LayoutParams(MATCH, WRAP));
        ImageButton eye = iconButton(c, R.drawable.ic_eye, "Show password");
        eye.setImageTintList(ColorStateList.valueOf(MUTED));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(c, 44), dp(c, 44), Gravity.END | Gravity.CENTER_VERTICAL);
        lp.rightMargin = dp(c, 4);
        f.addView(eye, lp);
        eye.setOnClickListener(v -> {
            boolean hidden = (e.getInputType() & InputType.TYPE_TEXT_VARIATION_PASSWORD) == InputType.TYPE_TEXT_VARIATION_PASSWORD;
            int sel = e.getSelectionEnd();
            e.setInputType(InputType.TYPE_CLASS_TEXT | (hidden ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            e.setTypeface(Typeface.DEFAULT);
            e.setSelection(Math.max(0, sel));
            eye.setImageResource(hidden ? R.drawable.ic_eye_off : R.drawable.ic_eye);
        });
        f.setTag(e);
        return f;
    }

    /** A rounded panel ("card") with a heading. */
    public static LinearLayout card(Context c, String heading) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(c, PANEL, LINE, 16));
        int p = dp(c, 18);
        card.setPadding(p, p, p, p);
        if (heading != null) card.addView(bold(c, heading, 17, TEXT));
        return card;
    }

    public static LinearLayout.LayoutParams cardLp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, 14);
        return lp;
    }

    /** Small rounded label (badge). */
    public static TextView pill(Context c, String s, int color) {
        TextView t = text(c, s, 11, color);
        t.setBackground(box(c, (color & 0x00FFFFFF) | 0x26000000, 0, 20));
        t.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        return t;
    }

    /** A thin progress bar for storage use. */
    public static android.widget.ProgressBar meter(Context c, long used, long total) {
        android.widget.ProgressBar b = new android.widget.ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        b.setMax(1000);
        b.setProgress(total > 0 ? (int) Math.min(1000, used * 1000 / total) : 0);
        b.setProgressTintList(ColorStateList.valueOf(total > 0 && used * 10 > total * 9 ? DANGER : ACCENT));
        b.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        return b;
    }

    public static String ago(long ms) {
        if (ms <= 0) return "never";
        long s = (System.currentTimeMillis() - ms) / 1000;
        if (s < 60) return "just now";
        if (s < 3600) return (s / 60) + " min ago";
        if (s < 86400) return (s / 3600) + " h ago";
        if (s < 86400 * 7) return (s / 86400) + " d ago";
        return date(ms);
    }

    /** Wording for security-log events (same as the website). */
    public static String eventLabel(String type) {
        switch (type) {
            case "login": return "Signed in";
            case "login_failed": return "Wrong password";
            case "login_2fa_failed": return "Wrong 2FA code";
            case "account_locked": return "Account locked (too many wrong attempts)";
            case "password_changed": return "Password changed";
            case "password_reset": return "Password reset by email";
            case "password_check_failed": return "Wrong password (account settings)";
            case "email_changed": return "Email address changed";
            case "2fa_enabled": return "Two-factor sign-in turned on";
            case "2fa_disabled": return "Two-factor sign-in turned off";
            case "2fa_check_failed": return "Wrong 2FA code (account settings)";
            case "recovery_codes_regenerated": return "New recovery codes made";
            case "session_revoked": return "Signed out a device";
            case "sessions_revoked": return "Signed out other devices";
            case "signup": return "Account created";
            case "email_verified": return "Email confirmed";
            case "account_deleted": return "Account deleted";
            case "admin_changed_user": return "Admin changed a user";
            case "admin_deleted_user": return "Admin deleted a user";
            case "admin_signed_out_user": return "Admin signed a user out";
            case "folder_shared": return "Shared a folder with a link";
            default: return type;
        }
    }
    public static boolean eventBad(String type) {
        return type.contains("failed") || type.equals("account_locked") || type.equals("account_deleted") || type.equals("admin_deleted_user");
    }

    public static View eventRow(Context c, org.json.JSONObject e, boolean withEmail) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        String type = e.optString("type");
        boolean bad = eventBad(type);
        r.addView(icon(c, bad ? R.drawable.ic_alert : R.drawable.ic_check, bad ? DANGER : 0xFF4CD08A, 18));
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(c, 12), 0, 0, 0);
        String detail = e.optString("detail", "");
        if ("null".equals(detail)) detail = "";
        t.addView(text(c, eventLabel(type) + (detail.isEmpty() ? "" : " · " + detail), 14, TEXT));
        StringBuilder meta = new StringBuilder();
        if (withEmail && !e.isNull("email")) meta.append(e.optString("email")).append(" · ");
        if (!e.isNull("device") && !e.optString("device").isEmpty()) meta.append(e.optString("device")).append(" · ");
        if (!e.isNull("ip")) meta.append(e.optString("ip")).append(" · ");
        meta.append(ago(e.optLong("created_at")));
        t.addView(text(c, meta.toString(), 12, MUTED));
        r.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        return r;
    }

}
