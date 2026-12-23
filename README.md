# Supernova

Lanceur Android de [Projet Mogus](https://github.com/Dederlys/ProjectMogus) : il démarre l'Among Us installé sur le téléphone avec le mod chargé, ainsi que Reactor et MiraAPI dont il dépend. D'autres mods du même auteur pourront s'y ajouter.

- L'application ne contient pas le jeu : Among Us doit être installé depuis Google Play.
- Android 8.1 ou plus récent, appareil arm64.
- État : version 0.3.0, la première à exister aussi en version de production pour Google Play (pas encore diffusée). Installée sur un émulateur à partir du paquet destiné au Store, elle retrouve le moteur Unity, lit le catalogue et télécharge le mod ; le jeu n'a pas encore été lancé avec elle sur un téléphone. La 0.2.0 a été essayée sur un téléphone avec un catalogue d'essai : le catalogue est lu, le mod et ses bibliothèques se téléchargent, le jeu démarre avec eux sur le moteur Unity embarqué, et le changement d'édition fonctionne. Avec le catalogue publié, la lecture, la vérification de la signature et le téléchargement des deux éditions ont été contrôlés sur un émulateur, pas encore sur un téléphone. Le catalogue et le magasin de mods sont couverts par des tests unitaires. La 0.1.3, qui embarquait le mod, a été vérifiée sur un téléphone (Among Us 2026.12.1) : le jeu démarre avec Reactor, MiraAPI et Projet Mogus chargés, la connexion Google aboutit, une partie locale se joue, réunion comprise, un salon se crée sur un serveur moddé et le téléphone rejoint un salon hébergé par un PC. Reste à vérifier : une manche jouée entre plusieurs appareils. En partie locale, Among Us Android ne joue pas les bruitages de jeu (meurtre, tâches) : c'est le jeu, pas le lanceur.
- L'application ne contient aucun mod : elle télécharge la liste des mods, puis le mod choisi et les bibliothèques qu'il exige. Il faut donc une connexion Internet la première fois et à chaque nouvelle version du mod. BepInEx prépare ensuite les fichiers du jeu au premier lancement.

Supernova n'est pas affilié à Among Us ni à Innersloth LLC, et son contenu n'est ni approuvé ni parrainé par Innersloth LLC. Certains éléments sont la propriété d'Innersloth LLC. © Innersloth LLC.

## Compiler

Il faut JDK 17, le SDK Android (plateforme 37, build-tools, NDK `28.2.13676358`, CMake 3.22.1), le SDK .NET et Python 3.

```powershell
.\tools\build-apk.ps1
```

Le script compile le plugin `plugins/SupernovaAuth`, le range dans `build-android/apk-assets/`, compile le lanceur et écrit l'APK dans `livrable/`. Cet APK est la version de test : elle s'appelle « Supernova Test », a son propre identifiant (`io.github.dederlys.supernova.debug`) et ses propres données, et s'installe donc à côté de la version de Google Play. La compilation récupère une fois le moteur Unity complet et vérifie son empreinte (`fetchUnityEngine` dans `fusionApp/build.gradle.kts`). Les paramètres du script donnent l'adresse du catalogue, sa clé publique et les chemins du JDK et du SDK.

`.\tools\build-apk.ps1 -Play` fabrique à la place le paquet de production envoyé à Google Play (`livrable/Supernova-<version>-play.aab`), signé avec une clé d'envoi rangée hors du dépôt (`-KeyDir`, voir l'aide du script). Cette version n'accepte qu'un catalogue signé et ne cherche pas de mise à jour d'elle-même : Google Play s'en charge, et le catalogue peut imposer une version minimale du lanceur en renvoyant vers sa page du Store.

| Dossier de l'APK | Contenu | Utilisé par |
|---|---|---|
| `lib/arm64-v8a/` | Le lanceur, le runtime .NET et le moteur Unity complet (`libunity.so`, `libunity.sym.so`) | `jni/fusion/src/hooking/libunity.cpp` |
| `assets/libs/` | Le plugin de connexion SupernovaAuth | `tools/PluginInstaller.java` |

Les tests unitaires du catalogue et du magasin de mods tournent sur le PC : `gradlew :fusionApp:testDebugUnitTest` dans `Android/Launcher`.

Le détail de la compilation du lanceur est dans [`Android/Launcher/README.md`](Android/Launcher/README.md).

## Catalogue des mods

Le lanceur lit un catalogue signé, publié dans un dépôt à part : un fichier `catalog.json` et sa signature `catalog.json.sig`. Le format est décrit en tête de `mods/ModCatalog.java`.

- Une entrée de type `mod` est ce que le joueur choisit ; aujourd'hui, Projet Mogus.
- Une entrée de type `support` (Reactor, MiraAPI) n'est jamais proposée : elle est installée parce qu'une version d'un mod l'exige, à la version exacte que cette version nomme.
- Chaque mod liste ses versions. Le lanceur suit la plus récente, ou celle que le joueur a retenue pour rejoindre un hôte qui n'a pas mis à jour.
- Une version peut avoir plusieurs éditions : des DLL différentes du même mod, au même numéro, qui jouent ensemble. Projet Mogus en a deux, OG et Starlight.
- Le catalogue peut fixer la version minimale du lanceur (`minLauncher`) : en dessous, le lanceur ne propose plus que sa mise à jour.

Le lanceur n'accepte un catalogue que si sa signature correspond à la clé publique donnée à la compilation, et un fichier téléchargé que si son empreinte SHA-256 est celle du catalogue. Sans clé, seule une compilation de débogage accepte un catalogue non signé.

`tools/catalog.py` fabrique, contrôle et signe le catalogue (`python tools/catalog.py --help`). `check --fetch` télécharge chaque adresse et compare avec le catalogue : c'est le contrôle à faire avant de publier. La clé privée ne va dans aucun dépôt ; la clé publique se range dans `catalog-key.pub` à la racine, que `build-apk.ps1` lit.

`tools/publish.py` publie une version d'un bout à l'autre : publication GitHub des DLL dans le dépôt du catalogue, nouveau téléchargement de chaque fichier pour le comparer, ajout au catalogue, signature, commit et envoi (`python tools/publish.py --help` ; `--dry-run` s'arrête après les contrôles).

## D'où vient le code

Supernova est une copie renommée du [lanceur Android de TOH-Shell](https://github.com/sijimi2222/TOH-Shell-Android-Launcher) (sijimi2222), lui-même issu de :

- [FusionCore](https://github.com/All-Of-Us-Mods/FusionCore) (XtraCube / All-Of-Us-Mods) : le cœur du lanceur ;
- [End K not](https://github.com/waffle-ful/Aeterna-End-K-not) (waffle-ful) : modifications du lanceur ;
- [More Roles Plus](https://github.com/haru03741-glitch/More-Roles-Plus) (haru03741-glitch) : connexion au compte et autres modifications.

Tous sont sous GPL-3.0. Le suivi de l'amont est dans [`Android/Launcher/UPSTREAM.md`](Android/Launcher/UPSTREAM.md), les logiciels tiers embarqués dans [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md).

Ce que Supernova change par rapport au lanceur de TOH-Shell :

- nom, identifiant d'application (`io.github.dederlys.supernova`), icône et bannière (dessinées par `tools/branding/make_art.py`) ;
- aucun mod dans l'APK : Projet Mogus, ses versions, ses éditions et les bibliothèques qu'il exige viennent du catalogue (`mods/ModCatalog.java`, `mods/ModStore.java`) ;
- moteur Unity complet : le `libunity.so` du jeu Android n'a plus les fonctions que le jeu n'appelle pas (`AssetBundle.LoadAsset`, entre autres), dont Reactor, MiraAPI et les mods ont besoin. L'APK embarque le `libunity.so` complet publié par [FusionCore.UnityDependencies](https://github.com/All-Of-Us-Mods/FusionCore.UnityDependencies), que FusionCore d'origine téléchargeait au premier lancement ; la compilation ne l'accepte que si son empreinte SHA-256 est celle inscrite dans `fusionApp/build.gradle.kts` (`jni/fusion/src/hooking/libunity.cpp`) ;
- connexion Google transmise au jeu par le plugin `plugins/SupernovaAuth`, et page du compte Among Us acceptée aussi depuis le menu Partager du navigateur (`GoogleAuthShareActivity`) ;
- méthodes du jeu appelées sans instance : sur Android, le jeu n'envoie pas l'objet à une méthode qui ne s'en sert pas, et un patch Harmony posé dessus empêchait alors la méthode d'origine de tourner (connexion refusée, réunion qui ne rend pas la main). `tools/InteropNullThisPatch` corrige la bibliothèque `Il2CppInterop.HarmonySupport` embarquée ;
- recherche de mise à jour du lanceur désactivée tant qu'aucun dépôt de versions n'est indiqué (`-PlauncherUpdateRepo=propriétaire/nom`) ;
- permission micro retirée ;
- textes en français.

`tools/AndroidDotnetPatch` et `tools/InteropWbPatch` viennent du lanceur de TOH-Shell : ils reproduisent, à partir des fichiers d'origine, les modifications des fichiers BepInEx et .NET embarqués.

## Licence

GNU General Public License v3.0 ([`LICENSE`](LICENSE)). Les logiciels tiers embarqués gardent leur propre licence.
