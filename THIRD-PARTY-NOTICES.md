# Third-Party Notices / 同梱している第三者ソフトウェア

The TOH-Shell launcher is licensed under the GNU General Public License v3.0 (see [`LICENSE`](./LICENSE)).
It is based on FusionCore and carries changes from End K not and More Roles Plus (see below).
The components listed below are the work of other authors and keep their own licenses.

TOH-Shell ランチャーは GPL-3.0 です ([`LICENSE`](./LICENSE))。FusionCore をもとに、End K not と More Roles Plus の
ランチャーの変更を取り込んでいます。以下は別の作者による著作物で、それぞれのライセンスに従います。

| Component | Author / Project | License | Where |
|---|---|---|---|
| TownOfHost-Shell | sijimi2222 — [TownOfHost-Shell](https://github.com/sijimi2222/TownOfHost-Shell) | GPL-3.0 | bundled in the launcher APK (`assets/plugins/TownOfHost-Shell.dll`, the Android build of TownOfHost-Shell) |
| FusionCore | XtraCube / All-Of-Us-Mods — [FusionCore](https://github.com/All-Of-Us-Mods/FusionCore) | GPL-3.0 | source, `Android/Launcher/` (rebranded Android launcher) |
| BepInEx Fusion | All-Of-Us-Mods — [BepInExFusion](https://github.com/All-Of-Us-Mods/BepInExFusion) | LGPL-2.1 | bundled in the launcher APK (`Android/Launcher/fusionApp/src/main/assets/BepInEx-arm64.zip`; `BepInEx.Unity.IL2CPP.dll` modified) |
| Il2CppInterop Fusion | All-Of-Us-Mods — [Il2CppInteropFusion](https://github.com/All-Of-Us-Mods/Il2CppInteropFusion) | LGPL-3.0 | bundled in the launcher APK (same `BepInEx-arm64.zip`; `Il2CppInterop.Runtime.dll` modified) |
| BepInEx core libraries (HarmonyX, MonoMod, Mono.Cecil, Cpp2IL / LibCpp2IL / StableNameDotNet / WasmDisassembler, Disarm, AsmResolver, AssetRipper.CIL / AssetRipper.Primitives, Iced, Capstone.NET, SemanticVersioning, Microsoft.Extensions.*) | BepInEx & Andreas Pardeike — [HarmonyX](https://github.com/BepInEx/HarmonyX); 0x0ade — [MonoMod](https://github.com/MonoMod/MonoMod); Jb Evain — [Cecil](https://github.com/jbevain/cecil); Sam Byass — [Cpp2IL](https://github.com/SamboyCoding/Cpp2IL), [Disarm](https://github.com/SamboyCoding/Disarm); Washi — [AsmResolver](https://github.com/Washi1337/AsmResolver); ds5678 — [AssetRipper.CIL](https://github.com/AssetRipper/AssetRipper.CIL), [AssetRipper.Primitives](https://github.com/AssetRipper/AssetRipper.Primitives); [iced](https://github.com/icedland/iced); Ahmed Garhy — [Capstone.NET](https://github.com/9ee1/Capstone.NET); Adam Reeve — [semver.net](https://github.com/adamreeve/semver.net); Microsoft — [dotnet/runtime](https://github.com/dotnet/runtime) | MIT | bundled in the launcher APK (`core/` inside `BepInEx-arm64.zip`) |
| .NET runtime | Microsoft & .NET Foundation — [dotnet/runtime](https://github.com/dotnet/runtime) | MIT | bundled in the launcher APK (`assets/dotnet-arm64.zip`, `jniLibs/arm64-v8a/`; `System.Diagnostics.Process.dll` patched) |
| Dobby (modified) | jmpews — [Dobby](https://github.com/jmpews/Dobby) | Apache-2.0 | bundled in the launcher APK (`jniLibs/arm64-v8a/libdobby.so`); changes in [`Android/Launcher/third_party/dobby/`](./Android/Launcher/third_party/dobby/) |
| OpenSSL | The OpenSSL Project Authors — [OpenSSL](https://github.com/openssl/openssl) | Apache-2.0 | bundled in the launcher APK (`jniLibs/arm64-v8a/libcrypto.so`, `libssl.so`) |
| LLVM libunwind | The LLVM Project — [llvm-project](https://github.com/llvm/llvm-project) | Apache-2.0 WITH LLVM-exception | bundled in the launcher APK (`libfusionunwind.so`, built from the Android NDK's `libunwind.a`) |
| AndroidX (annotation, appcompat, browser, coordinatorlayout, core) / Material Components | The Android Open Source Project / Google — [AndroidX](https://github.com/androidx/androidx), [material-components-android](https://github.com/material-components/material-components-android) | Apache-2.0 | bundled in the launcher APK |
| Kotlin standard library | JetBrains — [Kotlin](https://github.com/JetBrains/kotlin) | Apache-2.0 | bundled in the launcher APK |
| Protocol Buffers (protobuf-javalite) | Google — [protobuf](https://github.com/protocolbuffers/protobuf) | BSD-3-Clause | bundled in the launcher APK |
| libmain.so | springmusk026 — [libmain.so](https://github.com/springmusk026/libmain.so) | no license file published | source the launcher's entry point is based on (`Android/Launcher/fusionApp/src/main/jni/main/`; came with FusionCore) |
| AndroidUtilities / AuthFix | All-Of-Us-Mods — [AndroidUtilities](https://github.com/All-Of-Us-Mods/AndroidUtilities) | no license file published | technique reference only (itch.io key login to EOS, disabling ad initialization); no code copied |

## FusionCore (Android launcher)

The Android launcher in `Android/Launcher/` is based on
[FusionCore](https://github.com/All-Of-Us-Mods/FusionCore) by XtraCube / All-Of-Us-Mods (GPL-3.0). It carries the
launcher changes made in [End K not](https://github.com/waffle-ful/Aeterna-End-K-not) (waffle-ful, GPL-3.0) and in
[More Roles Plus](https://github.com/haru03741-glitch/More-Roles-Plus) (haru03741-glitch, GPL-3.0), whose launcher this
copy was taken from, with branding, package name and home screen changed for TOH-Shell. It stays under GPL-3.0; the full
text is in [`Android/Launcher/LICENSE`](./Android/Launcher/LICENSE) and the upstream history is recorded in
[`Android/Launcher/UPSTREAM.md`](./Android/Launcher/UPSTREAM.md).

`Android/Launcher/` の Android ランチャーは XtraCube / All-Of-Us-Mods の [FusionCore](https://github.com/All-Of-Us-Mods/FusionCore) (GPL-3.0) をもとに、
End K not と More Roles Plus（このコピーの取り元）のランチャーの変更を重ね、名前・パッケージ名・ホーム画面を TOH-Shell 向けに変えたものです。

## BepInEx Fusion (LGPL-2.1) / Il2CppInterop Fusion (LGPL-3.0)

[BepInExFusion](https://github.com/All-Of-Us-Mods/BepInExFusion) and
[Il2CppInteropFusion](https://github.com/All-Of-Us-Mods/Il2CppInteropFusion) (All-Of-Us-Mods) are bundled
inside `BepInEx-arm64.zip` in the launcher APK (`BepInEx.cfg` settings are adjusted) and
extracted on the device at first start. `core/Il2CppInterop.Runtime.dll` is modified so that its reference
stores go through the game's GC write barrier (`IL2CPP.FieldWriteWbarrierStub`,
`Il2CppReferenceArray<T>.StoreValue`, the `Il2CppStringArray` indexer setter and the `Set` methods of
`Il2CppReferenceField<T>` / `Il2CppStringField`; adds `IL2CPP.WbStore`). The modification is reproduced from the
unmodified file by [`tools/InteropWbPatch`](./tools/InteropWbPatch/). `core/BepInEx.Unity.IL2CPP.dll` is modified so that
the Unity log source no longer stops the plugin loader when the game's Unity engine lacks the
`UnityEngine.Application::SetLogCallbackDefined` icall (the call is wrapped in a try/catch); this is reproduced from the
unmodified file by [`tools/AndroidDotnetPatch`](./tools/AndroidDotnetPatch/). `core/Il2CppInterop.HarmonySupport.dll` is
modified so that the copy of a game method which Harmony patches converts its instance without a null check: the
Android game calls methods that do not read `this` without an instance, and the check kept the original from
running (adds `Il2CppDetourMethodPatcher.SupernovaAllowNullThis`, called at the end of `CopyOriginal`); this is
reproduced from the unmodified file by [`tools/InteropNullThisPatch`](./tools/InteropNullThisPatch/). The other files are unmodified.
The MonoMod libraries in the same zip are covered below. The full license texts are in [`licenses/`](./licenses/).

ランチャーの APK に同梱し、初回起動時に端末へ展開しています。`Il2CppInterop.Runtime.dll` は参照の書き込みが GC の書き込みバリアを通るように書き換えています (元のファイルから `tools/InteropWbPatch` で作り直せます)。`BepInEx.Unity.IL2CPP.dll` は、ゲームの Unity に `UnityEngine.Application::SetLogCallbackDefined` の ICall が無くてもプラグインの読み込みが止まらないように、その呼び出しを try/catch で囲んでいます (元のファイルから `tools/AndroidDotnetPatch` で作り直せます)。ほかは無改変です (同じ zip の MonoMod は下の MIT 節を参照)。

## MIT components (.NET runtime, BepInEx core libraries)

The .NET runtime and the BepInEx core libraries listed above are bundled inside the launcher APK under the MIT License, with these copyright notices. In the APK they are unmodified except that `System.Diagnostics.Process.dll`
is patched, and `MonoMod.Core`, `MonoMod.Utils`, `MonoMod.RuntimeDetour` and `MonoMod.Iced` are the builds
shipped in FusionCore with `MonoMod.Core` patched (see [`Android/Launcher/UPSTREAM.md`](./Android/Launcher/UPSTREAM.md)).

```
.NET runtime / Microsoft.Extensions
                    Copyright (c) .NET Foundation and Contributors
HarmonyX            Copyright (c) 2020 BepInEx
                    Copyright (c) 2017 Andreas Pardeike (Harmony)
MonoMod             Copyright (c) 2015 - 2020 0x0ade
Mono.Cecil          Copyright (c) 2008 - 2015 Jb Evain
                    Copyright (c) 2008 - 2011 Novell, Inc.
AsmResolver         Copyright (c) 2016-2026 Washi
Cpp2IL / LibCpp2IL / StableNameDotNet / WasmDisassembler
                    Copyright (c) 2020 Sam Byass
Disarm              Copyright (c) 2025 Sam Byass
AssetRipper.CIL     Copyright (c) 2024 ds5678
AssetRipper.Primitives
                    Copyright (c) 2022 ds5678
Iced                Copyright (C) 2018-present iced project and contributors
Capstone.NET        Copyright (c) Ahmed Garhy
SemanticVersioning  Copyright (c) Adam Reeve
```

```
MIT License

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Apache-2.0 components (Dobby, OpenSSL, Android libraries)

`libdobby.so`, `libcrypto.so`, `libssl.so`, `libfusionunwind.so`, AndroidX, Material Components and the Kotlin standard library
are licensed under the Apache License 2.0. The full text is in [`licenses/Apache-2.0.txt`](./licenses/Apache-2.0.txt).

- Dobby — Copyright jmpews. `libdobby.so` is built from commit `f4643b8d` with
  [`code-patch-end-page.patch`](./Android/Launcher/third_party/dobby/code-patch-end-page.patch) applied;
  build steps are in [`Android/Launcher/third_party/dobby/README.md`](./Android/Launcher/third_party/dobby/README.md).
- OpenSSL — Copyright (c) 1998-2025 The OpenSSL Project Authors.
- LLVM libunwind (`libfusionunwind.so`) — Copyright (c) LLVM Project contributors, Apache-2.0 with LLVM
  Exceptions. Built from the unwinder archive in the Android NDK (r28) with its `_Unwind_*` symbols exported
  (`Android/Launcher/fusionApp/src/main/jni/unwind/`).
- AndroidX / Material Components — Copyright The Android Open Source Project / Google LLC.
- Kotlin — Copyright JetBrains s.r.o. and Kotlin Programming Language contributors.

## Protocol Buffers (BSD-3-Clause)

```
Copyright 2008 Google Inc.  All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

    * Redistributions of source code must retain the above copyright
notice, this list of conditions and the following disclaimer.
    * Redistributions in binary form must reproduce the above
copyright notice, this list of conditions and the following disclaimer
in the documentation and/or other materials provided with the
distribution.
    * Neither the name of Google Inc. nor the names of its
contributors may be used to endorse or promote products derived from
this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
"AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT
OWNER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT
LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY
THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## Plugin bundled by Supernova, mods and libraries it downloads

SupernovaAuth is bundled under `assets/libs/` of the APK. Reactor, MiraAPI and Projet Mogus are not
part of the APK: the launcher downloads them from the addresses its catalog gives, checks their
SHA-256 and copies them into BepInEx/plugins.

- **Reactor** (NuclearPowered) — LGPL-3.0-or-later (`licenses/LGPL-3.0.txt`).
  https://github.com/NuclearPowered/Reactor
  Built from commit `fa42127` with `third_party/reactor/reactor-android.patch`, which hooks
  method rpcs with Harmony where legacy MonoMod's `Detour` is absent, and builds the connection
  handshake on the client instance when the game calls `GetConnectionData` without one.
- **MiraAPI** (All-Of-Us-Mods) — LGPL-2.1 (`licenses/LGPL-2.1.txt`).
  https://github.com/All-Of-Us-Mods/MiraAPI
  Unmodified NuGet build `AllOfUs.MiraAPI` 0.6.1.
- **Projet Mogus** (Dederlys) — GPL-3.0 (`LICENSE`).
  https://github.com/Dederlys/ProjectMogus
- **SupernovaAuth** (`plugins/SupernovaAuth`) — GPL-3.0 (`LICENSE`).
  Signing in to Epic with a Google ID token is ported from TOH-Shell's `Modules/AndroidGoogleLogin.cs`
  (sijimi2222, GPL-3.0, https://github.com/sijimi2222/TownOfHost-Shell), itself ported from More Roles Plus'
  `src/Platform/ItchLogin.cs` (haru03741-glitch, GPL-3.0, https://github.com/haru03741-glitch/More-Roles-Plus).

## Unity engine library, bundled in the APK

- **Unity engine library** (`lib/arm64-v8a/libunity.so` and its symbol file `libunity.sym.so`,
  Unity 2022.3.62f3) — Unity Technologies, proprietary; not covered by the license of this
  repository. Taken unmodified from the releases of
  https://github.com/All-Of-Us-Mods/FusionCore.UnityDependencies at build time, accepted only when
  its SHA-256 matches the value in `Android/Launcher/fusionApp/build.gradle.kts`, and loaded in
  place of the game's own `libunity.so`. It is not stored in this repository.
