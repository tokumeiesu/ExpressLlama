#!/usr/bin/env python3
"""Generate manifest.json consumed by ExpressLlama's GitHub Releases self-updater."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
from pathlib import Path
from typing import Any


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def load_existing(path: Path) -> dict[str, Any]:
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return {
        "schema": 1,
        "updatedAt": "",
        "signerSha256": "",
        "app": None,
        "engines": {},
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument(
        "--kind",
        choices=["app", "engine-snapdragon", "engine-vulkan", "engine-linux", "engine-sd"],
        required=True,
    )
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--download-url", required=True)
    parser.add_argument("--signer-sha256", default="")
    parser.add_argument("--channel", choices=["stable", "nightly"], default="nightly")
    parser.add_argument("--llama-tag", default="")
    parser.add_argument("--llama-build", type=int, default=0)
    parser.add_argument("--page-size-16k", action="store_true")
    parser.add_argument("--capabilities-json", type=Path, default=None)
    parser.add_argument("--notes", default="")
    args = parser.parse_args()

    manifest = load_existing(args.manifest)
    now = dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    manifest["schema"] = 1
    manifest["updatedAt"] = now
    if args.signer_sha256:
        manifest["signerSha256"] = args.signer_sha256.lower().replace(":", "")

    entry: dict[str, Any] = {
        "versionName": args.version_name,
        "versionCode": args.version_code,
        "downloadUrl": args.download_url,
        "sha256": sha256_file(args.apk),
        "sizeBytes": args.apk.stat().st_size,
        "publishedAt": now,
        "channel": args.channel,
        "notes": args.notes,
    }

    if args.kind == "app":
        manifest["app"] = entry
    else:
        variant = args.kind.removeprefix("engine-")
        entry["variant"] = variant
        entry["packageName"] = f"io.github.tokumeiesu.expressllama.engine.{variant}"
        entry["llamaTag"] = args.llama_tag or args.version_name
        entry["llamaBuild"] = args.llama_build or args.version_code
        entry["pageSize16kAligned"] = args.page_size_16k
        if args.capabilities_json and args.capabilities_json.is_file():
            caps = json.loads(args.capabilities_json.read_text(encoding="utf-8"))
            entry["capabilities"] = {
                "speculativeTypes": caps.get("speculativeTypes", []),
                "supportedFlags": caps.get("supportedFlags", []),
            }
        manifest.setdefault("engines", {})[variant] = entry

    args.manifest.parent.mkdir(parents=True, exist_ok=True)
    args.manifest.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Updated {args.manifest} for {args.kind} ({args.version_name})")


if __name__ == "__main__":
    main()
