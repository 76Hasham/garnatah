package site.garnatah.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Account & security, natively: storage, password, 2FA, recovery codes, devices, activity, delete. */
public class AccountActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout col;
    private ProgressBar loading;
    private JSONObject acc, me;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.topBar(this, "Account & security", null));
        FrameLayout frame = new FrameLayout(this);
        ScrollView scroll = new ScrollView(this);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, 0, p, Ui.dp(this, 28));
        scroll.addView(col);
        frame.addView(scroll);
        loading = new ProgressBar(this);
        loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        frame.addView(loading, new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.CENTER));
        root.addView(frame, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        setContentView(root);
        load();
    }

    @Override protected void onDestroy() { super.onDestroy(); io.shutdownNow(); }

    private void load() {
        io.execute(() -> {
            try {
                JSONObject a = Api.get(this, "/api/account");
                JSONObject m = Api.get(this, "/api/me");
                main.post(() -> { acc = a; me = m; loading.setVisibility(View.GONE); render(); });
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
    private interface Done { void ok(JSONObject r); }
    private void run(Call c, Done d) {
        io.execute(() -> {
            try { JSONObject r = c.run(); main.post(() -> d.ok(r)); }
            catch (Exception e) { main.post(() -> fail(e)); }
        });
    }

    // ------------------------------------------------------------------ page
    private void render() {
        col.removeAllViews();
        String email = acc.optString("email");

        // profile
        LinearLayout prof = Ui.card(this, null);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = Ui.bold(this, email.isEmpty() ? "?" : email.substring(0, 1).toUpperCase(), 22, 0xFFFFFFFF);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.box(this, Ui.ACCENT, 0, 28));
        row.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56)));
        LinearLayout who = new LinearLayout(this);
        who.setOrientation(LinearLayout.VERTICAL);
        who.setPadding(Ui.dp(this, 14), 0, 0, 0);
        TextView em = Ui.bold(this, email, 16, Ui.TEXT);
        em.setSingleLine(true);
        who.addView(em);
        LinearLayout tags = new LinearLayout(this);
        tags.addView(Ui.text(this, "Member since " + Ui.date(acc.optLong("created_at")) + "  ", 12, Ui.MUTED));
        if (acc.optBoolean("admin")) tags.addView(Ui.pill(this, "Admin", Ui.ACCENT_TEXT));
        who.addView(tags, Ui.lpm(this, Ui.WRAP, Ui.WRAP, 4));
        row.addView(who, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        prof.addView(row);
        long used = me.optLong("used"), quota = me.optLong("quota");
        prof.addView(Ui.text(this, "Storage: " + Ui.size(used) + " of " + Ui.size(quota) + " used", 13, Ui.MUTED), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 16));
        prof.addView(Ui.meter(this, used, quota), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        col.addView(prof, Ui.cardLp(this));

        if (acc.optBoolean("admin")) {
            Button adminBtn = Ui.secondary(this, "Open the admin panel");
            adminBtn.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_tools, 0, 0, 0);
            adminBtn.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT_TEXT));
            adminBtn.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
            adminBtn.setOnClickListener(v -> startActivity(new Intent(this, AdminActivity.class)));
            col.addView(adminBtn, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 52), 14));
        }

        // two-factor
        boolean on = acc.optBoolean("twofa");
        LinearLayout tfa = Ui.card(this, null);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.bold(this, "Two-factor sign-in", 17, Ui.TEXT), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        head.addView(Ui.pill(this, on ? "ON · " + acc.optInt("digits", 6) + " digits" : "OFF", on ? 0xFF4CD08A : Ui.MUTED));
        tfa.addView(head);
        TextView d = Ui.text(this, on ? "Signing in needs your password and a code from your authenticator app."
                : "Protect your drive even if someone learns your password: signing in will also need a code from an authenticator app such as Aegis.", 14, Ui.MUTED);
        d.setLineSpacing(0, 1.2f);
        tfa.addView(d, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));
        if (on) {
            int left = acc.optInt("recoveryLeft");
            tfa.addView(Ui.text(this, left + " of 10 recovery codes left." + (left <= 3 ? " Make new ones soon." : ""), 13, left <= 3 ? Ui.GOLD : Ui.MUTED), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
            Button codes = Ui.secondary(this, "Make new recovery codes");
            codes.setOnClickListener(v -> credentials("Make new recovery codes", "Your old recovery codes will stop working.", false, "Continue", body ->
                    run(() -> Api.post(this, "/api/2fa/recovery", body), r -> showCodes(r.optJSONArray("recoveryCodes"), false))));
            tfa.addView(codes, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 48), 14));
            Button off = Ui.secondary(this, "Turn off");
            off.setTextColor(Ui.DANGER);
            off.setOnClickListener(v -> credentials("Turn off two-factor sign-in", "Your account will be protected by your password only.", true, "Turn off", body ->
                    run(() -> Api.post(this, "/api/2fa/disable", body), r -> { Ui.toast(this, "Two-factor sign-in turned off"); load(); })));
            tfa.addView(off, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 48), 10));
        } else {
            Button turnOn = Ui.primary(this, "Turn on two-factor sign-in");
            turnOn.setOnClickListener(v -> start2fa());
            tfa.addView(turnOn, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 50), 14));
        }
        col.addView(tfa, Ui.cardLp(this));

        // password
        LinearLayout pw = Ui.card(this, "Password");
        TextView pwd = Ui.text(this, "Changing it signs you out on your other devices.", 14, Ui.MUTED);
        pw.addView(pwd, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        Button change = Ui.secondary(this, "Change password");
        change.setOnClickListener(v -> changePassword());
        pw.addView(change, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 48), 14));
        col.addView(pw, Ui.cardLp(this));

        // devices
        LinearLayout dev = Ui.card(this, "Where you're signed in");
        JSONArray ss = acc.optJSONArray("sessions");
        for (int i = 0; ss != null && i < ss.length(); i++) {
            JSONObject s = ss.optJSONObject(i);
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            String device = s.optString("device");
            r.addView(Ui.icon(this, device.contains("Android") || device.contains("iPhone") || device.contains("app") ? R.drawable.ic_phone : R.drawable.ic_laptop, Ui.MUTED, 22));
            LinearLayout t = new LinearLayout(this);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
            TextView dn = Ui.text(this, device + (s.optBoolean("current") ? "  (this device)" : ""), 14, Ui.TEXT);
            t.addView(dn);
            t.addView(Ui.text(this, s.optString("ip") + " · active " + Ui.ago(s.optLong("last_seen")), 12, Ui.MUTED));
            r.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            TextView out = Ui.text(this, "Sign out", 13, Ui.ACCENT_TEXT);
            out.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), 0, Ui.dp(this, 8));
            String id = s.optString("id");
            boolean current = s.optBoolean("current");
            out.setOnClickListener(v -> {
                if (current) { signOut(); return; }
                run(() -> Api.delete(this, "/api/account/sessions/" + id), x -> { Ui.toast(this, "Signed out that device"); load(); });
            });
            r.addView(out);
            dev.addView(r, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        }
        if (ss != null && ss.length() > 1) {
            Button others = Ui.secondary(this, "Sign out all other devices");
            others.setOnClickListener(v -> run(() -> Api.post(this, "/api/account/sessions/revoke-others", new JSONObject()),
                    r -> { Ui.toast(this, "Signed out " + r.optInt("count") + " other device(s)"); load(); }));
            dev.addView(others, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 48), 16));
        }
        col.addView(dev, Ui.cardLp(this));

        // activity
        LinearLayout act = Ui.card(this, "Recent security activity");
        act.addView(Ui.text(this, "Anything you don't recognise? Change your password and sign out other devices.", 13, Ui.MUTED), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        JSONArray ev = acc.optJSONArray("events");
        for (int i = 0; ev != null && i < Math.min(ev.length(), 25); i++) act.addView(Ui.eventRow(this, ev.optJSONObject(i), false), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 12));
        col.addView(act, Ui.cardLp(this));

        // sign out / delete
        Button so = Ui.secondary(this, "Sign out of this phone");
        so.setOnClickListener(v -> Ui.confirm(this, "Sign out?", "You'll need your password (and 2FA code) to sign in again.", "Sign out", this::signOut));
        col.addView(so, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 50), 18));
        TextView del = Ui.text(this, "Delete my account…", 14, Ui.DANGER);
        del.setGravity(Gravity.CENTER);
        int dp = Ui.dp(this, 14);
        del.setPadding(dp, dp, dp, dp);
        del.setOnClickListener(v -> credentials("Delete your account", "Permanently deletes your account and every file in it. This can't be undone.", on, "Delete forever", body ->
                run(() -> Api.post(this, "/api/account/delete", body), r -> { Api.clearSession(this); toWelcome("Your account was deleted."); })));
        col.addView(del, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));
        LinearLayout ver = new LinearLayout(this);
        ver.setGravity(Gravity.CENTER_VERTICAL);
        ver.addView(Ui.text(this, "Garnatah app " + BuildInfo.VERSION, 13, Ui.MUTED), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView upd = Ui.text(this, "Check for updates", 13, Ui.ACCENT_TEXT);
        upd.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        upd.setOnClickListener(v -> Updater.check(this, true));
        ver.addView(upd);
        col.addView(ver, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        LinearLayout mem = Ui.memorial(this);
        col.addView(mem, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
    }

    private void signOut() {
        io.execute(() -> {
            try { Api.post(this, "/api/logout", new JSONObject()); } catch (Exception ignored) {}
            Api.clearSession(this);
            main.post(() -> toWelcome("Signed out."));
        });
    }

    private void toWelcome(String msg) {
        Ui.toast(this, msg);
        startActivity(new Intent(this, WelcomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    // ------------------------------------------------------------------ dialogs
    private interface WithBody { void go(JSONObject body); }

    /** Asks for the password (and the 2FA / recovery code when needed). */
    private void credentials(String title, String text, boolean needCode, String okLabel, WithBody cb) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22);
        box.setPadding(p, Ui.dp(this, 4), p, 0);
        if (text != null) box.addView(Ui.text(this, text, 14, Ui.MUTED));
        FrameLayout pf = Ui.password(this, "Your password");
        EditText pw = (EditText) pf.getTag();
        box.addView(pf, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        EditText code = Ui.input(this, "2FA code or recovery code", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        if (needCode) box.addView(code, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        AlertDialog d = Ui.dialog(this).setTitle(title).setView(box)
                .setPositiveButton(okLabel, (x, w) -> {
                    try {
                        JSONObject b = new JSONObject().put("password", pw.getText().toString());
                        String c = code.getText().toString().replace(" ", "").trim();
                        if (needCode) b.put(c.matches("\\d{6}|\\d{8}") ? "code" : "recovery", c);
                        cb.go(b);
                    } catch (Exception ignored) {}
                })
                .setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(okLabel.contains("Delete") || okLabel.contains("off") ? Ui.DANGER : Ui.ACCENT_TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED);
            pw.requestFocus();
        });
        d.show();
    }

    private void changePassword() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22);
        box.setPadding(p, Ui.dp(this, 4), p, 0);
        FrameLayout a = Ui.password(this, "Current password"), b = Ui.password(this, "New password"), c = Ui.password(this, "Repeat new password");
        box.addView(a);
        box.addView(b, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        box.addView(c, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        AlertDialog d = Ui.dialog(this).setTitle("Change password").setView(box)
                .setPositiveButton("Change", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED);
            Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setTextColor(Ui.ACCENT_TEXT);
            ok.setOnClickListener(v -> {
                String cur = ((EditText) a.getTag()).getText().toString(), n1 = ((EditText) b.getTag()).getText().toString(), n2 = ((EditText) c.getTag()).getText().toString();
                if (!n1.equals(n2)) { Ui.toast(this, "The new passwords don't match"); return; }
                d.dismiss();
                run(() -> Api.post(this, "/api/account/password", new JSONObject().put("current", cur).put("next", n1)), r -> {
                    int n = r.optInt("signedOut");
                    Ui.toast(this, n > 0 ? "Password changed · signed out " + n + " other device(s)" : "Password changed");
                    load();
                });
            });
        });
        d.show();
    }

    private void start2fa() {
        final int[] digits = {6};
        AlertDialog d = Ui.dialog(this).setTitle("How long should the codes be?")
                .setSingleChoiceItems(new String[]{"6 digits (standard, works with every app)", "8 digits (harder to guess; Aegis and most modern apps)"}, 0,
                        (x, w) -> digits[0] = w == 1 ? 8 : 6)
                .setPositiveButton("Continue", (x, w) -> credentials("Turn on two-factor sign-in", "Confirm your password to continue.", false, "Continue", body -> {
                    try { body.put("digits", digits[0]); } catch (Exception ignored) {}
                    run(() -> Api.post(this, "/api/2fa/setup", body), this::showSetup);
                }))
                .setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACCENT_TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED);
        });
        d.show();
    }

    private void showSetup(JSONObject s) {
        int digits = s.optInt("digits", 6);
        String url = s.optString("url"), secret = s.optString("secret");
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22);
        box.setPadding(p, Ui.dp(this, 4), p, Ui.dp(this, 4));
        sv.addView(box);
        box.addView(step("1", "Install an authenticator app on your phone. We suggest Aegis (free, open source, on F-Droid). Ente Auth, 2FAS and Proton Pass work too."));
        box.addView(step("2", "If the app is on this phone, tap the button. Otherwise scan the QR code with the other phone."), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        Button openApp = Ui.secondary(this, "Add to authenticator app");
        openApp.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
            catch (ActivityNotFoundException e) { Ui.toast(this, "No authenticator app found on this phone. Install Aegis, or scan the QR code with another phone."); }
        });
        box.addView(openApp, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 48), 10));
        try {
            String qr = s.optString("qr");
            byte[] png = Base64.decode(qr.substring(qr.indexOf(',') + 1), Base64.DEFAULT);
            Bitmap bm = BitmapFactory.decodeByteArray(png, 0, png.length);
            ImageView img = new ImageView(this);
            img.setImageBitmap(bm);
            img.setBackgroundColor(0xFFFFFFFF);
            int ip = Ui.dp(this, 6);
            img.setPadding(ip, ip, ip, ip);
            LinearLayout.LayoutParams lp = Ui.lpm(this, Ui.dp(this, 190), Ui.dp(this, 190), 12);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            box.addView(img, lp);
        } catch (Exception ignored) {}
        TextView key = Ui.text(this, "Can't scan? Enter this key: " + secret + (digits == 8 ? "\n(Digits 8, Period 30, SHA1)" : ""), 13, Ui.MUTED);
        key.setTypeface(Typeface.MONOSPACE);
        key.setTextIsSelectable(true);
        box.addView(key, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        TextView copy = Ui.text(this, "Copy key", 14, Ui.ACCENT_TEXT);
        copy.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        copy.setOnClickListener(v -> { clip("Garnatah 2FA key", secret.replace(" ", "")); Ui.toast(this, "Key copied"); });
        box.addView(copy);
        box.addView(step("3", "Enter the " + digits + "-digit code the app shows:"), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 12));
        EditText code = Ui.input(this, digits == 8 ? "12345678" : "123456", InputType.TYPE_CLASS_NUMBER);
        code.setGravity(Gravity.CENTER);
        code.setTextSize(24);
        code.setLetterSpacing(0.25f);
        box.addView(code, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));

        AlertDialog d = Ui.dialog(this).setTitle("Set up two-factor sign-in").setView(sv)
                .setPositiveButton("Confirm and turn on", null).setNegativeButton("Cancel", null).setCancelable(false).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED);
            Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setTextColor(Ui.ACCENT_TEXT);
            ok.setOnClickListener(v -> run(() -> Api.post(this, "/api/2fa/enable", new JSONObject().put("code", code.getText().toString().trim())), r -> {
                d.dismiss();
                showCodes(r.optJSONArray("recoveryCodes"), true);
            }));
        });
        d.show();
    }

    private View step(String n, String text) {
        LinearLayout r = new LinearLayout(this);
        TextView num = Ui.bold(this, n, 13, 0xFFFFFFFF);
        num.setGravity(Gravity.CENTER);
        num.setBackground(Ui.box(this, Ui.ACCENT, 0, 12));
        r.addView(num, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView t = Ui.text(this, text, 14, Ui.TEXT);
        t.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        return r;
    }

    private void showCodes(JSONArray codes, boolean first) {
        StringBuilder list = new StringBuilder();
        for (int i = 0; codes != null && i < codes.length(); i++) list.append(codes.optString(i)).append('\n');
        String file = "Garnatah recovery codes for " + acc.optString("email") + "\nEach code can be used once if you lose your phone.\n\n" + list;
        TextView t = Ui.text(this, list.toString().trim(), 17, Ui.TEXT);
        t.setTypeface(Typeface.MONOSPACE);
        t.setLineSpacing(0, 1.3f);
        t.setTextIsSelectable(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22);
        box.setPadding(p, Ui.dp(this, 4), p, 0);
        box.addView(Ui.text(this, "Save these now: they're shown only once. Each one lets you sign in once if you lose your authenticator phone. Keep them somewhere other than this phone.", 14, Ui.MUTED));
        box.addView(t, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        AlertDialog d = Ui.dialog(this).setTitle(first ? "Two-factor sign-in is on" : "New recovery codes").setView(box).setCancelable(false)
                .setPositiveButton("I've saved them", (x, w) -> load())
                .setNeutralButton("Share / save", null)
                .setNegativeButton("Copy", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACCENT_TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.TEXT);
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(Ui.TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> { clip("Garnatah recovery codes", file); Ui.toast(this, "Copied"); });
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> startActivity(Intent.createChooser(
                    new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Garnatah recovery codes").putExtra(Intent.EXTRA_TEXT, file),
                    "Save recovery codes")));
        });
        d.show();
    }

    private void clip(String label, String s) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(label, s));
    }
}
