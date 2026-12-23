# Reactor, patched for Android

`reactor-android.patch` applies to [Reactor](https://github.com/NuclearPowered/Reactor)
(NuclearPowered, LGPL-3.0-or-later) at commit `fa42127` (the source of 2.5.1-ci.435). It holds two
changes; neither alters what Reactor does on PC.

## Method rpcs (`Networking/Rpc/MethodRpc.cs`)

Reactor hooks `[MethodRpc]` methods with `MonoMod.RuntimeDetour.Detour`. That class exists only in
legacy MonoMod. BepInEx on Android (FusionCore) runs the reorganized MonoMod, where the
constructor of `MethodRpc` fails and no method rpc of any mod is registered.

The patch keeps the `Detour` path where the class exists (PC) and otherwise hooks the method with
a Harmony prefix: a call sends the rpc and skips the body; the rpc handler marks its own next call
so that the prefix lets the body run. `harmonytest/` next to this file exercises that scheme
(`dotnet run -c Release`); it passed on a PC with Harmony 2.16.1. It has not been exercised on a
phone yet (no game was joined).

## Connection handshake (`Networking/Patches/ClientPatches.cs`, `HandshakePatch`)

Reactor appends its handshake (the mod list) to the result of `InnerNetClient.GetConnectionData`.
On a phone (Among Us 2026.12.1, Supernova 0.1.1) every attempt to host or join ended with
`System.NullReferenceException` in the patched method, right after the prefix, and the game was
disconnected: the hook received a null instance. The game's method never reads `this`, and the
Android build does not pass it on the direct call from `CoConnect` (a compiler optimisation that
the Windows build does not have); the interop method then throws on its null check before it
reaches the game's code.

The patch makes the prefix call `GetConnectionData` on `AmongUsClient.Instance` when the instance
is null, and the postfix append the handshake once, in the outer call.

The same cause affects any Harmony patch on a game method that does not use `this` (MiraAPI's
patch of `ExileController.ReEnableGameplay` was the next one found). Since Supernova 0.1.3 the
bundled `Il2CppInterop.HarmonySupport` lets the original run with the null instance
(`tools/InteropNullThisPatch`, see `Android/Launcher/UPSTREAM.md`), so this change is no longer
needed for the handshake; it stays as it is harmless. The patch of such a method still receives
a null `__instance`.

## Rebuild

```powershell
git clone https://github.com/NuclearPowered/Reactor.git
cd Reactor
git checkout fa42127
git apply <path to>\reactor-android.patch
dotnet build Reactor\Reactor.csproj -c Release
```

The resulting `Reactor\bin\Release\net6.0\Reactor.dll` is what the catalog offers as the support
entry `reactor` (`tools\catalog.py add`), under a version that names the patch, such as
`2.5.1-ci.435-supernova.2`. The APK does not carry it.
