package site.garnatah.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/** Receives "Share → Garnatah" from other apps and uploads into My Drive. */
public class ShareActivity extends Activity {
    private final ArrayList<Uri> uris = new ArrayList<>();

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Api.signedIn(this)) {
            startActivity(new Intent(this, AuthActivity.class).putExtra("mode", "login")
                    .putExtra("msg", "Sign in first, then share the files to Garnatah again."));
            finish();
            return;
        }
        Intent in = getIntent();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            List<Uri> list = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        }
        if (uris.isEmpty()) {
            CharSequence text = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text != null && text.length() > 0) { sendClip(text.toString()); return; }   // shared text goes to the clipboard
            Ui.toast(this, "Nothing to upload. Share a file or some text to Garnatah.");
            finish();
            return;
        }
        String what = uris.size() == 1 ? "this file" : uris.size() + " files";
        AlertDialog d = Ui.dialog(this)
                .setTitle("Upload to Garnatah")
                .setMessage("Upload " + what + " to My Drive? It keeps going in the background.")
                .setPositiveButton("Upload", (x, w) -> start())
                .setNegativeButton("Cancel", (x, w) -> finish())
                .setOnCancelListener(x -> finish())
                .create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.ACCENT_TEXT);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.MUTED);
        });
        d.show();
    }

    /** Text shared from any app goes to your Garnatah clipboard (appears on garnatah.site/clip on the PC). */
    private void sendClip(String text) {
        new Thread(() -> {
            String msg;
            try { Api.post(this, "/api/clips", new org.json.JSONObject().put("text", text)); msg = "Sent to your Garnatah clipboard"; }
            catch (Exception e) { msg = Api.message(e); }
            String m = msg;
            runOnUiThread(() -> { Ui.toast(this, m); finish(); });
        }).start();
    }

    private void start() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;      // continue in onRequestPermissionsResult
        }
        go();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) { go(); }

    private void go() {
        TransferService.upload(this, uris, -1);
        Ui.toast(this, "Uploading " + uris.size() + (uris.size() == 1 ? " file" : " files") + " to Garnatah…");
        finish();
    }
}
