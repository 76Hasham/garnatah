package site.garnatah.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Over-the-air updates from your own server (no Play Store):
 * reads https://garnatah.site/app/version.json, downloads the new APK, checks its SHA-256,
 * then hands it to Android's package installer (same signing key required, so nobody else's APK can replace this app).
 */
public final class Updater {
    public static final String VERSION_URL = Api.BASE + "/app/version.json";
    private static final long AUTO_EVERY = 6 * 3600 * 1000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private Updater() {}

    /** manual = the user tapped "Check for updates" (always answers); otherwise quietly, at most every 6 hours. */
    public static void check(Activity a, boolean manual) {
        SharedPreferences prefs = a.getSharedPreferences("garnatah", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!manual && now - prefs.getLong("updateChecked", 0) < AUTO_EVERY) return;
        prefs.edit().putLong("updateChecked", now).apply();
        new Thread(() -> {
            try {
                JSONObject v = new JSONObject(get(VERSION_URL));
                int code = v.optInt("versionCode");
                MAIN.post(() -> {
                    if (a.isFinishing()) return;
                    if (code > BuildInfo.CODE) offer(a, v);
                    else if (manual) Ui.toast(a, "You have the latest version (" + BuildInfo.VERSION + ").");
                });
            } catch (Exception e) {
                if (manual) MAIN.post(() -> Ui.toast(a, "Couldn't check for updates: " + Api.message(e)));
            }
        }).start();
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url + "?t=" + System.currentTimeMillis()).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", Api.userAgent());
        c.setUseCaches(false);
        try {
            if (c.getResponseCode() != 200) throw new IOException("No update information on the server (" + c.getResponseCode() + ")");
            return Api.readAll(c.getInputStream());
        } finally { c.disconnect(); }
    }

    private static void offer(Activity a, JSONObject v) {
        String name = v.optString("versionName"), notes = v.optString("notes", "");
        long size = v.optLong("size");
        AlertDialog d = Ui.dialog(a).setTitle("Update available: Garnatah " + name)
                .setMessage((notes.isEmpty() ? "A new version is ready." : notes) + "\n\nYou have " + BuildInfo.VERSION + (size > 0 ? " · download " + Ui.size(size) : ""))
                .setPositiveButton("Update now", (x, w) -> download(a, v))
                .setNegativeButton("Later", null).create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACCENT_TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED);
        });
        d.show();
    }

    private static void download(Activity a, JSONObject v) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            AlertDialog d = Ui.dialog(a).setTitle("One-time permission")
                    .setMessage("To update itself, Garnatah needs permission to install apps. On the next screen, switch on “Allow from this source”, then come back and tap Update again.")
                    .setPositiveButton("Open settings", (x, w) -> {
                        try { a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))); }
                        catch (Exception e) { Ui.toast(a, "Open Settings → Apps → Garnatah → Install unknown apps"); }
                        a.getSharedPreferences("garnatah", Context.MODE_PRIVATE).edit().putLong("updateChecked", 0).apply();
                    })
                    .setNegativeButton("Cancel", null).create();
            d.setOnShowListener(x -> { d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACCENT_TEXT); d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED); });
            d.show();
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(a, 22);
        box.setPadding(p, Ui.dp(a, 8), p, 0);
        TextView status = Ui.text(a, "Downloading…", 14, Ui.MUTED);
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        box.addView(status);
        box.addView(bar, Ui.lpm(a, Ui.MATCH, Ui.WRAP, 10));
        final boolean[] cancel = {false};
        AlertDialog d = Ui.dialog(a).setTitle("Updating Garnatah").setView(box).setCancelable(false)
                .setNegativeButton("Cancel", (x, w) -> cancel[0] = true).show();

        new Thread(() -> {
            File dir = new File(a.getCacheDir(), "update");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File apk = new File(dir, "Garnatah-" + v.optInt("versionCode") + ".apk");
            try {
                String url = v.optString("url");
                if (!url.startsWith("https://")) url = Api.BASE + (url.startsWith("/") ? "" : "/") + url;
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", Api.userAgent());
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                long total = Math.max(1, v.optLong("size", c.getContentLengthLong())), got = 0, last = 0;
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                try {
                    if (c.getResponseCode() != 200) throw new IOException("Download failed (" + c.getResponseCode() + ")");
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (cancel[0]) throw new IOException("Cancelled");
                            out.write(buf, 0, n);
                            sha.update(buf, 0, n);
                            got += n;
                            long now = System.currentTimeMillis();
                            if (now - last > 150) { last = now; final int pm = (int) (got * 1000 / total); final long g = got; MAIN.post(() -> { bar.setProgress(pm); status.setText(Ui.size(g) + " of " + Ui.size(total)); }); }
                        }
                    }
                } finally { c.disconnect(); }
                String want = v.optString("sha256", "").toLowerCase(Locale.ROOT);
                StringBuilder hex = new StringBuilder();
                for (byte b : sha.digest()) hex.append(String.format("%02x", b));
                if (!want.isEmpty() && !want.equals(hex.toString())) throw new IOException("The download is damaged (checksum mismatch). Try again.");
                MAIN.post(() -> status.setText("Installing…"));
                install(a, apk);
                MAIN.post(d::dismiss);
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
                MAIN.post(() -> { d.dismiss(); if (!cancel[0]) Ui.toast(a, Api.message(e)); });
            }
        }).start();
    }

    /** Streams the APK into an install session; Android shows its own "Update this app?" confirmation. */
    private static void install(Context c, File apk) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(params);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("base.apk", 0, apk.length())) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            Intent done = new Intent(c, Result.class).setAction("site.garnatah.app.INSTALL_RESULT");
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pend = PendingIntent.getBroadcast(c, id, done, flags);
            s.commit(pend.getIntentSender());
        }
    }

    /** Receives the installer's answer: shows Android's confirmation screen, or reports a failure. */
    public static class Result extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { c.startActivity(confirm); } catch (Exception e) { Ui.toast(c, "Open Garnatah and tap Update again."); }
                }
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) Ui.toast(c, "Update failed: " + (msg != null ? msg : "error " + status));
            }
        }
    }
}
