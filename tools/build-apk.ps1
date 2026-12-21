<#
.SYNOPSIS
  Builds the Supernova debug APK with the mod, Reactor and MiraAPI inside.

.DESCRIPTION
  1. Builds the mod (Release) into build\mod, and the SupernovaAuth plugin into build\auth.
  2. Stages the mod and its libraries into build-android\apk-assets (tools\pack-mods.py).
  3. Runs the Gradle build of the launcher.
  4. Copies the APK to livrable\Supernova-<version>-debug.apk.

.EXAMPLE
  .\tools\build-apk.ps1 -ModProject F:\Code\ProjetMogus\ProjetMogus.csproj
#>
param(
    [Parameter(Mandatory = $true)][string]$ModProject,
    [string]$ReactorVersion = "2.5.1-ci.435",
    # Reactor rebuilt with third_party\reactor\methodrpc-harmony.patch (see its README).
    # When the file is missing, the unpatched NuGet build is bundled instead.
    [string]$PatchedReactor = "",
    [string]$MiraApiVersion = "0.6.1",
    [string]$JavaHome = "F:\Android\jdk-17.0.21.1+2",
    [string]$AndroidSdk = "F:\Android\sdk",
    [string]$GradleHome = "F:\Android\gradle-home"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$modOut = Join-Path $root "build\mod"
$launcher = Join-Path $root "Android\Launcher"

# --- 1. the mod ---
dotnet build $ModProject -c Release -o $modOut -nologo -v q
if ($LASTEXITCODE -ne 0) { throw "The mod build failed." }

[xml]$project = Get-Content $ModProject
$assemblyName = ($project.Project.PropertyGroup | ForEach-Object { $_.AssemblyName } | Where-Object { $_ } | Select-Object -First 1)
$modVersion = ($project.Project.PropertyGroup | ForEach-Object { $_.Version } | Where-Object { $_ } | Select-Object -First 1)
if (-not $assemblyName) { $assemblyName = [IO.Path]::GetFileNameWithoutExtension($ModProject) }
if (-not $modVersion) { throw "No <Version> in $ModProject." }

# --- 1b. the sign-in plugin (hands the launcher's Google sign-in to the game) ---
$authProject = Join-Path $root "plugins\SupernovaAuth\SupernovaAuth.csproj"
$authOut = Join-Path $root "build\auth"
dotnet build $authProject -c Release -o $authOut -nologo -v q
if ($LASTEXITCODE -ne 0) { throw "The SupernovaAuth build failed." }
[xml]$authXml = Get-Content $authProject
$authVersion = ($authXml.Project.PropertyGroup | ForEach-Object { $_.Version } | Where-Object { $_ } | Select-Object -First 1)

# --- 2. staging ---
$nuget = Join-Path $env:USERPROFILE ".nuget\packages"
$reactor = Join-Path $nuget "reactor\$ReactorVersion\lib\net6.0\Reactor.dll"
$reactorLabel = $ReactorVersion
if (-not $PatchedReactor) { $PatchedReactor = Join-Path $root "build\reactor\Reactor.dll" }
if (Test-Path $PatchedReactor) {
    $reactor = $PatchedReactor
    $reactorLabel = "$ReactorVersion-supernova.1"
} else {
    Write-Warning "Patched Reactor not found: bundling the NuGet build, whose [MethodRpc] does not work on Android."
}
$mira = Join-Path $nuget "allofus.miraapi\$MiraApiVersion\lib\net6.0\MiraAPI.dll"
python (Join-Path $PSScriptRoot "pack-mods.py") --clean `
    --mod "$(Join-Path $modOut "$assemblyName.dll")=$modVersion" `
    --lib "$reactor=$reactorLabel" `
    --lib "$mira=$MiraApiVersion" `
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
    & .\gradlew.bat --no-daemon :fusionApp:assembleDebug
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
$apk = Join-Path $deliverables "Supernova-$apkVersion-debug.apk"
Copy-Item (Join-Path $launcher "fusionApp\build\outputs\apk\debug\fusionApp-debug.apk") $apk -Force
Write-Host "APK: $apk"
