#!/usr/bin/env python3
"""Tests for sign_custom_client.py."""
import base64
import json
import sys
import unittest
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

sys.path.insert(0, str(Path(__file__).resolve().parent))

from sign_custom_client import public_key_b64, sign_config  # noqa: E402

CONFIG = {
    "app-name": "HHJC Desk",
    "override-settings": {
        "custom-rendezvous-server": "desk.zoomer.top",
        "key": "test-hbbs-key=",
    },
}


class SignCustomClientTest(unittest.TestCase):
    def setUp(self):
        self.key = Ed25519PrivateKey.generate()

    def test_signature_verifies_and_payload_matches(self):
        signed = sign_config(CONFIG, self.key)
        blob = base64.b64decode(signed)
        signature, payload = blob[:64], blob[64:]
        self.key.public_key().verify(signature, payload)
        self.assertEqual(json.loads(payload), CONFIG)
        self.assertEqual(
            base64.b64decode(public_key_b64(self.key)),
            self.key.public_key().public_bytes(
                serialization.Encoding.Raw, serialization.PublicFormat.Raw
            ),
        )

    def test_tampered_payload_fails_verification(self):
        signed = sign_config(CONFIG, self.key)
        blob = bytearray(base64.b64decode(signed))
        blob[-1] ^= 0x01
        with self.assertRaises(InvalidSignature):
            self.key.public_key().verify(bytes(blob[:64]), bytes(blob[64:]))

    def test_other_key_fails_verification(self):
        signed = sign_config(CONFIG, self.key)
        blob = base64.b64decode(signed)
        with self.assertRaises(InvalidSignature):
            Ed25519PrivateKey.generate().public_key().verify(blob[:64], blob[64:])


if __name__ == "__main__":
    unittest.main()
