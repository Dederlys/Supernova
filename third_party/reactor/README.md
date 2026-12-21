# Reactor, patched for Android

`methodrpc-harmony.patch` applies to [Reactor](https://github.com/NuclearPowered/Reactor)
(NuclearPowered, LGPL-3.0-or-later) at commit `fa42127` (the source of 2.5.1-ci.435).

Reactor hooks `[MethodRpc]` methods with `MonoMod.RuntimeDetour.Detour`. That class exists only in
legacy MonoMod. BepInEx on Android (FusionCore) runs the reorganized MonoMod, where the
constructor of `MethodRpc` fails and no method rpc of any mod is registered.

The patch keeps the `Detour` path where the class exists (PC) and otherwise hooks the method with
a Harmony prefix: a call sends the rpc and skips the body; the rpc handler marks its own next call
so that the prefix lets the body run. `harmonytest/` next to this file exercises that scheme (`dotnet run -c Release`); it passed
on a PC with Harmony 2.16.1. The patch has not run on a phone yet.

Rebuild:

```powershell
git clone https://github.com/NuclearPowered/Reactor.git
cd Reactor
git checkout fa42127
git apply <path to>\methodrpc-harmony.patch
dotnet build Reactor\Reactor.csproj -c Release
```

Copy `Reactor\bin\Release\net6.0\Reactor.dll` to `build\reactor\Reactor.dll` at the root of this
repository; `tools\build-apk.ps1` then bundles it instead of the NuGet build.
