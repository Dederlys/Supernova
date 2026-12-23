#!/usr/bin/env python3
"""Publishes one version of a catalog entry, from DLL to signed catalog.

The steps, in order; nothing is written before the checks of step 1 pass:

  1. checks: the catalog repository is clean and level with its remote, the entry exists, the
     version is new, the files exist and differ between editions, gh is signed in;
  2. a GitHub release `<id>-<version>` in the catalog repository carries the files
     (an existing release is reused when its files are the same, so a failed run can be repeated);
  3. every published file is downloaded again, without credentials, and compared;
  4. `catalog.py add`, `check`, `sign`, `verify`;
  5. commit, and with --push: push, then wait until the public address serves the signed bytes.

Examples:

  publish.py --catalog-repo ..\\SupernovaCatalog --key ..\\keys\\catalog.pem \\
      --id projetmogus --version 0.1.14 --notes notes.md \\
      --requires reactor 2.5.1-ci.435-supernova.2 --requires miraapi 0.6.1 \\
      --edition og OG bin\\IA\\ProjetMogus.dll --edition starlight Starlight bin\\Artistes\\ProjetMogus.dll

  publish.py --catalog-repo ..\\SupernovaCatalog --key ..\\keys\\catalog.pem \\
      --id miraapi --version 0.6.2 --notes notes.md --dll MiraAPI.dll

Needs git, curl and the GitHub CLI (`--gh`, or `gh` on the PATH), and `cryptography` for the signature.
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
CATALOG_TOOL = os.path.join(HERE, "catalog.py")


def fail(message):
    sys.exit(f"publish: {message}")


def run(command, cwd=None, check=True):
    result = subprocess.run(command, cwd=cwd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and result.returncode != 0:
        fail(f"{' '.join(command[:3])}… failed:\n{(result.stderr or result.stdout).strip()}")
    return result


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def fetch(url):
    """The bytes behind a public URL, without credentials. curl, so that the system's certificates are used."""
    result = subprocess.run(["curl", "-sSL", "--fail", "--max-time", "120", url], capture_output=True)
    return result.stdout if result.returncode == 0 else None


def names_version(path, version):
    data = open(path, "rb").read()
    return version.encode("utf-16-le") in data or version.encode("ascii") in data


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--catalog-repo", required=True, help="local clone of the catalog repository")
    parser.add_argument("--key", required=True, help="private key of the catalog (never inside a repository)")
    parser.add_argument("--pubkey", default=os.path.join(os.path.dirname(HERE), "catalog-key.pub"))
    parser.add_argument("--gh", default=os.environ.get("GH", "gh"), help="GitHub CLI executable")
    parser.add_argument("--id", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--dll", help="the file of a version without editions")
    parser.add_argument("--edition", action="append", nargs=3, metavar=("ID", "NAME", "DLL"), default=[])
    parser.add_argument("--requires", action="append", nargs=2, metavar=("ID", "VERSION"), default=[])
    parser.add_argument("--min-launcher", type=int, default=0)
    parser.add_argument("--notes", required=True, help="text of the release (Markdown file)")
    parser.add_argument("--title", help="title of the release")
    parser.add_argument("--attach", action="append", default=[], help="another file for the release, such as a patch")
    parser.add_argument("--message", help="file holding the commit message (default: a short generated one)")
    parser.add_argument("--push", action="store_true", help="push the catalog once it is signed")
    parser.add_argument("--dry-run", action="store_true", help="stop after the checks of step 1")
    args = parser.parse_args()

    repo = os.path.abspath(args.catalog_repo)
    catalog_path = os.path.join(repo, "catalog.json")
    if bool(args.dll) == bool(args.edition):
        fail("give either --dll or one --edition per edition")

    # 1. checks
    for path in [catalog_path, args.key, args.pubkey, args.notes] + args.attach + ([args.message] if args.message else []):
        if not os.path.isfile(path):
            fail(f"{path} not found")
    key_dir = os.path.dirname(os.path.abspath(args.key))
    if run(["git", "rev-parse", "--is-inside-work-tree"], cwd=key_dir, check=False).returncode == 0:
        fail(f"the private key lies inside a git repository ({key_dir}); move it out")
    if run(["git", "status", "--porcelain"], cwd=repo).stdout.strip():
        fail("the catalog repository has uncommitted changes")
    branch = run(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=repo).stdout.strip()
    run(["git", "fetch", "--quiet", "origin", branch], cwd=repo)
    if run(["git", "rev-parse", "HEAD"], cwd=repo).stdout != run(["git", "rev-parse", f"origin/{branch}"], cwd=repo).stdout:
        fail(f"the catalog repository is not level with origin/{branch}")
    remote = run(["git", "remote", "get-url", "origin"], cwd=repo).stdout.strip()
    match = re.search(r"github\.com[:/]([^/]+/[^/]+?)(?:\.git)?$", remote)
    if not match:
        fail(f"origin is not a GitHub repository: {remote}")
    slug = match.group(1)

    catalog = json.load(open(catalog_path, encoding="utf-8"))
    entry = next((e for e in catalog.get("entries", []) if e.get("id") == args.id), None)
    if entry is None:
        fail(f"no entry '{args.id}' in the catalog; create it first with catalog.py entry")
    if any(v.get("version") == args.version for v in entry.get("versions", [])):
        fail(f"{args.id} {args.version} is already in the catalog")
    known = {e["id"]: [v["version"] for v in e.get("versions", [])] for e in catalog["entries"]}
    for required_id, required_version in args.requires:
        if required_version not in known.get(required_id, []):
            fail(f"requirement {required_id} {required_version} is not in the catalog; publish it first")

    stem, extension = os.path.splitext(entry["file"])
    if args.dll:
        builds = [(None, None, args.dll, entry["file"])]
    else:
        builds = [(eid, name, dll, f"{stem}-{re.sub(r'[^A-Za-z0-9]+', '', name) or eid}{extension}")
                  for eid, name, dll in args.edition]
    for _, _, dll, _ in builds:
        if not os.path.isfile(dll):
            fail(f"{dll} not found")
    hashes = [sha256_of(dll) for _, _, dll, _ in builds]
    if len(set(hashes)) != len(hashes):
        fail("two editions are the same file")
    if len({asset for _, _, _, asset in builds}) != len(builds) or len({b[0] for b in builds}) != len(builds):
        fail("two editions share an id or a file name")
    for _, name, dll, _ in builds:
        if not names_version(dll, args.version):
            print(f"warning: {dll} does not contain the text '{args.version}'; check that it is this version")
    if run([args.gh, "auth", "status"], check=False).returncode != 0:
        fail("the GitHub CLI is not signed in (gh auth login)")

    tag = f"{args.id}-{args.version}"
    base = f"https://github.com/{slug}/releases/download/{tag}"
    print(f"{args.id} {args.version}: release {tag} in {slug}")
    for (eid, name, dll, asset), digest in zip(builds, hashes):
        print(f"  {asset}  {os.path.getsize(dll)} bytes  sha256 {digest[:16]}  {('edition ' + eid) if eid else ''}")
    if args.dry_run:
        print("dry run: checks passed, nothing was published")
        return

    # 2. release
    stage = tempfile.mkdtemp(prefix="supernova-publish-")
    try:
        staged = []
        for _, _, dll, asset in builds:
            staged.append(shutil.copyfile(dll, os.path.join(stage, asset)))
        for extra in args.attach:
            staged.append(shutil.copyfile(extra, os.path.join(stage, os.path.basename(extra))))
        if run([args.gh, "release", "view", tag, "--repo", slug], check=False).returncode == 0:
            print(f"release {tag} exists already; its files are compared below")
        else:
            title = args.title or f"{entry.get('name', args.id)} {args.version}"
            latest = "true" if entry.get("type") == "mod" else "false"
            run([args.gh, "release", "create", tag, *staged, "--repo", slug, "--title", title,
                 "--notes-file", args.notes, f"--latest={latest}"])
            print(f"release {tag} created")
    finally:
        shutil.rmtree(stage, ignore_errors=True)

    # 3. what the public address serves
    for (_, _, dll, asset), digest in zip(builds, hashes):
        served = None
        for _ in range(6):
            served = fetch(f"{base}/{asset}")
            if served is not None:
                break
            time.sleep(5)
        if served is None:
            fail(f"{base}/{asset} cannot be downloaded")
        if hashlib.sha256(served).hexdigest() != digest:
            fail(f"{base}/{asset} serves another file than {dll}; the catalog was not changed")
    print("published files downloaded again: identical")

    # 4. catalog
    add = [sys.executable, CATALOG_TOOL, "add", catalog_path, "--id", args.id, "--version", args.version]
    if args.min_launcher:
        add += ["--min-launcher", str(args.min_launcher)]
    for required in args.requires:
        add += ["--requires", *required]
    for eid, name, dll, asset in builds:
        add += ["--edition", eid, name, dll, f"{base}/{asset}"] if eid else ["--dll", dll, "--url", f"{base}/{asset}"]
    run(add)
    run([sys.executable, CATALOG_TOOL, "check", catalog_path])
    run([sys.executable, CATALOG_TOOL, "sign", catalog_path, "--key", args.key])
    run([sys.executable, CATALOG_TOOL, "verify", catalog_path, "--pubkey", args.pubkey])
    print("catalog updated, signed, signature verified with the launcher's public key")

    # 5. commit and push
    run(["git", "add", "catalog.json", "catalog.json.sig"], cwd=repo)
    if args.message:
        run(["git", "commit", "--quiet", "-F", os.path.abspath(args.message)], cwd=repo)
    else:
        editions = ", ".join(name for _, name, _, _ in builds if name)
        run(["git", "commit", "--quiet", "-m", f"{entry.get('name', args.id)} {args.version}" + (f" ({editions})" if editions else "")], cwd=repo)
    print("committed: " + run(["git", "log", "--format=%h %s", "-1"], cwd=repo).stdout.strip())
    if not args.push:
        print("not pushed (no --push): the launcher sees nothing until the catalog repository is pushed")
        return
    run(["git", "push", "--quiet", "origin", branch], cwd=repo)
    raw = f"https://raw.githubusercontent.com/{slug}/{branch}"
    local = [open(os.path.join(repo, name), "rb").read() for name in ("catalog.json", "catalog.json.sig")]
    for _ in range(40):
        if [fetch(f"{raw}/catalog.json"), fetch(f"{raw}/catalog.json.sig")] == local:
            print(f"pushed; {raw}/catalog.json serves the signed catalog")
            return
        time.sleep(10)
    fail(f"pushed, but {raw}/catalog.json does not serve the new catalog yet; check again in a few minutes")


if __name__ == "__main__":
    main()
