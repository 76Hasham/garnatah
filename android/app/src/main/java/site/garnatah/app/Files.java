package site.garnatah.app;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** File actions shared by the drive, the photo viewer and the video player. */
public final class Files {
    public static final int REQ_STORAGE = 20;
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private Files() {}

    public static String safeName(String n) {
        String s = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        return s.isEmpty() ? "file" : s;
    }

    public static String url(Item it) { return Api.BASE + "/api/files/" + it.id + "?inline=1"; }

    public static Map<String, String> headers(Activity a) {
        Map<String, String> h = new HashMap<>();
        h.put("Cookie", Api.cookie(a));
        h.put("User-Agent", Api.userAgent());
        return h;
    }

    /** Saves into Downloads/Garnatah with the system download manager. Returns false if it had to ask for permission first. */
    public static boolean download(Activity a, Item it) {
        if (Build.VERSION.SDK_INT < 29 && a.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return false;
        }
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(Api.BASE + "/api/files/" + it.id));
            r.addRequestHeader("Cookie", Api.cookie(a));
            r.addRequestHeader("User-Agent", Api.userAgent());
            r.setTitle(it.name);
            r.setDescription("Garnatah");
            r.setMimeType(it.mime);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Garnatah/" + safeName(it.name));
            a.getSystemService(DownloadManager.class).enqueue(r);
            Ui.toast(a, "Downloading to Downloads/Garnatah…");
        } catch (Exception e) {
            Ui.toast(a, "Couldn't start the download: " + e.getMessage());
        }
        return true;
    }

    /** Makes (or reuses) the public link, copies it and opens the share sheet. */
    public static void shareLink(Activity a, Item it, Runnable after) {
        IO.execute(() -> {
            try {
                JSONObject r = Api.post(a, "/api/" + (it.folder ? "folders/" : "files/") + it.id + "/share", new JSONObject());
                String url = r.getString("url");
                MAIN.post(() -> {
                    a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Garnatah link", url));
                    Ui.toast(a, it.folder ? "Link copied. Anyone with the link can see and download everything in this folder." : "Link copied. Anyone with the link can download this file.");
                    a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Share link"));
                    if (after != null) after.run();
                });
            } catch (Exception e) {
                MAIN.post(() -> Ui.toast(a, Api.message(e)));
            }
        });
    }

    /** Where an opened file is cached (kept 3 days so reopening is instant). */
    public static File cached(Activity a, Item it) {
        return new File(OpenProvider.dir(a), it.id + "-" + safeName(it.name));
    }

    public interface Progress { void update(long got, long total); }
    public interface Got { void done(File f, Exception error); }

    /** Downloads the original into the private cache (once). Runs off the main thread; callbacks on the main thread. */
    public static void fetch(Activity a, Item it, boolean[] cancel, Progress p, Got cb) {
        File target = cached(a, it);
        if (target.isFile() && target.length() == it.size) { cb.done(target, null); return; }
        IO.execute(() -> {
            File part = new File(target.getPath() + ".part");
            try {
                HttpURLConnection con = Api.open(a, "GET", "/api/files/" + it.id);
                try {
                    con.setReadTimeout(60000);
                    if (con.getResponseCode() != 200) { Api.finish(a, con); throw new IOException("Server said " + con.getResponseCode()); }
                    long got = 0, last = 0;
                    try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (cancel != null && cancel[0]) throw new IOException("Cancelled");
                            out.write(buf, 0, n);
                            got += n;
                            long now = System.currentTimeMillis();
                            if (p != null && now - last > 150) { last = now; final long g = got; MAIN.post(() -> p.update(g, it.size)); }
                        }
                    }
                } finally { con.disconnect(); }
                if (!part.renameTo(target)) throw new IOException("Couldn't save the file");
                MAIN.post(() -> cb.done(target, null));
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                MAIN.post(() -> cb.done(null, e));
            }
        });
    }

    /** Hands a cached file to another app. */
    public static void openWith(Activity a, Item it, File f) {
        Uri uri = OpenProvider.uriFor(f);
        String type = it.mime == null || it.mime.isEmpty() || it.mime.equals("application/octet-stream") ? a.getContentResolver().getType(uri) : it.mime;
        Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { a.startActivity(Intent.createChooser(v, "Open with")); }
        catch (ActivityNotFoundException e) { Ui.toast(a, "No app on this phone can open this type of file."); }
    }

    // ---------- sorting (the drive's order is also the player's playlist order) ----------
    public static final String[] SORT_NAMES = {"Name (A to Z)", "Name (Z to A)", "Newest first", "Oldest first", "Largest first", "Smallest first", "Type"};

    public static void sort(List<Item> items, int mode) {
        Comparator<Item> byName = (x, y) -> x.name.compareToIgnoreCase(y.name);
        Comparator<Item> c;
        switch (mode) {
            case 1: c = byName.reversed(); break;
            case 2: c = (x, y) -> Long.compare(y.created, x.created); break;
            case 3: c = (x, y) -> Long.compare(x.created, y.created); break;
            case 4: c = (x, y) -> Long.compare(y.size, x.size); break;
            case 5: c = (x, y) -> Long.compare(x.size, y.size); break;
            case 6: c = (x, y) -> { int k = x.kind().compareTo(y.kind()); return k != 0 ? k : x.name.compareToIgnoreCase(y.name); }; break;
            default: c = byName;
        }
        Comparator<Item> folderFirst = (x, y) -> Boolean.compare(!x.folder, !y.folder);
        Collections.sort(items, folderFirst.thenComparing((x, y) -> x.folder && y.folder && mode >= 4 ? x.name.compareToIgnoreCase(y.name) : c.compare(x, y)));
    }
}
