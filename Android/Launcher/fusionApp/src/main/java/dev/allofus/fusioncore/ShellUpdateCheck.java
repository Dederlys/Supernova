package dev.allofus.fusioncore;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * TOH-Shell: checks GitHub for a newer release that carries a launcher APK.
 * Only the User-Agent is sent. Any failure means "no update" and never blocks the launcher.
 * Call {@link #fetch} off the main thread.
 */
final class ShellUpdateCheck {
    private static final String TAG = "ShellUpdateCheck";
    // Supernova: the repository comes from the build (BuildConfig.UPDATE_REPO, "owner/name").
    private static final String LATEST_URL = "https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/latest";
    // Only APKs from that repository's own releases are offered.
    private static final String DOWNLOAD_PREFIX = "https://github.com/" + BuildConfig.UPDATE_REPO + "/releases/download/";
    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    static final class Update {
        final String version;
        final String apkUrl;

        Update(String version, String apkUrl) {
            this.version = version;
            this.apkUrl = apkUrl;
        }
    }

    private ShellUpdateCheck() {
    }

    /** Returns the newer release, or null when there is none or the check failed. */
    static Update fetch(String currentVersion) {
        if (BuildConfig.UPDATE_REPO.isEmpty() || currentVersion == null || currentVersion.trim().isEmpty()) {
            return null;
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LATEST_URL).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "Supernova-Android-Launcher");
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            if (connection.getResponseCode() != 200) {
                Log.w(TAG, "update check: HTTP " + connection.getResponseCode());
                return null;
            }
            JSONObject release = new JSONObject(read(connection.getInputStream()));
            String version = parseVersion(release.optString("tag_name", ""));
            if (version == null || compare(version, currentVersion) <= 0) {
                return null;
            }
            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) {
                return null;
            }
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String name = asset.optString("name", "");
                String url = asset.optString("browser_download_url", "");
                if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk") && url.startsWith(DOWNLOAD_PREFIX)) {
                    return new Update(version, url);
                }
            }
            return null;
        } catch (Exception e) {
            Log.w(TAG, "update check failed: " + e.getClass().getSimpleName());
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String read(InputStream in) throws java.io.IOException {
        try (InputStream input = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_BYTES) {
                    throw new java.io.IOException("response too large");
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** "v2.5.0" or "2.5.0.1" -> "2.5.0" / "2.5.0.1"; anything else -> null. */
    static String parseVersion(String tag) {
        String t = tag == null ? "" : tag.trim();
        if (t.startsWith("v") || t.startsWith("V")) {
            t = t.substring(1);
        }
        return t.matches("\\d+\\.\\d+\\.\\d+(\\.\\d+)?") ? t : null;
    }

    /** Compares dotted numbers; missing parts count as 0 ("2.4.0" == "2.4.0.0"). */
    static int compare(String a, String b) {
        String[] x = a.trim().split("\\.");
        String[] y = b.trim().split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            long p = i < x.length ? parse(x[i]) : 0;
            long q = i < y.length ? parse(y[i]) : 0;
            if (p != q) {
                return Long.compare(p, q);
            }
        }
        return 0;
    }

    private static long parse(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
