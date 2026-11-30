package com.kizu.fflagstudio;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Self-update from the repo's latest release.
 *
 * Nothing is installed until the downloaded file has been checked against four independent facts:
 * the size and SHA-256 GitHub reports for the asset, the package name inside the APK, and the
 * signing certificate of the build that is already installed. A file that fails any of them is
 * deleted and never reaches `pm install`.
 */
final class Updater {
    static final String API =
            "https://api.github.com/repos/nani201992/fflag-studio/releases/latest";
    private static final String TMP = "/data/local/tmp/fflag-update.apk";
    /** Where a GitHub release download is allowed to come from (browser_download_url redirects). */
    private static final String[] HOSTS = {
            "github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com",
    };

    static final class Release {
        final String tag;
        final String apkUrl;
        final long size;
        /** hex, or null on releases uploaded before GitHub published digests */
        final String sha256;

        Release(String tag, String apkUrl, long size, String sha256) {
            this.tag = tag;
            this.apkUrl = apkUrl;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    /** What was actually read out of the downloaded APK, not what the API claimed. */
    static final class Verified {
        final String tag;
        final String versionName;
        final long versionCode;
        final long size;
        final String sha256;
        final String signer;
        final File file;

        Verified(String tag, String versionName, long versionCode, long size, String sha256,
                 String signer, File file) {
            this.tag = tag;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.size = size;
            this.sha256 = sha256;
            this.signer = signer;
            this.file = file;
        }
    }

    private Updater() {}

    static Release latest() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "fflag-studio");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("github: HTTP " + code);
            JSONObject json = new JSONObject(text(c.getInputStream()));
            String tag = json.getString("tag_name");
            JSONArray assets = json.optJSONArray("assets");
            // Newest releases ship one small APK per ABI plus the universal one. Taking the match
            // keeps an update download at ~230 KB instead of ~700 KB.
            String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";
            JSONObject abiAsset = null;
            JSONObject anyAsset = null;
            for (int i = 0; assets != null && i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.optString("name");
                if (!name.endsWith(".apk")) continue;
                if (!abi.isEmpty() && name.endsWith("-" + abi + ".apk")) abiAsset = asset;
                else if (!name.matches(".*-(arm64-v8a|armeabi-v7a|x86_64|x86)\\.apk$")) anyAsset = asset;
            }
            JSONObject picked = abiAsset != null ? abiAsset : anyAsset;
            if (picked == null) throw new IllegalStateException("latest release has no .apk asset");
            String digest = picked.optString("digest", "");
            String sha = digest.startsWith("sha256:") ? digest.substring(7) : null;
            return new Release(tag, picked.optString("browser_download_url"),
                    picked.optLong("size", 0), sha);
        } finally {
            c.disconnect();
        }
    }

    /** "v0.10" is newer than "0.9": compare numbers, not strings. */
    static boolean newer(String tag, String current) {
        int[] latest = numbers(tag);
        int[] mine = numbers(current);
        for (int i = 0; i < Math.max(latest.length, mine.length); i++) {
            int a = i < latest.length ? latest[i] : 0;
            int b = i < mine.length ? mine[i] : 0;
            if (a != b) return a > b;
        }
        return false;
    }

    private static int[] numbers(String version) {
        String[] parts = version.replaceAll("[^0-9.]", "").split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** SHA-256 of this build's signing certificate, colon separated, for the user to compare. */
    static String signerFingerprint(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), signingFlag());
            return fingerprint(signers(info));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Downloads the APK and refuses to keep it unless it is the file GitHub published, it is this
     * app's package, it is newer than the installed build, and it is signed by the same key.
     */
    static Verified fetch(Release release, Context ctx) throws Exception {
        checkUrl(release.apkUrl);
        if (release.sha256 == null || release.sha256.isEmpty()) {
            throw new IllegalStateException("this release publishes no SHA-256 for its APK,"
                    + " so nothing about the download can be checked — refusing");
        }
        byte[] bytes = download(release.apkUrl);
        if (release.size > 0 && bytes.length != release.size) {
            throw new IllegalStateException("size mismatch: got " + bytes.length
                    + " bytes, the release publishes " + release.size);
        }
        String sha = sha256(bytes);
        if (!release.sha256.equalsIgnoreCase(sha)) {
            throw new IllegalStateException("SHA-256 mismatch — this is not the published file\n"
                    + "got  " + sha + "\nwant " + release.sha256);
        }

        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) throw new IllegalStateException("no external files dir to install from");
        File file = new File(dir, "update.apk");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
        }

        PackageManager pm = ctx.getPackageManager();
        PackageInfo mine = pm.getPackageInfo(ctx.getPackageName(), signingFlag());
        PackageInfo apk = pm.getPackageArchiveInfo(file.getAbsolutePath(), signingFlag());
        if (apk == null) throw fail(file, "the download is not a readable APK");
        if (!ctx.getPackageName().equals(apk.packageName)) {
            throw fail(file, "wrong package: " + apk.packageName);
        }
        if (code(apk) <= code(mine)) {
            throw fail(file, "versionCode " + code(apk) + " is not newer than " + code(mine));
        }
        String apkSigner = fingerprint(signers(apk));
        String mineSigner = fingerprint(signers(mine));
        if (mineSigner == null || !mineSigner.equals(apkSigner)) {
            throw fail(file, "signature mismatch — signed by " + apkSigner
                    + ", this build is signed by " + mineSigner);
        }
        return new Verified(release.tag, apk.versionName, code(apk), bytes.length, sha,
                apkSigner, file);
    }

    /** Installs the APK that {@link #fetch} already verified; returns the installer output. */
    static String install(Verified verified, Context ctx) throws Exception {
        File file = verified.file;
        if (!file.exists() || file.length() != verified.size) {
            throw new IllegalStateException("the verified APK is gone — check for updates again");
        }
        byte[] apk = bytes(new java.io.FileInputStream(file));
        // the dialog can stay open for minutes, and on Android 10 and older another app with
        // storage access could have rewritten this file in the meantime: hash it again
        if (!sha256(apk).equalsIgnoreCase(verified.sha256)) {
            file.delete();
            throw new IllegalStateException("the APK changed after it was checked — refusing to install it");
        }
        // Fast path: hand the file over where shell can read it and let pm read it directly.
        // Pushing ~1 MB of base64 through Shizuku's stdin is what made updates slow.
        String direct = ShizukuShell.run("out=$(pm install -r '" + file.getAbsolutePath()
                + "' 2>&1); printf '%s' \"$out\"");
        if (direct.contains("Success")) return "Success";

        ShizukuShell.runWithInput("base64 -d > " + TMP, Base64.encodeToString(apk, Base64.NO_WRAP));
        String size = ShizukuShell.run("stat -c %s " + TMP).trim();
        if (!size.equals(String.valueOf(apk.length))) {
            ShizukuShell.run("rm -f " + TMP);
            throw new IllegalStateException("transfer truncated: " + size + " of " + apk.length);
        }
        // one shell command: replacing our own package kills this process before we could
        // clean up, but the remote shell (uid 2000) keeps running
        String out = ShizukuShell.run("out=$(pm install -r " + TMP
                + " 2>&1); rm -f " + TMP + "; printf '%s' \"$out\"");
        if (!out.contains("Success")) throw new IllegalStateException(out.trim());
        return "Success";
    }

    private static IllegalStateException fail(File file, String reason) {
        file.delete();
        return new IllegalStateException(reason);
    }

    private static void checkUrl(String url) {
        if (url == null || !url.startsWith("https://")) {
            throw new IllegalStateException("refusing a non-HTTPS download: " + url);
        }
        String host = url.substring(8).split("[/?]")[0].toLowerCase(Locale.ROOT);
        for (String allowed : HOSTS) {
            if (host.equals(allowed) || host.endsWith("." + allowed)) return;
        }
        throw new IllegalStateException("refusing a download from " + host);
    }

    private static byte[] download(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "fflag-studio");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("download: HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 20_000_000) throw new IllegalStateException("download too large");
                }
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    // ---------- apk identity ----------

    private static int signingFlag() {
        return Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (info == null) return null;
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            // the same certificate list `pm` itself compares, not the rotation history
            SigningInfo signing = info.signingInfo;
            return signing.getApkContentsSigners();
        }
        return info.signatures;
    }

    private static String fingerprint(Signature[] signatures) {
        if (signatures == null || signatures.length == 0) return null;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
            StringBuilder out = new StringBuilder();
            for (byte b : hash) {
                if (out.length() > 0) out.append(':');
                out.append(String.format(Locale.ROOT, "%02X", b));
            }
            return out.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    // ---------- io ----------

    private static String sha256(byte[] bytes) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : hash) out.append(String.format(Locale.ROOT, "%02x", b));
        return out.toString();
    }

    private static String text(InputStream in) throws Exception {
        return new String(bytes(in), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(InputStream in) throws Exception {
        try (InputStream s = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
