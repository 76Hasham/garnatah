package site.garnatah.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Talks to the Garnatah server (the same API the website uses). */
public final class Api {
    public static final String BASE = "https://garnatah.site";
    private static final String PREFS = "garnatah";

    private Api() {}

    /** An error the server (or the network) reported, with a message fit to show the user. */
    public static class ApiException extends IOException {
        public final int status;
        public final JSONObject body;
        ApiException(int status, String message, JSONObject body) {
            super(message);
            this.status = status;
            this.body = body;
        }
        public boolean isAuth() { return status == 401; }
        public String code() { return body == null ? "" : body.optString("code", ""); }
    }

    // ---------- session (the "sid" cookie, kept in app-private storage) ----------
    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    public static String session(Context c) { return prefs(c).getString("sid", null); }
    public static boolean signedIn(Context c) { return session(c) != null; }
    public static void clearSession(Context c) { prefs(c).edit().remove("sid").apply(); }
    public static String email(Context c) { return prefs(c).getString("email", ""); }
    public static void setEmail(Context c, String e) { prefs(c).edit().putString("email", e).apply(); }
    public static String cookie(Context c) { String s = session(c); return s == null ? "" : "sid=" + s; }

    public static String userAgent() {
        return "Garnatah-Android/" + BuildInfo.VERSION + " (Android " + Build.VERSION.RELEASE + "; "
                + Build.MANUFACTURER + " " + Build.MODEL + ")";
    }

    public static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    // ---------- requests ----------
    public static JSONObject get(Context c, String path) throws IOException { return request(c, "GET", path, null); }
    public static JSONObject post(Context c, String path, JSONObject body) throws IOException { return request(c, "POST", path, body); }
    public static JSONObject delete(Context c, String path) throws IOException { return request(c, "DELETE", path, null); }
    /** Android's HTTP client can't send PATCH, so the server accepts POST + X-HTTP-Method-Override. */
    public static JSONObject patch(Context c, String path, JSONObject body) throws IOException {
        return request(c, "PATCH", path, body);
    }

    public static HttpURLConnection open(Context c, String method, String path) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(BASE + path).openConnection();
        boolean override = "PATCH".equals(method);
        con.setRequestMethod(override ? "POST" : method);
        if (override) con.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        con.setConnectTimeout(20000);
        con.setReadTimeout(60000);
        con.setInstanceFollowRedirects(false);
        con.setUseCaches(false);
        con.setRequestProperty("User-Agent", userAgent());
        con.setRequestProperty("X-Drive", "1");
        con.setRequestProperty("Accept", "application/json");
        String ck = cookie(c);
        if (!ck.isEmpty()) con.setRequestProperty("Cookie", ck);
        return con;
    }

    public static JSONObject request(Context c, String method, String path, JSONObject body) throws IOException {
        HttpURLConnection con = open(c, method, path);
        try {
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = con.getOutputStream()) { os.write(bytes); }
            }
            return finish(c, con);
        } finally {
            con.disconnect();
        }
    }

    /** Reads the response: saves a new session cookie, turns errors into ApiException. */
    public static JSONObject finish(Context c, HttpURLConnection con) throws IOException {
        int status = con.getResponseCode();
        saveCookie(c, con);
        InputStream in = status >= 400 ? con.getErrorStream() : con.getInputStream();
        String text = in == null ? "" : readAll(in);
        String type = String.valueOf(con.getContentType());
        JSONObject json = null;
        if (type.contains("json") && !text.isEmpty()) {
            try { json = new JSONObject(text); } catch (JSONException ignored) {}
        }
        if (status >= 400) {
            if (status == 401 && json != null && "Not logged in".equals(json.optString("error"))) clearSession(c);
            String msg = json != null ? json.optString("error", "") : "";
            if (msg.isEmpty()) {
                if (text.contains("cloudflare") || text.contains("cf-chl") || text.contains("Just a moment"))
                    msg = "Blocked by Cloudflare's bot protection. Turn off Bot Fight Mode for garnatah.site.";
                else if (status == 502 || status == 503 || status == 530 || status == 1033)
                    msg = "The Garnatah server isn't reachable right now. Try again in a minute.";
                else msg = "Server error (" + status + ")";
            }
            throw new ApiException(status, msg, json);
        }
        if (status >= 300) throw new ApiException(status, "Unexpected redirect from the server", null);
        return json != null ? json : new JSONObject();
    }

    static void saveCookie(Context c, HttpURLConnection con) {
        Map<String, List<String>> headers = con.getHeaderFields();
        if (headers == null) return;
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() == null || !e.getKey().equalsIgnoreCase("Set-Cookie")) continue;
            for (String v : e.getValue()) {
                if (!v.startsWith("sid=")) continue;
                String val = v.substring(4, v.indexOf(';') > 0 ? v.indexOf(';') : v.length());
                if (val.isEmpty() || v.contains("Expires=Thu, 01 Jan 1970")) clearSession(c);
                else prefs(c).edit().putString("sid", val).apply();
            }
        }
    }

    public static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        try (InputStream is = in) { while ((n = is.read(buf)) > 0) out.write(buf, 0, n); }
        return out.toString("UTF-8");
    }

    /** Turns any failure into one friendly sentence. */
    public static String message(Throwable t) {
        if (t instanceof ApiException) return t.getMessage();
        if (t instanceof java.net.UnknownHostException) return "No internet connection (or garnatah.site can't be found).";
        if (t instanceof java.net.SocketTimeoutException) return "The server took too long to answer. Try again.";
        if (t instanceof javax.net.ssl.SSLException) return "Secure connection failed. Check the phone's date and time.";
        if (t instanceof IOException) return "Network problem: " + t.getMessage();
        return String.valueOf(t.getMessage());
    }
}
