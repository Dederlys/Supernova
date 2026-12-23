package dev.allofus.fusioncore.mods;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads one file of a plan (a mod or a support library) into its place in the store. The
 * bytes are hashed while they arrive and the file only takes its final name after size and
 * sha256 both match the catalog.
 */
public final class ModDownloader {
    private static final String TAG = "ModDownloader";
    private static final int MAX_REDIRECTS = 5;
    private static final long SPACE_MARGIN = 32L * 1024 * 1024;

    public interface Progress {
        /** @param total total bytes, or -1 when unknown */
        void onProgress(long done, long total);
    }

    /** Why a download did not complete, worded for the log. */
    public static final class Failure extends Exception {
        public final Reason reason;

        Failure(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }
    }

    public enum Reason {NETWORK, CHECK, SPACE, CANCELLED}

    private ModDownloader() {
    }

    public static void download(File modsRoot, ModStore.Artifact artifact, Progress progress, AtomicBoolean cancel) throws Failure {
        final String label = artifact.entry.id + " " + artifact.release.version;
        final String url = artifact.build.url;
        final String wantedSha = artifact.build.sha256;
        final long wantedSize = artifact.build.size;
        File target = artifact.stored(modsRoot);
        File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new Failure(Reason.SPACE, "Cannot create " + dir);
        }
        if (wantedSize > 0 && dir.getUsableSpace() < wantedSize + SPACE_MARGIN) {
            throw new Failure(Reason.SPACE, "Not enough space for " + wantedSize + " bytes");
        }
        File temp = new File(dir, target.getName() + ".part");
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new Failure(Reason.CHECK, "SHA-256 unavailable");
        }
        long done = 0;
        HttpURLConnection conn = null;
        try {
            conn = open(url);
            long total = conn.getContentLengthLong();
            if (wantedSize > 0) {
                if (total > 0 && total != wantedSize) {
                    throw new Failure(Reason.CHECK, "Server sends " + total + " bytes, catalog says " + wantedSize);
                }
                total = wantedSize;
            }
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[128 * 1024];
                int read;
                long lastReport = 0;
                while ((read = in.read(buffer)) != -1) {
                    if (cancel != null && cancel.get()) {
                        throw new Failure(Reason.CANCELLED, "Cancelled");
                    }
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    done += read;
                    if (wantedSize > 0 && done > wantedSize) {
                        throw new Failure(Reason.CHECK, "More bytes than the catalog says");
                    }
                    if (progress != null && done - lastReport >= 256 * 1024) {
                        lastReport = done;
                        progress.onProgress(done, total);
                    }
                }
                out.getFD().sync();
            }
            if (progress != null) {
                progress.onProgress(done, total);
            }
            if (wantedSize > 0 && done != wantedSize) {
                throw new Failure(Reason.CHECK, "Got " + done + " bytes, catalog says " + wantedSize);
            }
            String sha = hex(digest.digest());
            if (!sha.equals(wantedSha)) {
                throw new Failure(Reason.CHECK, "sha256 " + sha + " does not match the catalog " + wantedSha);
            }
            if (target.exists() && !target.delete()) {
                throw new Failure(Reason.SPACE, "Cannot replace " + target);
            }
            if (!temp.renameTo(target)) {
                throw new Failure(Reason.SPACE, "Cannot move the download into place");
            }
            ModStore.recordDownload(modsRoot, artifact, done);
            Log.i(TAG, "Downloaded " + label + " (" + done + " bytes)");
        } catch (IOException e) {
            throw new Failure(Reason.NETWORK, e.toString());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
            ModStore.deleteQuietly(temp);
        }
    }

    /** Follows redirects itself so a hop to plain http is refused instead of followed. */
    private static HttpURLConnection open(String url) throws IOException, Failure {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!ModCatalog.allowedUrl(current)) {
                throw new Failure(Reason.CHECK, "Refusing non-https URL " + current);
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_OK) {
                return conn;
            }
            String location = conn.getHeaderField("Location");
            conn.disconnect();
            if (code / 100 == 3 && location != null) {
                current = new URL(new URL(current), location).toString();
                continue;
            }
            throw new IOException("HTTP " + code + " for " + current);
        }
        throw new IOException("Too many redirects for " + url);
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
