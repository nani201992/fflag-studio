package com.kizu.fflagstudio;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Public preset list on Firestore, over REST so the app stays SDK-free.
 *
 * Two collections with opposite access: /submissions takes app writes and can be read by nobody,
 * /presets is readable by everybody and written only in the console. A spam flood therefore costs
 * nothing visible and never reaches users, and no Cloud Function (hence no billing plan) is needed.
 */
final class Firebase {
    /** Fill both after creating the project; they are public by design (see presets/README.md). */
    static final String PROJECT = "fflags-preset";
    static final String KEY = "AIzaSyDVuV2Tjb2pApWn03m6tcnnTnbBjKKh834";

    private static final String BASE = "https://firestore.googleapis.com/v1/projects/";
    private static final String DOC = "/databases/(default)/documents/";
    private static final long CACHE_MS = 15 * 60 * 1000L;

    /** Must match presets/firestore.rules; checked first so a refusal names the field. */
    private static final int NAME_MAX = 60;
    private static final int AUTHOR_MAX = 60;
    private static final int CODE_MAX = 60000;
    private static final int FLAGS_MAX = 6000;

    private Firebase() {
    }

    static boolean configured() {
        return !PROJECT.isEmpty() && !KEY.isEmpty();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("fflagstudio", Context.MODE_PRIVATE);
    }

    /** Why this preset cannot go to the public list, or null when it fits. */
    static String problem(String name, String author, String code, int flags) {
        if (name.length() > NAME_MAX) {
            return "the name is " + name.length() + " characters; the public list allows "
                    + NAME_MAX + ". Shorten it and save the preset again.";
        }
        if (author.length() > AUTHOR_MAX) {
            return "the credit line is " + author.length() + " characters; the public list allows "
                    + AUTHOR_MAX + ".";
        }
        if (code.length() > CODE_MAX) {
            return "this preset is " + code.length() + " characters; the public list allows "
                    + CODE_MAX + " (about 8000 flags).";
        }
        if (flags > FLAGS_MAX) {
            return "this preset has " + flags + " flags; the public list allows " + FLAGS_MAX + ".";
        }
        return null;
    }

    /** Queues a preset for review. Call off the main thread. */
    static void publish(Context c, String name, String author, String code, int flags)
            throws Exception {
        String problem = problem(name, author, code, flags);
        if (problem != null) throw new IllegalStateException(problem);
        JSONObject fields = new JSONObject()
                .put("name", new JSONObject().put("stringValue", name))
                .put("author", new JSONObject().put("stringValue", author))
                .put("code", new JSONObject().put("stringValue", code))
                .put("flags", new JSONObject().put("integerValue", String.valueOf(flags)));
        String id = sha256(code);
        String[] res = send(BASE + PROJECT + DOC + "submissions?documentId=" + id + "&key=" + KEY,
                "POST", "application/json",
                new JSONObject().put("fields", fields).toString(), token(c));
        if ("409".equals(res[0])) throw new IllegalStateException("this preset was already submitted");
        if (!"200".equals(res[0])) throw new IllegalStateException(explain(res[0], res[1]));
    }

    /** Creates one document in a client-writable collection; the rules allow create only. */
    static void create(Context c, String collection, String id, JSONObject fields) throws Exception {
        // A create normally echoes the entire document, including up to 900 KB of Base64.
        String mask = "feedback_files".equals(collection) ? "&mask.fieldPaths=of" : "";
        String[] res = send(BASE + PROJECT + DOC + collection + "?documentId=" + id + mask
                        + "&key=" + KEY, "POST", "application/json",
                new JSONObject().put("fields", fields).toString(), token(c));
        if ("403".equals(res[0])) {
            throw new IllegalStateException("Firestore rejected the " + collection
                    + " write. Check the report and attachment limits.\n" + detail(res[1]));
        }
        if (!"200".equals(res[0])) throw new IllegalStateException(explain(res[0], res[1]));
    }

    /** Approved presets, cached for 15 minutes unless the user refreshes. */
    static JSONArray list(Context c, boolean force) throws Exception {
        SharedPreferences p = prefs(c);
        long at = p.getLong("fb_list_at", 0);
        String cached = p.getString("fb_list", "");
        // "[]" is not cached: an empty list is almost always a list approved since last open
        if (!force && cached.length() > 2 && System.currentTimeMillis() - at < CACHE_MS) {
            return new JSONArray(cached);
        }
        String[] res = send(BASE + PROJECT + DOC + "presets?pageSize=100&key=" + KEY,
                "GET", null, null, null);
        if (!"200".equals(res[0])) throw new IllegalStateException(explain(res[0], res[1]));
        JSONObject json = new JSONObject(res[1]);
        JSONArray docs = json.optJSONArray("documents");
        JSONArray out = new JSONArray();
        if (docs != null) {
            for (int i = 0; i < docs.length(); i++) {
                JSONObject fields = docs.optJSONObject(i) == null ? null
                        : docs.optJSONObject(i).optJSONObject("fields");
                if (fields == null) continue;
                String name = text(fields, "name");
                String code = text(fields, "code");
                if (name.isEmpty() || !code.startsWith(PresetCode.PREFIX)) continue;
                out.put(new JSONObject()
                        .put("name", name)
                        .put("author", text(fields, "author"))
                        .put("flags", number(fields, "flags"))
                        .put("code", code));
            }
        }
        p.edit().putString("fb_list", out.toString())
                .putLong("fb_list_at", System.currentTimeMillis()).apply();
        return out;
    }

    private static String text(JSONObject fields, String key) {
        JSONObject value = fields.optJSONObject(key);
        return value == null ? "" : value.optString("stringValue", "");
    }

    private static int number(JSONObject fields, String key) {
        JSONObject value = fields.optJSONObject(key);
        if (value == null) return 0;
        try {
            return Integer.parseInt(value.optString("integerValue", "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Anonymous sign-in, refreshed from the stored refresh token. */
    private static String token(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        String id = p.getString("fb_token", "");
        if (!id.isEmpty() && System.currentTimeMillis() < p.getLong("fb_exp", 0) - 60000) {
            return id;
        }
        String refresh = p.getString("fb_refresh", "");
        String[] res;
        if (!refresh.isEmpty()) {
            res = send("https://securetoken.googleapis.com/v1/token?key=" + KEY,
                    "POST", "application/x-www-form-urlencoded",
                    "grant_type=refresh_token&refresh_token=" + refresh, null);
        } else {
            res = send("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=" + KEY,
                    "POST", "application/json", "{\"returnSecureToken\":true}", null);
        }
        if (!"200".equals(res[0])) {
            throw new IllegalStateException("sign-in failed (HTTP " + res[0] + "): "
                    + detail(res[1]));
        }
        JSONObject json = new JSONObject(res[1]);
        String fresh = json.optString("idToken", json.optString("id_token", ""));
        String nextRefresh = json.optString("refreshToken", json.optString("refresh_token", refresh));
        String expires = json.optString("expiresIn", json.optString("expires_in", "3600"));
        if (fresh.isEmpty()) throw new IllegalStateException("sign-in returned no token");
        long ttl = 3600;
        try {
            ttl = Long.parseLong(expires);
        } catch (NumberFormatException ignored) {
        }
        p.edit().putString("fb_token", fresh)
                .putString("fb_refresh", nextRefresh)
                .putLong("fb_exp", System.currentTimeMillis() + ttl * 1000L).apply();
        return fresh;
    }

    /** @return {status code, body} */
    private static String[] send(String url, String method, String contentType, String body,
                                 String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod(method);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "fflag-studio");
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", contentType);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        String text = in == null ? "" : read(in);
        c.disconnect();
        return new String[]{String.valueOf(code), text};
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String explain(String code, String body) {
        String message = detail(body);
        if ("403".equals(code)) {
            return "the database refused the write\n" + message
                    + "\n\nIf the preset fits the limits above, the rules in the console are older "
                    + "than presets/firestore.rules.";
        }
        if ("401".equals(code)) return "sign-in rejected — is Anonymous auth enabled?\n" + message;
        if ("404".equals(code)) return "database not found — check the project id\n" + message;
        if ("429".equals(code)) return "quota reached for today — try tomorrow\n" + message;
        return "HTTP " + code + ": " + (message.isEmpty() ? body : message);
    }

    private static String detail(String body) {
        try {
            JSONObject error = new JSONObject(body).optJSONObject("error");
            if (error != null) return error.optString("message", "");
        } catch (Throwable ignored) {
        }
        return body.length() > 300 ? body.substring(0, 300) : body;
    }

    private static String sha256(String text) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) hex.append(String.format(Locale.US, "%02x", b));
        return hex.toString();
    }
}
