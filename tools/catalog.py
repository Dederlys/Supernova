"""Builds, checks and signs the catalog of mods the Supernova launcher reads.

The catalog is one JSON file (format: Android/Launcher/.../mods/ModCatalog.java) and its
signature, <catalog>.sig. The launcher fetches both, checks the signature with the public key it
was built with, then downloads each DLL from the URL the catalog gives and checks its SHA-256.

  catalog.py init   catalog.json
  catalog.py entry  catalog.json --id miraapi --type support --name MiraAPI --file MiraAPI.dll
  catalog.py entry  catalog.json --id projetmogus --type mod --name "Projet Mogus" \
                    --file ProjetMogus.dll --summary fr "..." --summary en "..."
  catalog.py add    catalog.json --id miraapi --version 0.6.1 --dll MiraAPI.dll --url https://...
  catalog.py add    catalog.json --id projetmogus --version 0.1.13 \
                    --requires reactor 2.5.1-ci.435-supernova.2 --requires miraapi 0.6.1 \
                    --edition og OG path\to\ProjetMogus.dll https://... \
                    --edition starlight Starlight path\to\ProjetMogus.dll https://...
  catalog.py remove catalog.json --id projetmogus --version 0.1.12
  catalog.py set    catalog.json --min-launcher 5 --launcher-url https://...
  catalog.py check  catalog.json [--fetch]
  catalog.py keygen private.pem            (once; keep private.pem out of every repository)
  catalog.py pubkey private.pem            (the value of -PlauncherCatalogKey)
  catalog.py sign   catalog.json --key private.pem
  catalog.py verify catalog.json --pubkey <base64 or file>

`add` reads the DLL to record its SHA-256 and size; the URL is where that same file is published.
`check --fetch` downloads every URL and compares, which is the check to run before pushing.
The file is written with LF line ends and the signature covers its exact bytes: the repository
that holds it must not convert line ends (.gitattributes: `* -text`).
"""
import argparse
import base64
import hashlib
import json
import re
import sys
import urllib.request
from pathlib import Path

SCHEMA = 2
ID = re.compile(r"[a-z0-9][a-z0-9_-]{0,31}")
FILE = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,63}\.dll")
VERSION = re.compile(r"[0-9A-Za-z][0-9A-Za-z.+_-]{0,47}")
SHA256 = re.compile(r"[0-9a-f]{64}")


def fail(message):
    sys.exit(f"catalog.py: {message}")


def load(path):
    try:
        catalog = json.loads(Path(path).read_text(encoding="utf-8"))
    except FileNotFoundError:
        fail(f"{path} does not exist (create it with: init)")
    if catalog.get("schema") != SCHEMA:
        fail(f"{path} has schema {catalog.get('schema')}, this tool writes {SCHEMA}")
    return catalog


def save(path, catalog):
    text = json.dumps(catalog, ensure_ascii=False, indent=2) + "\n"
    Path(path).write_bytes(text.encode("utf-8"))
    signature = Path(str(path) + ".sig")
    if signature.exists():
        signature.unlink()
        print(f"{signature.name} removed: the catalog changed, sign it again")


def find(catalog, entry_id):
    for entry in catalog["entries"]:
        if entry["id"] == entry_id:
            return entry
    fail(f"no entry '{entry_id}' (create it with: entry)")


def version_key(version):
    """Same order as the launcher (mods/Versions.java): numeric parts as numbers."""
    return [(0, int(part), "") if part.isdigit() else (1, 0, part) for part in re.split(r"[.\-+]", version)]


def describe(path, url):
    if not url.lower().startswith(("https://", "http://")):
        fail(f"not a URL: {url}")
    data = Path(path).read_bytes()
    return {"url": url, "sha256": hashlib.sha256(data).hexdigest(), "size": len(data)}


def cmd_init(args):
    if Path(args.catalog).exists():
        fail(f"{args.catalog} already exists")
    save(args.catalog, {"schema": SCHEMA, "entries": []})
    print(f"{args.catalog} created")


def cmd_entry(args):
    catalog = load(args.catalog)
    if not ID.fullmatch(args.id):
        fail(f"bad id: {args.id}")
    entry = next((e for e in catalog["entries"] if e["id"] == args.id), None)
    if entry is None:
        if not args.file or not args.type:
            fail("a new entry needs --type and --file")
        entry = {"id": args.id, "type": args.type, "file": args.file, "versions": []}
        catalog["entries"].append(entry)
    if args.type:
        entry["type"] = args.type
    if args.file:
        if not FILE.fullmatch(args.file):
            fail(f"bad file name: {args.file}")
        entry["file"] = args.file
    if args.name:
        entry["name"] = args.name
    for language, text in args.summary or []:
        entry.setdefault("summary", {})[language] = text
    catalog["entries"] = [reorder(e) for e in catalog["entries"]]
    save(args.catalog, catalog)
    print(f"entry {args.id}: {entry['type']}, {entry['file']}")


def reorder(entry):
    keys = ["id", "type", "name", "file", "summary", "versions"]
    return {k: entry[k] for k in keys if k in entry}


def cmd_add(args):
    catalog = load(args.catalog)
    entry = find(catalog, args.id)
    if not VERSION.fullmatch(args.version):
        fail(f"bad version: {args.version}")
    release = {"version": args.version}
    if args.min_launcher:
        release["minLauncher"] = args.min_launcher
    if args.requires:
        release["requires"] = {}
        for dependency, version in args.requires:
            if not ID.fullmatch(dependency) or not VERSION.fullmatch(version):
                fail(f"bad requirement: {dependency} {version}")
            release["requires"][dependency] = version
    if args.edition:
        if args.dll or args.url:
            fail("give either --dll/--url or --edition, not both")
        release["editions"] = []
        for edition, name, path, url in args.edition:
            if not ID.fullmatch(edition):
                fail(f"bad edition id: {edition}")
            release["editions"].append({"id": edition, "name": name, **describe(path, url)})
        hashes = [e["sha256"] for e in release["editions"]]
        if len(set(hashes)) != len(hashes):
            fail("two editions are the same file: each edition must be its own DLL")
    else:
        if not args.dll or not args.url:
            fail("give --dll and --url, or one --edition per edition")
        release.update(describe(args.dll, args.url))
    entry["versions"] = [r for r in entry["versions"] if r["version"] != args.version] + [release]
    entry["versions"].sort(key=lambda r: version_key(r["version"]), reverse=True)
    save(args.catalog, catalog)
    builds = release.get("editions") or [release]
    for build in builds:
        print(f"{args.id} {args.version} {build.get('id', '')}: {build['size']} bytes, sha256 {build['sha256'][:16]}")


def cmd_remove(args):
    catalog = load(args.catalog)
    entry = find(catalog, args.id)
    kept = [r for r in entry["versions"] if r["version"] != args.version]
    if len(kept) == len(entry["versions"]):
        fail(f"{args.id} has no version {args.version}")
    entry["versions"] = kept
    save(args.catalog, catalog)
    print(f"{args.id} {args.version} removed")


def cmd_set(args):
    catalog = load(args.catalog)
    if args.min_launcher is not None:
        catalog["minLauncher"] = args.min_launcher
    if args.launcher_url is not None:
        catalog["launcherUrl"] = args.launcher_url
    ordered = {k: catalog[k] for k in ["schema", "minLauncher", "launcherUrl", "entries"] if k in catalog}
    save(args.catalog, ordered)
    print(f"minLauncher={ordered.get('minLauncher', 0)} launcherUrl={ordered.get('launcherUrl', '')}")


def builds_of(release):
    return release.get("editions") or [release]


def problems(catalog):
    """Everything the launcher would refuse or could not resolve."""
    found = []
    ids = {}
    for entry in catalog["entries"]:
        label = entry.get("id", "?")
        if not ID.fullmatch(entry.get("id", "")):
            found.append(f"{label}: bad id")
        if entry.get("id") in ids:
            found.append(f"{label}: listed twice")
        ids[entry.get("id")] = entry
        if entry.get("type") not in ("mod", "support"):
            found.append(f"{label}: type must be mod or support")
        if not FILE.fullmatch(entry.get("file", "")):
            found.append(f"{label}: bad file name")
    files = [e.get("file") for e in catalog["entries"]]
    for name in sorted({f for f in files if files.count(f) > 1}):
        found.append(f"{name}: used by two entries, they would overwrite each other in plugins/")
    for entry in catalog["entries"]:
        seen = set()
        for release in entry.get("versions", []):
            label = f"{entry.get('id')} {release.get('version', '?')}"
            if not VERSION.fullmatch(release.get("version", "")):
                found.append(f"{label}: bad version")
            if release.get("version") in seen:
                found.append(f"{label}: listed twice")
            seen.add(release.get("version"))
            if entry.get("type") == "support" and "editions" in release:
                found.append(f"{label}: a support library has no editions")
            for build in builds_of(release):
                if not SHA256.fullmatch(build.get("sha256", "")):
                    found.append(f"{label}: bad sha256")
                if not build.get("url", "").lower().startswith("https://"):
                    found.append(f"{label}: {build.get('url')} is not https (a release launcher refuses it)")
            for dependency, version in release.get("requires", {}).items():
                target = ids.get(dependency)
                if target is None or target.get("type") != "support":
                    found.append(f"{label}: requires {dependency}, which is not a support entry")
                elif version not in [r["version"] for r in target.get("versions", [])]:
                    found.append(f"{label}: requires {dependency} {version}, which the catalog does not have")
    return found


def cmd_check(args):
    catalog = load(args.catalog)
    found = problems(catalog)
    if args.fetch:
        for entry in catalog["entries"]:
            for release in entry.get("versions", []):
                for build in builds_of(release):
                    label = f"{entry['id']} {release['version']} {build.get('id', '')}".strip()
                    try:
                        with urllib.request.urlopen(build["url"], timeout=60) as response:
                            data = response.read()
                    except Exception as error:  # noqa: BLE001 - any failure is the finding
                        found.append(f"{label}: {build['url']} cannot be fetched ({error})")
                        continue
                    if hashlib.sha256(data).hexdigest() != build["sha256"] or len(data) != build.get("size", len(data)):
                        found.append(f"{label}: {build['url']} serves another file than the one recorded")
                    else:
                        print(f"ok  {label}  {len(data)} bytes")
    for line in found:
        print(f"PROBLEM  {line}")
    mods = [e for e in catalog["entries"] if e.get("type") == "mod"]
    print(f"{len(catalog['entries'])} entries ({len(mods)} mods), {len(found)} problem(s)")
    if found:
        sys.exit(1)


def crypto():
    try:
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec
    except ImportError:
        fail("signing needs the 'cryptography' package: python -m pip install cryptography")
    return hashes, serialization, ec


def public_base64(private_key, serialization):
    der = private_key.public_key().public_bytes(
        serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    return base64.b64encode(der).decode("ascii")


def load_private(path, serialization):
    return serialization.load_pem_private_key(Path(path).read_bytes(), password=None)


def cmd_keygen(args):
    hashes, serialization, ec = crypto()
    target = Path(args.key)
    if target.exists():
        fail(f"{target} already exists; a new key would lock out every launcher built with the old one")
    key = ec.generate_private_key(ec.SECP256R1())
    target.write_bytes(key.private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    print(f"private key written to {target}: keep it out of every repository, and keep a copy")
    print(f"public key: {public_base64(key, serialization)}")


def cmd_pubkey(args):
    hashes, serialization, ec = crypto()
    print(public_base64(load_private(args.key, serialization), serialization))


def cmd_sign(args):
    hashes, serialization, ec = crypto()
    catalog = load(args.catalog)
    found = problems(catalog)
    if found:
        fail("not signing a catalog with problems:\n  " + "\n  ".join(found))
    data = Path(args.catalog).read_bytes()
    if b"\r" in data:
        fail(f"{args.catalog} has CR line ends; write it with this tool")
    signature = load_private(args.key, serialization).sign(data, ec.ECDSA(hashes.SHA256()))
    target = Path(str(args.catalog) + ".sig")
    target.write_bytes(base64.b64encode(signature) + b"\n")
    print(f"{target} written ({len(data)} bytes signed)")


def cmd_verify(args):
    hashes, serialization, ec = crypto()
    from cryptography.exceptions import InvalidSignature
    value = args.pubkey
    if Path(value).is_file():
        value = Path(value).read_text(encoding="ascii").strip()
    key = serialization.load_der_public_key(base64.b64decode(value))
    signature = base64.b64decode(Path(str(args.catalog) + ".sig").read_text(encoding="ascii").strip())
    try:
        key.verify(signature, Path(args.catalog).read_bytes(), ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        fail("the signature does not match this catalog and this key")
    print("signature ok")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)

    p = commands.add_parser("init")
    p.add_argument("catalog")
    p.set_defaults(run=cmd_init)

    p = commands.add_parser("entry")
    p.add_argument("catalog")
    p.add_argument("--id", required=True)
    p.add_argument("--type", choices=["mod", "support"])
    p.add_argument("--name")
    p.add_argument("--file")
    p.add_argument("--summary", action="append", nargs=2, metavar=("LANGUAGE", "TEXT"))
    p.set_defaults(run=cmd_entry)

    p = commands.add_parser("add")
    p.add_argument("catalog")
    p.add_argument("--id", required=True)
    p.add_argument("--version", required=True)
    p.add_argument("--min-launcher", type=int, default=0)
    p.add_argument("--requires", action="append", nargs=2, metavar=("ID", "VERSION"))
    p.add_argument("--dll")
    p.add_argument("--url")
    p.add_argument("--edition", action="append", nargs=4, metavar=("ID", "NAME", "DLL", "URL"))
    p.set_defaults(run=cmd_add)

    p = commands.add_parser("remove")
    p.add_argument("catalog")
    p.add_argument("--id", required=True)
    p.add_argument("--version", required=True)
    p.set_defaults(run=cmd_remove)

    p = commands.add_parser("set")
    p.add_argument("catalog")
    p.add_argument("--min-launcher", type=int)
    p.add_argument("--launcher-url")
    p.set_defaults(run=cmd_set)

    p = commands.add_parser("check")
    p.add_argument("catalog")
    p.add_argument("--fetch", action="store_true", help="download every URL and compare with the catalog")
    p.set_defaults(run=cmd_check)

    p = commands.add_parser("keygen")
    p.add_argument("key")
    p.set_defaults(run=cmd_keygen)

    p = commands.add_parser("pubkey")
    p.add_argument("key")
    p.set_defaults(run=cmd_pubkey)

    p = commands.add_parser("sign")
    p.add_argument("catalog")
    p.add_argument("--key", required=True)
    p.set_defaults(run=cmd_sign)

    p = commands.add_parser("verify")
    p.add_argument("catalog")
    p.add_argument("--pubkey", required=True)
    p.set_defaults(run=cmd_verify)

    args = parser.parse_args()
    args.run(args)


if __name__ == "__main__":
    main()
