package dev.allofus.fusioncore.mods;

import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import dev.allofus.fusioncore.BuildConfig;

/**
 * The list of mods the launcher offers, fetched from {@link #catalogUrl(File)} and kept on disk,
 * so the list still shows its last state offline. The APK carries no mod and no catalog.
 *
 * <pre>
 * { "schema": 2, "minLauncher": 5, "launcherUrl": "https://...",
 *   "entries": [
 *     { "id": "miraapi", "type": "support", "name": "MiraAPI", "file": "MiraAPI.dll",
 *       "versions": [ { "version": "0.6.1", "url": "https://...", "sha256": "...", "size": 1 } ] },
 *     { "id": "projetmogus", "type": "mod", "name": "Projet Mogus", "file": "ProjetMogus.dll",
 *       "summary": { "fr": "...", "en": "..." },
 *       "versions": [ { "version": "0.1.13", "minLauncher": 5,
 *           "requires": { "miraapi": "0.6.1" },
 *           "editions": [ { "id": "og", "name": "OG", "url": "https://...", "sha256": "...", "size": 1 } ] } ] } ] }
 * </pre>
 *
 * An entry of type {@code mod} is what the player picks; an entry of type {@code support} is
 * never offered and is installed because a mod version requires it, at exactly the version that
 * mod version names. A version is either one file (url, sha256, size) or one file per edition:
 * editions are builds of the same mod version that play together and differ in what they carry.
 *
 * A fetched catalog is accepted only with a valid signature ({@code <url>.sig}, base64 of an
 * ECDSA P-256 / SHA-256 signature over the exact bytes) made with the key baked into the build.
 * A build without a key accepts unsigned catalogs only when it is a debug build.
 */
public final class ModCatalog {
    private static final String TAG = "ModCatalog";
    private static final String CACHE_FILE = "catalog.json";
    private static final String CACHE_SIG_FILE = "catalog.json.sig";
    /**
     * A debug build without a catalog key reads a catalog URL from this file (under the mods
     * directory) when present: that is the build that tries a local, unsigned catalog. A build
     * with a key ignores the file, so that a phone used for such a trial reads the published
     * catalog again as soon as it gets a regular build.
     */
    private static final String URL_OVERRIDE_FILE = "catalog-url.txt";
    private static final int SCHEMA = 2;
    private static final int MAX_CATALOG_BYTES = 1024 * 1024;
    private static final int TIMEOUT_MS = 8000;

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern FILE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}\\.dll");
    /** A version also names a directory of the store, so it starts with a letter or a digit. */
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z.+_-]{0,47}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /** One downloadable file: a version of an entry, in one edition when the version has several. */
    public static final class Build {
        /** Null when the version has a single file. */
        public final String edition;
        public final String editionName;
        public final String url;
        public final String sha256;
        public final long size;

        Build(String edition, String editionName, String url, String sha256, long size) {
            this.edition = edition;
            this.editionName = editionName;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
        }

        public String editionLabel() {
            return editionName != null ? editionName : edition;
        }
    }

    /** One version of an entry, with what it requires. */
    public static final class Release {
        public final String version;
        /** Lowest launcher versionCode that can run this version. */
        public final int minLauncher;
        /** Support entry id to the exact version this version needs. */
        public final Map<String, String> requires;
        public final List<Build> builds;

        Release(String version, int minLauncher, Map<String, String> requires, List<Build> builds) {
            this.version = version;
            this.minLauncher = minLauncher;
            this.requires = Collections.unmodifiableMap(requires);
            this.builds = Collections.unmodifiableList(builds);
        }

        public boolean launcherTooOld() {
            return minLauncher > BuildConfig.VERSION_CODE;
        }

        public boolean hasEditions() {
            return builds.get(0).edition != null;
        }

        /** The build of that edition, or the first one when this version does not have it. */
        public Build build(String edition) {
            if (edition != null) {
                for (Build b : builds) {
                    if (edition.equals(b.edition)) {
                        return b;
                    }
                }
            }
            return builds.get(0);
        }
    }

    /** One mod or support library, with its versions from the newest to the oldest. */
    public static final class Entry {
        public final String id;
        /** True for an entry the player never picks (Reactor, MiraAPI...). */
        public final boolean support;
        public final String name;
        public final String file;
        public final Map<String, String> summary;
        public final List<Release> releases;

        Entry(String id, boolean support, String name, String file, Map<String, String> summary, List<Release> releases) {
            this.id = id;
            this.support = support;
            this.name = name;
            this.file = file;
            this.summary = summary;
            this.releases = Collections.unmodifiableList(releases);
        }

        public String displayName() {
            return name != null ? name : id;
        }

        /** The newest version this launcher can run, or null. */
        public Release latest() {
            for (Release r : releases) {
                if (!r.launcherTooOld()) {
                    return r;
                }
            }
            return null;
        }

        public Release release(String version) {
            if (version != null) {
                for (Release r : releases) {
                    if (r.version.equals(version)) {
                        return r;
                    }
                }
            }
            return null;
        }

        public String summaryFor(Locale locale) {
            if (summary.isEmpty()) {
                return "";
            }
            String s = summary.get(locale.getLanguage());
            if (s == null) {
                s = summary.get("en");
            }
            if (s == null) {
                s = summary.values().iterator().next();
            }
            return s;
        }
    }

    private final List<Entry> entries;
    /** Lowest launcher versionCode the catalog still lets play; 0 when it sets none. */
    public final int minLauncher;
    /** Where a newer launcher is found, or null. */
    public final String launcherUrl;

    private ModCatalog(List<Entry> entries, int minLauncher, String launcherUrl) {
        this.entries = Collections.unmodifiableList(entries);
        this.minLauncher = minLauncher;
        this.launcherUrl = launcherUrl;
    }

    static ModCatalog empty() {
        return new ModCatalog(new ArrayList<>(), 0, null);
    }

    public List<Entry> entries() {
        return entries;
    }

    /** The entries the player can pick, in catalog order. */
    public List<Entry> mods() {
        List<Entry> mods = new ArrayList<>();
        for (Entry e : entries) {
            if (!e.support) {
                mods.add(e);
            }
        }
        return mods;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public Entry find(String id) {
        for (Entry e : entries) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return null;
    }

    /** True when the catalog says this launcher is too old to be used at all. */
    public boolean launcherTooOld() {
        return minLauncher > BuildConfig.VERSION_CODE;
    }

    /** The last fetched catalog, or an empty one when none is stored or it no longer verifies. */
    public static ModCatalog load(File modsRoot) {
        File cache = new File(modsRoot, CACHE_FILE);
        if (cache.isFile()) {
            try {
                byte[] bytes = readFile(cache);
                byte[] sig = readSignature(new File(modsRoot, CACHE_SIG_FILE));
                if (accepts(bytes, sig)) {
                    return parse(bytes);
                }
                Log.w(TAG, "Stored catalog no longer verifies; ignoring it");
            } catch (IOException | JSONException e) {
                Log.w(TAG, "Stored catalog unreadable; ignoring it", e);
            }
        }
        return empty();
    }

    /** Where the catalog is fetched from, or null when this build has none. */
    public static String catalogUrl(File modsRoot) {
        String key = BuildConfig.CATALOG_PUBLIC_KEY;
        if (BuildConfig.DEBUG && (key == null || key.isEmpty())) {
            File override = new File(modsRoot, URL_OVERRIDE_FILE);
            if (override.isFile()) {
                try {
                    String url = new String(readFile(override), StandardCharsets.UTF_8).trim();
                    if (!url.isEmpty()) {
                        return url;
                    }
                } catch (IOException e) {
                    Log.w(TAG, "Catalog URL override unreadable", e);
                }
            }
        }
        String url = BuildConfig.CATALOG_URL;
        return url == null || url.isEmpty() ? null : url;
    }

    /**
     * Fetches the catalog and its signature and stores them when they verify.
     * Blocking; call off the main thread. Returns true when the stored catalog changed.
     */
    public static boolean fetch(File modsRoot) {
        String url = catalogUrl(modsRoot);
        if (url == null) {
            return false;
        }
        try {
            byte[] bytes = get(url, MAX_CATALOG_BYTES);
            byte[] sig = null;
            try {
                sig = decodeSignature(get(url + ".sig", 4096));
            } catch (IOException e) {
                Log.i(TAG, "No catalog signature at " + url + ".sig");
            }
            if (!accepts(bytes, sig)) {
                Log.w(TAG, "Fetched catalog rejected: signature missing or invalid");
                return false;
            }
            parse(bytes);
            File cache = new File(modsRoot, CACHE_FILE);
            if (cache.isFile() && java.util.Arrays.equals(readFile(cache), bytes)) {
                return false;
            }
            if (!modsRoot.isDirectory() && !modsRoot.mkdirs()) {
                return false;
            }
            File sigFile = new File(modsRoot, CACHE_SIG_FILE);
            if (sig != null) {
                writeAtomically(sigFile, Base64.encode(sig, Base64.NO_WRAP));
            } else if (sigFile.exists() && !sigFile.delete()) {
                Log.w(TAG, "Could not remove the old catalog signature");
            }
            writeAtomically(cache, bytes);
            Log.i(TAG, "Catalog updated from " + url);
            return true;
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Catalog fetch failed: " + e);
            return false;
        }
    }

    private static boolean accepts(byte[] bytes, byte[] sig) {
        String key = BuildConfig.CATALOG_PUBLIC_KEY;
        if (key == null || key.isEmpty()) {
            return BuildConfig.DEBUG;
        }
        if (sig == null) {
            return false;
        }
        try {
            PublicKey publicKey = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(Base64.decode(key, Base64.DEFAULT)));
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(publicKey);
            verifier.update(bytes);
            return verifier.verify(sig);
        } catch (Exception e) {
            Log.w(TAG, "Catalog signature check failed", e);
            return false;
        }
    }

    /** Reads a catalog. Anything unusable in it is left out; a wrong schema is refused whole. */
    static ModCatalog parse(byte[] bytes) throws JSONException {
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        int schema = root.optInt("schema", 0);
        if (schema != SCHEMA) {
            throw new JSONException("Catalog schema " + schema + ", this launcher reads " + SCHEMA);
        }
        JSONArray array = root.getJSONArray("entries");
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            Entry entry = parseEntry(array.getJSONObject(i));
            if (entry != null && find(list, entry.id) == null) {
                list.add(entry);
            }
        }
        String launcherUrl = root.optString("launcherUrl", "");
        return new ModCatalog(list, root.optInt("minLauncher", 0),
                launcherUrl.isEmpty() || !allowedUrl(launcherUrl) ? null : launcherUrl);
    }

    private static Entry find(List<Entry> list, String id) {
        for (Entry e : list) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return null;
    }

    private static Entry parseEntry(JSONObject o) throws JSONException {
        String id = o.optString("id", "");
        if (!ID.matcher(id).matches()) {
            Log.w(TAG, "Skipping catalog entry with a bad id: " + id);
            return null;
        }
        String file = o.optString("file", "");
        if (!FILE.matcher(file).matches()) {
            Log.w(TAG, "Skipping " + id + ": bad file name " + file);
            return null;
        }
        String type = o.optString("type", "mod");
        if (!type.equals("mod") && !type.equals("support")) {
            Log.w(TAG, "Skipping " + id + ": unknown type " + type);
            return null;
        }
        Map<String, String> summary = new LinkedHashMap<>();
        JSONObject s = o.optJSONObject("summary");
        if (s != null) {
            for (Iterator<String> it = s.keys(); it.hasNext(); ) {
                String lang = it.next();
                summary.put(lang, s.getString(lang));
            }
        }
        List<Release> releases = new ArrayList<>();
        JSONArray versions = o.optJSONArray("versions");
        for (int i = 0; versions != null && i < versions.length(); i++) {
            Release release = parseRelease(id, versions.getJSONObject(i));
            if (release == null) {
                continue;
            }
            boolean known = false;
            for (Release r : releases) {
                known |= r.version.equals(release.version);
            }
            if (!known) {
                releases.add(release);
            }
        }
        releases.sort((a, b) -> Versions.compare(b.version, a.version));
        String name = o.optString("name", "");
        return new Entry(id, type.equals("support"), name.isEmpty() ? null : name, file, summary, releases);
    }

    private static Release parseRelease(String id, JSONObject o) throws JSONException {
        String version = o.optString("version", "");
        if (!VERSION.matcher(version).matches()) {
            Log.w(TAG, "Skipping a version of " + id + " with a bad number: " + version);
            return null;
        }
        Map<String, String> requires = new LinkedHashMap<>();
        JSONObject r = o.optJSONObject("requires");
        if (r != null) {
            for (Iterator<String> it = r.keys(); it.hasNext(); ) {
                String dependency = it.next();
                String wanted = r.getString(dependency);
                if (!ID.matcher(dependency).matches() || !VERSION.matcher(wanted).matches()) {
                    Log.w(TAG, "Skipping " + id + " " + version + ": bad requirement " + dependency);
                    return null;
                }
                requires.put(dependency, wanted);
            }
        }
        List<Build> builds = new ArrayList<>();
        JSONArray editions = o.optJSONArray("editions");
        if (editions != null) {
            for (int i = 0; i < editions.length(); i++) {
                JSONObject e = editions.getJSONObject(i);
                String edition = e.optString("id", "");
                if (!ID.matcher(edition).matches()) {
                    Log.w(TAG, "Skipping an edition of " + id + " " + version + " with a bad id: " + edition);
                    continue;
                }
                String editionName = e.optString("name", "");
                Build build = parseBuild(e, edition, editionName.isEmpty() ? null : editionName);
                if (build != null) {
                    builds.add(build);
                }
            }
        } else {
            Build build = parseBuild(o, null, null);
            if (build != null) {
                builds.add(build);
            }
        }
        if (builds.isEmpty()) {
            Log.w(TAG, id + " " + version + " has no usable download; left out");
            return null;
        }
        return new Release(version, o.optInt("minLauncher", 0), requires, builds);
    }

    private static Build parseBuild(JSONObject o, String edition, String editionName) {
        String url = o.optString("url", "");
        String sha = o.optString("sha256", "").toLowerCase(Locale.ROOT);
        if (url.isEmpty() || !allowedUrl(url) || !SHA256.matcher(sha).matches()) {
            return null;
        }
        return new Build(edition, editionName, url, sha, Math.max(0, o.optLong("size", 0)));
    }

    /** Downloads go over https; plain http is only for a debug build talking to a local server. */
    static boolean allowedUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || (BuildConfig.DEBUG && lower.startsWith("http://"));
    }

    static byte[] get(String url, int limit) throws IOException {
        if (!allowedUrl(url)) {
            throw new IOException("Refusing non-https URL " + url);
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setUseCaches(false);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " for " + url);
            }
            try (InputStream in = conn.getInputStream()) {
                return readAll(in, limit);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readSignature(File file) throws IOException {
        return file.isFile() ? decodeSignature(readFile(file)) : null;
    }

    private static byte[] decodeSignature(byte[] text) throws IOException {
        try {
            return Base64.decode(new String(text, StandardCharsets.US_ASCII).trim(), Base64.DEFAULT);
        } catch (IllegalArgumentException e) {
            throw new IOException("Signature is not base64", e);
        }
    }

    static byte[] readFile(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readAll(in, MAX_CATALOG_BYTES);
        }
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            if (out.size() > limit) {
                throw new IOException("Larger than " + limit + " bytes");
            }
        }
        return out.toByteArray();
    }

    private static void writeAtomically(File target, byte[] bytes) throws IOException {
        File temp = new File(target.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        if (!temp.renameTo(target)) {
            temp.delete();
            throw new IOException("Could not move " + temp + " into place");
        }
    }
}
