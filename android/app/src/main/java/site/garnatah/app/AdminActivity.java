package site.garnatah.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The admin panel, natively: server overview, users (quota, verify, admin, unlock, 2FA reset, disable, delete), security log. */
public class AdminActivity extends Activity {
    private static final String[] TABS = {"Overview", "Users", "Security log"};
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView[] tabViews = new TextView[3];
    private LinearLayout col;
    private ProgressBar loading;
    private int tab = 0;
    private boolean problemsOnly = false;
    private long me = -1;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.topBar(this, "Admin panel", null));

        LinearLayout seg = new LinearLayout(this);
        seg.setBackground(Ui.box(this, Ui.PANEL, Ui.LINE, 12));
        int sp = Ui.dp(this, 4);
        seg.setPadding(sp, sp, sp, sp);
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, TABS[i], 14, Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            t.setOnClickListener(v -> select(idx));
            seg.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            tabViews[i] = t;
        }
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        segLp.leftMargin = segLp.rightMargin = Ui.dp(this, 16);
        root.addView(seg, segLp);

        FrameLayout frame = new FrameLayout(this);
        ScrollView scroll = new ScrollView(this);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, Ui.dp(this, 2), p, Ui.dp(this, 28));
        scroll.addView(col);
        frame.addView(scroll);
        loading = new ProgressBar(this);
        loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        frame.addView(loading, new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.CENTER));
        root.addView(frame, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        setContentView(root);
        select(0);
    }

    @Override protected void onDestroy() { super.onDestroy(); io.shutdownNow(); }

    private void select(int i) {
        tab = i;
        for (int k = 0; k < tabViews.length; k++) {
            boolean on = k == i;
            tabViews[k].setTextColor(on ? 0xFFFFFFFF : Ui.MUTED);
            tabViews[k].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabViews[k].setBackground(on ? Ui.box(this, Ui.ACCENT, 0, 9) : null);
        }
        reload();
    }

    private void reload() {
        col.removeAllViews();
        loading.setVisibility(View.VISIBLE);
        final int which = tab;
        String path = which == 0 ? "/api/admin/overview" : which == 1 ? "/api/admin/users" : "/api/admin/events?limit=300";
        io.execute(() -> {
            try {
                JSONObject r = Api.get(this, path);
                main.post(() -> {
                    if (which != tab) return;
                    loading.setVisibility(View.GONE);
                    if (which == 0) overview(r); else if (which == 1) users(r); else log(r);
                });
            } catch (Exception e) {
                main.post(() -> { loading.setVisibility(View.GONE); fail(e); });
            }
        });
    }

    private void fail(Exception e) {
        if (e instanceof Api.ApiException && ((Api.ApiException) e).isAuth() && !Api.signedIn(this)) {
            startActivity(new Intent(this, AuthActivity.class).putExtra("mode", "login")
                    .putExtra("msg", "Your session ended. Please sign in again.").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        Ui.toast(this, Api.message(e));
    }

    private interface Call { JSONObject run() throws Exception; }
    private void act(String ok, Call c) {
        io.execute(() -> {
            try { c.run(); main.post(() -> { if (ok != null) Ui.toast(this, ok); reload(); }); }
            catch (Exception e) { main.post(() -> fail(e)); }
        });
    }

    // ------------------------------------------------------------------ overview
    private void overview(JSONObject o) {
        JSONObject disk = o.optJSONObject("disk");
        long total = disk != null ? disk.optLong("total") : 0, free = disk != null ? disk.optLong("free") : 0;
        long stored = o.optLong("stored"), alloc = o.optLong("quotaAllocated");

        List<String> warnings = new ArrayList<>();
        if (total > 0 && free * 10 < total) warnings.add("The phone's storage is almost full (" + Ui.size(free) + " free).");
        if (total > 0 && alloc > total) warnings.add("Quotas add up to " + Ui.size(alloc) + ", more than the disk (" + Ui.size(total) + ").");
        if (!o.optBoolean("mailConfigured")) warnings.add("Email isn't set up: sign-up confirmations and password resets won't be sent.");
        if (o.optBoolean("signupOpen") && !o.optBoolean("requireVerify")) warnings.add("Anyone can sign up without confirming their email.");
        for (String w : warnings) {
            LinearLayout card = Ui.card(this, null);
            card.setBackground(Ui.box(this, 0x1AFF5B4A, 0x66FF5B4A, 14));
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(Ui.icon(this, R.drawable.ic_alert, Ui.DANGER, 20));
            TextView t = Ui.text(this, w, 14, Ui.TEXT);
            t.setPadding(Ui.dp(this, 12), 0, 0, 0);
            r.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            card.addView(r);
            col.addView(card, Ui.cardLp(this));
        }

        LinearLayout grid1 = row(stat("Users", String.valueOf(o.optLong("users")), R.drawable.ic_users),
                stat("Files", String.valueOf(o.optLong("files")), R.drawable.ic_file));
        LinearLayout grid2 = row(stat("Stored", Ui.size(stored), R.drawable.ic_cloud),
                stat("In trash", Ui.size(o.optLong("trash")), R.drawable.ic_trash));
        col.addView(grid1, Ui.cardLp(this));
        col.addView(grid2, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));

        LinearLayout d = Ui.card(this, "Phone storage");
        if (total > 0) {
            d.addView(Ui.text(this, Ui.size(total - free) + " used of " + Ui.size(total) + " · " + Ui.size(free) + " free", 14, Ui.MUTED), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));
            d.addView(Ui.meter(this, total - free, total), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));
        }
        d.addView(kv("Quotas given out", Ui.size(alloc)));
        d.addView(kv("Thumbnails cache", Ui.size(o.optLong("thumbs"))));
        d.addView(kv("Video quality versions", Ui.size(o.optLong("videoVersions"))));
        d.addView(kv("Unfinished uploads", Ui.size(o.optLong("partial"))));
        d.addView(kv("Default quota", Ui.size(o.optLong("defaultQuota"))));
        col.addView(d, Ui.cardLp(this));

        LinearLayout s = Ui.card(this, "Server");
        long up = (long) o.optDouble("uptime");
        s.addView(kv("Running for", up >= 86400 ? up / 86400 + " d " + (up % 86400) / 3600 + " h" : up / 3600 + " h " + (up % 3600) / 60 + " min"));
        s.addView(kv("Address", o.isNull("publicUrl") ? "—" : o.optString("publicUrl")));
        s.addView(kv("Sign-ups", o.optBoolean("signupOpen") ? "Open" : "Closed"));
        s.addView(kv("Email confirmation", o.optBoolean("requireVerify") ? "Required" : "Off"));
        s.addView(kv("Email sending", o.optBoolean("mailConfigured") ? "Set up (Brevo)" : "Not set up"));
        s.addView(kv("Node.js", o.optString("node")));
        col.addView(s, Ui.cardLp(this));
    }

    private LinearLayout row(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        la.rightMargin = Ui.dp(this, 5);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        lb.leftMargin = Ui.dp(this, 5);
        r.addView(a, la);
        r.addView(b, lb);
        return r;
    }

    private View stat(String label, String value, int icon) {
        LinearLayout c = Ui.card(this, null);
        c.addView(Ui.icon(this, icon, Ui.ACCENT_TEXT, 22));
        c.addView(Ui.bold(this, value, 22, Ui.TEXT), Ui.lpm(this, Ui.WRAP, Ui.WRAP, 10));
        c.addView(Ui.text(this, label, 13, Ui.MUTED));
        return c;
    }

    private View kv(String k, String v) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, Ui.dp(this, 10), 0, 0);
        r.addView(Ui.text(this, k, 14, Ui.MUTED), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView t = Ui.text(this, v, 14, Ui.TEXT);
        t.setGravity(Gravity.END);
        r.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        return r;
    }

    // ------------------------------------------------------------------ users
    private void users(JSONObject r) {
        me = r.optLong("me", -1);
        JSONArray us = r.optJSONArray("users");
        int n = us == null ? 0 : us.length();
        col.addView(Ui.text(this, n + (n == 1 ? " account" : " accounts") + " · tap one to manage it", 13, Ui.MUTED), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        for (int i = 0; i < n; i++) {
            JSONObject u = us.optJSONObject(i);
            LinearLayout c = Ui.card(this, null);
            c.setBackground(Ui.ripple(this, Ui.PANEL, Ui.LINE, 16));
            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            String email = u.optString("email");
            TextView av = Ui.bold(this, email.isEmpty() ? "?" : email.substring(0, 1).toUpperCase(Locale.ROOT), 16, 0xFFFFFFFF);
            av.setGravity(Gravity.CENTER);
            av.setBackground(Ui.box(this, u.optInt("disabled") == 1 ? 0xFF3A3237 : Ui.ACCENT, 0, 20));
            top.addView(av, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
            LinearLayout who = new LinearLayout(this);
            who.setOrientation(LinearLayout.VERTICAL);
            who.setPadding(Ui.dp(this, 12), 0, 0, 0);
            TextView em = Ui.bold(this, email + (u.optLong("id") == me ? "  (you)" : ""), 15, Ui.TEXT);
            em.setSingleLine(true);
            who.addView(em);
            who.addView(Ui.text(this, u.optInt("files") + " files · last sign-in " + Ui.ago(u.optLong("last_login")), 12, Ui.MUTED));
            top.addView(who, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            top.addView(Ui.icon(this, R.drawable.ic_more, Ui.MUTED, 22));
            c.addView(top);

            LinearLayout badges = new LinearLayout(this);
            if (u.optInt("admin") == 1) badge(badges, "Admin", Ui.ACCENT_TEXT);
            if (u.optInt("twofa") == 1) badge(badges, "2FA", 0xFF4CD08A);
            if (u.optInt("admin") == 1 || u.optInt("clip") == 1) badge(badges, "Clipboard", Ui.GOLD);
            if (u.optInt("verified") == 0) badge(badges, "Unconfirmed", Ui.GOLD);
            if (u.optInt("locked") == 1) badge(badges, "Locked", Ui.DANGER);
            if (u.optInt("disabled") == 1) badge(badges, "Disabled", Ui.DANGER);
            if (badges.getChildCount() > 0) c.addView(badges, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));

            long used = u.optLong("used"), quota = u.optLong("quota");
            c.addView(Ui.text(this, Ui.size(used) + " of " + Ui.size(quota), 12, Ui.MUTED), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
            c.addView(Ui.meter(this, used, quota), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 4));
            c.setOnClickListener(v -> manage(u));
            col.addView(c, Ui.cardLp(this));
        }
    }

    private void badge(LinearLayout row, String s, int color) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        lp.rightMargin = Ui.dp(this, 6);
        row.addView(Ui.pill(this, s, color), lp);
    }

    private void manage(JSONObject u) {
        long id = u.optLong("id");
        String email = u.optString("email");
        boolean self = id == me;
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        String base = "/api/admin/users/" + id;

        labels.add("Change storage quota");
        actions.add(() -> {
            EditText e = Ui.input(this, "GB", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            e.setText(String.format(Locale.US, "%.0f", u.optLong("quota") / 1073741824.0));
            FrameLayout w = new FrameLayout(this);
            int p = Ui.dp(this, 22);
            w.setPadding(p, Ui.dp(this, 8), p, 0);
            w.addView(e);
            AlertDialog d = Ui.dialog(this).setTitle("Quota for " + email + " (GB)").setView(w)
                    .setPositiveButton("Save", (x, y) -> act("Quota updated", () ->
                            Api.patch(this, base, new JSONObject().put("quotaGb", Double.parseDouble(e.getText().toString().trim())))))
                    .setNegativeButton("Cancel", null).create();
            d.setOnShowListener(x -> { d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACCENT_TEXT); d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED); });
            d.show();
        });
        boolean verified = u.optInt("verified") == 1;
        labels.add(verified ? "Mark email as unconfirmed" : "Mark email as confirmed");
        actions.add(() -> act(null, () -> Api.patch(this, base, new JSONObject().put("verified", !verified))));
        if (!self) {
            boolean admin = u.optInt("admin") == 1;
            labels.add(admin ? "Remove admin rights" : "Make admin");
            actions.add(() -> Ui.confirm(this, admin ? "Remove admin rights?" : "Make " + email + " an admin?",
                    admin ? "They'll become a normal user." : "Admins can see every account, change quotas and delete users.",
                    admin ? "Remove" : "Make admin", () -> act(null, () -> Api.patch(this, base, new JSONObject().put("admin", !admin)))));
        }
        if (u.optInt("admin") != 1) {
            boolean clip = u.optInt("clip") == 1;
            labels.add(clip ? "Turn off clipboard" : "Turn on clipboard");
            if (clip) actions.add(() -> Ui.confirm(this, "Turn off the clipboard?", "Turns it off for " + email + " and deletes their clipboard history.",
                    "Turn off", () -> act("Clipboard turned off", () -> Api.patch(this, base, new JSONObject().put("clip", false)))));
            else actions.add(() -> act("Clipboard turned on", () -> Api.patch(this, base, new JSONObject().put("clip", true))));
        }
        if (u.optInt("locked") == 1) {
            labels.add("Unlock (allow sign-in now)");
            actions.add(() -> act("Unlocked", () -> Api.patch(this, base, new JSONObject().put("unlock", true))));
        }
        if (u.optInt("twofa") == 1) {
            labels.add("Reset two-factor sign-in");
            actions.add(() -> Ui.confirm(this, "Reset 2FA for " + email + "?", "Only do this if they lost their authenticator and recovery codes. They'll sign in with just their password.",
                    "Reset 2FA", () -> act("2FA reset", () -> Api.patch(this, base, new JSONObject().put("reset2fa", true)))));
        }
        labels.add("Sign out on all devices");
        actions.add(() -> act("Signed out everywhere", () -> Api.post(this, base + "/logout", new JSONObject())));
        if (!self) {
            boolean disabled = u.optInt("disabled") == 1;
            labels.add(disabled ? "Enable account" : "Disable account");
            actions.add(() -> {
                if (disabled) act("Account enabled", () -> Api.patch(this, base, new JSONObject().put("disabled", false)));
                else Ui.confirm(this, "Disable " + email + "?", "They're signed out and can't sign in. Their files are kept.", "Disable",
                        () -> act("Account disabled", () -> Api.patch(this, base, new JSONObject().put("disabled", true))));
            });
            labels.add("Delete account and all files");
            actions.add(() -> confirmDelete(email, base));
        }
        AlertDialog d = Ui.dialog(this).setTitle(email)
                .setItems(labels.toArray(new String[0]), (x, w) -> actions.get(w).run())
                .setNegativeButton("Close", null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED));
        d.show();
    }

    /** Deleting someone needs their email typed in, so it can't happen by a mis-tap. */
    private void confirmDelete(String email, String base) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22);
        box.setPadding(p, Ui.dp(this, 4), p, 0);
        box.addView(Ui.text(this, "This permanently deletes the account and every file in it. Type the email to confirm:", 14, Ui.MUTED));
        EditText e = Ui.input(this, email, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        box.addView(e, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 12));
        AlertDialog d = Ui.dialog(this).setTitle("Delete " + email + "?").setView(box)
                .setPositiveButton("Delete forever", (x, w) -> {
                    if (!e.getText().toString().trim().equalsIgnoreCase(email)) { Ui.toast(this, "The email didn't match. Nothing was deleted."); return; }
                    act("Account deleted", () -> Api.delete(this, base));
                })
                .setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> { d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.DANGER); d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED); });
        d.show();
    }

    // ------------------------------------------------------------------ security log
    private void log(JSONObject r) {
        LinearLayout filter = new LinearLayout(this);
        for (int i = 0; i < 2; i++) {
            final boolean prob = i == 1;
            TextView t = Ui.text(this, prob ? "Problems only" : "Everything", 13, problemsOnly == prob ? 0xFFFFFFFF : Ui.MUTED);
            t.setBackground(Ui.box(this, problemsOnly == prob ? Ui.ACCENT : Ui.PANEL2, problemsOnly == prob ? 0 : Ui.LINE, 16));
            t.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
            t.setOnClickListener(v -> { problemsOnly = prob; col.removeAllViews(); log(r); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
            lp.rightMargin = Ui.dp(this, 8);
            filter.addView(t, lp);
        }
        col.addView(filter, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        LinearLayout card = Ui.card(this, null);
        JSONArray ev = r.optJSONArray("events");
        int shown = 0;
        for (int i = 0; ev != null && i < ev.length(); i++) {
            JSONObject e = ev.optJSONObject(i);
            if (problemsOnly && !Ui.eventBad(e.optString("type"))) continue;
            card.addView(Ui.eventRow(this, e, true), Ui.lpm(this, Ui.MATCH, Ui.WRAP, shown == 0 ? 0 : 14));
            shown++;
        }
        if (shown == 0) card.addView(Ui.text(this, problemsOnly ? "No problems logged. All quiet." : "Nothing logged yet.", 14, Ui.MUTED));
        col.addView(card, Ui.cardLp(this));
    }
}
