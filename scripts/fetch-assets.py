#!/usr/bin/env python3
"""Populate the Minecraft asset directory over HTTPS.

ForgeGradle 2.1 fetches game assets over plain HTTP, and the asset CDN now
rejects some of those requests. This script downloads the asset index for the
version ForgeGradle resolved and fetches every missing object over HTTPS in
parallel, so client runs do not depend on the legacy HTTP path.

Usage: python3 scripts/fetch-assets.py [assets_dir]
       (default: run/assets)
"""

import json
import os
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE_URLS = (
    "https://resources.download.minecraft.net",
    "https://resources.download.minecraft.gov",
)
GRADLE_USER_HOME = os.environ.get("GRADLE_USER_HOME",
                                  os.path.expanduser("~/.gradle"))
MC_CACHE = os.path.join(GRADLE_USER_HOME, "caches", "minecraft")
WORKERS = 16

ASSETS_DIR = None


def find_asset_index_url():
    """Scan the ForgeGradle cache for the version JSON's asset index URL."""
    hits = []
    for root, _, files in os.walk(MC_CACHE):
        for name in files:
            if not name.endswith(".json"):
                continue
            path = os.path.join(root, name)
            try:
                with open(path) as handle:
                    data = json.load(handle)
                url = data.get("assetIndex", {}).get("url")
            except (OSError, ValueError):
                continue
            if url:
                hits.append((path, url))
    if not hits:
        raise SystemExit("error: no version JSON with an asset index found "
                         "in %s; run a gradle task that resolves the client "
                         "version first" % MC_CACHE)
    return hits[0][1]


def fetch(digest):
    objects_dir = os.path.join(ASSETS_DIR, "objects", digest[:2])
    target = os.path.join(objects_dir, digest)
    if os.path.exists(target) and os.path.getsize(target) > 0:
        return None
    # The asset CDN serves objects at <index base>/<hash[:2]>/<hash>.
    for base in BASE_URLS:
        try:
            request = urllib.request.Request(
                base + "/" + digest[:2] + "/" + digest)
            with urllib.request.urlopen(request, timeout=60) as response:
                body = response.read()
            break
        except OSError:
            if base is BASE_URLS[-1]:
                raise
    os.makedirs(objects_dir, exist_ok=True)
    tmp = target + ".tmp"
    with open(tmp, "wb") as handle:
        handle.write(body)
    os.replace(tmp, target)
    return None


def fetch_safe(digest):
    try:
        return fetch(digest)
    except Exception as error:  # report every failure, never abort the batch
        return "%s: %s" % (digest, error)


def main():
    global ASSETS_DIR
    ASSETS_DIR = sys.argv[1] if len(sys.argv) > 1 else os.path.join("run", "assets")

    index_url = find_asset_index_url()
    print("asset index: %s" % index_url)
    with urllib.request.urlopen(index_url, timeout=60) as response:
        index = json.load(response)

    digests = sorted({entry["hash"] for entry in index.get("objects", {}).values()})
    print("%d unique objects for index %s" % (len(digests), index.get("virtual", "")))

    failures = []
    with ThreadPoolExecutor(max_workers=WORKERS) as pool:
        for error in pool.map(fetch_safe, digests):
            if error is not None:
                failures.append(error)

    if failures:
        print("%d downloads failed, first few:" % len(failures))
        for error in failures[:10]:
            print("  %s" % error)
        raise SystemExit(1)
    print("all assets present in %s" % ASSETS_DIR)


if __name__ == "__main__":
    main()
