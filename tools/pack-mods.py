"""Stages the DLLs the launcher APK carries, with the identity files it reads.

Writes into build-android/apk-assets/ (picked up by fusionApp/build.gradle.kts):

  plugins/<mod>.dll  + <mod>.dll.properties   the mod of a catalog entry (ModStore)
  libs/<lib>.dll     + <lib>.dll.properties   libraries every mod may need, such as
                                              Reactor and MiraAPI (PluginInstaller)

Each .properties file holds version, sha256 and size; the launcher compares them with
what it installed last and only rewrites a DLL whose identity changed.

Usage:
  python pack-mods.py --mod ProjetMogus.dll=0.1.13 --lib Reactor.dll=2.5.1-ci.435 ...
Each value is <path to dll>=<version>.
"""
import argparse
import hashlib
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "build-android" / "apk-assets"


def stage(kind, spec):
    path_text, _, version = spec.rpartition("=")
    if not path_text or not version:
        sys.exit(f"expected <path>=<version>, got: {spec}")
    source = Path(path_text)
    if not source.is_file():
        sys.exit(f"missing file: {source}")
    target_dir = ASSETS / kind
    target_dir.mkdir(parents=True, exist_ok=True)
    target = target_dir / source.name
    shutil.copyfile(source, target)
    data = target.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    (target_dir / (source.name + ".properties")).write_text(
        f"version={version}\nsha256={digest}\nsize={len(data)}\n", encoding="utf-8", newline="\n"
    )
    print(f"{kind}/{source.name}  {version}  {len(data)} bytes  {digest[:16]}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--mod", action="append", default=[], metavar="DLL=VERSION")
    parser.add_argument("--lib", action="append", default=[], metavar="DLL=VERSION")
    parser.add_argument("--clean", action="store_true", help="empty plugins/ and libs/ first")
    args = parser.parse_args()
    if args.clean:
        for kind in ("plugins", "libs"):
            shutil.rmtree(ASSETS / kind, ignore_errors=True)
    for spec in args.mod:
        stage("plugins", spec)
    for spec in args.lib:
        stage("libs", spec)


if __name__ == "__main__":
    main()
