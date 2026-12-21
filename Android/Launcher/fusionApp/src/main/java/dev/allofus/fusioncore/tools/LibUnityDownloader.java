package dev.allofus.fusioncore.tools;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Properties;

/**
 * Fetches the complete Unity engine library for the game's Unity version.
 * <p>
 * The libunity shipped inside the game has the engine code the game itself never calls removed,
 * and with it the internal calls mods rely on (AssetBundle.LoadAsset, ImageConversion.LoadImage,
 * ...). FusionCore publishes the complete library per Unity version; this class downloads it once
 * and keeps it in the launcher's private code cache.
 * <p>
 * Supernova: unlike upstream, a file is only accepted when its SHA-256 matches the value this
 * launcher was built with, so a changed or truncated download is never loaded into the game.
 */
public final class LibUnityDownloader {
    private static final String TAG = "FusionCore";
    private static final String BASE_URL =
            "https://github.com/All-Of-Us-Mods/FusionCore.UnityDependencies/releases/download/";
    private static final String META_FILE = "libunity.cache.properties";

    public static final String LIB_NAME = "libunity.so";
    public static final String SYM_NAME = "libunity.sym.so";

    public interface ProgressListener {
        /** {@code totalBytes} is 0 or less when the server did not announce a size. */
        void onProgress(long downloadedBytes, long totalBytes);
    }

    private LibUnityDownloader() {
    }

    /**
     * Makes sure {@code outputDir} holds the complete libunity and its symbol file.
     * Must not run on the main thread.
     *
     * @return true when both files are in place and verified
     */
    public static boolean ensure(File outputDir, String version, String abi,
                                 String libSha256, String symSha256, ProgressListener listener) {
        if (outputDir == null || isBlank(version) || isBlank(abi)) {
            Log.e(TAG, "libunity: missing arguments");
            return false;
        }
        if (isBlank(libSha256) || isBlank(symSha256)) {
            Log.e(TAG, "libunity: this launcher carries no checksum for Unity " + version + " (" + abi + ")");
            return false;
        }
        if (!outputDir.isDirectory() && !outputDir.mkdirs()) {
            Log.e(TAG, "libunity: cannot create " + outputDir);
            return false;
        }

        File lib = new File(outputDir, LIB_NAME);
        File sym = new File(outputDir, SYM_NAME);
        File meta = new File(outputDir, META_FILE);
        String key = version.trim() + "|" + abi + "|" + normalize(libSha256) + "|" + normalize(symSha256);

        if (isCached(lib, sym, meta, key)) {
            Log.i(TAG, "libunity: using the cached copy for Unity " + version + " (" + abi + ")");
            return true;
        }
        discard(outputDir);

        String base = BASE_URL + version.trim() + "/";
        Log.i(TAG, "libunity: downloading from " + base);
        long[] done = new long[1];
        if (!download(base + LIB_NAME + "." + abi, lib, libSha256, done, listener)
                || !download(base + SYM_NAME + "." + abi, sym, symSha256, done, listener)) {
            discard(outputDir);
            return false;
        }

        Properties props = new Properties();
        props.setProperty("key", key);
        props.setProperty("libSize", Long.toString(lib.length()));
        props.setProperty("symSize", Long.toString(sym.length()));
        try (FileOutputStream out = new FileOutputStream(meta, false)) {
            props.store(out, "complete libunity, verified on download");
        } catch (IOException e) {
            // Without the record the files are downloaded again next time; they are still valid now.
            Log.w(TAG, "libunity: could not record the cache entry", e);
        }
        Log.i(TAG, "libunity: downloaded and verified for Unity " + version + " (" + abi + ")");
        return true;
    }

    /** Whether a downloaded complete libunity is in {@code outputDir} (what the next launch loads). */
    public static boolean isInstalled(File outputDir) {
        return outputDir != null
                && new File(outputDir, LIB_NAME).isFile()
                && new File(outputDir, SYM_NAME).isFile()
                && new File(outputDir, META_FILE).isFile();
    }

    /** Removes the downloaded library, so the game's own libunity is the only one left to load. */
    public static void discard(File outputDir) {
        if (outputDir == null) {
            return;
        }
        for (String name : new String[]{LIB_NAME, SYM_NAME, META_FILE,
                LIB_NAME + ".download", SYM_NAME + ".download"}) {
            File file = new File(outputDir, name);
            if (file.exists() && !file.delete()) {
                Log.w(TAG, "libunity: could not remove " + file);
            }
        }
    }

    private static boolean isCached(File lib, File sym, File meta, String key) {
        if (!lib.isFile() || !sym.isFile() || !meta.isFile()) {
            return false;
        }
        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(meta)) {
            props.load(in);
        } catch (IOException e) {
            return false;
        }
        return key.equals(props.getProperty("key"))
                && Long.toString(lib.length()).equals(props.getProperty("libSize"))
                && Long.toString(sym.length()).equals(props.getProperty("symSize"));
    }

    private static boolean download(String url, File target, String expectedSha256,
                                    long[] done, ProgressListener listener) {
        File temp = new File(target.getParentFile(), target.getName() + ".download");
        HttpURLConnection connection = null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(true);
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                Log.e(TAG, "libunity: HTTP " + status + " for " + url);
                return false;
            }
            long announced = connection.getContentLengthLong();
            long total = announced > 0 ? done[0] + announced : 0;
            long lastReport = 0;
            byte[] buffer = new byte[64 * 1024];
            try (InputStream in = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream out = new FileOutputStream(temp, false)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    done[0] += count;
                    long now = System.currentTimeMillis();
                    if (listener != null && now - lastReport >= 150) {
                        listener.onProgress(done[0], total);
                        lastReport = now;
                    }
                }
                out.getFD().sync();
            }
            String actual = toHex(digest.digest());
            if (!actual.equals(normalize(expectedSha256))) {
                Log.e(TAG, "libunity: checksum mismatch for " + url + ": got " + actual
                        + ", expected " + normalize(expectedSha256));
                return false;
            }
            if (target.exists() && !target.delete()) {
                Log.e(TAG, "libunity: cannot replace " + target);
                return false;
            }
            if (!temp.renameTo(target)) {
                Log.e(TAG, "libunity: cannot move the download to " + target);
                return false;
            }
            return true;
        } catch (IOException | NoSuchAlgorithmException e) {
            Log.e(TAG, "libunity: download failed for " + url, e);
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            if (temp.exists() && !temp.delete()) {
                Log.w(TAG, "libunity: could not remove " + temp);
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String normalize(String sha256) {
        return sha256.trim().toLowerCase(Locale.ROOT);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
