# Upstream: FusionCore

This directory is a `git subtree` of [FusionCore](https://github.com/All-Of-Us-Mods/FusionCore)
(All-Of-Us-Mods, GPL-3.0), rebranded as the TOH-Shell launcher for Android.
This copy was taken from the launcher of [More Roles Plus](https://github.com/haru03741-glitch/More-Roles-Plus)
(haru03741-glitch, GPL-3.0, `Android/Launcher/` at commit `eeee1a8`), which had rebranded FusionCore and
carries the changes listed below; the More Roles Plus branding was replaced with TOH-Shell on 2026-12-20.
The launcher changes made in [End K not](https://github.com/waffle-ful/Aeterna-End-K-not)
(`Android/Launcher/` at commit `be5ee5f75`) were taken over on 2026-10-12, without its map / role editor.
The support for hosts that run the launcher under arm64 translation (End K not commit `4dffa2d7f`) was
taken over on 2026-10-13.

- Upstream repository: https://github.com/All-Of-Us-Mods/FusionCore
- Imported commit: `e3aa9b4` (`e3aa9b4ffc3545d545810161f4401bf6cffc29ab`, upstream `main`)
- Imported on: 2026-10-12

## Pulling upstream changes

```powershell
git subtree pull --prefix=Android/Launcher https://github.com/All-Of-Us-Mods/FusionCore.git main --squash
```

## Rules for local changes

- The Java package name `dev.allofus.fusioncore`, its directory layout, and the AGP `namespace`
  are **never renamed**. Only `applicationId` differs from upstream. Keeping the package intact
  is what makes `git subtree pull` merge cleanly.
- Keep local edits small and additive (branding strings, storage root, single-target selection,
  build metadata). Anything that upstream could take back should be sent there as a pull request.
- `.github/workflows/build.yml` from upstream is intentionally removed here; it does not apply
  to a subtree inside this repository.
- `fusionApp/src/main/jniLibs/arm64-v8a/libdobby.so` is rebuilt from Dobby `f4643b8d` with the
  page-boundary fix in `third_party/dobby/` (see its README); upstream ships an unpatched binary.

## Complete libunity (Supernova)

Upstream downloads a complete `libunity.so` for the game's Unity version at first launch and loads it
instead of the game's own, whose unused engine code (and internal calls such as
`AssetBundle.LoadAsset`) is removed. The TOH-Shell launcher dropped that. Supernova brings the
loading back from upstream `e3aa9b4` (`jni/fusion/src/hooking/libunity.cpp`,
`FusionConfig.useOriginalLibUnity`) and ships the library in the APK instead of downloading it on
the device: the `fetchUnityEngine` task of `fusionApp/build.gradle.kts` downloads `libunity.so` and
`libunity.sym.so` once into the Gradle user home, accepts them only when their SHA-256 match
`unityLibSha256` / `unitySymSha256`, and packages them under `lib/arm64-v8a/`. At run time every
failure falls back to the game's library.

## Mod catalog (Supernova)

The TOH-Shell launcher carries its mod in the APK and merges a bundled catalog with a fetched one.
Supernova carries no mod: `mods/ModCatalog.java` reads a signed catalog (schema 2) whose entries are
mods or support libraries, each with its versions, and whose versions can have editions;
`mods/ModStore.java` resolves the player's choice to a set of files, keeps the downloads and puts
exactly that set into BepInEx/plugins. `tools/catalog.py` writes and signs the catalog.
`tools/PluginInstaller.java` only installs the launcher's own plugin from `assets/libs/`.

## Game methods called without an instance (Supernova)

The Android game is built with clang, which passes nothing meaningful for an argument the callee
never reads. An instance method that does not use `this` (`InnerNetClient.GetConnectionData`,
`ExileController.ReEnableGameplay`) is entered with a null instance when the game calls it. Once a
mod patches such a method with Harmony, the call runs the interop wrapper, whose null check on
`this` throws before the game's code: the log shows `During invoking native->managed trampoline`
with a `NullReferenceException`, and the original never runs (no handshake, a meeting that never
ends). The Windows game always passes the instance.

`tools/InteropNullThisPatch` changes `core/Il2CppInterop.HarmonySupport.dll` in `BepInEx-arm64.zip`:
`Il2CppDetourMethodPatcher.CopyOriginal()` drops that check in the copy Harmony patches, so the
original is called with the instance it was given. Wrappers called from mod code keep the check.
A patch on such a method still receives a null `__instance`. Run the tool again after replacing
the zip with an upstream one.

## Running under arm64 translation (x86_64 emulators)

Support for x86_64 hosts that run the arm64 code through a binary translator follows upstream
`e49843b` ("translated ARM64 support"): on such a host every hook goes through a trampoline in the
pool next to `libil2cpp.so` (`fusion/src/hooking/safehook.cpp`). The host is recognised from the
primary ABI property, because the translator reports an arm machine to `uname()`.

The bundled assets differ from upstream as follows:

- `fusionApp/src/main/assets/BepInEx-arm64.zip`: `core/MonoMod.Core.dll`, `MonoMod.Utils.dll`,
  `MonoMod.RuntimeDetour.dll` and `MonoMod.Iced.dll` are the ones shipped in upstream `ab1c510`
  (MonoMod.Core 1.4.0-alpha.dev, MonoMod.Utils 25.0.15-alpha.dev, MonoMod.RuntimeDetour
  25.4.0-alpha.dev); these flush the instruction cache after writing code, which translated hosts
  need. The rest of the zip is unchanged.
- `MonoMod.Core.dll` in that zip and `System.Diagnostics.Process.dll` in
  `fusionApp/src/main/assets/dotnet-arm64.zip` (both MIT) are patched by `tools/AndroidDotnetPatch`
  (run it on both zips; it is idempotent): when `FUSION_TRANSLATED` is set, a read-only mapping
  of a library counts as a loaded module (under translation no arm64 library is mapped
  executable), and MonoMod's Android helper library lists `libfusionunwind.so`
  (`fusionApp/src/main/jni/unwind/`) as a dependency for the unwinder.
- `core/BepInEx.Unity.IL2CPP.dll` in `BepInEx-arm64.zip` (LGPL-2.1) is patched by the same tool: the
  Unity log source wraps its `UnityEngine.Application::SetLogCallbackDefined` icall call in a
  try/catch, because Among Us 2026.12.1 for Android ships a Unity engine without that icall and the
  plugin loader otherwise stops before any plugin loads.
