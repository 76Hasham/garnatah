package site.garnatah.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The drive: My Drive / Recent / Starred / Trash, search, upload, open, download, share. */
public class MainActivity extends Activity implements TransferService.Listener {
    private static final int REQ_PICK = 10, REQ_PICK_MEDIA = 11, REQ_STORAGE = 20, REQ_NOTIFY = 21;
    private static final String[] VIEWS = {"drive", "recent", "starred", "trash"};
    private static final String[] VIEW_NAMES = {"My Drive", "Recent", "Starred", "Trash"};
    private static final int[] VIEW_ICONS = {R.drawable.ic_folder, R.drawable.ic_clock, R.drawable.ic_star, R.drawable.ic_trash};

    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private ThumbLoader thumbs;
    private SharedPreferences prefs;

    private String view = "drive";
    private long folder = -1;                  // -1 = My Drive root
    private long parent = -1;
    private String folderName = "My Drive";
    private String query = null;               // non-null while searching
    private boolean grid;
    private int sortMode;
    private boolean admin, clip;
    private int loadSeq = 0;
    private final List<Item> items = new ArrayList<>();

    private TextView title, subtitle, empty, banner, avatar;
    private ImageButton backBtn;
    private LinearLayout header, searchBar, bannerBox;
    private EditText searchInput;
    private final TextView[] tabs = new TextView[4];
    private GridView list;
    private ProgressBar loading, bannerProgress;
    private ImageButton fab;
    private final Adapter adapter = new Adapter();
    private Item pendingDownload;
    private List<Uri> pendingUploads;
    private int doneSeen = 0;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Api.signedIn(this)) { toLogin(null); return; }
        prefs = getSharedPreferences("garnatah", MODE_PRIVATE);
        grid = prefs.getBoolean("grid", false);
        sortMode = prefs.getInt("sort", 0);
        thumbs = new ThumbLoader(this);
        setContentView(build());
        cleanOpenCache();
        selectView("drive");
        loadMe();
        Updater.check(this, false);
    }

    @Override protected void onResume() { super.onResume(); TransferService.addListener(this); onTransfersChanged(); }
    @Override protected void onPause() { super.onPause(); TransferService.removeListener(this); }
    @Override protected void onDestroy() { super.onDestroy(); io.shutdownNow(); }

    // ------------------------------------------------------------------ layout
    private View build() {
        FrameLayout root = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        // header
        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int hp = Ui.dp(this, 6);
        header.setPadding(hp, hp, hp, hp);
        backBtn = Ui.iconButton(this, R.drawable.ic_back, "Back");
        backBtn.setOnClickListener(v -> goBack());
        header.addView(backBtn);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30));
        ll.leftMargin = Ui.dp(this, 8);
        ll.rightMargin = Ui.dp(this, 4);
        header.addView(logo, ll);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(Ui.dp(this, 6), 0, 0, 0);
        title = Ui.bold(this, "My Drive", 19, Ui.TEXT);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        subtitle = Ui.text(this, "", 12, Ui.MUTED);
        subtitle.setSingleLine(true);
        titles.addView(title);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        ImageButton search = Ui.iconButton(this, R.drawable.ic_search, "Search");
        search.setOnClickListener(v -> openSearch());
        header.addView(search);
        ImageButton sortBtn = Ui.iconButton(this, R.drawable.ic_sort, "Sort");
        sortBtn.setOnClickListener(v -> chooseSort());
        header.addView(sortBtn);
        ImageButton more = Ui.iconButton(this, R.drawable.ic_more, "More");
        more.setOnClickListener(this::showMainMenu);
        header.addView(more);
        avatar = Ui.bold(this, "", 15, 0xFFFFFFFF);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.ripple(this, Ui.ACCENT, 0, 18));
        avatar.setContentDescription("Account & security");
        avatar.setOnClickListener(v -> startActivity(new Intent(this, AccountActivity.class)));
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36));
        al.leftMargin = Ui.dp(this, 4);
        al.rightMargin = Ui.dp(this, 6);
        header.addView(avatar, al);
        col.addView(header);

        // search bar (replaces the header while searching)
        searchBar = new LinearLayout(this);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(hp, hp, hp, hp);
        searchBar.setVisibility(View.GONE);
        ImageButton closeSearch = Ui.iconButton(this, R.drawable.ic_back, "Close search");
        closeSearch.setOnClickListener(v -> closeSearch());
        searchBar.addView(closeSearch);
        searchInput = Ui.input(this, "Search your files and folders", InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { runSearch(); return true; }
            return false;
        });
        searchBar.addView(searchInput, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        col.addView(searchBar);

        // list / grid
        FrameLayout content = new FrameLayout(this);
        list = new GridView(this);
        list.setAdapter(adapter);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 96));
        list.setOnItemClickListener((p, v, pos, id) -> onItemClick(items.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> { showItemMenu(items.get(pos), v); return true; });
        content.addView(list, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        empty = Ui.text(this, "", 15, Ui.MUTED);
        empty.setGravity(Gravity.CENTER);
        int ep = Ui.dp(this, 32);
        empty.setPadding(ep, ep, ep, ep);
        content.addView(empty, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        loading = new ProgressBar(this);
        loading.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        content.addView(loading, new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.CENTER));
        col.addView(content, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        // upload banner
        bannerBox = new LinearLayout(this);
        bannerBox.setOrientation(LinearLayout.VERTICAL);
        bannerBox.setBackground(Ui.box(this, Ui.PANEL, Ui.LINE, 0));
        int bp = Ui.dp(this, 12);
        bannerBox.setPadding(Ui.dp(this, 16), bp, Ui.dp(this, 16), bp);
        banner = Ui.text(this, "", 13, Ui.TEXT);
        banner.setSingleLine(true);
        banner.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        bannerBox.addView(banner);
        bannerProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bannerProgress.setMax(1000);
        bannerProgress.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bannerBox.addView(bannerProgress, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 6));
        bannerBox.setVisibility(View.GONE);
        bannerBox.setOnClickListener(v -> showTransfers());
        col.addView(bannerBox);

        // bottom navigation (MEGA-style)
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setBackgroundColor(Ui.PANEL);
        tabRow.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        for (int i = 0; i < 4; i++) {
            final String v = VIEWS[i];
            TextView t = Ui.text(this, VIEW_NAMES[i], 12, Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(0, VIEW_ICONS[i], 0, 0);
            t.setCompoundDrawablePadding(Ui.dp(this, 3));
            int tp = Ui.dp(this, 6);
            t.setPadding(tp, tp, tp, tp);
            t.setOnClickListener(x -> { closeSearchQuietly(); selectView(v); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
            lp.leftMargin = lp.rightMargin = Ui.dp(this, 3);
            tabRow.addView(t, lp);
            tabs[i] = t;
        }
        col.addView(Ui.divider(this));
        col.addView(tabRow);


        // + button
        fab = new ImageButton(this);
        fab.setImageResource(R.drawable.ic_plus);
        fab.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
        fab.setBackground(Ui.ripple(this, Ui.ACCENT, 0, 28));
        fab.setElevation(Ui.dp(this, 6));
        fab.setContentDescription("Upload or new folder");
        int fp = Ui.dp(this, 16);
        fab.setPadding(fp, fp, fp, fp);
        fab.setOnClickListener(this::showAddMenu);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 58), Gravity.BOTTOM | Gravity.END);
        flp.rightMargin = Ui.dp(this, 20);
        flp.bottomMargin = Ui.dp(this, 84);
        root.addView(fab, flp);
        return root;
    }

    private void applyGrid() {
        list.setNumColumns(grid ? GridView.AUTO_FIT : 1);
        list.setColumnWidth(Ui.dp(this, 108));
        list.setHorizontalSpacing(Ui.dp(this, grid ? 8 : 0));
        list.setVerticalSpacing(Ui.dp(this, grid ? 8 : 0));
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        adapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------------ navigation
    private void selectView(String v) {
        view = v;
        folder = -1;
        parent = -1;
        folderName = "My Drive";
        for (int i = 0; i < 4; i++) {
            boolean on = VIEWS[i].equals(v);
            tabs[i].setTextColor(on ? Ui.ACCENT_TEXT : Ui.MUTED);
            tabs[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabs[i].setBackground(on ? Ui.box(this, 0x29C9367F, 0, 10) : null);
            tabs[i].setCompoundDrawableTintList(ColorStateList.valueOf(on ? Ui.ACCENT_TEXT : Ui.MUTED));
        }
        applyGrid();
        load();
    }

    private void openFolder(long id, String name) {
        if (!"drive".equals(view)) {
            view = "drive";
            for (int i = 0; i < 4; i++) { boolean on = i == 0; tabs[i].setTextColor(on ? Ui.ACCENT_TEXT : Ui.MUTED); tabs[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT); tabs[i].setBackground(on ? Ui.box(this, 0x29C9367F, 0, 10) : null); tabs[i].setCompoundDrawableTintList(ColorStateList.valueOf(on ? Ui.ACCENT_TEXT : Ui.MUTED)); }
        }
        closeSearchQuietly();
        folder = id;
        folderName = name;
        load();
    }

    private void goBack() {
        if (query != null) { closeSearch(); return; }
        if ("drive".equals(view) && folder > 0) { openFolder(parent, parent > 0 ? "" : "My Drive"); return; }
        if (!"drive".equals(view)) { selectView("drive"); return; }
        finish();
    }

    @Override public void onBackPressed() { goBack(); }

    private void updateHeader() {
        boolean nested = query != null || ("drive".equals(view) && folder > 0);
        backBtn.setVisibility(nested ? View.VISIBLE : View.GONE);
        if (query != null) title.setText("Results for “" + query + "”");
        else if ("drive".equals(view)) title.setText(folder > 0 ? folderName : "My Drive");
        else title.setText(VIEW_NAMES[indexOf(view)]);
        fab.setVisibility("trash".equals(view) ? View.GONE : View.VISIBLE);
    }

    private static int indexOf(String v) { for (int i = 0; i < VIEWS.length; i++) if (VIEWS[i].equals(v)) return i; return 0; }

    // ------------------------------------------------------------------ data
    private void load() {
        final int seq = ++loadSeq;
        updateHeader();
        loading.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        final String path;
        if (query != null) path = "/api/search?q=" + Api.enc(query);
        else if ("drive".equals(view)) path = "/api/list" + (folder > 0 ? "?folder=" + folder : "");
        else path = "/api/view/" + view;
        io.execute(() -> {
            try {
                JSONObject r = Api.get(this, path);
                List<Item> got = new ArrayList<>();
                JSONArray fo = r.optJSONArray("folders"), fi = r.optJSONArray("files");
                if (fo != null) for (int i = 0; i < fo.length(); i++) got.add(new Item(fo.getJSONObject(i), true));
                if (fi != null) for (int i = 0; i < fi.length(); i++) got.add(new Item(fi.getJSONObject(i), false));
                long par = -1;
                String nm = folderName;
                JSONArray crumbs = r.optJSONArray("crumbs");
                if (crumbs != null && crumbs.length() > 0) {
                    nm = crumbs.getJSONObject(crumbs.length() - 1).optString("name", nm);
                    if (crumbs.length() > 1) par = crumbs.getJSONObject(crumbs.length() - 2).optLong("id", -1);
                }
                final long fpar = par;
                final String fnm = nm;
                main.post(() -> {
                    if (seq != loadSeq) return;
                    if (crumbs != null) { parent = fpar; folderName = fnm; }
                    items.clear();
                    items.addAll(got);
                    Files.sort(items, sortMode);
                    adapter.notifyDataSetChanged();
                    loading.setVisibility(View.GONE);
                    updateHeader();
                    showEmpty();
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (seq != loadSeq) return;
                    loading.setVisibility(View.GONE);
                    if (authFailed(e)) return;
                    items.clear();
                    adapter.notifyDataSetChanged();
                    empty.setText(Api.message(e) + "\n\nTap to try again.");
                    empty.setVisibility(View.VISIBLE);
                    empty.setOnClickListener(v -> load());
                });
            }
        });
    }

    private void showEmpty() {
        if (!items.isEmpty()) { empty.setVisibility(View.GONE); return; }
        String msg;
        if (query != null) msg = "Nothing matches “" + query + "”.";
        else if ("recent".equals(view)) msg = "Files you upload will show up here.";
        else if ("starred".equals(view)) msg = "Star files and folders to find them quickly.";
        else if ("trash".equals(view)) msg = "Trash is empty.";
        else msg = "This folder is empty.\nTap + to upload files.";
        empty.setText(msg);
        empty.setOnClickListener(null);
        empty.setVisibility(View.VISIBLE);
    }

    /** Long-press shortcut to the clipboard, only for accounts that have it. */
    private void clipShortcut(boolean on) {
        try {
            android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null) return;
            if (!on) { sm.removeAllDynamicShortcuts(); return; }
            Intent i = new Intent(Intent.ACTION_VIEW, null, this, ClipboardActivity.class);
            sm.setDynamicShortcuts(java.util.Collections.singletonList(new android.content.pm.ShortcutInfo.Builder(this, "clipboard")
                    .setShortLabel(getString(R.string.clip_short)).setLongLabel(getString(R.string.clip_long))
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
                    .setIntent(i).build()));
        } catch (Exception ignored) {}
    }

    private void loadMe() {
        io.execute(() -> {
            try {
                JSONObject me = Api.get(this, "/api/me");
                main.post(() -> {
                    admin = me.optBoolean("admin");
                    clip = me.optBoolean("clip");
                    clipShortcut(clip);
                    String em = me.optString("email");
                    avatar.setText(em.isEmpty() ? "?" : em.substring(0, 1).toUpperCase());
                    long used = me.optLong("used"), quota = me.optLong("quota");
                    subtitle.setText(me.optString("email") + " · " + Ui.size(used) + " of " + Ui.size(quota));
                });
            } catch (Exception e) {
                main.post(() -> authFailed(e));
            }
        });
    }

    private boolean authFailed(Exception e) {
        if (e instanceof Api.ApiException && ((Api.ApiException) e).isAuth() && !Api.signedIn(this)) {
            toLogin("Your session ended. Please sign in again.");
            return true;
        }
        return false;
    }

    private void toLogin(String msg) {
        Intent i = new Intent(this, msg != null && msg.startsWith("Signed out") ? WelcomeActivity.class : AuthActivity.class)
                .putExtra("mode", "login").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
        if (msg != null && !msg.startsWith("Signed out")) i.putExtra("msg", msg);
        startActivity(i);
        finish();
    }

    /** Runs a server action off the main thread, then reloads. */
    private interface Call { void run() throws Exception; }
    private void act(String okMessage, Call call) {
        io.execute(() -> {
            try {
                call.run();
                main.post(() -> { if (okMessage != null) Ui.toast(this, okMessage); load(); loadMe(); });
            } catch (Exception e) {
                main.post(() -> { if (!authFailed(e)) Ui.toast(this, Api.message(e)); });
            }
        });
    }

    // ------------------------------------------------------------------ search
    private void openSearch() {
        header.setVisibility(View.GONE);
        searchBar.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(searchInput, 0);
    }

    private void runSearch() {
        String q = searchInput.getText().toString().trim();
        if (q.isEmpty()) return;
        query = q;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        header.setVisibility(View.VISIBLE);
        searchBar.setVisibility(View.GONE);
        load();
    }

    private void closeSearchQuietly() {
        query = null;
        searchBar.setVisibility(View.GONE);
        header.setVisibility(View.VISIBLE);
        searchInput.setText("");
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    }

    private void closeSearch() {
        boolean wasSearching = query != null;
        closeSearchQuietly();
        if (wasSearching) load();
    }

    // ------------------------------------------------------------------ menus
    private void showMainMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 8, 0, "Sort: " + Files.SORT_NAMES[sortMode]);
        m.getMenu().add(0, 1, 0, grid ? "List view" : "Grid view");
        m.getMenu().add(0, 2, 0, "Refresh");
        if ("trash".equals(view)) m.getMenu().add(0, 3, 0, "Empty trash");
        if (clip) m.getMenu().add(0, 10, 0, "Clipboard (PC and phone)");
        m.getMenu().add(0, 4, 0, "Account & security");
        if (admin) m.getMenu().add(0, 5, 0, "Admin panel");
        m.getMenu().add(0, 9, 0, "Check for updates");
        m.getMenu().add(0, 6, 0, "About Garnatah");
        m.getMenu().add(0, 7, 0, "Sign out");
        m.setOnMenuItemClickListener(mi -> {
            switch (mi.getItemId()) {
                case 8: chooseSort(); break;
                case 9: Updater.check(this, true); break;
                case 10: startActivity(new Intent(this, ClipboardActivity.class)); break;
                case 1: grid = !grid; prefs.edit().putBoolean("grid", grid).apply(); applyGrid(); break;
                case 2: load(); loadMe(); break;
                case 3: Ui.confirm(this, "Empty trash?", "Everything in Trash will be deleted for good. This can't be undone.", "Delete forever",
                        () -> act("Trash emptied", () -> Api.post(this, "/api/trash/empty", new JSONObject()))); break;
                case 4: startActivity(new Intent(this, AccountActivity.class)); break;
                case 5: startActivity(new Intent(this, AdminActivity.class)); break;
                case 6: Ui.dialog(this).setTitle("Garnatah " + BuildInfo.VERSION)
                        .setMessage("Your private cloud, running on your own server at garnatah.site.\n\nIn the memory of Gharnāṭa — Granada, the last city of al-Andalus (1238–1492).\n\nولا غالب إلا الله")
                        .setPositiveButton("OK", null).show(); break;
                case 7: Ui.confirm(this, "Sign out?", "You'll need your password (and 2FA code) to sign in again.", "Sign out", this::signOut); break;
            }
            return true;
        });
        m.show();
    }

    private void chooseSort() {
        AlertDialog d = Ui.dialog(this).setTitle("Sort by")
                .setSingleChoiceItems(Files.SORT_NAMES, sortMode, (x, w) -> {
                    sortMode = w;
                    prefs.edit().putInt("sort", w).apply();
                    Files.sort(items, sortMode);
                    adapter.notifyDataSetChanged();
                    x.dismiss();
                })
                .setNegativeButton("Close", null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED));
        d.show();
    }

    /** Photos open in the photo viewer, videos and music in the player; the playlist is this folder in its current sort order. */
    private boolean openMedia(Item it) {
        String k = it.kind();
        boolean photo = k.equals("image") && !it.mime.contains("svg");
        boolean av = k.equals("video") || k.equals("music");
        if (!photo && !av) return false;
        List<Item> playlist = new ArrayList<>();
        int start = 0;
        for (Item x : items) {
            if (x.folder) continue;
            String xk = x.kind();
            boolean same = photo ? xk.equals("image") && !x.mime.contains("svg") : (xk.equals("video") || xk.equals("music"));
            if (!same) continue;
            if (x == it) start = playlist.size();
            playlist.add(x);
        }
        if (photo) { PhotoActivity.playlist = playlist; PhotoActivity.startIndex = start; startActivity(new Intent(this, PhotoActivity.class)); }
        else { PlayerActivity.playlist = playlist; PlayerActivity.startIndex = start; startActivity(new Intent(this, PlayerActivity.class)); }
        return true;
    }

    private void signOut() {
        io.execute(() -> {
            try { Api.post(this, "/api/logout", new JSONObject()); } catch (Exception ignored) {}
            Api.clearSession(this);
            main.post(() -> toLogin("Signed out."));
        });
    }

    private void showAddMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Upload photos & videos");
        m.getMenu().add(0, 2, 0, "Upload files");
        m.getMenu().add(0, 3, 0, "New folder");
        m.setOnMenuItemClickListener(mi -> {
            if (mi.getItemId() == 1) pick(true);
            else if (mi.getItemId() == 2) pick(false);
            else Ui.ask(this, "New folder", "", "Create", name -> act(null, () -> {
                JSONObject b = new JSONObject().put("name", name);
                if (uploadFolder() > 0) b.put("parent", uploadFolder());
                Api.post(this, "/api/folders", b);
            }));
            return true;
        });
        m.show();
    }

    private long uploadFolder() { return "drive".equals(view) && query == null ? folder : -1; }

    private void showItemMenu(Item it, View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        if ("trash".equals(view) || it.trashed) {
            m.getMenu().add(0, 20, 0, "Restore");
            m.getMenu().add(0, 21, 0, "Delete forever");
        } else {
            m.getMenu().add(0, 1, 0, "Open");
            if (!it.folder) m.getMenu().add(0, 2, 0, "Download to phone");
            m.getMenu().add(0, 3, 0, it.shared ? "Copy share link" : (it.folder ? "Share folder (link)" : "Get share link"));
            if (it.shared) m.getMenu().add(0, 4, 0, "Stop sharing");
            m.getMenu().add(0, 5, 0, "Rename");
            m.getMenu().add(0, 6, 0, it.starred ? "Remove star" : "Add star");
            m.getMenu().add(0, 7, 0, "Move to trash");
        }
        m.setOnMenuItemClickListener(mi -> {
            String kind = it.folder ? "folders" : "files";
            switch (mi.getItemId()) {
                case 1: onItemClick(it); break;
                case 2: download(it); break;
                case 3: Files.shareLink(this, it, this::load); break;
                case 4: act("Link removed. The old link no longer works.", () -> Api.delete(this, "/api/" + kind + "/" + it.id + "/share")); break;
                case 5: Ui.ask(this, "Rename", it.name, "Rename", name -> act(null, () ->
                        Api.patch(this, "/api/" + kind + "/" + it.id, new JSONObject().put("name", name)))); break;
                case 6: act(null, () -> bulk(it.starred ? "unstar" : "star", it)); break;
                case 7: act("Moved to trash", () -> Api.delete(this, "/api/" + kind + "/" + it.id)); break;
                case 20: act("Restored", () -> bulk("restore", it)); break;
                case 21: Ui.confirm(this, "Delete forever?", "“" + it.name + "” will be deleted for good.", "Delete forever",
                        () -> act("Deleted", () -> bulk("purge", it))); break;
            }
            return true;
        });
        m.show();
    }

    private void bulk(String action, Item it) throws Exception {
        JSONObject b = new JSONObject().put("action", action)
                .put("files", new JSONArray()).put("folders", new JSONArray());
        b.getJSONArray(it.folder ? "folders" : "files").put(it.id);
        Api.post(this, "/api/bulk", b);
    }

    // ------------------------------------------------------------------ item actions
    private void onItemClick(Item it) {
        if ("trash".equals(view) || it.trashed) {
            View v = list.getChildAt(items.indexOf(it) - list.getFirstVisiblePosition());
            showItemMenu(it, v != null ? v : list);
            return;
        }
        if (it.folder) openFolder(it.id, it.name);
        else if (!openMedia(it)) openFile(it);
    }

    /** Saves the file into Downloads/Garnatah using Android's download manager (with its own notification). */
    private void download(Item it) {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = it;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(Api.BASE + "/api/files/" + it.id));
            r.addRequestHeader("Cookie", Api.cookie(this));
            r.addRequestHeader("User-Agent", Api.userAgent());
            r.setTitle(it.name);
            r.setDescription("Garnatah");
            r.setMimeType(it.mime);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Garnatah/" + safeName(it.name));
            getSystemService(DownloadManager.class).enqueue(r);
            Ui.toast(this, "Downloading to Downloads/Garnatah…");
        } catch (Exception e) {
            Ui.toast(this, "Couldn't start the download: " + e.getMessage());
        }
    }

    private static String safeName(String n) {
        String s = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        return s.isEmpty() ? "file" : s;
    }

    /** Downloads into the private cache (once), then hands it to a viewer app. */
    private void openFile(Item it) {
        File target = new File(OpenProvider.dir(this), it.id + "-" + safeName(it.name));
        if (target.isFile() && target.length() == it.size) { view(it, target); return; }

        AlertDialog.Builder b = Ui.dialog(this).setTitle(it.name);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 22);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        TextView status = Ui.text(this, "Opening… " + Ui.size(it.size), 14, Ui.MUTED);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        box.addView(status);
        box.addView(bar, Ui.lpm(this, Ui.MATCH, Ui.WRAP, 10));
        final boolean[] cancelled = {false};
        AlertDialog d = b.setView(box).setNegativeButton("Cancel", (x, w) -> cancelled[0] = true).setCancelable(false).show();

        io.execute(() -> {
            File part = new File(target.getPath() + ".part");
            try {
                HttpURLConnection con = Api.open(this, "GET", "/api/files/" + it.id);
                try {
                    con.setReadTimeout(60000);
                    if (con.getResponseCode() != 200) { Api.finish(this, con); throw new IOException("Server said " + con.getResponseCode()); }
                    long total = Math.max(1, it.size), got = 0, lastUi = 0;
                    try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (cancelled[0]) throw new IOException("Cancelled");
                            out.write(buf, 0, n);
                            got += n;
                            long now = System.currentTimeMillis();
                            if (now - lastUi > 200) {
                                lastUi = now;
                                final int pm = (int) (got * 1000 / total);
                                final long g = got;
                                main.post(() -> { bar.setProgress(pm); status.setText(Ui.size(g) + " of " + Ui.size(it.size)); });
                            }
                        }
                    }
                } finally { con.disconnect(); }
                if (!part.renameTo(target)) throw new IOException("Couldn't save the file");
                main.post(() -> { d.dismiss(); view(it, target); });
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                main.post(() -> {
                    d.dismiss();
                    if (!cancelled[0] && !authFailed(e)) Ui.toast(this, Api.message(e));
                });
            }
        });
    }

    private void view(Item it, File f) {
        Uri uri = OpenProvider.uriFor(f);
        String type = it.mime == null || it.mime.isEmpty() || it.mime.equals("application/octet-stream")
                ? getContentResolver().getType(uri) : it.mime;
        Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(v); }
        catch (ActivityNotFoundException e) { Ui.toast(this, "No app on this phone can open this type of file. Use “Download to phone” instead."); }
    }

    /** Opened files are kept for 3 days so reopening is instant, then cleared. */
    private void cleanOpenCache() {
        io.execute(() -> {
            File[] fs = OpenProvider.dir(this).listFiles();
            if (fs == null) return;
            long cutoff = System.currentTimeMillis() - 3L * 86_400_000L;
            for (File f : fs) if (f.lastModified() < cutoff) //noinspection ResultOfMethodCallIgnored
                f.delete();
        });
    }

    // ------------------------------------------------------------------ uploads
    private void pick(boolean media) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).setType("*/*");
        if (media) i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        try { startActivityForResult(i, media ? REQ_PICK_MEDIA : REQ_PICK); }
        catch (ActivityNotFoundException e) { Ui.toast(this, "No file picker found on this phone."); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if ((req != REQ_PICK && req != REQ_PICK_MEDIA) || res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        for (Uri u : uris) {
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (Exception ignored) {}
        }
        if (uris.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingUploads = uris;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
            return;
        }
        startUpload(uris);
    }

    private void startUpload(List<Uri> uris) {
        TransferService.upload(this, uris, uploadFolder());
        Ui.toast(this, "Uploading " + uris.size() + (uris.size() == 1 ? " file" : " files") + ". You can leave the app; it keeps going.");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == REQ_STORAGE && pendingDownload != null) {
            Item it = pendingDownload;
            pendingDownload = null;
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) download(it);
            else Ui.toast(this, "Garnatah needs storage permission to save into Downloads.");
        } else if (req == REQ_NOTIFY && pendingUploads != null) {
            List<Uri> u = pendingUploads;
            pendingUploads = null;
            startUpload(u);            // uploads work either way; the permission only shows progress
        }
    }

    @Override
    public void onTransfersChanged() {
        List<TransferService.Job> jobs = TransferService.jobs();
        int active = 0, done = 0, failed = 0;
        TransferService.Job current = null;
        for (TransferService.Job j : jobs) {
            switch (j.state) {
                case QUEUED: active++; break;
                case UPLOADING: active++; current = j; break;
                case DONE: done++; break;
                case FAILED: failed++; break;
                default: break;
            }
        }
        if (done != doneSeen) { doneSeen = done; load(); loadMe(); }
        if (jobs.isEmpty()) { bannerBox.setVisibility(View.GONE); return; }
        bannerBox.setVisibility(View.VISIBLE);
        if (active > 0) {
            int total = active + done + failed;
            String name = current != null ? current.name : "…";
            int pm = current != null && current.size > 0 ? (int) (current.done * 1000 / current.size) : 0;
            banner.setText("Uploading " + (done + failed + 1) + " of " + total + " · " + name + " · " + pm / 10 + "%");
            bannerProgress.setVisibility(View.VISIBLE);
            bannerProgress.setProgress(pm);
        } else {
            banner.setText(failed == 0 ? done + (done == 1 ? " file" : " files") + " uploaded · tap to clear"
                    : done + " uploaded, " + failed + " failed · tap for details");
            bannerProgress.setVisibility(View.GONE);
        }
    }

    private void showTransfers() {
        List<TransferService.Job> jobs = TransferService.jobs();
        StringBuilder sb = new StringBuilder();
        boolean anyFailed = false, anyActive = false;
        for (TransferService.Job j : jobs) {
            sb.append(j.name).append("\n   ");
            switch (j.state) {
                case QUEUED: sb.append("Waiting"); anyActive = true; break;
                case UPLOADING: sb.append(j.size > 0 ? (j.done * 100 / j.size) + "%" : "Uploading"); anyActive = true; break;
                case DONE: sb.append("Uploaded"); break;
                case FAILED: sb.append("Failed: ").append(j.error); anyFailed = true; break;
                case CANCELLED: sb.append("Cancelled"); break;
            }
            sb.append("\n\n");
        }
        AlertDialog.Builder b = Ui.dialog(this).setTitle("Uploads").setMessage(sb.toString().trim());
        if (anyActive) b.setNegativeButton("Cancel all", (x, w) ->
                startService(new Intent(this, TransferService.class).setAction(TransferService.ACTION_CANCEL)));
        if (anyFailed) b.setNeutralButton("Retry failed", (x, w) -> {
            List<Uri> again = new ArrayList<>();
            long target = -1;
            for (TransferService.Job j : jobs) if (j.state == TransferService.State.FAILED) { again.add(j.uri); target = j.folder; }
            TransferService.clearFinished();
            TransferService.upload(this, again, target);
        });
        b.setPositiveButton(anyActive ? "OK" : "Clear list", (x, w) -> { if (!jobs.isEmpty()) TransferService.clearFinished(); });
        b.show();
    }

    // ------------------------------------------------------------------ list adapter
    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return grid ? 1 : 0; }

        @Override
        public View getView(int pos, View convert, ViewGroup parentView) {
            Item it = items.get(pos);
            Holder h = convert != null ? (Holder) convert.getTag() : (grid ? gridCell() : listRow());
            h.name.setText(it.name);
            if (h.meta != null) {
                String meta = it.folder ? "Folder" : Ui.size(it.size);
                if (it.created > 0) meta += " · " + Ui.date(it.created);
                if (it.shared) meta += " · shared";
                h.meta.setText(meta);
            }
            h.star.setVisibility(it.starred ? View.VISIBLE : View.GONE);
            h.icon.setTag(null);
            h.icon.setImageResource(Ui.kindIcon(it.kind()));
            h.icon.setImageTintList(ColorStateList.valueOf(it.folder ? Ui.ACCENT_TEXT : Ui.MUTED));
            h.icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            h.icon.setPadding(h.pad, h.pad, h.pad, h.pad);
            if (!it.folder && it.thumb) {
                h.icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                h.icon.setClipToOutline(true);
                if (thumbs.load(it.id, h.icon)) h.icon.setPadding(0, 0, 0, 0);
            }
            if (h.more != null) h.more.setOnClickListener(v -> showItemMenu(it, v));
            return h.root;
        }

        private Holder listRow() {
            Holder h = new Holder();
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(MainActivity.this, 8);
            row.setPadding(p, p, 0, p);
            row.setBackground(Ui.ripple(MainActivity.this, 0x00000000, 0, 12));
            h.icon = new ImageView(MainActivity.this);
            h.icon.setBackground(Ui.box(MainActivity.this, Ui.PANEL2, 0, 10));
            h.pad = Ui.dp(MainActivity.this, 10);
            row.addView(h.icon, new LinearLayout.LayoutParams(Ui.dp(MainActivity.this, 46), Ui.dp(MainActivity.this, 46)));
            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Ui.dp(MainActivity.this, 14), 0, Ui.dp(MainActivity.this, 6), 0);
            h.name = Ui.text(MainActivity.this, "", 15, Ui.TEXT);
            h.name.setSingleLine(true);
            h.name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            h.meta = Ui.text(MainActivity.this, "", 12, Ui.MUTED);
            h.meta.setSingleLine(true);
            texts.addView(h.name);
            texts.addView(h.meta);
            row.addView(texts, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            h.star = Ui.icon(MainActivity.this, R.drawable.ic_star, Ui.GOLD, 18);
            row.addView(h.star);
            h.more = Ui.iconButton(MainActivity.this, R.drawable.ic_more, "Actions");
            h.more.setImageTintList(ColorStateList.valueOf(Ui.MUTED));
            h.more.setFocusable(false);
            row.addView(h.more);
            h.root = row;
            row.setTag(h);
            return h;
        }

        private Holder gridCell() {
            Holder h = new Holder();
            LinearLayout cell = new LinearLayout(MainActivity.this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setBackground(Ui.ripple(MainActivity.this, Ui.PANEL, Ui.LINE, 12));
            int p = Ui.dp(MainActivity.this, 6);
            cell.setPadding(p, p, p, p);
            FrameLayout pic = new FrameLayout(MainActivity.this);
            h.icon = new SquareImageView(MainActivity.this);
            h.icon.setBackground(Ui.box(MainActivity.this, Ui.PANEL2, 0, 8));
            h.pad = Ui.dp(MainActivity.this, 22);
            pic.addView(h.icon, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
            h.star = Ui.icon(MainActivity.this, R.drawable.ic_star, Ui.GOLD, 16);
            FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 16), Gravity.TOP | Gravity.END);
            sp.topMargin = sp.rightMargin = Ui.dp(MainActivity.this, 5);
            pic.addView(h.star, sp);
            cell.addView(pic);
            h.name = Ui.text(MainActivity.this, "", 12, Ui.TEXT);
            h.name.setSingleLine(true);
            h.name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            h.name.setPadding(Ui.dp(MainActivity.this, 2), Ui.dp(MainActivity.this, 6), Ui.dp(MainActivity.this, 2), Ui.dp(MainActivity.this, 2));
            cell.addView(h.name);
            h.root = cell;
            cell.setTag(h);
            return h;
        }
    }

    private static final class Holder {
        View root;
        ImageView icon, star;
        TextView name, meta;
        ImageButton more;
        int pad;
    }

    /** An ImageView that is as tall as it is wide (grid thumbnails). */
    private static final class SquareImageView extends ImageView {
        SquareImageView(android.content.Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }
}
