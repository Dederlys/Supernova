# Supernova

Lanceur Android de [Projet Mogus](https://github.com/Dederlys/ProjectMogus) : il démarre l'Among Us installé sur le téléphone avec le mod chargé, ainsi que Reactor et MiraAPI dont il dépend. D'autres mods du même auteur pourront s'y ajouter.

- L'application ne contient pas le jeu : Among Us doit être installé depuis Google Play.
- Android 8.1 ou plus récent, appareil arm64.
- État : version de test 0.1.3. Vérifié sur un téléphone (Among Us 2026.12.1) : le jeu démarre avec Reactor, MiraAPI et Projet Mogus chargés, la connexion Google aboutit, une partie locale se joue, réunion comprise, un salon se crée sur un serveur moddé et le téléphone rejoint un salon hébergé par un PC. Reste à vérifier : une manche jouée entre plusieurs appareils. En partie locale, Among Us Android ne joue pas les bruitages de jeu (meurtre, tâches) : c'est le jeu, pas le lanceur.
- Le premier lancement demande une connexion Internet : le lanceur télécharge le moteur Unity complet (36 Mo) et BepInEx prépare les fichiers du jeu.

Supernova n'est pas affilié à Among Us ni à Innersloth LLC, et son contenu n'est ni approuvé ni parrainé par Innersloth LLC. Certains éléments sont la propriété d'Innersloth LLC. © Innersloth LLC.

## Compiler

Il faut JDK 17, le SDK Android (plateforme 37, build-tools, NDK `28.2.13676358`, CMake 3.22.1), le SDK .NET et Python 3.

```powershell
.\tools\build-apk.ps1 -ModProject F:\Code\ProjetMogus\ProjetMogus.csproj
```

Le script compile le mod et le plugin `plugins/SupernovaAuth`, range les DLL dans `build-android/apk-assets/`, compile le lanceur et écrit l'APK dans `livrable/`. Ses paramètres donnent les chemins du JDK et du SDK.

| Dossier de l'APK | Contenu | Installé par |
|---|---|---|
| `assets/plugins/` | La DLL de chaque mod du catalogue (`assets/mods/catalog.json`) | `mods/ModStore.java` |
| `assets/libs/` | Les bibliothèques communes aux mods (Reactor, MiraAPI) et le plugin de connexion SupernovaAuth | `tools/PluginInstaller.java` |

Le détail de la compilation du lanceur est dans [`Android/Launcher/README.md`](Android/Launcher/README.md).

## D'où vient le code

Supernova est une copie renommée du [lanceur Android de TOH-Shell](https://github.com/sijimi2222/TOH-Shell-Android-Launcher) (sijimi2222), lui-même issu de :

- [FusionCore](https://github.com/All-Of-Us-Mods/FusionCore) (XtraCube / All-Of-Us-Mods) : le cœur du lanceur ;
- [End K not](https://github.com/waffle-ful/Aeterna-End-K-not) (waffle-ful) : modifications du lanceur ;
- [More Roles Plus](https://github.com/haru03741-glitch/More-Roles-Plus) (haru03741-glitch) : connexion au compte et autres modifications.

Tous sont sous GPL-3.0. Le suivi de l'amont est dans [`Android/Launcher/UPSTREAM.md`](Android/Launcher/UPSTREAM.md), les logiciels tiers embarqués dans [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md).

Ce que Supernova change par rapport au lanceur de TOH-Shell :

- nom, identifiant d'application (`io.github.dederlys.supernova`), icône et bannière (dessinées par `tools/branding/make_art.py`) ;
- mod embarqué : Projet Mogus à la place de TOH-Shell ;
- bibliothèques communes (`assets/libs/`) installées à côté du mod ;
- moteur Unity complet : le `libunity.so` du jeu Android n'a plus les fonctions que le jeu n'appelle pas (`AssetBundle.LoadAsset`, entre autres), dont Reactor, MiraAPI et les mods ont besoin. Comme FusionCore d'origine, le lanceur télécharge au premier lancement le `libunity.so` complet publié par [FusionCore.UnityDependencies](https://github.com/All-Of-Us-Mods/FusionCore.UnityDependencies) ; il ne le charge que si son empreinte SHA-256 est celle inscrite dans `fusionApp/build.gradle.kts` (`tools/LibUnityDownloader.java`, `jni/fusion/src/hooking/libunity.cpp`) ;
- connexion Google transmise au jeu par le plugin `plugins/SupernovaAuth`, et page du compte Among Us acceptée aussi depuis le menu Partager du navigateur (`GoogleAuthShareActivity`) ;
- méthodes du jeu appelées sans instance : sur Android, le jeu n'envoie pas l'objet à une méthode qui ne s'en sert pas, et un patch Harmony posé dessus empêchait alors la méthode d'origine de tourner (connexion refusée, réunion qui ne rend pas la main). `tools/InteropNullThisPatch` corrige la bibliothèque `Il2CppInterop.HarmonySupport` embarquée ;
- recherche de mise à jour du lanceur désactivée tant qu'aucun dépôt de versions n'est indiqué (`-PlauncherUpdateRepo=propriétaire/nom`) ;
- permission micro retirée ;
- textes en français.

`tools/AndroidDotnetPatch` et `tools/InteropWbPatch` viennent du lanceur de TOH-Shell : ils reproduisent, à partir des fichiers d'origine, les modifications des fichiers BepInEx et .NET embarqués.

## Licence

GNU General Public License v3.0 ([`LICENSE`](LICENSE)). Les logiciels tiers embarqués gardent leur propre licence.
