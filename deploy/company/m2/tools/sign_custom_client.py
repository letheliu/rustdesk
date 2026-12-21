#!/usr/bin/env python3
"""Sign the HHJC Desk custom client config into a RustDesk custom.txt."""
import argparse
import base64
import json
import sys
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

KEY_PLACEHOLDER = "__HBBS_KEY__"


def load_private_key(path: Path) -> Ed25519PrivateKey:
    key = serialization.load_pem_private_key(path.read_bytes(), password=None)
    if not isinstance(key, Ed25519PrivateKey):
        raise SystemExit(f"{path} is not an Ed25519 private key")
    return key


def public_key_b64(key: Ed25519PrivateKey) -> str:
    raw = key.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    return base64.b64encode(raw).decode("ascii")


def sign_config(config: dict, key: Ed25519PrivateKey) -> str:
    payload = json.dumps(
        config, ensure_ascii=False, separators=(",", ":"), sort_keys=True
    ).encode("utf-8")
    signature = key.sign(payload)
    return base64.b64encode(signature + payload).decode("ascii")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", required=True)
    parser.add_argument("--key", required=True, help="ed25519 private key PEM")
    parser.add_argument("--hbbs-key", default="", help="replaces __HBBS_KEY__ in the config")
    parser.add_argument("--out", required=True)
    parser.add_argument("--print-public-key", action="store_true")
    args = parser.parse_args()

    key = load_private_key(Path(args.key))
    if args.print_public_key:
        print(public_key_b64(key))

    text = Path(args.config).read_text(encoding="utf-8")
    if KEY_PLACEHOLDER in text:
        if not args.hbbs_key:
            print(
                "error: config contains __HBBS_KEY__ but --hbbs-key was not given",
                file=sys.stderr,
            )
            return 2
        text = text.replace(KEY_PLACEHOLDER, args.hbbs_key)

    config = json.loads(text)
    signed = sign_config(config, key)
    blob = base64.b64decode(signed)
    key.public_key().verify(blob[:64], blob[64:])

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(signed + "\n", encoding="ascii")
    print(f"wrote {args.out} ({len(signed)} chars)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
