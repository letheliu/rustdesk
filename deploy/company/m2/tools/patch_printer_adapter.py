#!/usr/bin/env python3
"""Align the prebuilt printer_driver_adapter.dll with the fork's custom client key.

`printer_driver_adapter.dll` is downloaded prebuilt from the upstream release. It
was compiled from RustDesk sources with the upstream custom client public key
baked in, reads `custom.txt` next to the exe itself, and calls `exit(3)` when the
signature does not verify with that key. That kills the `--server` process a few
tens of milliseconds after start whenever a fork-signed `custom.txt` is present.

The fork pins its own public key in `src/common.rs` (`const KEY` inside
`read_custom_client`), so replace the DLL's baked-in upstream key with the fork's
key at build time.
"""
import argparse
import re
from pathlib import Path

UPSTREAM_KEY = "5Qbwsde3unUcJBtrx9ZkvUmwFNoExHzpryHuPUdqlWM="
KEY_RE = re.compile(r'const KEY: &str = "([A-Za-z0-9+/]{43}=)";')


def read_fork_key(common_rs: Path) -> str:
    keys = KEY_RE.findall(common_rs.read_text(encoding="utf-8"))
    if len(keys) != 1:
        raise SystemExit(f"expected one const KEY in {common_rs}, found {len(keys)}")
    return keys[0]


def patch_dll(dll: Path, fork_key: str) -> str:
    if len(fork_key) != len(UPSTREAM_KEY):
        raise SystemExit(f"unexpected fork key length: {len(fork_key)}")
    data = dll.read_bytes()
    if fork_key.encode("ascii") in data:
        return "already aligned"
    upstream = UPSTREAM_KEY.encode("ascii")
    count = data.count(upstream)
    if count != 1:
        raise SystemExit(f"expected one upstream key in {dll}, found {count}")
    dll.write_bytes(data.replace(upstream, fork_key.encode("ascii"), 1))
    return "patched"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dll", required=True)
    parser.add_argument("--common-rs", default="src/common.rs")
    args = parser.parse_args()
    dll = Path(args.dll)
    if not dll.is_file():
        print(f"{dll} not found, skipping")
        return 0
    fork_key = read_fork_key(Path(args.common_rs))
    print(f"{dll}: {patch_dll(dll, fork_key)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
