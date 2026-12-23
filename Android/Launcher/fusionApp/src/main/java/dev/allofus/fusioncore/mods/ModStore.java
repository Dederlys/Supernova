package dev.allofus.fusioncore.mods;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import dev.allofus.fusioncore.tools.Utilities;

/**
 * Keeps the files the player downloaded and puts into BepInEx/plugins exactly what the chosen
 * mod needs: its own DLL, in the chosen version and edition, and the support libraries that
 * version requires.
 *
 * A downloaded file sits at {@code <game data>/mods/<id>/<version>/<edition or _>/<file>} with a
 * {@code .properties} record (sha256, size) written once the download matched the catalog. The
 * store keeps every file; plugins/ receives a copy, and the marker next to BepInEx/ names the
 * build that copy is, so nothing is copied again while the choice stays the same.
 */
public final class ModStore {
    private static final String TAG = "ModStore";
    private static final String PREFS = "mod_store";
    private static final String PREF_SELECTED = "selected";
    private static final String PREF_EDITION = "edition.";
    private static final String PREF_VERSION = "version.";
    /** The mod chosen when the player never picked one: the one this launcher is made for. */
    public static final String DEFAULT_MOD = "projetmogus";

    private static final String RECORD_SUFFIX = ".properties";
    /** Marker next to BepInEx/ recording what was last put into plugins/. */
    private static final String MARKER_SUFFIX = ".installed.properties";
    private static final String KEY_SHA256 = "sha256";
    private static final String KEY_VERSION = "version";
    private static final String KEY_SIZE = "size";
    private static final String KEY_EDITION = "edition";
    private static final String NO_EDITION = "_";

    /** What the process runs, once Bootstrap has put a mod in place (see {@link Plan#key()}). */
    private static volatile String sActive;

    private ModStore() {
    }

    public static File modsRoot(String targetPackage) {
        return new File(Utilities.getExternalFusionCoreDirectory(targetPackage), "mods");
    }

    public static String selected(Context context) {
        return prefs(context).getString(PREF_SELECTED, DEFAULT_MOD);
    }

    public static void select(Context context, String id) {
        prefs(context).edit().putString(PREF_SELECTED, id).apply();
    }

    /** The edition the player chose for a mod, or null to take the first one the version has. */
    public static String edition(Context context, String id) {
        return prefs(context).getString(PREF_EDITION + id, null);
    }

    public static void setEdition(Context context, String id, String edition) {
        prefs(context).edit().putString(PREF_EDITION + id, edition).apply();
    }

    /** The version the player pinned for a mod, or null to follow the newest one. */
    public static String pinnedVersion(Context context, String id) {
        return prefs(context).getString(PREF_VERSION + id, null);
    }

    public static void pinVersion(Context context, String id, String version) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (version == null) {
            editor.remove(PREF_VERSION + id);
        } else {
            editor.putString(PREF_VERSION + id, version);
        }
        editor.apply();
    }

    /** The key of the plan the game process runs, or null before a game was started. */
    public static String active() {
        return sActive;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** One file of a plan: the chosen mod's DLL or a support library it requires. */
    public static final class Artifact {
        public final ModCatalog.Entry entry;
        public final ModCatalog.Release release;
        public final ModCatalog.Build build;

        Artifact(ModCatalog.Entry entry, ModCatalog.Release release, ModCatalog.Build build) {
            this.entry = entry;
            this.release = release;
            this.build = build;
        }

        File stored(File modsRoot) {
            File dir = new File(new File(new File(modsRoot, entry.id), release.version),
                    build.edition != null ? build.edition : NO_EDITION);
            return new File(dir, entry.file);
        }
    }

    public enum Problem {
        /** Everything the plan names exists in the catalog. */
        NONE,
        /** The catalog has no mod to offer. */
        NO_MOD,
        /** The chosen mod has no version this launcher can run. */
        NO_VERSION,
        /** The catalog says this launcher must be updated before anything runs. */
        LAUNCHER_TOO_OLD,
        /** A support library the version requires is not in the catalog. */
        MISSING_REQUIREMENT
    }

    /** What would run: the mod, its version and edition, and every file that takes. */
    public static final class Plan {
        public final Problem problem;
        public final ModCatalog.Entry mod;
        public final ModCatalog.Release release;
        public final ModCatalog.Build build;
        /** True when the player pinned this version instead of following the newest. */
        public final boolean pinned;
        /** The mod's own file first, then the support libraries. Empty unless problem is NONE. */
        public final List<Artifact> artifacts;

        Plan(Problem problem, ModCatalog.Entry mod, ModCatalog.Release release, ModCatalog.Build build,
             boolean pinned, List<Artifact> artifacts) {
            this.problem = problem;
            this.mod = mod;
            this.release = release;
            this.build = build;
            this.pinned = pinned;
            this.artifacts = Collections.unmodifiableList(artifacts);
        }

        public boolean ok() {
            return problem == Problem.NONE;
        }

        /** Names the mod, version and edition; two plans with the same key load the same mod DLL. */
        public String key() {
            if (mod == null || release == null || build == null) {
                return "";
            }
            return mod.id + "|" + release.version + "|" + (build.edition != null ? build.edition : NO_EDITION);
        }
    }

    /**
     * Works out what to run from the catalog and the player's choices. A mod that is gone from
     * the catalog falls back to the first one offered, a pinned version that is gone to the
     * newest, an edition the version does not have to its first one.
     */
    public static Plan plan(ModCatalog catalog, String modId, String edition, String pinnedVersion) {
        List<Artifact> none = new ArrayList<>();
        ModCatalog.Entry mod = catalog.find(modId);
        if (mod == null || mod.support) {
            List<ModCatalog.Entry> mods = catalog.mods();
            mod = mods.isEmpty() ? null : mods.get(0);
        }
        if (mod == null) {
            return new Plan(Problem.NO_MOD, null, null, null, false, none);
        }
        ModCatalog.Release release = mod.release(pinnedVersion);
        boolean pinned = release != null && !release.launcherTooOld();
        if (!pinned) {
            release = mod.latest();
        }
        if (release == null) {
            return new Plan(Problem.NO_VERSION, mod, null, null, false, none);
        }
        ModCatalog.Build build = release.build(edition);
        if (catalog.launcherTooOld()) {
            return new Plan(Problem.LAUNCHER_TOO_OLD, mod, release, build, pinned, none);
        }
        List<Artifact> artifacts = new ArrayList<>();
        artifacts.add(new Artifact(mod, release, build));
        for (Map.Entry<String, String> wanted : release.requires.entrySet()) {
            ModCatalog.Entry library = catalog.find(wanted.getKey());
            ModCatalog.Release libraryRelease = library == null ? null : library.release(wanted.getValue());
            if (libraryRelease == null || library.file.equals(mod.file)) {
                Log.w(TAG, mod.id + " " + release.version + " requires " + wanted.getKey() + " "
                        + wanted.getValue() + ", which the catalog does not have");
                return new Plan(Problem.MISSING_REQUIREMENT, mod, release, build, pinned, none);
            }
            artifacts.add(new Artifact(library, libraryRelease, libraryRelease.build(null)));
        }
        return new Plan(Problem.NONE, mod, release, build, pinned, artifacts);
    }

    /** {@link #plan(ModCatalog, String, String, String)} with the choices the player saved. */
    public static Plan plan(Context context, ModCatalog catalog) {
        String selected = selected(context);
        ModCatalog.Entry mod = catalog.find(selected);
        String id = mod != null && !mod.support ? selected : (catalog.mods().isEmpty() ? selected : catalog.mods().get(0).id);
        return plan(catalog, id, edition(context, id), pinnedVersion(context, id));
    }

    /** True when the store holds this file as the catalog describes it. */
    public static boolean stored(File modsRoot, Artifact artifact) {
        File file = artifact.stored(modsRoot);
        Properties record = readProperties(new File(file.getPath() + RECORD_SUFFIX));
        return file.isFile() && record != null
                && artifact.build.sha256.equals(record.getProperty(KEY_SHA256, ""))
                && Long.toString(file.length()).equals(record.getProperty(KEY_SIZE, ""));
    }

    /** The files of the plan that still have to be downloaded. */
    public static List<Artifact> missing(File modsRoot, Plan plan) {
        List<Artifact> missing = new ArrayList<>();
        for (Artifact artifact : plan.artifacts) {
            if (!stored(modsRoot, artifact)) {
                missing.add(artifact);
            }
        }
        return missing;
    }

    /** True when the store holds any version of this entry: the next download is an update. */
    public static boolean hasAny(File modsRoot, ModCatalog.Entry entry) {
        File[] versions = new File(modsRoot, entry.id).listFiles(File::isDirectory);
        return versions != null && versions.length > 0;
    }

    /** True when the plan can start without downloading anything. */
    public static boolean ready(File modsRoot, Plan plan) {
        return plan.ok() && missing(modsRoot, plan).isEmpty();
    }

    /** Records a downloaded file that already sits at its place in the store. */
    static void recordDownload(File modsRoot, Artifact artifact, long size) {
        File file = artifact.stored(modsRoot);
        writeRecord(new File(file.getPath() + RECORD_SUFFIX), artifact, size);
    }

    /**
     * Makes plugins/ hold the files of the plan and no other file the catalog knows. Files that
     * belong to no catalog entry (libraries shipped in the APK, DLLs pushed by hand under another
     * name) are left alone. Returns false when the plan cannot run. Blocking.
     */
    public static boolean activate(File modsRoot, File bepInExDir, ModCatalog catalog, Plan plan) {
        File pluginsDir = new File(bepInExDir, "plugins");
        Map<String, Artifact> wanted = new HashMap<>();
        for (Artifact artifact : plan.artifacts) {
            wanted.put(artifact.entry.file, artifact);
        }
        for (ModCatalog.Entry entry : catalog.entries()) {
            if (!wanted.containsKey(entry.file)) {
                File placed = new File(pluginsDir, entry.file);
                if (placed.exists()) {
                    Log.i(TAG, "Taking " + entry.id + " out of plugins/");
                    deleteQuietly(placed);
                }
                deleteQuietly(new File(bepInExDir, entry.file + MARKER_SUFFIX));
            }
            removeOldLayout(modsRoot, entry);
        }
        if (!plan.ok()) {
            Log.e(TAG, "Nothing to put into plugins/: " + plan.problem);
            return false;
        }
        if (!pluginsDir.isDirectory() && !pluginsDir.mkdirs()) {
            Log.e(TAG, "Failed to create " + pluginsDir);
            return false;
        }
        // All or nothing: a mod without one of its libraries would load and fail in the game.
        for (Artifact artifact : plan.artifacts) {
            if (!stored(modsRoot, artifact)) {
                Log.e(TAG, artifact.entry.id + " " + artifact.release.version + " is not downloaded");
                return false;
            }
        }
        for (Artifact artifact : plan.artifacts) {
            if (!place(modsRoot, bepInExDir, pluginsDir, artifact)) {
                return false;
            }
        }
        sActive = plan.key();
        return true;
    }

    private static boolean place(File modsRoot, File bepInExDir, File pluginsDir, Artifact artifact) {
        File target = new File(pluginsDir, artifact.entry.file);
        File marker = new File(bepInExDir, artifact.entry.file + MARKER_SUFFIX);
        Properties placed = readProperties(marker);
        if (target.isFile() && placed != null
                && artifact.build.sha256.equals(placed.getProperty(KEY_SHA256, "").trim().toLowerCase())) {
            Log.i(TAG, artifact.entry.id + " " + artifact.release.version + " already in plugins/");
            return true;
        }
        File temp = new File(pluginsDir, artifact.entry.file + ".tmp");
        long size;
        try (InputStream in = new FileInputStream(artifact.stored(modsRoot));
             FileOutputStream out = new FileOutputStream(temp)) {
            size = copy(in, out);
            // The marker written below promises a complete file, so the bytes reach storage
            // before the rename makes them visible under the final name.
            out.getFD().sync();
        } catch (IOException e) {
            Log.e(TAG, "Failed to copy " + artifact.entry.file + " into plugins/", e);
            deleteQuietly(temp);
            return false;
        }
        if (!temp.renameTo(target)) {
            Log.e(TAG, "Failed to move " + temp + " into place");
            deleteQuietly(temp);
            return false;
        }
        writeRecord(marker, artifact, size);
        Log.i(TAG, "Put " + artifact.entry.id + " " + artifact.release.version
                + (artifact.build.edition != null ? " (" + artifact.build.edition + ")" : "") + " into plugins/");
        return true;
    }

    /** Earlier launchers kept one DLL per mod at mods/<id>/<file>, seeded from the APK. */
    private static void removeOldLayout(File modsRoot, ModCatalog.Entry entry) {
        File dir = new File(modsRoot, entry.id);
        for (String name : new String[]{entry.file, "installed.properties", "bundled.properties"}) {
            deleteQuietly(new File(dir, name));
        }
    }

    private static void writeRecord(File file, Artifact artifact, long size) {
        Properties record = new Properties();
        record.setProperty(KEY_SHA256, artifact.build.sha256);
        record.setProperty(KEY_VERSION, artifact.release.version);
        record.setProperty(KEY_SIZE, Long.toString(size));
        if (artifact.build.edition != null) {
            record.setProperty(KEY_EDITION, artifact.build.edition);
        }
        try (OutputStream out = new FileOutputStream(file)) {
            record.store(out, "written by the launcher");
        } catch (IOException e) {
            Log.w(TAG, "Failed to write " + file, e);
        }
    }

    static Properties readProperties(File file) {
        if (!file.isFile()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            Properties properties = new Properties();
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return properties;
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + file, e);
            return null;
        }
    }

    static long copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            total += read;
        }
        out.flush();
        return total;
    }

    static void deleteQuietly(File file) {
        if (file.exists() && !file.delete()) {
            Log.w(TAG, "Failed to delete " + file);
        }
    }
}
