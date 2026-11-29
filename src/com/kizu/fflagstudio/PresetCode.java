package com.kizu.fflagstudio;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Sharing for presets: a set becomes one self-contained code, so it can travel through any chat.
 * The public list is a static JSON file in the project repo — no server, and nothing is published
 * without a human merging it.
 */
final class PresetCode {
    static final String PREFIX = "FFS1:";
    static final String REPO = "https://github.com/nani201992/fflag-studio";
    static final String INDEX =
            "https://raw.githubusercontent.com/nani201992/fflag-studio/main/presets/index.json";
    private static final int MAX_BYTES = 512 * 1024;

    private PresetCode() {
    }

    /** name + flags as one line: FFS1: followed by url-safe base64 of gzipped json. */
    static String encode(String name, JSONObject set) {
        try {
            JSONObject doc = new JSONObject().put("v", 1).put("n", name).put("f", set);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(buf)) {
                gz.write(doc.toString().getBytes(StandardCharsets.UTF_8));
            }
            return PREFIX + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(buf.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("could not encode the preset");
        }
    }

    /** Accepts a bare code or any text that contains one; returns {"n": name, "f": flags}. */
    static JSONObject decode(String text) {
        int at = text.indexOf(PREFIX);
        if (at < 0) throw new IllegalArgumentException("no FFS1: code in that text");
        int end = at + PREFIX.length();
        while (end < text.length() && isCodeChar(text.charAt(end))) end++;
        try {
            byte[] raw = Base64.getUrlDecoder().decode(text.substring(at + PREFIX.length(), end));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = gz.read(chunk)) > 0) {
                    if (out.size() + n > MAX_BYTES) throw new IllegalStateException("too large");
                    out.write(chunk, 0, n);
                }
            }
            JSONObject doc = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            JSONObject flags = doc.optJSONObject("f");
            if (flags == null || flags.length() == 0) {
                throw new IllegalArgumentException("that code contains no flags");
            }
            return new JSONObject()
                    .put("n", doc.optString("n", "shared preset").trim())
                    .put("f", flags);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("that code is damaged");
        }
    }

    /** The public list; empty when nobody has contributed yet. */
    static JSONArray publicIndex() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(INDEX).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "fflag-studio");
        int code = c.getResponseCode();
        if (code != 200) throw new IllegalStateException("list unavailable (HTTP " + code + ")");
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) {
                if (buf.size() + n > MAX_BYTES) throw new IllegalStateException("list too large");
                buf.write(chunk, 0, n);
            }
        } finally {
            c.disconnect();
        }
        JSONArray arr = new JSONObject(buf.toString(StandardCharsets.UTF_8.name()))
                .optJSONArray("presets");
        return arr == null ? new JSONArray() : arr;
    }

    private static boolean isCodeChar(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '=';
    }
}
