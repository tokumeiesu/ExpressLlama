#!/usr/bin/env python3
"""Extract speculative decoding types and CLI flags directly from llama.cpp sources.

Used automatically during GitHub Actions engine syncs so future llama.cpp releases
advertise newly added speculative algorithms (draft-*, ngram-*) and auxiliary/memory
flags (--fit*, --moe-cache-*, --lora*, --mmproj, etc.) in both engine APK assets and
release manifest.json without requiring hardcoded app updates.

Usage:
  python3 scripts/extract_llama_capabilities.py --spec-cpp <path> --arg-cpp <path> --out <capabilities.json>
  python3 scripts/extract_llama_capabilities.py --src-dir <llama-cpp-src> --out <capabilities.json>
"""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path

SPEC_MAP_ENTRY_RE = re.compile(r'\{\s*"((?:draft|ngram)-[a-z0-9-]+)"\s*,\s*COMMON_SPECULATIVE_TYPE_')
FLAG_LITERAL_RE = re.compile(r'"(--[a-z][a-z0-9-]*|-[a-zA-Z]{1,5})"')


def extract_spec_types(spec_text: str) -> list[str]:
    found: list[str] = []
    seen: set[str] = set()
    for match in SPEC_MAP_ENTRY_RE.finditer(spec_text):
        val = match.group(1).lower()
        if val not in seen:
            seen.add(val)
            found.append(val)
    return found


def extract_cli_flags(arg_text: str) -> list[str]:
    # Extract option literals declared inside common_arg({...}) initializer lists.
    found: set[str] = set()
    for block in re.finditer(r'common_arg\s*\(\s*\{([^}]*)\}', arg_text):
        for flag in FLAG_LITERAL_RE.findall(block.group(1)):
            found.add(flag.lower())
    # Fallback regex in case formatting changes in a future llama.cpp release.
    if not found:
        for flag in FLAG_LITERAL_RE.findall(arg_text):
            found.add(flag.lower())
    return sorted(found)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--src-dir", type=Path, help="Path to ggml-org/llama.cpp checkout")
    parser.add_argument("--spec-cpp", type=Path, help="Path to common/speculative.cpp")
    parser.add_argument("--arg-cpp", type=Path, help="Path to common/arg.cpp")
    parser.add_argument("--llama-tag", default="", help="Optional llama.cpp tag")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()

    spec_path = args.spec_cpp or (args.src_dir / "common" / "speculative.cpp" if args.src_dir else None)
    arg_path = args.arg_cpp or (args.src_dir / "common" / "arg.cpp" if args.src_dir else None)

    spec_types: list[str] = []
    flags: list[str] = []

    if spec_path and spec_path.is_file():
        spec_types = extract_spec_types(spec_path.read_text(encoding="utf-8", errors="ignore"))
    if arg_path and arg_path.is_file():
        flags = extract_cli_flags(arg_path.read_text(encoding="utf-8", errors="ignore"))

    payload = {
        "schema": 1,
        "llamaTag": args.llama_tag,
        "speculativeTypes": spec_types,
        "supportedFlags": flags,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Extracted {len(spec_types)} specTypes and {len(flags)} flags -> {args.out}")


if __name__ == "__main__":
    main()
