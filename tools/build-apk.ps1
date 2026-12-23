<#
.SYNOPSIS
  Builds the Supernova test APK, or with -Play the bundle that is uploaded to Google Play.

.DESCRIPTION
  The APK carries the launcher, the complete Unity engine library and the launcher's own
  plugin (SupernovaAuth). It carries no mod: mods and the libraries they require come from
  the catalog (tools\catalog.py).

  1. Builds the SupernovaAuth plugin into build\auth.
  2. Stages it into build-android\apk-assets (tools\pack-mods.py).
  3. Runs the Gradle build of the launcher (which fetches the Unity engine library once).
  4. Copies the APK to livrable\Supernova-<version>-debug.apk.

  The test APK is a debug build named "Supernova Test", with its own application identifier
  (io.github.dederlys.supernova.debug): it installs next to the build from Google Play.

  -Play builds the release bundle instead (livrable\Supernova-<version>-play.aab), signed with
  the upload key found in -KeyDir: cle-envoi.jks (alias supernova-envoi) and its password in
  cle-envoi-motdepasse.txt. That folder is never inside a repository.

.EXAMPLE
  .\tools\build-apk.ps1
.EXAMPLE
  .\tools\build-apk.ps1 -Play
.EXAMPLE
  .\tools\build-apk.ps1 -CatalogKey ""     # no key: accepts an unsigned catalog and reads mods/catalog-url.txt (local trials)
#>
param(
    # Where the launcher fetches the catalog of mods.
    [string]$CatalogUrl = "https://raw.githubusercontent.com/Dederlys/SupernovaCatalog/main/catalog.json",
    # Base64 public key the catalog signature is checked with (tools\catalog.py pubkey).
    # Default: the content of catalog-key.pub at the repository root, when that file exists.
    # Without a key, a debug build accepts an unsigned catalog and a release build accepts none.
    [string]$CatalogKey = "",
    # Build the signed release bundle for Google Play instead of the test APK.
    [switch]$Play,
    # Folder of the upload key. Default: SupernovaCles next to the repository.
    [string]$KeyDir = "",
    [string]$JavaHome = "F:\Android\jdk-17.0.21.1+2",
    [string]$AndroidSdk = "F:\Android\sdk",
    [string]$GradleHome = "F:\Android\gradle-home"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$launcher = Join-Path $root "Android\Launcher"

if (-not $PSBoundParameters.ContainsKey('CatalogKey')) {
    $keyFile = Join-Path $root "catalog-key.pub"
    $CatalogKey = if (Test-Path $keyFile) { (Get-Content $keyFile -Raw).Trim() } else { "" }
}
if ($Play) {
    if (-not $CatalogKey) { throw "A release build without a catalog key accepts no catalog: give -CatalogKey or catalog-key.pub." }
    if (-not $KeyDir) { $KeyDir = Join-Path (Split-Path -Parent $root) "SupernovaCles" }
    $keystore = Join-Path $KeyDir "cle-envoi.jks"
    $keystorePassword = Join-Path $KeyDir "cle-envoi-motdepasse.txt"
    if (-not (Test-Path $keystore) -or -not (Test-Path $keystorePassword)) { throw "Upload key not found in $KeyDir." }
    $password = (Get-Content $keystorePassword -Raw).Trim()
    $env:SUPERNOVA_KEYSTORE_PATH = $keystore
    $env:SUPERNOVA_KEYSTORE_PASSWORD = $password
    $env:SUPERNOVA_KEY_ALIAS = "supernova-envoi"
    $env:SUPERNOVA_KEY_PASSWORD = $password
} elseif (-not $CatalogKey) {
    Write-Warning "No catalog key: this build accepts an unsigned catalog (debug only)."
}

# --- 1. the sign-in plugin (hands the launcher's Google sign-in to the game) ---
$authProject = Join-Path $root "plugins\SupernovaAuth\SupernovaAuth.csproj"
$authOut = Join-Path $root "build\auth"
dotnet build $authProject -c Release -o $authOut -nologo -v q
if ($LASTEXITCODE -ne 0) { throw "The SupernovaAuth build failed." }
[xml]$authXml = Get-Content $authProject
$authVersion = ($authXml.Project.PropertyGroup | ForEach-Object { $_.Version } | Where-Object { $_ } | Select-Object -First 1)

# --- 2. staging ---
python (Join-Path $PSScriptRoot "pack-mods.py") --clean `
    --lib "$(Join-Path $authOut 'SupernovaAuth.dll')=$authVersion"
if ($LASTEXITCODE -ne 0) { throw "Staging the DLLs failed." }

# --- 3. the launcher ---
$env:JAVA_HOME = $JavaHome
$env:ANDROID_HOME = $AndroidSdk
$env:GRADLE_USER_HOME = $GradleHome
$env:Path = "$(Join-Path $JavaHome 'bin');$env:Path"
$localProperties = Join-Path $launcher "local.properties"
if (-not (Test-Path $localProperties)) {
    "sdk.dir=$($AndroidSdk -replace '\\', '/')" | Out-File -Encoding ascii $localProperties
}
Push-Location $launcher
try {
    $task = if ($Play) { ":fusionApp:bundleRelease" } else { ":fusionApp:assembleDebug" }
    & .\gradlew.bat --no-daemon $task "-PlauncherCatalogUrl=$CatalogUrl" "-PlauncherCatalogKey=$CatalogKey"
    if ($LASTEXITCODE -ne 0) { throw "The Gradle build failed." }
} finally {
    Pop-Location
}

# --- 4. the deliverable ---
$gradle = Get-Content (Join-Path $launcher "fusionApp\build.gradle.kts") -Raw
if ($gradle -notmatch 'versionName\s*=\s*"([^"]+)"') { throw "versionName not found in build.gradle.kts." }
$apkVersion = $Matches[1]
$deliverables = Join-Path $root "livrable"
New-Item -ItemType Directory -Force $deliverables | Out-Null
if ($Play) {
    $bundle = Join-Path $deliverables "Supernova-$apkVersion-play.aab"
    Copy-Item (Join-Path $launcher "fusionApp\build\outputs\bundle\release\fusionApp-release.aab") $bundle -Force
    Write-Host "Bundle: $bundle"
} else {
    $apk = Join-Path $deliverables "Supernova-$apkVersion-debug.apk"
    Copy-Item (Join-Path $launcher "fusionApp\build\outputs\apk\debug\fusionApp-debug.apk") $apk -Force
    Write-Host "APK: $apk"
}
