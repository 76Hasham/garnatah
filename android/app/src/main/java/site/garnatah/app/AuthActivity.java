package site.garnatah.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Sign in, create account, forgot password, "check your inbox" and the 2FA step, all in the app. */
public class AuthActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private String mode;               // login | signup | forgot | inbox | twofa
    private LinearLayout body;
    private TextView barTitle, error, info;
    private ProgressBar busy;
    private Button action;

    private EditText email, password, confirm, code, recovery;
    private String ticket, inboxEmail;
    private int digits = 6;
    private boolean useRecovery;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = Ui.topBar(this, "", this::back);
        barTitle = (TextView) bar.getTag();
        root.addView(bar);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 24);
        col.setPadding(p, Ui.dp(this, 4), p, p);
        scroll.addView(col);
        root.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        brand.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView name = Ui.bold(this, "Garnatah", 22, Ui.TEXT);
        name.setPadding(Ui.dp(this, 12), 0, 0, 0);
        brand.addView(name);
        col.addView(brand, Ui.lpm(this, Ui.WRAP, Ui.WRAP, 8));

        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        col.addView(body, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 22));

        info = Ui.text(this, "", 14, Ui.ACCENT_TEXT);
        info.setVisibility(View.GONE);
        col.addView(info, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        error = Ui.text(this, "", 14, Ui.DANGER);
        error.setVisibility(View.GONE);
        col.addView(error, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        busy = new ProgressBar(this);
        busy.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        busy.setVisibility(View.GONE);
        LinearLayout.LayoutParams bl = Ui.lpm(this, Ui.dp(this, 36), Ui.dp(this, 36), 12);
        bl.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(busy, bl);

        View spacer = new View(this);
        col.addView(spacer, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        col.addView(Ui.memorial(this), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 28));
        setContentView(root);

        String m = getIntent().getStringExtra("mode");
        setMode(m == null ? "login" : m);
        String msg = getIntent().getStringExtra("msg");
        if (msg != null) showInfo(msg);
    }

    @Override public void onBackPressed() { back(); }

    private void back() {
        if ("twofa".equals(mode) || "forgot".equals(mode)) setMode("login");
        else finish();
    }

    // ------------------------------------------------------------------ screens
    private void setMode(String m) {
        mode = m;
        body.removeAllViews();
        showError(null);
        showInfo(null);
        String keepEmail = email != null ? email.getText().toString() : Api.email(this);
        switch (m) {
            case "signup": signupForm(keepEmail); break;
            case "forgot": forgotForm(keepEmail); break;
            case "inbox": inboxScreen(); break;
            case "twofa": twofaForm(); break;
            default: loginForm(keepEmail); break;
        }
    }

    private TextView heading(String title, String sub) {
        barTitle.setText(title);
        if (sub != null) {
            TextView t = Ui.text(this, sub, 15, Ui.MUTED);
            t.setLineSpacing(0, 1.2f);
            body.addView(t, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 0));
        }
        return barTitle;
    }

    private EditText emailField(String value) {
        email = Ui.input(this, "Email", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setText(value);
        body.addView(label("Email"), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 18));
        body.addView(email, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        return email;
    }

    private EditText passwordField(String lbl, String hint) {
        FrameLayout f = Ui.password(this, hint);
        body.addView(label(lbl), Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        body.addView(f, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        return (EditText) f.getTag();
    }

    private TextView label(String s) { return Ui.text(this, s, 13, Ui.MUTED); }

    private Button actionButton(String label, Runnable r) {
        action = Ui.primary(this, label);
        action.setOnClickListener(v -> r.run());
        body.addView(action, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 52), 22));
        return action;
    }

    private TextView link(String s, Runnable r) {
        TextView t = Ui.text(this, s, 14, Ui.ACCENT_TEXT);
        int p = Ui.dp(this, 8);
        t.setPadding(0, p, 0, p);
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private void loginForm(String e) {
        heading("Sign in", "Welcome back. Sign in to your Garnatah drive.");
        emailField(e);
        password = passwordField("Password", "Your password");
        password.setImeOptions(EditorInfo.IME_ACTION_GO);
        password.setOnEditorActionListener((v, id, ev) -> { login(); return true; });
        TextView forgot = link("Forgot your password?", () -> setMode("forgot"));
        forgot.setGravity(Gravity.END);
        body.addView(forgot, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        actionButton("Sign in", this::login);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.addView(Ui.text(this, "New to Garnatah?  ", 14, Ui.MUTED));
        row.addView(link("Create account", () -> setMode("signup")));
        body.addView(row, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        (e.isEmpty() ? email : password).requestFocus();
    }

    private void signupForm(String e) {
        heading("Create account", "Your own private drive on Garnatah. We'll email you a link to confirm your address.");
        emailField(e);
        password = passwordField("Password", "At least 8 characters");
        TextView rules = Ui.text(this, "Use 8 or more characters. Avoid common passwords and your email name.", 12, Ui.MUTED);
        body.addView(rules, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        confirm = passwordField("Repeat password", "Type it again");
        actionButton("Create account", this::signup);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.addView(Ui.text(this, "Already have an account?  ", 14, Ui.MUTED));
        row.addView(link("Sign in", () -> setMode("login")));
        body.addView(row, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 14));
        email.requestFocus();
    }

    private void forgotForm(String e) {
        heading("Reset password", "Enter your email and we'll send you a link to choose a new password.");
        emailField(e).requestFocus();
        actionButton("Send reset link", this::forgot);
    }

    private void inboxScreen() {
        heading("Check your inbox", null);
        ImageView mail = Ui.icon(this, R.drawable.ic_mail, Ui.ACCENT_TEXT, 56);
        mail.setBackground(Ui.box(this, 0xFF1B1418, 0x66C9367F, 24));
        int p = Ui.dp(this, 18);
        mail.setPadding(p, p, p, p);
        mail.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 92), Ui.dp(this, 92)));
        body.addView(mail);
        TextView t = Ui.text(this, "We sent a confirmation link to " + inboxEmail + ". Open it on this phone or any device, then come back and sign in.\n\nIt can take a minute. Check spam too.", 15, Ui.TEXT);
        t.setLineSpacing(0, 1.25f);
        body.addView(t, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 18));
        actionButton("I've confirmed it, sign in", () -> setMode("login"));
        Button resend = Ui.secondary(this, "Send the email again");
        resend.setOnClickListener(v -> resend());
        body.addView(resend, Ui.lpm(this, Ui.MATCH, Ui.dp(this, 52), 12));
    }

    private void twofaForm() {
        heading("Two-factor sign-in", null);
        TextView help = Ui.text(this, "", 15, Ui.MUTED);
        help.setLineSpacing(0, 1.2f);
        body.addView(help);
        code = Ui.input(this, digits == 8 ? "12345678" : "123456", InputType.TYPE_CLASS_NUMBER);
        code.setFilters(new InputFilter[]{new InputFilter.LengthFilter(digits)});
        code.setTextSize(28);
        code.setGravity(Gravity.CENTER);
        code.setLetterSpacing(0.25f);
        code.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { if (s.length() == digits && !useRecovery) verify(); }
        });
        body.addView(code, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 18));
        recovery = Ui.input(this, "xxxxx-xxxxx", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        recovery.setGravity(Gravity.CENTER);
        body.addView(recovery, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 18));
        actionButton("Verify", this::verify);
        TextView toggle = link("", null);
        body.addView(toggle, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        toggle.setGravity(Gravity.CENTER);
        Runnable apply = () -> {
            code.setVisibility(useRecovery ? View.GONE : View.VISIBLE);
            recovery.setVisibility(useRecovery ? View.VISIBLE : View.GONE);
            help.setText(useRecovery ? "Enter one of the recovery codes you saved. Each one works once."
                    : "Open your authenticator app (e.g. Aegis) and enter the " + digits + "-digit code for Garnatah.");
            toggle.setText(useRecovery ? "Use the authenticator app instead" : "Use a recovery code instead");
            (useRecovery ? recovery : code).requestFocus();
        };
        toggle.setOnClickListener(v -> { useRecovery = !useRecovery; showError(null); apply.run(); });
        useRecovery = false;
        apply.run();
    }

    // ------------------------------------------------------------------ helpers
    private void setBusy(boolean on) {
        busy.setVisibility(on ? View.VISIBLE : View.GONE);
        if (action != null) action.setEnabled(!on);
    }
    private void showError(String m) { error.setText(m); error.setVisibility(m == null || m.isEmpty() ? View.GONE : View.VISIBLE); }
    private void showInfo(String m) { info.setText(m); info.setVisibility(m == null || m.isEmpty() ? View.GONE : View.VISIBLE); }

    private interface Call { JSONObject run() throws Exception; }
    private interface Done { void ok(JSONObject r); }
    private interface Fail { void err(String message); }
    private void call(Call c, Done d) { call(c, d, null); }
    private void call(Call c, Done d, Fail f) {
        showError(null);
        setBusy(true);
        io.execute(() -> {
            try {
                JSONObject r = c.run();
                main.post(() -> { setBusy(false); d.ok(r); });
            } catch (Exception e) {
                String m = Api.message(e);
                if (e instanceof Api.ApiException && "unverified".equals(((Api.ApiException) e).code())) {
                    main.post(() -> { setBusy(false); inboxEmail = email.getText().toString().trim().toLowerCase(); setMode("inbox");
                        showInfo("Please confirm your email first."); });
                    return;
                }
                main.post(() -> { setBusy(false); showError(m); if (f != null) f.err(m); });
            }
        });
    }

    private String emailValue() { return email.getText().toString().trim().toLowerCase(); }

    // ------------------------------------------------------------------ actions
    private void login() {
        String e = emailValue(), p = password.getText().toString();
        if (e.isEmpty() || p.isEmpty()) { showError("Enter your email and password."); return; }
        call(() -> Api.post(this, "/api/login", new JSONObject().put("email", e).put("password", p)), r -> {
            Api.setEmail(this, e);
            if (r.optBoolean("twofa")) {
                ticket = r.optString("ticket");
                digits = r.optInt("digits", 6) == 8 ? 8 : 6;
                setMode("twofa");
            } else openDrive();
        });
    }

    private void signup() {
        String e = emailValue(), p = password.getText().toString();
        if (e.isEmpty() || p.isEmpty()) { showError("Enter your email and a password."); return; }
        if (!p.equals(confirm.getText().toString())) { showError("The passwords don't match."); return; }
        call(() -> Api.post(this, "/api/signup", new JSONObject().put("email", e).put("password", p)), r -> {
            Api.setEmail(this, e);
            if (r.optBoolean("verify")) {
                inboxEmail = e;
                setMode("inbox");
                if (!r.optBoolean("sent", true)) showError("The email couldn't be sent right now. Tap “Send the email again” in a minute.");
            } else openDrive();
        });
    }

    private void forgot() {
        String e = emailValue();
        if (e.isEmpty()) { showError("Enter your email."); return; }
        call(() -> Api.post(this, "/api/forgot", new JSONObject().put("email", e)), r -> {
            setMode("login");
            showInfo("If an account exists for " + e + ", a reset link is on its way. Open it, choose a new password, then sign in here.");
        });
    }

    private void resend() {
        call(() -> Api.post(this, "/api/resend-verification", new JSONObject().put("email", inboxEmail)),
                r -> showInfo("Sent again. Check your inbox and spam folder."));
    }

    private void verify() {
        String v = (useRecovery ? recovery : code).getText().toString().trim();
        if (v.isEmpty()) return;
        call(() -> Api.post(this, "/api/login/2fa", new JSONObject().put("ticket", ticket).put(useRecovery ? "recovery" : "code", v)), r -> {
            if (useRecovery) Ui.toast(this, r.optInt("recoveryLeft") + " recovery codes left. You can make new ones in Account.");
            openDrive();
        }, m -> {
            code.setText("");
            if (m.contains("password again") || m.contains("start again") || m.contains("timed out")) { setMode("login"); showError(m); }
        });
    }

    private void openDrive() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    @Override protected void onDestroy() { super.onDestroy(); io.shutdownNow(); }
}
