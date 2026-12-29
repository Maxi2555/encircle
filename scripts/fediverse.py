#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright 2026 The Encircle contributors
"""Builds the Fediverse data shipped with the app: which software an instance runs and which apps fit it.

    python3 scripts/fediverse.py OUT              run by Gradle: writes OUT/res/raw/*.txt and OUT/AndroidManifest.xml
    python3 scripts/fediverse.py --find-packages  looks up apps missing from fediverse/packages.txt

The sources are the git submodules in fediverse/. The client list names no Android packages, so those
are kept in fediverse/packages.txt. They come from the F-Droid index, or else from the build files in
the app's own repository.
"""
import http.client
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DATA = ROOT / "fediverse"
INSTANCES = DATA / "instances/data"
CLIENTS = DATA / "clients/README.md"
EXTRA = DATA / "extra-instances.txt"
PACKAGES = DATA / "packages.txt"
PACKAGES_HEADER = "# Android packages of the apps in the client list, one \"name: package…\" per line. Empty if none was found.\n"
FDROID = "https://f-droid.org/repo/index-v2.json"
BUILD_FILES = ["app/build.gradle.kts", "app/build.gradle", "android/app/build.gradle.kts", "android/app/build.gradle", "app.json"]

HOST = re.compile(r"(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z][a-z0-9-]*[a-z0-9]")
SOFTWARE = re.compile(r"[a-z0-9][a-z0-9._+-]*")
PACKAGE = re.compile(r"[A-Za-z]\w*(?:\.[A-Za-z]\w*)+")


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "encircle-data-update"})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=300) as response:
                return response.read().decode("utf-8")
        except urllib.error.HTTPError:
            raise
        except (OSError, http.client.HTTPException) as error:
            if attempt == 3:
                raise
            print(f"{url}: {error}, trying again", file=sys.stderr)


def read_instances():
    """Host to software, and software to the family whose clients it works with."""
    hosts = {}
    for row in json.loads((INSTANCES / "stats.ok.json").read_text("utf-8")):
        host, name = row["host"].lower(), ((row.get("software") or {}).get("name") or "").lower()
        if HOST.fullmatch(host) and SOFTWARE.fullmatch(name):
            hosts[host] = name
    for line in EXTRA.read_text("utf-8").splitlines():
        if line and not line.startswith("#"):
            host, name = line.split()
            hosts[host] = name
    groups = json.loads((INSTANCES / "software_taxonomy.json").read_text("utf-8"))["groups"]
    families = {m: g for g, v in groups.items() if v["type"] == "family" for m in v["members"]}
    return hosts, families


def repo_key(url):
    return re.sub(r"(\.git)?/*$", "", re.sub(r"^https?://(www\.)?", "", url.lower()))


def read_index():
    """(repository, package, app name) of every app on F-Droid."""
    apps = []
    for package, app in json.loads(fetch(FDROID))["packages"].items():
        meta = app["metadata"]
        if meta.get("sourceCode"):
            apps.append((repo_key(meta["sourceCode"]), package, meta.get("name", {}).get("en-US", "").lower()))
    return apps


def package_from_repo(key):
    if not key.startswith("github.com/") or key.count("/") != 2:
        return None
    for file in BUILD_FILES:
        try:
            text = fetch(f"https://raw.githubusercontent.com/{key.removeprefix('github.com/')}/HEAD/{file}")
        except urllib.error.HTTPError:
            continue
        found = re.search(r"""(?:\bapplicationId\s*=?\s*|"package"\s*:\s*)["']([\w.]+)["']""", text)
        if found:
            return found[1]
    return None


def packages_of(row, name, apps):
    linked = re.findall(r"play\.google\.com/store/apps/details\?id=([\w.]+)", row)
    repos = {repo_key(u) for u in re.findall(r"\]\((https?://[^)]+)\)", row)}
    found = set(linked) | {p for repo, p, _ in apps if repo in repos}
    if not found:
        # The repository moved to another owner: same repository name and same app name.
        names = {r.rsplit("/", 1)[-1] for r in repos}
        found = {p for repo, p, title in apps if repo.rsplit("/", 1)[-1] in names and title.startswith(name.lower())}
    if not found:
        found = {p for p in map(package_from_repo, sorted(repos)) if p}
    return sorted(p for p in found if PACKAGE.fullmatch(p))


def android_apps():
    """(name, software, table row) of every maintained Android app in the client list."""
    for row in CLIENTS.read_text("utf-8").split("### Unmaintained clients")[0].splitlines():
        cells = [c.strip() for c in row.strip().strip("|").split("|")]
        if len(cells) >= 4 and re.search(r"\bAndroid\b", cells[2]):
            name = re.search(r"\*\*(.+?)\*\*", cells[0])[1]
            yield name, [re.sub(r"\s", "", s.lower()) for s in cells[1].split(",")], row


def read_packages():
    lines = PACKAGES.read_text("utf-8").splitlines() if PACKAGES.exists() else []
    entries = (line.rsplit(":", 1) for line in lines if line and not line.startswith("#"))
    return {name: packages.split() for name, packages in entries}


def find_packages():
    packages = read_packages()
    missing = [(name, row) for name, _, row in android_apps() if not packages.get(name)]
    index = read_index() if missing else []
    for name, row in missing:
        packages[name] = packages_of(row, name, index)
        print(f"{name}: {', '.join(packages[name]) or 'no package found'}")
    lines = [f"{name}: {' '.join(found)}".rstrip() for name, found in sorted(packages.items(), key=lambda e: e[0].lower())]
    PACKAGES.write_text(PACKAGES_HEADER + "\n".join(lines) + "\n", "utf-8")


def read_clients(known):
    packages = read_packages()
    clients = {}
    for name, software, _ in android_apps():
        if name not in packages:
            print(f"warning: {name} is not in {PACKAGES.name}, run scripts/fediverse.py --find-packages", file=sys.stderr)
        software = [s for s in software if s in known]
        for package in packages.get(name, []) if software else []:
            if PACKAGE.fullmatch(package):
                clients[package] = software
    return clients


def generate(out):
    hosts, families = read_instances()
    if len(hosts) < 10_000:
        sys.exit(f"only {len(hosts)} instances, the source looks broken")
    clients = read_clients(set(hosts.values()) | set(families.values()))
    if len(clients) < 10:
        sys.exit(f"only {len(clients)} clients, the source looks broken")

    by_software = {}
    for host, name in hosts.items():
        by_software.setdefault(name, []).append(host)
    lines = []
    for name in sorted(by_software):
        lines.append(f"# {name} {families.get(name, name)}")
        lines += sorted(by_software[name])
    raw = out / "res/raw"
    raw.mkdir(parents=True, exist_ok=True)
    (raw / "fediverse_instances.txt").write_text("\n".join(lines) + "\n", "utf-8")
    (raw / "fediverse_clients.txt").write_text("".join(f"{p} {' '.join(s)}\n" for p, s in clients.items()), "utf-8")
    queries = "".join(f'        <package android:name="{p}" />\n' for p in sorted(clients))
    (out / "AndroidManifest.xml").write_text(
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
        f"    <queries>\n{queries}    </queries>\n</manifest>\n",
        "utf-8",
    )
    print(f"{len(hosts)} instances, {len(clients)} clients")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    if sys.argv[1] == "--find-packages":
        find_packages()
    else:
        generate(Path(sys.argv[1]))
