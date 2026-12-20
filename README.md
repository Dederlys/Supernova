# TOH-Shell Launcher (Android)

スマホに入っている正規の Among Us を、[TownOfHost-Shell](https://github.com/sijimi2222/TownOfHost-Shell)（TOH-Shell）を読み込んだ状態で起動する Android アプリのソースです。
Android launcher that starts the Among Us installed on the device with the TOH-Shell mod loaded.

- 配布している APK は [TownOfHost-Shell の Releases](https://github.com/sijimi2222/TownOfHost-Shell/releases/latest) にあります（`TOH-Shell-Android-Launcher_v*.apk`）。
- ゲーム本体は入っていません。先に Google Play から Among Us を入れておいてください。
- Android 8.1 以降・arm64 の端末が対象です。

This mod is not affiliated with Among Us or Innersloth LLC, and the content contained therein is not endorsed or otherwise sponsored by Innersloth LLC. Portions of the materials contained herein are property of Innersloth LLC. © Innersloth LLC.

## もとにしたもの / Credits

このランチャーは次のプロジェクトをもとにしています（すべて GPL-3.0）。

- [FusionCore](https://github.com/All-Of-Us-Mods/FusionCore)（XtraCube / All-Of-Us-Mods）— ランチャーの本体
- [End K not](https://github.com/waffle-ful/Aeterna-End-K-not)（waffle-ful）— ランチャーの変更
- [More Roles Plus](https://github.com/haru03741-glitch/More-Roles-Plus)（haru03741-glitch）— このコピーの取り元。ログインなどの変更

取り込みの記録は [`Android/Launcher/UPSTREAM.md`](Android/Launcher/UPSTREAM.md)、同梱している第三者ソフトウェアは [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md) にあります。

## ビルド / Build

手順は [`Android/Launcher/README.md`](Android/Launcher/README.md) を見てください。同梱する TOH-Shell の DLL は、TownOfHost-Shell リポジトリの Android 用ビルドで作り、
`build-android/apk-assets/plugins/` に置きます（このフォルダーはリポジトリに入れていません）。

- `tools/AndroidDotnetPatch`・`tools/InteropWbPatch`：APK に同梱している BepInEx / .NET のファイルへの変更を、元のファイルから再現する道具です。

## ライセンス / License

GNU General Public License v3.0（[`LICENSE`](LICENSE)）。同梱している第三者ソフトウェアはそれぞれのライセンスに従います。
