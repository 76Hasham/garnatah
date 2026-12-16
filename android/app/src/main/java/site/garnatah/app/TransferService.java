package site.garnatah.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.OpenableColumns;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Uploads files in the background (keeps going if the app is closed), in resumable
 * 8 MB chunks, with a progress notification, like the website's upload manager.
 */
public class TransferService extends Service {
    public static final String ACTION_UPLOAD = "site.garnatah.app.UPLOAD";
    public static final String ACTION_CANCEL = "site.garnatah.app.CANCEL";
    public static final String EXTRA_FOLDER = "folder";
    private static final String CHANNEL = "transfers";
    private static final int NOTE_PROGRESS = 1, NOTE_DONE = 2;
    private static final int CHUNK = 8 * 1024 * 1024;

    public enum State { QUEUED, UPLOADING, DONE, FAILED, CANCELLED }

    /** One file to upload. */
    public static final class Job {
        public final Uri uri;
        public final long folder;           // -1 = My Drive
        public volatile String name = "file";
        public volatile long size = -1, done = 0;
        public volatile State state = State.QUEUED;
        public volatile String error = "";
        volatile String uploadId;
        Job(Uri uri, long folder) { this.uri = uri; this.folder = folder; }
    }

    public interface Listener { void onTransfersChanged(); }

    private static final List<Job> JOBS = new ArrayList<>();
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean cancelAll = false;
    private static long lastPing = 0;

    public static void addListener(Listener l) { LISTENERS.add(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    public static List<Job> jobs() { synchronized (JOBS) { return new ArrayList<>(JOBS); } }

    /** Removes finished/failed entries from the list. */
    public static void clearFinished() {
        synchronized (JOBS) {
            for (int i = JOBS.size() - 1; i >= 0; i--) {
                State s = JOBS.get(i).state;
                if (s == State.DONE || s == State.FAILED || s == State.CANCELLED) JOBS.remove(i);
            }
        }
        ping(true);
    }

    private static void ping(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastPing < 250) return;
        lastPing = now;
        MAIN.post(() -> { for (Listener l : LISTENERS) l.onTransfersChanged(); });
    }

    /** Starts uploading {@code uris} into {@code folder} (-1 = My Drive). */
    public static void upload(Context c, List<Uri> uris, long folder) {
        if (uris.isEmpty()) return;
        Intent i = new Intent(c, TransferService.class).setAction(ACTION_UPLOAD).putExtra(EXTRA_FOLDER, folder);
        ClipData clip = ClipData.newRawUri("files", uris.get(0));
        for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(clip);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        c.startForegroundService(i);
    }

    // ------------------------------------------------------------------
    private Thread worker;
    private PowerManager.WakeLock wake;
    private NotificationManager nm;
    private long lastNote = 0;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Uploads", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Progress of files being uploaded to Garnatah");
        nm.createNotificationChannel(ch);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            cancelAll = true;
            synchronized (JOBS) { for (Job j : JOBS) if (j.state == State.QUEUED) j.state = State.CANCELLED; }
            ping(true);
            if (worker == null || !worker.isAlive()) finishUp();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_UPLOAD.equals(intent.getAction()) && intent.getClipData() != null) {
            long folder = intent.getLongExtra(EXTRA_FOLDER, -1);
            ClipData clip = intent.getClipData();
            synchronized (JOBS) {
                for (int k = 0; k < clip.getItemCount(); k++) {
                    Uri u = clip.getItemAt(k).getUri();
                    if (u != null) JOBS.add(new Job(u, folder));
                }
            }
            cancelAll = false;
            ping(true);
        }
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::work, "garnatah-upload");
            worker.start();
        }
        return START_NOT_STICKY;
    }

    private void goForeground() {
        Notification n = progressNote("Preparing upload…", 0, true);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTE_PROGRESS, n);
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, WelcomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification progressNote(String text, int permille, boolean indeterminate) {
        Intent cancel = new Intent(this, TransferService.class).setAction(ACTION_CANCEL);
        PendingIntent pc = PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(Ui.ACCENT)
                .setContentTitle("Uploading to Garnatah")
                .setContentText(text)
                .setProgress(1000, permille, indeterminate)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp())
                .addAction(new Notification.Action.Builder(null, "Cancel", pc).build())
                .build();
    }

    private void note(Job j, int index, int total) {
        long now = System.currentTimeMillis();
        if (now - lastNote < 700) return;
        lastNote = now;
        int pm = j.size > 0 ? (int) (j.done * 1000 / j.size) : 0;
        String t = (total > 1 ? (index + 1) + " of " + total + " · " : "") + j.name + " · " + (pm / 10) + "%";
        nm.notify(NOTE_PROGRESS, progressNote(t, pm, j.size <= 0));
    }

    private void work() {
        PowerManager pm = getSystemService(PowerManager.class);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "garnatah:upload");
        wake.acquire(6 * 60 * 60 * 1000L);
        try {
            while (!cancelAll) {
                Job next = null;
                int index = 0, total = 0;
                synchronized (JOBS) {
                    for (Job j : JOBS) {
                        if (j.state == State.QUEUED || j.state == State.UPLOADING || j.state == State.DONE) total++;
                        if (next == null && j.state == State.QUEUED) next = j;
                        else if (next == null && j.state == State.DONE) index++;
                    }
                }
                if (next == null) break;
                next.state = State.UPLOADING;
                ping(true);
                try {
                    uploadOne(next, index, total);
                    next.state = State.DONE;
                } catch (Exception e) {
                    if (cancelAll) next.state = State.CANCELLED;
                    else { next.state = State.FAILED; next.error = Api.message(e); }
                    if (e instanceof Api.ApiException && ((Api.ApiException) e).isAuth()) {
                        // signed out: everything else will fail too
                        synchronized (JOBS) { for (Job j : JOBS) if (j.state == State.QUEUED) { j.state = State.FAILED; j.error = "Signed out"; } }
                    }
                    if (cancelAll && next.uploadId != null) {
                        try { Api.delete(this, "/api/uploads/" + next.uploadId); } catch (Exception ignored) {}
                    }
                }
                ping(true);
            }
        } finally {
            if (wake.isHeld()) wake.release();
            MAIN.post(this::finishUp);
        }
    }

    private void finishUp() {
        int ok = 0, bad = 0;
        synchronized (JOBS) {
            for (Job j : JOBS) { if (j.state == State.DONE) ok++; else if (j.state == State.FAILED) bad++; }
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (ok + bad > 0) {
            String title = bad == 0 ? (ok == 1 ? "1 file uploaded" : ok + " files uploaded")
                    : ok + " uploaded, " + bad + " failed";
            nm.notify(NOTE_DONE, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setColor(Ui.ACCENT)
                    .setContentTitle(title)
                    .setContentText(bad == 0 ? "Saved to your Garnatah drive" : "Open Garnatah to retry the failed files")
                    .setAutoCancel(true)
                    .setContentIntent(openApp())
                    .build());
        }
        stopSelf();
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        // Android 15+ limits background data sync to ~6 hours a day.
        cancelAll = true;
        synchronized (JOBS) {
            for (Job j : JOBS) if (j.state == State.QUEUED || j.state == State.UPLOADING) { j.state = State.FAILED; j.error = "Paused by Android. Tap retry."; }
        }
        ping(true);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    // ------------------------------------------------------------------
    private void describe(Job j) {
        ContentResolver cr = getContentResolver();
        try (Cursor c = cr.query(j.uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) j.name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) j.size = c.getLong(si);
            }
        } catch (Exception ignored) {}
        if ("file".equals(j.name) && j.uri.getLastPathSegment() != null) j.name = j.uri.getLastPathSegment();
        if (j.size < 0) {
            // size unknown (some apps don't say): count the bytes
            try (InputStream in = cr.openInputStream(j.uri)) {
                long n = 0, r;
                byte[] buf = new byte[65536];
                while ((r = in.read(buf)) > 0) n += r;
                j.size = n;
            } catch (Exception ignored) {}
        }
    }

    private void uploadOne(Job j, int index, int total) throws Exception {
        describe(j);
        if (j.size < 0) throw new IOException("Can't read this file (permission was lost). Pick it again.");
        String mime = getContentResolver().getType(j.uri);
        JSONObject start = new JSONObject().put("name", j.name).put("size", j.size).put("mime", mime == null ? "" : mime);
        if (j.folder > 0) start.put("folder", j.folder);
        JSONObject r = Api.post(this, "/api/uploads", start);
        if (r.optBoolean("done")) { j.done = j.size; return; }
        j.uploadId = r.getString("id");
        long offset = r.optLong("received", 0);

        byte[] buf = new byte[CHUNK];
        int failures = 0;
        InputStream in = null;
        try {
            in = openAt(j.uri, offset);
            while (offset < j.size) {
                if (cancelAll) throw new IOException("Cancelled");
                int want = (int) Math.min(CHUNK, j.size - offset);
                int len = readFully(in, buf, want);
                if (len <= 0) throw new IOException("The file got shorter while uploading.");
                try {
                    JSONObject res = putChunk(j, offset, buf, len, index, total);
                    offset = res.optLong("received", offset + len);
                    j.done = offset;
                    failures = 0;
                    if (res.optBoolean("done")) return;
                } catch (Api.ApiException e) {
                    if (e.status != 409 && e.status < 500) throw e;          // real refusal (quota, auth, too big)
                    failures = backoff(++failures, e);
                    offset = serverOffset(j);
                    in.close();
                    in = openAt(j.uri, offset);
                } catch (IOException e) {                                     // network dropped: wait, ask where we are, resume
                    if (cancelAll) throw e;
                    failures = backoff(++failures, e);
                    offset = serverOffset(j);
                    in.close();
                    in = openAt(j.uri, offset);
                }
            }
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private int backoff(int failures, Exception e) throws Exception {
        if (failures > 8) throw e;
        long wait = Math.min(60000, 2000L << Math.min(failures, 5));
        Thread.sleep(wait);
        return failures;
    }

    private long serverOffset(Job j) throws IOException {
        JSONObject s = Api.get(this, "/api/uploads/" + j.uploadId);
        j.done = s.optLong("received", 0);
        return j.done;
    }

    private InputStream openAt(Uri uri, long offset) throws IOException {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("Can't open the file");
        long left = offset;
        byte[] skipBuf = null;
        while (left > 0) {
            long s = in.skip(left);
            if (s <= 0) {                      // some streams can't skip: read and discard
                if (skipBuf == null) skipBuf = new byte[65536];
                int r = in.read(skipBuf, 0, (int) Math.min(skipBuf.length, left));
                if (r <= 0) throw new IOException("The file got shorter while uploading.");
                s = r;
            }
            left -= s;
        }
        return in;
    }

    private static int readFully(InputStream in, byte[] buf, int want) throws IOException {
        int got = 0;
        while (got < want) {
            int r = in.read(buf, got, want - got);
            if (r < 0) break;
            got += r;
        }
        return got;
    }

    private JSONObject putChunk(Job j, long offset, byte[] buf, int len, int index, int total) throws IOException {
        HttpURLConnection con = Api.open(this, "PUT", "/api/uploads/" + j.uploadId + "?offset=" + offset);
        try {
            con.setReadTimeout(180000);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/octet-stream");
            con.setFixedLengthStreamingMode(len);
            try (OutputStream out = con.getOutputStream()) {
                int sent = 0;
                while (sent < len) {
                    if (cancelAll) throw new IOException("Cancelled");
                    int n = Math.min(65536, len - sent);
                    out.write(buf, sent, n);
                    sent += n;
                    j.done = offset + sent;
                    note(j, index, total);
                    ping(false);
                }
            }
            return Api.finish(this, con);
        } finally {
            con.disconnect();
        }
    }
}
