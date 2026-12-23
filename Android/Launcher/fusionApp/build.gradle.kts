import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("com.google.protobuf")
    id("kotlin-parcelize")
}


// ---- Unity version the launcher is built for ----
// The bundled Unity support libraries that BepInEx generates its interop against are
// version-specific, so BootstrapActivity refuses a game on a different Unity version in store
// builds (debug builds proceed with a warning).
val bundledUnityVersion = "2022.3.62f3"

// Supernova: the game's own libunity has the engine code the game never calls removed, and with
// it internal calls that Reactor, MiraAPI and the mods need (AssetBundle.LoadAsset, ...). The APK
// carries the complete library FusionCore publishes for this Unity version
// (All-Of-Us-Mods/FusionCore.UnityDependencies, release tag = Unity version) as
// lib/arm64-v8a/libunity.so and libunity.sym.so. fetchUnityEngine downloads both once into the
// Gradle user home and only accepts these SHA-256 values. Update them together with the version.
val unityLibSha256 = "69e92df2e98dc260086e45e77a201df1d6f1759a146b7434667318da2cbbf5b6"
val unitySymSha256 = "f73e93f8b29ef844e38564ffd5ffe42a2ae398d6f363a5ae45af4fc9078c4b36"

val unityEngineDir = layout.buildDirectory.dir("unity-engine")
val fetchUnityEngine = tasks.register("fetchUnityEngine") {
    description = "Puts the complete Unity engine library (checked by SHA-256) where jniLibs picks it up"
    val abi = "arm64-v8a"
    val wanted = mapOf("libunity.so" to unityLibSha256, "libunity.sym.so" to unitySymSha256)
    val cache = File(gradle.gradleUserHomeDir, "caches/supernova-unity/$bundledUnityVersion/$abi")
    val out = unityEngineDir.get().dir(abi).asFile
    val base = "https://github.com/All-Of-Us-Mods/FusionCore.UnityDependencies/releases/download/$bundledUnityVersion/"
    inputs.property("unityVersion", bundledUnityVersion)
    inputs.property("sha256", wanted.values.joinToString(","))
    outputs.dir(out)
    doLast {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        }
        cache.mkdirs()
        out.mkdirs()
        for ((name, sha) in wanted) {
            val cached = File(cache, name)
            if (!cached.isFile || sha256(cached) != sha) {
                val part = File(cache, "$name.part")
                logger.lifecycle("Downloading $name for Unity $bundledUnityVersion ($abi)")
                URI(base + name + "." + abi).toURL().openStream().use { input ->
                    part.outputStream().use { input.copyTo(it) }
                }
                val got = sha256(part)
                if (got != sha) {
                    part.delete()
                    throw GradleException("$name for Unity $bundledUnityVersion: sha256 $got, expected $sha")
                }
                cached.delete()
                if (!part.renameTo(cached)) {
                    throw GradleException("Cannot move $part to $cached")
                }
            }
            cached.copyTo(File(out, name), overwrite = true)
        }
    }
}

// The game's main activity is instantiated as a subclass shipped in its own dex
// (assets/bridge/fusion-bridge.dex) and defined under the game class loader, so it can extend
// the game's classes. Only that one class goes into the dex; src/bridge/stubs holds the
// compile-time stand-ins for the game classes and for the launcher-side host.
// The license texts travel inside the APK too (assets/legal/), since the APK is distributed on its own.
val legalAssetsDir = layout.buildDirectory.dir("legal-assets")
val copyLegal = tasks.register<Sync>("copyLegal") {
    description = "Copies LICENSE, THIRD-PARTY-NOTICES.md and licenses/ into assets/legal/"
    from(rootProject.file("../../LICENSE"), rootProject.file("../../THIRD-PARTY-NOTICES.md"))
    from(rootProject.file("../../licenses")) { into("licenses") }
    into(legalAssetsDir.map { it.dir("legal") })
}
val bridgeAssetsDir = layout.buildDirectory.dir("bridge-assets")
val bridgeClassesDir = layout.buildDirectory.dir("bridge-classes")
val bridgeClassPath = "dev/allofus/fusioncore/bridge/FusionEosUnityPlayerActivity.class"
// SDK locations come from AGP: the boot classpath is the
// android.jar of compileSdk, and d8 is taken from the newest installed build-tools.
val bridgeBootClasspath = androidComponents.sdkComponents.bootClasspath
val bridgeD8 = androidComponents.sdkComponents.sdkDirectory.map { sdk ->
    val exe = if (System.getProperty("os.name").lowercase().contains("windows")) "d8.bat" else "d8"
    val candidates = sdk.asFile.resolve("build-tools").listFiles()
            ?.filter { File(it, exe).isFile }
            ?.sortedBy { it.name }
    val chosen = candidates?.lastOrNull()
            ?: throw GradleException("No build-tools with $exe under ${sdk.asFile}")
    File(chosen, exe)
}

val compileBridge = tasks.register<JavaCompile>("compileBridge") {
    description = "Compiles the game-activity bridge subclass against stubs"
    source(fileTree("src/bridge"))
    classpath = files(bridgeBootClasspath)
    destinationDirectory.set(bridgeClassesDir)
    options.release.set(17)
    options.isWarnings = false
}

val dexBridge = tasks.register<Exec>("dexBridge") {
    description = "Dexes the bridge subclass into assets/bridge/fusion-bridge.dex"
    dependsOn(compileBridge)
    val outDir = bridgeAssetsDir.map { it.dir("bridge") }
    inputs.dir(bridgeClassesDir)
    inputs.files(bridgeBootClasspath)
    inputs.file(bridgeD8)
    outputs.dir(bridgeAssetsDir)
    doFirst {
        outDir.get().asFile.mkdirs()
        val args = mutableListOf(bridgeD8.get().absolutePath, "--min-api", "27")
        bridgeBootClasspath.get().forEach { args += listOf("--lib", it.asFile.absolutePath) }
        args += listOf(
            "--classpath", bridgeClassesDir.get().asFile.absolutePath,
            "--output", outDir.get().asFile.absolutePath,
            File(bridgeClassesDir.get().asFile, bridgeClassPath).absolutePath
        )
        commandLine(args)
    }
    doLast {
        val produced = File(outDir.get().asFile, "classes.dex")
        val target = File(outDir.get().asFile, "fusion-bridge.dex")
        if (target.exists()) target.delete()
        if (!produced.renameTo(target)) throw GradleException("d8 did not produce classes.dex for the bridge")
    }
}

dependencies {
    implementation("androidx.core:core:1.19.0")
    implementation("androidx.annotation:annotation:1.10.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.browser:browser:1.9.0")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.3.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.google.protobuf:protobuf-javalite:4.36.1")

    // Unit tests of the catalog and the mod store run on the PC: android.jar only has stubs of
    // org.json, so the tests bring the real one.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

android {
    namespace = "dev.allofus.fusioncore"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    buildFeatures {
        prefab = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        minSdk = 27
        targetSdk = 36
        applicationId = "io.github.dederlys.supernova"
        versionCode = 7
        versionName = "0.3.0"
        ndk {
            abiFilters.add("arm64-v8a")
            // abiFilters.add("armeabi-v7a")
        }
        buildConfigField("String", "BUNDLED_UNITY_VERSION", "\"$bundledUnityVersion\"")
        // Where the list of downloadable mods comes from, and the public key its signature is
        // checked with (base64 X.509, EC P-256). Both empty: the launcher offers only the mods
        // bundled in the APK. Set with -PlauncherCatalogUrl=... -PlauncherCatalogKey=...
        val catalogUrl = (project.findProperty("launcherCatalogUrl") as String?) ?: ""
        val catalogKey = (project.findProperty("launcherCatalogKey") as String?) ?: ""
        buildConfigField("String", "CATALOG_URL", "\"$catalogUrl\"")
        buildConfigField("String", "CATALOG_PUBLIC_KEY", "\"$catalogKey\"")
        // GitHub repository ("owner/name") whose releases carry newer launcher APKs. Empty: the
        // launcher never looks for an update of itself. Set with -PlauncherUpdateRepo=owner/name
        val updateRepo = (project.findProperty("launcherUpdateRepo") as String?) ?: ""
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }

    externalNativeBuild {
        cmake {
            path = File("./src/main/jni/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Release signing is optional: without a keystore the release build is simply left unsigned.
    val releaseKeystore = file(System.getenv("SUPERNOVA_KEYSTORE_PATH") ?: "keystore.jks").takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("SUPERNOVA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SUPERNOVA_KEY_ALIAS")
                keyPassword = System.getenv("SUPERNOVA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // itch.io sign-in through this launcher's OAuth application (redirect supernova://itch-auth).
        debug {
            // The test build installs next to the one from Google Play: its own identifier, its
            // own data, and a name that tells the two icons apart.
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "Supernova Test"
            buildConfigField("String", "ITCH_CLIENT_ID", "\"\"")
            buildConfigField("String", "ITCH_REDIRECT_SCHEME", "\"supernova\"")
        }
        release {
            manifestPlaceholders["appLabel"] = "@string/app_name"
            buildConfigField("String", "ITCH_CLIENT_ID", "\"\"")
            buildConfigField("String", "ITCH_REDIRECT_SCHEME", "\"supernova\"")
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            // we don't need minify tbh
            isMinifyEnabled = false
            // resource ids from the game APK are resolved at runtime, so nothing may be stripped
            //noinspection NotShrinkingResources
            isShrinkResources = false
            proguardFiles("proguard-unity.txt", getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    // Google Play would otherwise deliver only the languages of the phone's settings; the app
    // can be set to another language than the system's, and its texts weigh next to nothing.
    bundle {
        language {
            enableSplit = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += listOf("*/armeabi-v7a/*.so", "*/arm64-v8a/*.so")
        }
    }

    // The mod DLLs are bundled from build-android/apk-assets/ at the repository root, which
    // tools/pack-mods.py fills (plugins/ for catalog mods, libs/ for shared libraries). The
    // directory may be absent when only the launcher is being built; the APK then ships
    // without a bundled mod.
    sourceSets {
        getByName("main") {
            // A plain File (not a Provider): preBuild depends on dexBridge, which fills it.
            assets.srcDirs("../../../build-android/apk-assets", bridgeAssetsDir.get().asFile, legalAssetsDir.get().asFile)
            // The complete Unity engine library, next to the libraries kept in src/main/jniLibs.
            jniLibs.srcDirs(unityEngineDir.get().asFile)
        }
    }

    lint {
        abortOnError = false
    }

    testOptions {
        // android.util.Log does nothing in a unit test instead of throwing.
        unitTests.isReturnDefaultValues = true
    }
}


protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:4.35.1"
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(dexBridge, copyLegal, fetchUnityEngine)
}
