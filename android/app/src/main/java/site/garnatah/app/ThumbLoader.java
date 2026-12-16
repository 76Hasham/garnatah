package site.garnatah.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loads the server's JPEG thumbnails (memory cache + small disk cache). */
public final class ThumbLoader {
    private final Context app;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<Long, Bitmap> mem = new LruCache<Long, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(Long k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<Long> missing = new HashSet<>();
    private final File dir;

    public ThumbLoader(Context c) {
        app = c.getApplicationContext();
        dir = new File(app.getCacheDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    /** Shows the thumbnail in {@code view} if it exists; returns false if there is none. */
    public boolean load(long fileId, ImageView view) {
        view.setTag(fileId);
        Bitmap b = mem.get(fileId);
        if (b != null) { view.setImageBitmap(b); view.setImageTintList(null); return true; }
        synchronized (missing) { if (missing.contains(fileId)) return false; }
        pool.execute(() -> {
            Bitmap bm = fetch(fileId);
            if (bm == null) { synchronized (missing) { missing.add(fileId); } return; }
            mem.put(fileId, bm);
            main.post(() -> {
                if (Long.valueOf(fileId).equals(view.getTag())) { view.setImageTintList(null); view.setImageBitmap(bm); }
            });
        });
        return true;
    }

    private Bitmap fetch(long id) {
        File f = new File(dir, id + ".jpg");
        try {
            if (!f.exists()) {
                HttpURLConnection con = Api.open(app, "GET", "/api/files/" + id + "/thumb");
                try {
                    if (con.getResponseCode() != 200) return null;
                    File tmp = new File(dir, id + ".part");
                    try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tmp.renameTo(f);
                } finally { con.disconnect(); }
            }
            return BitmapFactory.decodeFile(f.getPath());
        } catch (Exception e) {
            return null;
        }
    }

    public void forget(long id) {
        mem.remove(id);
        //noinspection ResultOfMethodCallIgnored
        new File(dir, id + ".jpg").delete();
    }
}
