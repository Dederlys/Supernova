using BepInEx;
using BepInEx.Logging;
using BepInEx.Unity.IL2CPP;
using HarmonyLib;

namespace SupernovaAuth;

/// <summary>
/// Bundled with the Supernova launcher. Inside the launcher the game's own Google Play Games
/// sign-in is refused (it only answers the official app), so the player would be a guest. This
/// plugin signs in with the Google ID token the launcher got from the Among Us account site.
/// It depends on nothing but BepInEx, so it loads whatever happens to the mods.
/// </summary>
[BepInPlugin(Id, Name, Version)]
public class SupernovaAuthPlugin : BasePlugin
{
    public const string Id = "io.github.dederlys.supernova.auth";
    public const string Name = "SupernovaAuth";
    public const string Version = "0.1.0";

    internal static ManualLogSource Logger { get; private set; } = null!;

    private Harmony Harmony { get; } = new(Id);

    public override void Load()
    {
        Logger = Log;
        Harmony.PatchAll(typeof(SupernovaAuthPlugin).Assembly);
        Logger.LogInfo(GoogleLogin.Describe());
    }
}
