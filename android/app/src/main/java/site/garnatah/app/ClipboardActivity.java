package site.garnatah.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared clipboard between your own devices: text pasted on garnatah.site/clip (PC) arrives here and is
 * copied to the phone's clipboard, ready to paste into Termux. Text sent from here appears on the PC.
 */
public class ClipboardActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinearLayout list;
    private EditText input;
    private TextView empty;
    private long newest = 0;
    private boolean visible;
    private LinearLayout col;
    private boolean off;

    private final Runnable poll = new Runnable() {
        @Override public void run() { if (visible && !off) { load(); main.postDelayed(this, 3000); } }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Api.signedIn(this)) {
            startActivity(new Intent(this, WelcomeActivity.class));
            finish();
            return;
        }
        prefs = getSharedPreferences("garnatah", MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(Ui.topBar(this, "Clipboard", null));
        ScrollView scroll = new ScrollView(this);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        col.setPadding(p, 0, p, Ui.dp(this, 24));
        scroll.addView(col);
        root.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        TextView help = Ui.text(this, "Text you send from garnatah.site/clip on your PC lands here and is copied to this phone's clipboard. In Termux: long-press, then Paste.", 14, Ui.MUTED);
        help.setLineSpacing(0, 1.2f);
        col.addView(help);

        LinearLayout box = Ui.card(this, null);
        input = Ui.input(this, "Type or paste text to send to your PC…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setSingleLine(false);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setTypeface(Typeface.MONOSPACE);
        box.addView(input);
        LinearLayout row = new LinearLayout(this);
        Button send = Ui.primary(this, "Send to my devices");
        send.setOnClickListener(v -> send(input.getText().toString()));
        row.addView(send, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1));
        Button pasteSend = Ui.secondary(this, "Paste & send");
        pasteSend.setOnClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            ClipData c = cm.getPrimaryClip();
            CharSequence t = c != null && c.getItemCount() > 0 ? c.getItemAt(0).coerceToText(this) : null;
            if (t == null || t.length() == 0) { Ui.toast(this, "The phone's clipboard is empty"); return; }
            send(t.toString());
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        lp.leftMargin = Ui.dp(this, 10);
        row.addView(pasteSend, lp);
        box.addView(row, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 12));
        col.addView(box, Ui.cardLp(this));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.bold(this, "Recent", 17, Ui.TEXT), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView clear = Ui.text(this, "Clear all", 14, Ui.DANGER);
        clear.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), 0, Ui.dp(this, 8));
        clear.setOnClickListener(v -> Ui.confirm(this, "Clear the clipboard history?", "Deletes it on all your devices.", "Clear",
                () -> io.execute(() -> { try { Api.delete(this, "/api/clips"); } catch (Exception ignored) {} main.post(() -> { list.removeAllViews(); newest = 0; showEmpty(); }); })));
        head.addView(clear);
        col.addView(head, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 20));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        empty = Ui.text(this, "Nothing yet. Open garnatah.site/clip on your PC, paste a command and press Send.", 14, Ui.MUTED);
        empty.setVisibility(View.GONE);
        col.addView(empty, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        setContentView(root);
    }

    @Override protected void onResume() { super.onResume(); visible = true; main.removeCallbacks(poll); main.post(poll); }
    @Override protected void onPause() { super.onPause(); visible = false; main.removeCallbacks(poll); }
    @Override protected void onDestroy() { super.onDestroy(); io.shutdownNow(); }

    private void showEmpty() { empty.setVisibility(list.getChildCount() == 0 ? View.VISIBLE : View.GONE); }

    private void load() {
        final long since = newest;
        io.execute(() -> {
            try {
                JSONObject r = Api.get(this, "/api/clips?since=" + since);
                JSONArray a = r.optJSONArray("clips");
                main.post(() -> got(a, since == 0));
            } catch (Exception e) {
                if (isOff(e)) main.post(this::showOff);
                else if (e instanceof Api.ApiException && ((Api.ApiException) e).isAuth() && !Api.signedIn(this)) main.post(this::finish);
            }
        });
    }

    /** New clips arrive newest first; the newest one from another device goes straight to the phone's clipboard. */
    private void got(JSONArray a, boolean firstLoad) {
        if (a == null || a.length() == 0) { showEmpty(); return; }
        for (int i = a.length() - 1; i >= 0; i--) list.addView(card(a.optJSONObject(i)), 0);
        while (list.getChildCount() > 50) list.removeViewAt(list.getChildCount() - 1);
        JSONObject top = a.optJSONObject(0);
        newest = Math.max(newest, top.optLong("id"));
        long seen = prefs.getLong("clipSeen", 0);
        boolean fromHere = top.optString("device").startsWith("Garnatah app");
        if (top.optLong("id") > seen && !fromHere) {
            copy(top.optString("text"), "Copied from " + top.optString("device", "your PC") + ". In Termux: long-press, then Paste.");
        } else if (firstLoad && top.optLong("id") > seen) {
            prefs.edit().putLong("clipSeen", top.optLong("id")).apply();
        }
        if (top.optLong("id") > seen) prefs.edit().putLong("clipSeen", top.optLong("id")).apply();
        showEmpty();
    }

    private View card(JSONObject c) {
        String text = c.optString("text");
        LinearLayout card = Ui.card(this, null);
        card.setBackground(Ui.ripple(this, Ui.PANEL, Ui.LINE, 14));
        TextView t = Ui.text(this, text, 14, Ui.TEXT);
        t.setTypeface(Typeface.MONOSPACE);
        t.setMaxLines(8);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(t);
        LinearLayout meta = new LinearLayout(this);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.addView(Ui.text(this, c.optString("device", "") + " · " + Ui.ago(c.optLong("created_at")), 12, Ui.MUTED), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView copy = Ui.text(this, "Copy", 14, Ui.ACCENT_TEXT);
        copy.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        copy.setOnClickListener(v -> copy(text, "Copied. In Termux: long-press, then Paste."));
        meta.addView(copy);
        TextView del = Ui.text(this, "Delete", 14, Ui.DANGER);
        del.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), 0, Ui.dp(this, 8));
        long id = c.optLong("id");
        del.setOnClickListener(v -> io.execute(() -> {
            try { Api.delete(this, "/api/clips/" + id); } catch (Exception ignored) {}
            main.post(() -> { list.removeView(card); showEmpty(); });
        }));
        meta.addView(del);
        card.addView(meta, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));
        card.setOnClickListener(v -> copy(text, "Copied. In Termux: long-press, then Paste."));
        LinearLayout.LayoutParams lp = Ui.cardLp(this);
        lp.topMargin = Ui.dp(this, 10);
        card.setLayoutParams(lp);
        return card;
    }

    private void copy(String text, String msg) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Garnatah", text));
        Ui.toast(this, msg);
    }

    private void send(String text) {
        if (text.trim().isEmpty()) { Ui.toast(this, "Nothing to send"); return; }
        io.execute(() -> {
            try {
                Api.post(this, "/api/clips", new JSONObject().put("text", text));
                main.post(() -> { input.setText(""); Ui.toast(this, "Sent. It's on garnatah.site/clip on your PC."); load(); });
            } catch (Exception e) {
                main.post(() -> { if (isOff(e)) showOff(); else Ui.toast(this, Api.message(e)); });
            }
        });
    }

    private static boolean isOff(Exception e) {
        return e instanceof Api.ApiException && "clip_off".equals(((Api.ApiException) e).code());
    }

    /** The admin hasn't enabled the clipboard for this account. */
    private void showOff() {
        if (off) return;
        off = true;
        main.removeCallbacks(poll);
        col.removeAllViews();
        LinearLayout c = Ui.card(this, null);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(Ui.bold(this, "Clipboard is not enabled", 17, Ui.TEXT));
        TextView t = Ui.text(this, "The shared clipboard is only available when the admin turns it on for your account.", 14, Ui.MUTED);
        t.setGravity(Gravity.CENTER);
        c.addView(t, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 8));
        col.addView(c, Ui.cardLp(this));
    }
}
