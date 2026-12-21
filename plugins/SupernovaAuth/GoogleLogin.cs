// Signing in to Epic with a Google ID token is ported from TOH-Shell's Modules/AndroidGoogleLogin.cs
// (GPL-3.0, https://github.com/sijimi2222/TownOfHost-Shell), itself ported from the Google part of
// More Roles Plus' src/Platform/ItchLogin.cs (GPL-3.0, https://github.com/haru03741-glitch/More-Roles-Plus).
using System;
using System.IO;
using Epic.OnlineServices;
using HarmonyLib;
using Il2CppInterop.Runtime;
using Connect = Epic.OnlineServices.Connect;

namespace SupernovaAuth;

/// <summary>
/// Uses the Google ID token stored by the launcher (it lasts one hour) to sign in to the same Epic
/// account as the official game. With no token, an expired one, or repeated failures, the game's
/// own flow runs unchanged. The token itself is never written to the log.
/// </summary>
internal static class GoogleLogin
{
    // Names agreed with the launcher (GoogleAuth.java). Change both sides together.
    private const string TokenEnv = "SUPERNOVA_GOOGLE_ID_TOKEN";
    private const string LiveFileName = "Supernova.GoogleIdToken.live";
    private const int MaxAttempts = 3;
    private static int _attempts;

    private static long NowSec => DateTimeOffset.UtcNow.ToUnixTimeSeconds();
    private static string? PrivateDir => Environment.GetEnvironmentVariable("FUSION_APP_DATA_DIR");

    /// <summary>One line for the log at start: whether a usable sign-in was handed over.</summary>
    internal static string Describe()
    {
        var token = ReadToken(out var exp);
        return token == null
            ? "No Google sign-in from the launcher: the game signs in on its own (guest)."
            : $"Google sign-in from the launcher, valid for {exp - NowSec} s.";
    }

    // Reads only "exp" from the ID token (a JWT). Epic checks the signature.
    private static long TokenExp(string token)
    {
        try
        {
            var parts = token.Split('.');
            if (parts.Length != 3) return 0;
            var b = parts[1].Replace('-', '+').Replace('_', '/');
            b = b.PadRight(b.Length + (4 - b.Length % 4) % 4, '=');
            var json = System.Text.Encoding.UTF8.GetString(Convert.FromBase64String(b));
            var i = json.IndexOf("\"exp\"", StringComparison.Ordinal);
            if (i < 0) return 0;
            i = json.IndexOf(':', i) + 1;
            while (i < json.Length && json[i] == ' ') i++;
            var j = i;
            while (j < json.Length && char.IsDigit(json[j])) j++;
            return long.TryParse(json.Substring(i, j - i), out var exp) ? exp : 0;
        }
        catch
        {
            return 0;
        }
    }

    private static string? ReadLive()
    {
        try
        {
            var dir = PrivateDir;
            if (string.IsNullOrEmpty(dir)) return null;
            var path = Path.Combine(dir, LiveFileName);
            return File.Exists(path) ? File.ReadAllText(path).Trim() : null;
        }
        catch
        {
            return null;
        }
    }

    // The later-expiring of the start-up environment variable and the file the launcher writes
    // when the player signs in again during play. Less than 60 s left: not used.
    private static string? ReadToken(out long exp)
    {
        string? best = null;
        exp = 0;
        foreach (var t in new[] { Environment.GetEnvironmentVariable(TokenEnv), ReadLive() })
        {
            if (string.IsNullOrWhiteSpace(t)) continue;
            var e = TokenExp(t.Trim());
            if (e > exp)
            {
                exp = e;
                best = t.Trim();
            }
        }

        if (best == null || exp - NowSec < 60)
        {
            exp = 0;
            return null;
        }

        return best;
    }

    // The interop ConnectInterface.Login(ref LoginOptions) passes the boxed struct without
    // unboxing it and crashes on a device, so the method is invoked with a pointer to the value.
    private static unsafe void InvokeConnectLogin(Connect.ConnectInterface connect, Connect.LoginOptions opts, Connect.OnLoginCallback cb)
    {
        var fi = typeof(Connect.ConnectInterface).GetField(
            "NativeMethodInfoPtr_Login_Public_Void_byref_LoginOptions_Object_OnLoginCallback_0",
            System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Static);
        if (fi == null) throw new InvalidOperationException("Connect.Login native method pointer not found in interop");
        var method = (IntPtr)fi.GetValue(null)!;
        var args = stackalloc IntPtr[3];
        args[0] = IL2CPP.il2cpp_object_unbox(IL2CPP.Il2CppObjectBaseToPtrNotNull(opts));
        args[1] = IntPtr.Zero;
        args[2] = IL2CPP.Il2CppObjectBaseToPtr(cb);
        var exc = IntPtr.Zero;
        IL2CPP.il2cpp_runtime_invoke(method, IL2CPP.Il2CppObjectBaseToPtrNotNull(connect), (void**)args, ref exc);
        Il2CppException.RaiseExceptionIfNecessary(exc);
    }

    private static void Login(EOSManager eos, Connect.OnLoginCallback callback, string token)
    {
        // The Il2CppSystem.Nullable<T>(T) constructor corrupts a boxed value type, so value and
        // hasValue are written directly.
        var cred = new Connect.Credentials();
        cred._Token_k__BackingField = new Utf8String(token);
        cred._Type_k__BackingField = ExternalCredentialType.GoogleIdToken;
        var credNullable = new Il2CppSystem.Nullable<Connect.Credentials>();
        credNullable.value = cred;
        credNullable.hasValue = true;
        var opts = new Connect.LoginOptions();
        opts._Credentials_k__BackingField = credNullable;
        // A Google ID token needs a display name. It is only used when the account is created and
        // is not the name shown in game.
        var info = new Connect.UserLoginInfo();
        info._DisplayName_k__BackingField = new Utf8String("Player");
        var infoNullable = new Il2CppSystem.Nullable<Connect.UserLoginInfo>();
        infoNullable.value = info;
        infoNullable.hasValue = true;
        opts._UserLoginInfo_k__BackingField = infoNullable;
        InvokeConnectLogin(eos.PlatformInterface.GetConnectInterface(), opts, callback);
    }

    [HarmonyPatch(typeof(EOSManager), nameof(EOSManager.LoginWithCorrectPlatformImpl))]
    private static class LoginPatch
    {
        public static bool Prefix(EOSManager __instance, [HarmonyArgument(0)] Connect.OnLoginCallback successCallbackIn)
        {
            var token = ReadToken(out var exp);
            if (token == null)
            {
                SupernovaAuthPlugin.Logger.LogInfo("Login: no Google sign-in from the launcher, the game's own flow runs.");
                return true;
            }

            if (++_attempts > MaxAttempts)
            {
                SupernovaAuthPlugin.Logger.LogWarning($"Login: failed {MaxAttempts} times, the game's own flow runs.");
                return true;
            }

            try
            {
                Login(__instance, successCallbackIn, token);
                SupernovaAuthPlugin.Logger.LogInfo($"Login: Google sign-in sent to Epic ({exp - NowSec} s left, attempt {_attempts}).");
                return false;
            }
            catch (Exception e)
            {
                SupernovaAuthPlugin.Logger.LogError($"Login: Google sign-in threw {e.GetType().Name}: {e.Message}");
                return true;
            }
        }
    }

    [HarmonyPatch(typeof(EOSManager), nameof(EOSManager.EndFinalPartsOfLoginFlowFullAccount))]
    private static class FullAccountPatch
    {
        public static void Postfix()
        {
            _attempts = 0;
            SupernovaAuthPlugin.Logger.LogInfo("Login: signed in with a full account.");
        }
    }

    [HarmonyPatch(typeof(EOSManager), nameof(EOSManager.EndFinalPartsOfLoginFlowTempAccount))]
    private static class TempAccountPatch
    {
        public static void Postfix() => SupernovaAuthPlugin.Logger.LogWarning("Login: signed in as a guest.");
    }
}
