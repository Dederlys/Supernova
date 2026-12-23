"""Stages the plugins the launcher APK carries itself, with the identity files it reads.

Writes into build-android/apk-assets/libs/ (picked up by fusionApp/build.gradle.kts):

  libs/<plugin>.dll + <plugin>.dll.properties   the launcher's own plugins (SupernovaAuth)

Mods and the libraries they require (Reactor, MiraAPI) are not in the APK: the launcher
downloads them from the catalog (tools/catalog.py).

Each .properties file holds version, sha256 and size; the launcher compares them with what it
installed last and only rewrites a DLL whose identity changed.

Usage:
  python pack-mods.py --clean --lib SupernovaAuth.dll=0.1.0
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
    parser.add_argument("--lib", action="append", default=[], metavar="DLL=VERSION")
    parser.add_argument("--clean", action="store_true", help="empty the staging directory first")
    args = parser.parse_args()
    if args.clean:
        # plugins/ is where earlier versions staged a mod; nothing goes there any more.
        for kind in ("plugins", "libs", "mods"):
            shutil.rmtree(ASSETS / kind, ignore_errors=True)
    for spec in args.lib:
        stage("libs", spec)


if __name__ == "__main__":
    main()
