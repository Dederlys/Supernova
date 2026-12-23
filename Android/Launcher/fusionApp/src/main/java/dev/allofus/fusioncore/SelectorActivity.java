package dev.allofus.fusioncore;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipFile;

import dev.allofus.fusioncore.tools.CrashDetector;
import dev.allofus.fusioncore.tools.GoogleAuth;
import dev.allofus.fusioncore.tools.ItchAuth;
import dev.allofus.fusioncore.tools.LogBundle;
import dev.allofus.fusioncore.mods.ModCatalog;
import dev.allofus.fusioncore.mods.ModDownloader;
import dev.allofus.fusioncore.mods.ModStore;
import dev.allofus.fusioncore.tools.Utilities;
import dev.allofus.fusioncore.ui.FuseView;
import dev.allofus.fusioncore.ui.Motion;

/** Home screen: the mod list, one launch card for the chosen mod, status rows, and the secondary actions. */
public class SelectorActivity extends AppCompatActivity {
    private static final String TAG = "FusionCore";
    private static final String[] UNITY_ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"};
    public static final String TARGET_PACKAGE = "com.innersloth.spacemafia";
    /** The web role maker; a role made there is pasted into the game with /role import. */
    /** Set on the intent that brings the player back after the itch.io sign-in page. */
    static final String EXTRA_AFTER_SIGN_IN = "after_sign_in";
    /** Set when the process restarted to switch mods: launch the chosen mod straight away. */
    static final String EXTRA_LAUNCH_NOW = "launch_now";
    /** Set by a room link: the room belongs to the mod that reads the link, which starts as before. */
    static final String EXTRA_JOIN_ROOM = "join_room";
    private boolean joinPending;
    private static final int AUTO_LAUNCH_SECONDS = 3;

    private String pendingLaunchPackage;
    private boolean targetInstalled;
    private Handler handler;
    private int countdownLeft;
    private final Runnable countdownTick = this::onCountdownTick;

    private View launchCard;
    private TextView launchHint;
    private FuseView launchProgress;
    private ValueAnimator burnAnimator;

    private File modsRoot;
    private ModCatalog catalog;
    private android.widget.LinearLayout modList;
    private final Map<String, View> modRows = new java.util.HashMap<>();
    /** True while the catalog is being fetched, so an empty list reads as "wait", not "nothing". */
    private boolean catalogFetching;
    /** The mod being downloaded (one at a time) and the flag that cancels it. */
    private String downloadingId;
    private AtomicBoolean downloadCancel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_selector);
        Utilities.initStorage(this);

        View root = findViewById(R.id.selector_root);
        int basePadding = Math.round(getResources().getDisplayMetrics().density * 16f);
        Utilities.applyWindowInsets(root, basePadding);

        launchCard = findViewById(R.id.home_launch_card);
        launchHint = findViewById(R.id.home_launch_hint);
        launchProgress = findViewById(R.id.home_launch_progress);
        modList = findViewById(R.id.home_mod_list);
        setupTabs();
        modsRoot = ModStore.modsRoot(TARGET_PACKAGE);
        takeJoin(getIntent());

        handler = new Handler(getMainLooper());
        findViewById(R.id.selector_itch_button).setOnClickListener(v -> {
            stopCountdown();
            if (ItchAuth.isSignedIn(this, TARGET_PACKAGE)) {
                ItchAuth.signOut(this, TARGET_PACKAGE);
                refreshItchStatus();
            } else {
                ItchAuth.startSignIn(this);
            }
        });
        findViewById(R.id.selector_google_button).setOnClickListener(v -> {
            stopCountdown();
            if (GoogleAuth.isFresh(this, TARGET_PACKAGE)) {
                GoogleAuth.signOut(this, TARGET_PACKAGE);
                refreshItchStatus();
            } else {
                android.widget.Toast.makeText(this, R.string.google_sign_in_hint, android.widget.Toast.LENGTH_LONG).show();
                GoogleAuth.startSignIn(this, GoogleAuthReturnActivity.class, getString(R.string.google_return_button), R.drawable.ic_back);
            }
        });
        launchCard.setOnClickListener(v -> {
            if (canLaunch()) {
                maybeLaunchBootstrap(TARGET_PACKAGE);
                return;
            }
            // Not downloaded yet: the same card fetches what the chosen mod needs.
            ModStore.Plan plan = currentPlan();
            if (targetInstalled && plan != null && plan.ok()) {
                startDownload(plan);
            }
        });
        findViewById(R.id.selector_action_settings).setOnClickListener(v -> {
            stopCountdown();
            Intent intent = new Intent(this, GameSettingsActivity.class);
            intent.putExtra(GameSettingsActivity.EXTRA_PACKAGE_NAME, TARGET_PACKAGE);
            startActivity(intent);
        });
        findViewById(R.id.home_share_logs).setOnClickListener(v -> {
            stopCountdown();
            LogBundle.shareAsync(this, TARGET_PACKAGE);
        });
        handler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            // Consume a rejection the game left behind and encrypt any plaintext token from an
            // earlier build before the row reports the sign-in state. The one-time migration
            // touches the Keystore and syncs a file, so it stays off the main thread.
            new Thread(() -> {
                ItchAuth.reconcile(this, TARGET_PACKAGE);
                ModCatalog loaded = ModCatalog.load(modsRoot);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    catalog = loaded;
                    targetInstalled = populateHome();
                    fetchCatalogAsync();
                    checkForUpdateAsync();
                    if (getIntent().getBooleanExtra(EXTRA_LAUNCH_NOW, false)) {
                        getIntent().removeExtra(EXTRA_LAUNCH_NOW);
                        if (canLaunch()) {
                            maybeLaunchBootstrap(TARGET_PACKAGE);
                            return;
                        }
                    }
                    boolean signedIn = refreshItchStatus();
                    CrashDetector.init(this);
                    // Launch by itself only once an itch.io account is attached; otherwise wait for
                    // the player to sign in or to tap the card.
                    // The voice chat needs the microphone; ask once, before the game takes the screen.
                    // The countdown starts after the answer (the dialog pauses this activity).
                    if (askMicrophoneOnce()) {
                        return;
                    }
                    if (canAutoLaunch() && signedIn) {
                        startCountdown();
                    }
                });
            }, "itch-reconcile").start();
        }, 100);
    }

    private static final int REQUEST_MICROPHONE = 7;
    private static final boolean MICROPHONE_NEEDED = false;
    private static final String PREFS = "supernova_launcher";
    private static final String PREF_MIC_ASKED = "mic_asked";

    /** Requests RECORD_AUDIO the first time only; true while the system dialog is up. */
    private boolean askMicrophoneOnce() {
        // Supernova: the manifest no longer declares RECORD_AUDIO (no bundled mod has voice chat).
        if (!MICROPHONE_NEEDED) {
            return false;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_MIC_ASKED, false)) {
            return false;
        }
        prefs.edit().putBoolean(PREF_MIC_ASKED, true).apply();
        requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQUEST_MICROPHONE);
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_MICROPHONE || isFinishing() || isDestroyed()) {
            return;
        }
        boolean signedIn = refreshItchStatus();
        if (canAutoLaunch() && signedIn) {
            startCountdown();
        }
    }

    /**
     * Updates the Google and itch.io rows and the launch hint; returns whether an account the
     * game can sign in with is stored (a Google sign-in with time left, or an itch.io token).
     */
    private boolean refreshItchStatus() {
        long googleLeft = GoogleAuth.storedSecondsLeft(this, TARGET_PACKAGE);
        boolean googleFresh = googleLeft >= GoogleAuth.MIN_SECONDS_LEFT;
        TextView googleStatus = findViewById(R.id.selector_google_status);
        Button googleButton = findViewById(R.id.selector_google_button);
        if (googleFresh) {
            googleStatus.setText(getString(R.string.selector_google_expires, (int) (googleLeft / 60)));
        } else {
            googleStatus.setText(googleLeft == GoogleAuth.NONE ? R.string.selector_itch_not_signed_in : R.string.selector_google_expired);
        }
        googleButton.setText(googleFresh ? R.string.selector_itch_sign_out : R.string.selector_itch_sign_in);
        boolean signedIn = googleFresh || ItchAuth.isSignedIn(this, TARGET_PACKAGE);
        findViewById(R.id.selector_itch_row).setVisibility(ItchAuth.isAvailable() ? View.VISIBLE : View.GONE);
        TextView status = findViewById(R.id.selector_itch_status);
        Button button = findViewById(R.id.selector_itch_button);
        boolean itchSignedIn = ItchAuth.isSignedIn(this, TARGET_PACKAGE);
        status.setText(itchSignedIn ? R.string.selector_itch_signed_in : R.string.selector_itch_not_signed_in);
        button.setText(itchSignedIn ? R.string.selector_itch_sign_out : R.string.selector_itch_sign_in);
        if (!targetInstalled) {
            launchHint.setText(R.string.selector_target_not_installed);
        } else if (!selectedAvailable()) {
            launchHint.setText(launchBlockedHint());
        } else if (!signedIn) {
            launchHint.setText(R.string.home_launch_sign_in_google);
        } else if (countdownLeft <= 0) {
            launchHint.setText(R.string.home_launch_tap);
        }
        return signedIn;
    }

    private void startCountdown() {
        stopCountdown();
        countdownLeft = AUTO_LAUNCH_SECONDS;
        launchProgress.setBurn(0f);
        launchProgress.setLit(true);
        if (Motion.enabled(this)) {
            burnAnimator = ValueAnimator.ofFloat(0f, 1f);
            burnAnimator.setDuration(AUTO_LAUNCH_SECONDS * 1000L);
            burnAnimator.setInterpolator(new LinearInterpolator());
            burnAnimator.addUpdateListener(a -> launchProgress.setBurn((float) a.getAnimatedValue()));
            burnAnimator.start();
        }
        onCountdownTick();
    }

    private void onCountdownTick() {
        if (countdownLeft <= 0) {
            cancelBurn();
            launchProgress.setLit(false);
            if (canLaunch()) {
                maybeLaunchBootstrap(TARGET_PACKAGE);
            }
            return;
        }
        if (burnAnimator == null) {
            // Animation is off in system settings: step the ember once per second instead.
            launchProgress.setBurn(1f - countdownLeft / (float) AUTO_LAUNCH_SECONDS);
        }
        launchHint.setText(getString(R.string.home_launch_countdown, countdownLeft));
        countdownLeft--;
        handler.postDelayed(countdownTick, 1000L);
    }

    /**
     * TOH-Shell: shows the "new version" notice only when GitHub has a newer release with a launcher APK.
     * Stops the auto-launch countdown so the notice is seen.
     */
    private void checkForUpdateAsync() {
        final String current = BuildConfig.VERSION_NAME;
        new Thread(() -> {
            ShellUpdateCheck.Update update = ShellUpdateCheck.fetch(current);
            if (update == null) {
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                stopCountdown();
                TextView text = findViewById(R.id.home_update_text);
                text.setText(getString(R.string.update_available_text, update.version, current));
                findViewById(R.id.home_update_button).setOnClickListener(v -> {
                    stopCountdown();
                    android.widget.Toast.makeText(this, R.string.update_download_hint, android.widget.Toast.LENGTH_LONG).show();
                    // The browser downloads the APK; Android then asks the player to install it over this app.
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(update.apkUrl)));
                    } catch (Exception e) {
                        openWebPage(update.apkUrl);
                    }
                });
                findViewById(R.id.home_update_card).setVisibility(View.VISIBLE);
            });
        }, "shell-update-check").start();
    }

    /** Opens a web page in a custom tab, falling back to the default browser. */
    private void openWebPage(String url) {
        android.net.Uri uri = android.net.Uri.parse(url);
        try {
            new androidx.browser.customtabs.CustomTabsIntent.Builder().build().launchUrl(this, uri);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception inner) {
                Log.e(TAG, "No browser available", inner);
            }
        }
    }

    private void stopCountdown() {
        if (handler != null) {
            handler.removeCallbacks(countdownTick);
        }
        cancelBurn();
        if (countdownLeft > 0) {
            countdownLeft = 0;
            launchProgress.setLit(false);
            if (canLaunch()) {
                launchHint.setText(R.string.home_launch_tap);
            }
        }
    }

    private void cancelBurn() {
        if (burnAnimator != null) {
            burnAnimator.cancel();
            burnAnimator = null;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (takeJoin(intent) && catalog != null) {
            stopCountdown();
            renderMods();
            if (refreshItchStatus() && canAutoLaunch()) {
                startCountdown();
            }
            return;
        }
        if (!intent.getBooleanExtra(EXTRA_AFTER_SIGN_IN, false)) {
            return;
        }
        // Coming back from the itch.io page: the activity already exists, so refresh the row and
        // start the game the same way a fresh launch would once an account is attached.
        boolean signedIn = refreshItchStatus();
        if (signedIn && canAutoLaunch()) {
            startCountdown();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopCountdown();
    }

    @Override
    protected void onDestroy() {
        if (downloadCancel != null) {
            downloadCancel.set(true);
        }
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
        cancelBurn();
        super.onDestroy();
    }

    /** Fills the launch card and the status rows; returns whether the game is installed. */
    private boolean populateHome() {
        List<AppEntry> installedTargets = resolveInstalledTargets();
        AppEntry game = installedTargets.isEmpty() ? null : installedTargets.get(0);

        ImageView icon = findViewById(R.id.home_launch_icon);
        TextView gameVersion = findViewById(R.id.home_game_version);
        TextView modVersion = findViewById(R.id.home_mod_version);
        TextView missing = findViewById(R.id.selector_empty);

        if (game != null) {
            icon.setImageDrawable(game.icon != null ? game.icon : getPackageManager().getDefaultActivityIcon());
            gameVersion.setText(Utilities.formatVersionText(game.versionName, game.versionCode));
            missing.setVisibility(View.GONE);
            launchCard.setEnabled(true);
            launchCard.setAlpha(1f);
        } else {
            icon.setImageDrawable(getPackageManager().getDefaultActivityIcon());
            gameVersion.setText(R.string.home_row_game_none);
            missing.setVisibility(View.VISIBLE);
            launchCard.setEnabled(false);
            launchCard.setAlpha(0.6f);
        }

        targetInstalled = game != null;
        renderMods();
        return targetInstalled;
    }

    /** What the home screen would start, with the catalog and the player's choices as they are. */
    private ModStore.Plan currentPlan() {
        return catalog == null ? null : ModStore.plan(this, catalog);
    }

    /** True when the chosen mod, its version, edition and support libraries are all downloaded. */
    private boolean selectedAvailable() {
        ModStore.Plan plan = currentPlan();
        return plan != null && downloadingId == null && ModStore.ready(modsRoot, plan);
    }

    private boolean canLaunch() {
        return targetInstalled && selectedAvailable();
    }

    /** Why the launch card does not start the game, worded for the player. */
    private String launchBlockedHint() {
        ModStore.Plan plan = currentPlan();
        if (plan == null || plan.problem == ModStore.Problem.NO_MOD) {
            return getString(catalogFetching ? R.string.home_launch_fetching_catalog : R.string.home_launch_no_catalog);
        }
        if (plan.problem == ModStore.Problem.LAUNCHER_TOO_OLD) {
            return getString(R.string.home_launch_update_launcher);
        }
        if (!plan.ok()) {
            return getString(R.string.home_launch_mod_unavailable);
        }
        if (downloadingId != null) {
            return getString(R.string.home_launch_downloading);
        }
        return getString(R.string.home_launch_need_mod, plan.mod.displayName(), versionLabel(plan));
    }

    /**
     * The countdown starts the game by itself only while there is a single mod to play: with a
     * second one offered the player may have opened the launcher to switch, so it waits.
     */
    private boolean canAutoLaunch() {
        if (!canLaunch()) {
            return false;
        }
        return joinPending || catalog.mods().size() <= 1;
    }

    /** A room link selects the mod that reads it (room links are that mod's own scheme). */
    private boolean takeJoin(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_JOIN_ROOM, false)) {
            return false;
        }
        intent.removeExtra(EXTRA_JOIN_ROOM);
        joinPending = true;
        ModStore.select(this, ModStore.DEFAULT_MOD);
        return true;
    }

    /** Fetches the catalog in the background and redraws the list when it changed. */
    private void fetchCatalogAsync() {
        if (ModCatalog.catalogUrl(modsRoot) == null) {
            return;
        }
        catalogFetching = true;
        refreshItchStatus();
        new Thread(() -> {
            ModCatalog loaded = ModCatalog.fetch(modsRoot) ? ModCatalog.load(modsRoot) : null;
            runOnUiThread(() -> {
                catalogFetching = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (loaded != null) {
                    catalog = loaded;
                    if (!canLaunch()) {
                        // A newer version to download, or a launcher that is now too old.
                        stopCountdown();
                    }
                    renderMods();
                }
                refreshItchStatus();
            });
        }, "catalog-fetch").start();
    }

    // TOH-Shell: tabs under the title art (home / guide / settings / logs)
    private static final int[] TAB_IDS = {R.id.tab_home, R.id.tab_guide, R.id.tab_settings, R.id.tab_logs};
    private static final int[] PAGE_IDS = {R.id.page_home, R.id.page_guide, R.id.page_settings, R.id.page_logs};

    private void setupTabs() {
        for (int i = 0; i < TAB_IDS.length; i++) {
            final int index = i;
            findViewById(TAB_IDS[i]).setOnClickListener(v -> showTab(index));
        }
        showTab(0);
    }

    private void showTab(int index) {
        if (index != 0) {
            // Leaving the home tab must not let the auto-launch countdown start the game
            stopCountdown();
        }
        int cream = ContextCompat.getColor(this, R.color.lc_cream);
        int ink = ContextCompat.getColor(this, R.color.lc_ink);
        int light = ContextCompat.getColor(this, R.color.lc_afterglow);
        for (int i = 0; i < TAB_IDS.length; i++) {
            boolean chosen = i == index;
            findViewById(PAGE_IDS[i]).setVisibility(chosen ? View.VISIBLE : View.GONE);
            com.google.android.material.button.MaterialButton tab = findViewById(TAB_IDS[i]);
            tab.setBackgroundTintList(android.content.res.ColorStateList.valueOf(chosen ? cream : 0x33FFFFFF));
            tab.setTextColor(chosen ? ink : light);
            tab.setStrokeWidth(chosen ? Math.round(getResources().getDisplayMetrics().density * 2f) : 0);
        }
    }

    /** Draws one card per mod and updates the launch card for the chosen one. */
    private void renderMods() {
        modList.removeAllViews();
        modRows.clear();
        ModStore.Plan plan = currentPlan();
        List<ModCatalog.Entry> mods = catalog == null ? Collections.<ModCatalog.Entry>emptyList() : catalog.mods();
        android.view.LayoutInflater inflater = getLayoutInflater();
        java.util.Locale locale = getResources().getConfiguration().getLocales().get(0);
        for (ModCatalog.Entry entry : mods) {
            View row = inflater.inflate(R.layout.item_mod, modList, false);
            ((TextView) row.findViewById(R.id.mod_name)).setText(entry.displayName());
            TextView summary = row.findViewById(R.id.mod_summary);
            String text = entry.summaryFor(locale);
            summary.setText(text);
            summary.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
            boolean isChosen = plan != null && plan.mod == entry;
            ((android.widget.RadioButton) row.findViewById(R.id.mod_selected)).setChecked(isChosen);
            ((com.google.android.material.card.MaterialCardView) row).setStrokeColor(
                    ContextCompat.getColor(this, isChosen ? R.color.lc_ember : R.color.lc_ash_line));
            row.setOnClickListener(v -> {
                if (isChosen || downloadingId != null) {
                    return;
                }
                stopCountdown();
                joinPending = false;
                ModStore.select(this, entry.id);
                renderMods();
                refreshItchStatus();
            });
            ModStore.Plan own = isChosen ? plan : ModStore.plan(catalog, entry.id,
                    ModStore.edition(this, entry.id), ModStore.pinnedVersion(this, entry.id));
            bindModState(row, entry, own, isChosen);
            modRows.put(entry.id, row);
            modList.addView(row);
        }
        int shown = mods.isEmpty() ? View.GONE : View.VISIBLE;
        modList.setVisibility(shown);
        findViewById(R.id.home_mods_header).setVisibility(shown);

        TextView title = findViewById(R.id.home_launch_title);
        TextView modVersion = findViewById(R.id.home_mod_version);
        if (plan != null && plan.mod != null) {
            title.setText(getString(R.string.home_launch_title_mod, plan.mod.displayName()));
            modVersion.setText(plan.release != null ? versionLabel(plan) : getString(R.string.home_row_mod_none));
        } else {
            title.setText(R.string.home_launch_title);
            modVersion.setText(R.string.home_row_mod_none);
        }
        if (catalog != null && catalog.launcherTooOld()) {
            showLauncherRequired();
        }
        // The card also starts the download of a mod that is not here yet.
        boolean enabled = targetInstalled && plan != null && plan.ok() && downloadingId == null;
        launchCard.setEnabled(enabled);
        launchCard.setAlpha(enabled ? 1f : 0.6f);
    }

    /** The catalog says this launcher is too old to be used: only the way to a newer one is left. */
    private void showLauncherRequired() {
        stopCountdown();
        ((TextView) findViewById(R.id.home_update_text)).setText(R.string.launcher_required_text);
        View button = findViewById(R.id.home_update_button);
        String url = catalog.launcherUrl;
        button.setVisibility(url != null ? View.VISIBLE : View.GONE);
        button.setOnClickListener(v -> openLauncherPage(url));
        findViewById(R.id.home_update_card).setVisibility(View.VISIBLE);
    }

    /**
     * Opens the page a newer launcher comes from. A Google Play page goes to the Play Store app,
     * which updates the launcher in place; anything else, or a phone without the Play Store,
     * gets a browser tab.
     */
    private void openLauncherPage(String url) {
        if (url.startsWith("https://play.google.com/store/")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage("com.android.vending"));
                return;
            } catch (Exception e) {
                Log.i(TAG, "Play Store not available for " + url);
            }
        }
        openWebPage(url);
    }

    /** "v0.1.13" or "v0.1.13 · OG" for the version and edition of a plan. */
    private String versionLabel(ModStore.Plan plan) {
        return plan.build != null && plan.build.edition != null
                ? getString(R.string.mod_version_edition, plan.release.version, plan.build.editionLabel())
                : getString(R.string.mod_status_installed, plan.release.version);
    }

    private static long bytesOf(List<ModStore.Artifact> artifacts) {
        long total = 0;
        for (ModStore.Artifact artifact : artifacts) {
            if (artifact.build.size <= 0) {
                return 0;
            }
            total += artifact.build.size;
        }
        return total;
    }

    private String statusText(ModCatalog.Entry entry, ModStore.Plan plan) {
        switch (plan.problem) {
            case NO_VERSION:
                return getString(entry.releases.isEmpty() ? R.string.mod_status_unavailable : R.string.mod_status_launcher_too_old);
            case LAUNCHER_TOO_OLD:
                return getString(R.string.mod_status_launcher_too_old);
            case NONE:
                break;
            default:
                return getString(R.string.mod_status_unavailable);
        }
        List<ModStore.Artifact> missing = ModStore.missing(modsRoot, plan);
        if (missing.isEmpty()) {
            return getString(R.string.mod_status_ready, versionLabel(plan));
        }
        long bytes = bytesOf(missing);
        return getString(R.string.mod_status_to_download, versionLabel(plan),
                bytes > 0 ? android.text.format.Formatter.formatShortFileSize(this, bytes) : "?");
    }

    private void bindModState(View row, ModCatalog.Entry entry, ModStore.Plan plan, boolean isChosen) {
        TextView status = row.findViewById(R.id.mod_status);
        TextView requires = row.findViewById(R.id.mod_requires);
        View options = row.findViewById(R.id.mod_options);
        Button action = row.findViewById(R.id.mod_action);
        android.widget.ProgressBar bar = row.findViewById(R.id.mod_progress);
        if (entry.id.equals(downloadingId)) {
            status.setText(getString(R.string.mod_status_downloading, 0));
            requires.setVisibility(View.GONE);
            options.setVisibility(View.GONE);
            bar.setVisibility(View.VISIBLE);
            bar.setIndeterminate(true);
            action.setVisibility(View.VISIBLE);
            action.setText(R.string.mod_action_cancel);
            action.setEnabled(true);
            action.setOnClickListener(v -> {
                if (downloadCancel != null) {
                    downloadCancel.set(true);
                }
            });
            return;
        }
        status.setText(statusText(entry, plan));
        bar.setVisibility(View.GONE);

        // Support libraries are named, never offered: they come with the version that needs them.
        if (plan.release != null && !plan.release.requires.isEmpty()) {
            StringBuilder list = new StringBuilder();
            for (Map.Entry<String, String> wanted : plan.release.requires.entrySet()) {
                ModCatalog.Entry library = catalog.find(wanted.getKey());
                if (list.length() > 0) {
                    list.append(", ");
                }
                list.append(library != null ? library.displayName() : wanted.getKey()).append(' ').append(wanted.getValue());
            }
            requires.setText(getString(R.string.mod_requires, list));
            requires.setVisibility(View.VISIBLE);
        } else {
            requires.setVisibility(View.GONE);
        }

        if (isChosen && plan.release != null) {
            options.setVisibility(View.VISIBLE);
            Button edition = row.findViewById(R.id.mod_edition);
            edition.setVisibility(plan.release.hasEditions() ? View.VISIBLE : View.GONE);
            edition.setText(getString(R.string.mod_edition_button, plan.build.editionLabel()));
            edition.setEnabled(downloadingId == null);
            edition.setOnClickListener(v -> chooseEdition(entry, plan));
            Button version = row.findViewById(R.id.mod_version);
            version.setText(getString(plan.pinned ? R.string.mod_version_button : R.string.mod_version_button_latest, plan.release.version));
            version.setEnabled(downloadingId == null);
            version.setOnClickListener(v -> chooseVersion(entry, plan));
        } else {
            options.setVisibility(View.GONE);
        }

        if (plan.ok() && !ModStore.missing(modsRoot, plan).isEmpty()) {
            action.setVisibility(View.VISIBLE);
            action.setText(ModStore.hasAny(modsRoot, entry) ? R.string.mod_action_update : R.string.mod_action_download);
            action.setEnabled(downloadingId == null);
            action.setOnClickListener(v -> {
                ModStore.select(this, entry.id);
                startDownload(plan);
            });
        } else {
            action.setVisibility(View.GONE);
        }
    }

    /** Editions are builds of one version that play together; the player picks which one to carry. */
    private void chooseEdition(ModCatalog.Entry entry, ModStore.Plan plan) {
        stopCountdown();
        List<ModCatalog.Build> builds = plan.release.builds;
        CharSequence[] labels = new CharSequence[builds.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = builds.get(i).editionLabel();
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.mod_edition_title)
                .setSingleChoiceItems(labels, builds.indexOf(plan.build), (dialog, which) -> {
                    dialog.dismiss();
                    ModStore.setEdition(this, entry.id, builds.get(which).edition);
                    renderMods();
                    refreshItchStatus();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The newest version is followed unless the player pins one, to join a host who has not updated. */
    private void chooseVersion(ModCatalog.Entry entry, ModStore.Plan plan) {
        stopCountdown();
        List<ModCatalog.Release> offered = new ArrayList<>();
        for (ModCatalog.Release release : entry.releases) {
            if (!release.launcherTooOld()) {
                offered.add(release);
            }
        }
        CharSequence[] labels = new CharSequence[offered.size() + 1];
        labels[0] = getString(R.string.mod_version_latest, offered.get(0).version);
        int checked = 0;
        for (int i = 0; i < offered.size(); i++) {
            labels[i + 1] = offered.get(i).version;
            if (plan.pinned && offered.get(i) == plan.release) {
                checked = i + 1;
            }
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.mod_version_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    ModStore.pinVersion(this, entry.id, which == 0 ? null : offered.get(which - 1).version);
                    renderMods();
                    refreshItchStatus();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Downloads, one after the other, every file of the plan that is not in the store yet. */
    private void startDownload(ModStore.Plan plan) {
        if (downloadingId != null || !plan.ok()) {
            return;
        }
        List<ModStore.Artifact> missing = ModStore.missing(modsRoot, plan);
        if (missing.isEmpty()) {
            return;
        }
        stopCountdown();
        final String id = plan.mod.id;
        final long total = bytesOf(missing);
        downloadingId = id;
        AtomicBoolean cancel = new AtomicBoolean(false);
        downloadCancel = cancel;
        renderMods();
        refreshItchStatus();
        new Thread(() -> {
            ModDownloader.Failure failure = null;
            long before = 0;
            try {
                for (ModStore.Artifact artifact : missing) {
                    final long base = before;
                    ModDownloader.download(modsRoot, artifact,
                            (done, ignored) -> runOnUiThread(() -> showProgress(id, base + done, total)), cancel);
                    before += artifact.build.size;
                }
            } catch (ModDownloader.Failure f) {
                Log.w(TAG, "Download for " + id + " failed: " + f.getMessage());
                failure = f;
            }
            ModDownloader.Failure result = failure;
            runOnUiThread(() -> {
                if (downloadCancel == cancel) {
                    downloadingId = null;
                    downloadCancel = null;
                }
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (result != null && result.reason != ModDownloader.Reason.CANCELLED) {
                    int message = switch (result.reason) {
                        case CHECK -> R.string.mod_download_failed_check;
                        case SPACE -> R.string.mod_download_failed_space;
                        default -> R.string.mod_download_failed_network;
                    };
                    android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
                }
                renderMods();
                refreshItchStatus();
            });
        }, "mod-download").start();
    }

    private void showProgress(String id, long done, long total) {
        View row = modRows.get(id);
        if (row == null || !id.equals(downloadingId)) {
            return;
        }
        android.widget.ProgressBar bar = row.findViewById(R.id.mod_progress);
        TextView status = row.findViewById(R.id.mod_status);
        if (total > 0) {
            int permille = (int) Math.min(1000, done * 1000 / total);
            bar.setIndeterminate(false);
            bar.setProgress(permille);
            status.setText(getString(R.string.mod_status_downloading, permille / 10));
        }
    }

    /**
     * The game of another mod already runs in this process and cannot be unloaded: end the
     * game task and the process, and come back with the chosen mod launching right away.
     */
    private void restartForSwitch() {
        ModStore.Plan plan = currentPlan();
        String name = plan != null && plan.mod != null ? plan.mod.displayName() : "";
        android.widget.Toast.makeText(this, getString(R.string.mod_switch_restart, name), android.widget.Toast.LENGTH_SHORT).show();
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am != null) {
            String stub = StubActivity.class.getName();
            for (ActivityManager.AppTask task : am.getAppTasks()) {
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (info != null && info.baseActivity != null && stub.equals(info.baseActivity.getClassName())) {
                    task.finishAndRemoveTask();
                }
            }
        }
        Intent intent = new Intent(this, SelectorActivity.class);
        intent.putExtra(EXTRA_LAUNCH_NOW, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        handler.postDelayed(() -> {
            Log.i(TAG, "Ending the process to switch mods");
            android.os.Process.killProcess(android.os.Process.myPid());
        }, 400);
    }


    private List<AppEntry> resolveInstalledTargets() {
        PackageManager pm = getPackageManager();
        List<AppEntry> result = new ArrayList<>();
        Set<String> seenPackages = new HashSet<>();

        Intent launchIntent = new Intent(Intent.ACTION_MAIN);
        launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> activities = pm.queryIntentActivities(launchIntent, PackageManager.MATCH_ALL);

        for (ResolveInfo resolveInfo : activities) {
            String packageName = resolveInfo.activityInfo.packageName;
            if (packageName == null || !seenPackages.add(packageName)) {
                continue;
            }
            if (packageName.equals(getPackageName())) {
                continue;
            }
            if (!TARGET_PACKAGE.equals(packageName)) {
                continue;
            }

            ApplicationInfo info;
            try {
                info = pm.getApplicationInfo(packageName, 0);
            }
            catch (PackageManager.NameNotFoundException e) {
                continue;
            }

            if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                continue;
            }

            if (!hasIl2Cpp(info)) {
                continue;
            }

            String label = packageName;
            Drawable icon = pm.getDefaultActivityIcon();
            String versionName = "Unknown";
            long versionCode = 0L;
            try {
                label = pm.getApplicationLabel(info).toString();
                icon = pm.getApplicationIcon(info);

                PackageInfo packageInfo;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageInfo = pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0));
                } else {
                    packageInfo = pm.getPackageInfo(packageName, 0);
                }
                if (packageInfo.versionName != null && !packageInfo.versionName.isEmpty()) {
                    versionName = packageInfo.versionName;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    versionCode = packageInfo.getLongVersionCode();
                } else {
                    //noinspection deprecation
                    versionCode = packageInfo.versionCode;
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to resolve metadata for package: " + packageName, e);
            }

            Log.i(TAG, "Found installed target: " + packageName + " (" + label + ")");
            result.add(new AppEntry(packageName, label, icon, versionName, versionCode));
        }

        return result;
    }

    private static boolean hasIl2Cpp(ApplicationInfo info) {
        List<String> apkPaths = new ArrayList<>();
        if (info.sourceDir != null) {
            apkPaths.add(info.sourceDir);
        }
        if (info.splitSourceDirs != null) {
            Collections.addAll(apkPaths, info.splitSourceDirs);
        }
        for (String apk : apkPaths) {
            if (apkContainsIl2Cpp(apk)) {
                return true;
            }
        }

        String nativeDir = info.nativeLibraryDir;
        if (nativeDir != null && !nativeDir.isEmpty()) {
            File dir = new File(nativeDir);
            if (new File(dir, "libil2cpp.so").exists()) {
                return true;
            }
            File[] abiDirs = dir.listFiles();
            if (abiDirs != null) {
                for (File abiDir : abiDirs) {
                    if (abiDir.isDirectory() && new File(abiDir, "libil2cpp.so").exists()) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static boolean apkContainsIl2Cpp(String apkPath) {
        try {
            try (ZipFile zip = new ZipFile(apkPath)) {
                for (String abi : UNITY_ABIS) {
                    if (zip.getEntry("lib/" + abi + "/libil2cpp.so") != null) {
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            // Unreadable APK; fall through to the nativeLibraryDir check.
        }
        return false;
    }

    private void launchBootstrap(String packageName) {
        dev.allofus.fusioncore.tools.BootTimeline.reset();
        dev.allofus.fusioncore.tools.BootTimeline.mark("selector");
        Intent intent = new Intent(this, BootstrapActivity.class);
        intent.putExtra(BootstrapActivity.EXTRA_TARGET_PACKAGE, packageName);
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        //noinspection deprecation
        overridePendingTransition(0, 0);
        finish();
        //noinspection deprecation
        overridePendingTransition(0, 0);
    }

    private final ActivityResultLauncher<String[]> requestPermissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), isGrantedMap -> {
                for (Map.Entry<String, Boolean> entry : isGrantedMap.entrySet()) {
                    String permission = entry.getKey();
                    boolean isGranted = entry.getValue();

                    if (isGranted) {
                        Log.i(TAG, "Got permission: " +permission);
                    } else {
                        Log.e(TAG, "Permission denied: " +permission);
                    }
                }

                String packageName = pendingLaunchPackage;
                pendingLaunchPackage = null;
                if (packageName != null) {
                    launchBootstrap(packageName);
                }
            });

    private boolean moveGameTaskToFront() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return false;
        String stub = StubActivity.class.getName();
        for (ActivityManager.AppTask task : am.getAppTasks()) {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            if (info == null) continue;
            boolean isGameTask = (info.topActivity != null && stub.equals(info.topActivity.getClassName()))
                    || (info.baseActivity != null && stub.equals(info.baseActivity.getClassName()))
                    || (info.baseIntent != null && info.baseIntent.getComponent() != null
                        && stub.equals(info.baseIntent.getComponent().getClassName()));
            if (isGameTask) {
                Log.i(TAG, "Moving game task to front");
                task.moveToFront();
                return true;
            }
        }
        return false;
    }

    private void maybeLaunchBootstrap(String packageName) {
        stopCountdown();

        // The game process keeps the mod it loaded: another mod, version or edition needs a new one.
        String active = ModStore.active();
        ModStore.Plan plan = currentPlan();
        if ((BootstrapActivity.isGameLoaded() || BootstrapActivity.isGameActivityStarted())
                && active != null && plan != null && !active.equals(plan.key())) {
            restartForSwitch();
            return;
        }

        if (BootstrapActivity.isGameActivityStarted()) {
            // The game already runs in this process. Bootstrapping it a second time would
            // create a second UnityPlayer, which Unity aborts on; bring the running game
            // back to the front instead.
            // Starting StubActivity here would create a plain stub (the game intent is only
            // swapped for the game activity in newActivity), so move the game task instead.
            Log.i(TAG, "Game already loaded in this process; returning to it");
            if (!moveGameTaskToFront()) {
                // The game task is gone but this process still holds the old UnityPlayer, so
                // it cannot bootstrap again; end the process so the next tap starts clean.
                Log.w(TAG, "Game task not found; ending the process so the next launch bootstraps again");
                finish();
                android.os.Process.killProcess(android.os.Process.myPid());
                return;
            }
            finish();
            return;
        }
        if (BootstrapActivity.isGameLoaded()) {
            // Bootstrap is still preparing the game in this process. Starting the stub now
            // would create a plain StubActivity that the later game intent could only reach
            // through onNewIntent, so the game would never start; leave the bootstrap alone.
            Log.i(TAG, "Bootstrap already in progress in this process; not starting again");
            finish();
            return;
        }

        try {
            var packageInfo = getPackageManager().getPackageInfo(packageName, PackageManager.GET_PERMISSIONS);
            var perms = packageInfo.requestedPermissions;
            if (perms != null) {
                // Only permissions this launcher declares itself can be granted; the game may
                // list more, and asking for those would just be refused every launch.
                var ownInfo = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_PERMISSIONS);
                Set<String> declared = new HashSet<>();
                if (ownInfo.requestedPermissions != null) {
                    declared.addAll(Arrays.asList(ownInfo.requestedPermissions));
                }
                ArrayList<String> newPerms = new ArrayList<>();
                for (var p : perms) {
                    if (declared.contains(p) && ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                        newPerms.add(p);
                    }
                }

                if (!newPerms.isEmpty()) {
                    pendingLaunchPackage = packageName;
                    requestPermissionsLauncher.launch(newPerms.toArray(new String[0]));
                    return;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failure getting package info for " + packageName, e);
        }

        launchBootstrap(packageName);
    }

    private record AppEntry(String packageName, String label, Drawable icon, String versionName,
                            long versionCode) {

        @NonNull
        @Override
        public String toString() {
            if (label.equals(packageName)) {
                return packageName;
            }
            return label + " (" + packageName + ")";
        }
    }
}
