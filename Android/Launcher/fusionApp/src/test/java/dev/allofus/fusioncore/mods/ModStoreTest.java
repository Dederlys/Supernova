package dev.allofus.fusioncore.mods;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import dev.allofus.fusioncore.BuildConfig;

/**
 * The catalog and the mod store, on the PC: what is offered, what a choice resolves to, and
 * what ends up in BepInEx/plugins.
 */
public class ModStoreTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private File modsRoot;
    private File bepInEx;
    private File plugins;

    @Before
    public void setUp() throws IOException {
        File data = temp.newFolder("data");
        modsRoot = new File(data, "mods");
        bepInEx = new File(data, "BepInEx");
        plugins = new File(bepInEx, "plugins");
    }

    /** The content a test "downloads" for a build: its own description, so each file differs. */
    private static byte[] content(String what) {
        return ("dll of " + what).getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] data) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String build(String what) {
        byte[] data = content(what);
        return "\"url\": \"https://example.invalid/" + what + ".dll\", \"sha256\": \"" + sha256(data)
                + "\", \"size\": " + data.length;
    }

    private static final int TOO_NEW = BuildConfig.VERSION_CODE + 1;

    /** Two versions of the mod, each with two editions and its own MiraAPI; a second, plain mod. */
    private static String catalogJson(int minLauncher) {
        return "{ \"schema\": 2, \"minLauncher\": " + minLauncher + ", \"launcherUrl\": \"https://example.invalid/app\","
                + " \"entries\": ["
                + "{ \"id\": \"reactor\", \"type\": \"support\", \"name\": \"Reactor\", \"file\": \"Reactor.dll\", \"versions\": ["
                + "  { \"version\": \"2.5.1-ci.435-supernova.2\", " + build("reactor-2") + " } ] },"
                + "{ \"id\": \"miraapi\", \"type\": \"support\", \"name\": \"MiraAPI\", \"file\": \"MiraAPI.dll\", \"versions\": ["
                + "  { \"version\": \"0.6.1\", " + build("mira-061") + " },"
                + "  { \"version\": \"0.6.2\", " + build("mira-062") + " } ] },"
                + "{ \"id\": \"projetmogus\", \"type\": \"mod\", \"name\": \"Projet Mogus\", \"file\": \"ProjetMogus.dll\","
                + "  \"summary\": { \"fr\": \"resume\", \"en\": \"summary\" }, \"versions\": ["
                + "  { \"version\": \"0.1.13\", \"requires\": { \"reactor\": \"2.5.1-ci.435-supernova.2\", \"miraapi\": \"0.6.1\" },"
                + "    \"editions\": [ { \"id\": \"og\", \"name\": \"OG\", " + build("pm-0113-og") + " },"
                + "                  { \"id\": \"starlight\", \"name\": \"Starlight\", " + build("pm-0113-sl") + " } ] },"
                + "  { \"version\": \"0.1.14\", \"requires\": { \"reactor\": \"2.5.1-ci.435-supernova.2\", \"miraapi\": \"0.6.2\" },"
                + "    \"editions\": [ { \"id\": \"og\", \"name\": \"OG\", " + build("pm-0114-og") + " },"
                + "                  { \"id\": \"starlight\", \"name\": \"Starlight\", " + build("pm-0114-sl") + " } ] },"
                + "  { \"version\": \"0.2.0\", \"minLauncher\": " + TOO_NEW + ", \"requires\": { \"miraapi\": \"0.6.2\" },"
                + "    \"editions\": [ { \"id\": \"og\", " + build("pm-020-og") + " } ] },"
                + "  { \"version\": \"0.1.12\", \"requires\": { \"miraapi\": \"0.5.0\" }, " + build("pm-0112") + " },"
                + "  { \"version\": \"0.1.11\", \"url\": \"ftp://example.invalid/x.dll\", \"sha256\": \"zz\" } ] },"
                + "{ \"id\": \"other\", \"type\": \"mod\", \"file\": \"Other.dll\", \"versions\": ["
                + "  { \"version\": \"1.0\", " + build("other-10") + " } ] },"
                + "{ \"id\": \"Bad Id\", \"type\": \"mod\", \"file\": \"Bad.dll\", \"versions\": [] },"
                + "{ \"id\": \"escape\", \"type\": \"mod\", \"file\": \"../Escape.dll\", \"versions\": [] } ] }";
    }

    private static ModCatalog catalog() throws JSONException {
        return ModCatalog.parse(catalogJson(0).getBytes(StandardCharsets.UTF_8));
    }

    private void download(ModStore.Artifact artifact, String what) throws IOException {
        File file = artifact.stored(modsRoot);
        assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
        Files.write(file.toPath(), content(what));
        ModStore.recordDownload(modsRoot, artifact, file.length());
    }

    /** Downloads every file of the plan; {@code names} gives the content of each, in plan order. */
    private void downloadAll(ModStore.Plan plan, String... names) throws IOException {
        assertEquals(names.length, plan.artifacts.size());
        for (int i = 0; i < names.length; i++) {
            download(plan.artifacts.get(i), names[i]);
        }
    }

    private byte[] placed(String file) throws IOException {
        return Files.readAllBytes(new File(plugins, file).toPath());
    }

    private static List<String> versions(ModCatalog.Entry entry) {
        List<String> list = new ArrayList<>();
        for (ModCatalog.Release release : entry.releases) {
            list.add(release.version);
        }
        return list;
    }

    @Test
    public void catalogOffersOnlyMods() throws Exception {
        ModCatalog catalog = catalog();
        List<ModCatalog.Entry> mods = catalog.mods();
        assertEquals(2, mods.size());
        assertEquals("projetmogus", mods.get(0).id);
        assertEquals("other", mods.get(1).id);
        assertTrue(catalog.find("miraapi").support);
        assertNull("an entry with a bad id is left out", catalog.find("Bad Id"));
        assertNull("a file name that leaves plugins/ is refused", catalog.find("escape"));
        assertEquals("https://example.invalid/app", catalog.launcherUrl);
    }

    @Test
    public void versionsAreListedNewestFirstWithoutUnusableOnes() throws Exception {
        ModCatalog.Entry mod = catalog().find("projetmogus");
        // 0.1.11 has no https download and no sha256: it is not offered.
        assertEquals(List.of("0.2.0", "0.1.14", "0.1.13", "0.1.12"), versions(mod));
        assertEquals("the newest this launcher can run", "0.1.14", mod.latest().version);
        assertTrue(mod.release("0.1.13").hasEditions());
        assertFalse(mod.release("0.1.12").hasEditions());
    }

    /**
     * src/test/resources/catalog-from-tool.json was written by tools/catalog.py (init, entry,
     * add, set): what the tool writes is what the launcher reads.
     */
    @Test
    public void catalogWrittenByTheToolIsRead() throws Exception {
        byte[] bytes;
        try (java.io.InputStream in = getClass().getResourceAsStream("/catalog-from-tool.json")) {
            bytes = in.readAllBytes();
        }
        ModCatalog catalog = ModCatalog.parse(bytes);
        assertEquals(5, catalog.minLauncher);
        assertEquals("https://example.invalid/supernova", catalog.launcherUrl);
        assertEquals(1, catalog.mods().size());
        ModCatalog.Entry mod = catalog.find("projetmogus");
        assertEquals("Projet Mogus", mod.displayName());
        assertEquals("Mod Among Us : nouveaux rôles.", mod.summaryFor(java.util.Locale.FRENCH));
        assertEquals(List.of("0.6.2", "0.6.1"), versions(catalog.find("miraapi")));
        ModStore.Plan plan = ModStore.plan(catalog, "projetmogus", "starlight", null);
        assertTrue(plan.ok());
        assertEquals("projetmogus|0.1.13|starlight", plan.key());
        assertEquals("Starlight", plan.build.editionLabel());
        assertEquals(13, plan.build.size);
        assertEquals("https://example.invalid/starlight/ProjetMogus.dll", plan.build.url);
        assertEquals(3, plan.artifacts.size());
        assertEquals("0.6.1", plan.artifacts.get(2).release.version);
    }

    @Test
    public void anotherSchemaIsRefused() {
        try {
            ModCatalog.parse("{ \"schema\": 1, \"mods\": [] }".getBytes(StandardCharsets.UTF_8));
            fail("schema 1 must be refused");
        } catch (JSONException expected) {
            // the launcher keeps the catalog it had
        }
    }

    @Test
    public void defaultPlanIsNewestVersionFirstEditionWithItsLibraries() throws Exception {
        ModStore.Plan plan = ModStore.plan(catalog(), "projetmogus", null, null);
        assertTrue(plan.ok());
        assertFalse(plan.pinned);
        assertEquals("0.1.14", plan.release.version);
        assertEquals("og", plan.build.edition);
        assertEquals("projetmogus|0.1.14|og", plan.key());
        assertEquals(3, plan.artifacts.size());
        assertEquals("ProjetMogus.dll", plan.artifacts.get(0).entry.file);
        assertEquals("reactor", plan.artifacts.get(1).entry.id);
        assertEquals("miraapi", plan.artifacts.get(2).entry.id);
        assertEquals("the version that mod version names, not the newest", "0.6.2", plan.artifacts.get(2).release.version);
    }

    @Test
    public void editionAndPinnedVersionAreHonoured() throws Exception {
        ModStore.Plan plan = ModStore.plan(catalog(), "projetmogus", "starlight", "0.1.13");
        assertTrue(plan.ok());
        assertTrue(plan.pinned);
        assertEquals("projetmogus|0.1.13|starlight", plan.key());
        assertEquals(sha256(content("pm-0113-sl")), plan.build.sha256);
        assertEquals("0.6.1", plan.artifacts.get(2).release.version);
    }

    @Test
    public void choicesThatAreGoneFallBack() throws Exception {
        ModCatalog catalog = catalog();
        assertEquals("a pinned version that left the catalog", "0.1.14",
                ModStore.plan(catalog, "projetmogus", "og", "0.0.9").release.version);
        assertEquals("a pinned version this launcher cannot run", "0.1.14",
                ModStore.plan(catalog, "projetmogus", "og", "0.2.0").release.version);
        assertEquals("an edition the version does not have", "og",
                ModStore.plan(catalog, "projetmogus", "gone", null).build.edition);
        assertEquals("a mod that left the catalog", "projetmogus",
                ModStore.plan(catalog, "gone", null, null).mod.id);
        assertEquals("a support library is never what runs", "projetmogus",
                ModStore.plan(catalog, "miraapi", null, null).mod.id);
        assertNull("a version without editions", ModStore.plan(catalog, "other", "og", null).build.edition);
        assertEquals("other|1.0|_", ModStore.plan(catalog, "other", null, null).key());
    }

    @Test
    public void problemsAreNamed() throws Exception {
        ModCatalog catalog = catalog();
        assertEquals("0.1.12 requires a MiraAPI the catalog does not have",
                ModStore.Problem.MISSING_REQUIREMENT, ModStore.plan(catalog, "projetmogus", null, "0.1.12").problem);
        assertEquals(ModStore.Problem.NO_MOD, ModStore.plan(ModCatalog.empty(), "projetmogus", null, null).problem);

        ModCatalog tooOld = ModCatalog.parse(catalogJson(TOO_NEW).getBytes(StandardCharsets.UTF_8));
        assertTrue(tooOld.launcherTooOld());
        ModStore.Plan plan = ModStore.plan(tooOld, "projetmogus", null, null);
        assertEquals(ModStore.Problem.LAUNCHER_TOO_OLD, plan.problem);
        assertTrue(plan.artifacts.isEmpty());
        assertFalse(ModStore.activate(modsRoot, bepInEx, tooOld, plan));
    }

    @Test
    public void nothingStartsBeforeEveryFileIsDownloaded() throws Exception {
        ModCatalog catalog = catalog();
        ModStore.Plan plan = ModStore.plan(catalog, "projetmogus", "og", null);
        assertEquals(3, ModStore.missing(modsRoot, plan).size());
        assertFalse(ModStore.ready(modsRoot, plan));
        assertFalse(ModStore.hasAny(modsRoot, plan.mod));

        download(plan.artifacts.get(0), "pm-0114-og");
        download(plan.artifacts.get(1), "reactor-2");
        assertEquals(1, ModStore.missing(modsRoot, plan).size());
        assertFalse("MiraAPI is still missing", ModStore.activate(modsRoot, bepInEx, catalog, plan));
        assertFalse(new File(plugins, "ProjetMogus.dll").exists());

        download(plan.artifacts.get(2), "mira-062");
        assertTrue(ModStore.ready(modsRoot, plan));
        assertTrue(ModStore.hasAny(modsRoot, plan.mod));
    }

    @Test
    public void aFileThatIsNotTheCatalogsIsNotStored() throws Exception {
        ModStore.Plan plan = ModStore.plan(catalog(), "other", null, null);
        ModStore.Artifact artifact = plan.artifacts.get(0);
        download(artifact, "other-10");
        assertTrue(ModStore.stored(modsRoot, artifact));
        // Cut short after the record was written.
        Files.write(artifact.stored(modsRoot).toPath(), new byte[]{1, 2, 3});
        assertFalse(ModStore.stored(modsRoot, artifact));
        // The record of another build (the catalog republished that version).
        download(artifact, "something else");
        ModCatalog.Build other = new ModCatalog.Build(null, null, artifact.build.url, sha256(content("x")), 0);
        assertFalse(ModStore.stored(modsRoot, new ModStore.Artifact(artifact.entry, artifact.release, other)));
    }

    @Test
    public void pluginsHoldsExactlyThePlan() throws Exception {
        ModCatalog catalog = catalog();
        assertTrue(plugins.mkdirs());
        // The launcher's own plugin and a DLL pushed by hand: the catalog knows neither.
        Files.write(new File(plugins, "SupernovaAuth.dll").toPath(), content("auth"));
        Files.write(new File(plugins, "Handmade.dll").toPath(), content("handmade"));
        // Left by an earlier launcher: a mod this plan does not want.
        Files.write(new File(plugins, "Other.dll").toPath(), content("old other"));

        ModStore.Plan og = ModStore.plan(catalog, "projetmogus", "og", "0.1.13");
        downloadAll(og, "pm-0113-og", "reactor-2", "mira-061");
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, og));
        assertEquals("projetmogus|0.1.13|og", ModStore.active());
        assertArrayEquals(content("pm-0113-og"), placed("ProjetMogus.dll"));
        assertArrayEquals(content("reactor-2"), placed("Reactor.dll"));
        assertArrayEquals(content("mira-061"), placed("MiraAPI.dll"));
        assertFalse("a mod that is not the chosen one leaves plugins/", new File(plugins, "Other.dll").exists());
        assertArrayEquals(content("auth"), placed("SupernovaAuth.dll"));
        assertArrayEquals(content("handmade"), placed("Handmade.dll"));
        assertTrue("the store keeps its copy", ModStore.ready(modsRoot, og));

        // Same choice again: nothing is rewritten.
        long stamp = new File(plugins, "ProjetMogus.dll").lastModified();
        assertTrue(new File(plugins, "ProjetMogus.dll").setLastModified(stamp - 60_000));
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, og));
        assertEquals(stamp - 60_000, new File(plugins, "ProjetMogus.dll").lastModified());

        // The other edition of the same version: only the mod's DLL changes.
        ModStore.Plan starlight = ModStore.plan(catalog, "projetmogus", "starlight", "0.1.13");
        assertEquals(1, ModStore.missing(modsRoot, starlight).size());
        download(starlight.artifacts.get(0), "pm-0113-sl");
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, starlight));
        assertArrayEquals(content("pm-0113-sl"), placed("ProjetMogus.dll"));
        assertArrayEquals(content("mira-061"), placed("MiraAPI.dll"));
        assertEquals("projetmogus|0.1.13|starlight", ModStore.active());

        // The next version requires another MiraAPI: it replaces the old one.
        ModStore.Plan next = ModStore.plan(catalog, "projetmogus", "starlight", null);
        assertEquals("0.1.14", next.release.version);
        assertEquals(2, ModStore.missing(modsRoot, next).size());
        download(next.artifacts.get(0), "pm-0114-sl");
        download(next.artifacts.get(2), "mira-062");
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, next));
        assertArrayEquals(content("pm-0114-sl"), placed("ProjetMogus.dll"));
        assertArrayEquals(content("mira-062"), placed("MiraAPI.dll"));
        assertArrayEquals(content("reactor-2"), placed("Reactor.dll"));

        // Back to the older version, to join a host who has not updated: nothing to download.
        assertTrue(ModStore.ready(modsRoot, og));
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, og));
        assertArrayEquals(content("pm-0113-og"), placed("ProjetMogus.dll"));
        assertArrayEquals(content("mira-061"), placed("MiraAPI.dll"));

        // Another mod, which requires nothing: the first mod and its libraries leave plugins/.
        ModStore.Plan other = ModStore.plan(catalog, "other", null, null);
        downloadAll(other, "other-10");
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, other));
        assertArrayEquals(content("other-10"), placed("Other.dll"));
        assertFalse(new File(plugins, "ProjetMogus.dll").exists());
        assertFalse(new File(plugins, "MiraAPI.dll").exists());
        assertFalse(new File(plugins, "Reactor.dll").exists());
        assertArrayEquals(content("auth"), placed("SupernovaAuth.dll"));
    }

    @Test
    public void aDllPlacedByAnEarlierLauncherIsReplaced() throws Exception {
        ModCatalog catalog = catalog();
        assertTrue(plugins.mkdirs());
        // 0.1.3 carried the mod in the APK and wrote this marker next to BepInEx/.
        Files.write(new File(plugins, "ProjetMogus.dll").toPath(), content("bundled 0.1.13"));
        Files.write(new File(bepInEx, "ProjetMogus.dll.installed.properties").toPath(),
                ("sha256=" + sha256(content("bundled 0.1.13")) + "\nversion=0.1.13\n").getBytes(StandardCharsets.UTF_8));
        File oldStore = new File(modsRoot, "projetmogus");
        assertTrue(oldStore.mkdirs());
        Files.write(new File(oldStore, "installed.properties").toPath(), new byte[]{'x'});

        ModStore.Plan plan = ModStore.plan(catalog, "projetmogus", "og", "0.1.13");
        assertFalse("what the old launcher placed does not count as downloaded", ModStore.ready(modsRoot, plan));
        downloadAll(plan, "pm-0113-og", "reactor-2", "mira-061");
        assertTrue(ModStore.activate(modsRoot, bepInEx, catalog, plan));
        assertArrayEquals(content("pm-0113-og"), placed("ProjetMogus.dll"));
        assertFalse(new File(oldStore, "installed.properties").exists());
        assertSame(plan.mod, catalog.find("projetmogus"));
    }
}
