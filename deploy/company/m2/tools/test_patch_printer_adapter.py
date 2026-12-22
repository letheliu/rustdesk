#!/usr/bin/env python3
"""Tests for patch_printer_adapter.py."""
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from patch_printer_adapter import UPSTREAM_KEY, patch_dll, read_fork_key  # noqa: E402

FORK_KEY = "FTsXDmo9aSNAGWB/F1GvRrX0E1eNrUEasjuz/wC6etk="


class PatchPrinterAdapterTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_reads_fork_key_from_common_rs(self):
        common = self.root / "common.rs"
        common.write_text(
            f'    const KEY: &str = "{FORK_KEY}";\n', encoding="utf-8"
        )
        self.assertEqual(read_fork_key(common), FORK_KEY)

    def test_replaces_upstream_key_once(self):
        dll = self.root / "printer_driver_adapter.dll"
        dll.write_bytes(b"head" + UPSTREAM_KEY.encode() + b"tail")
        self.assertEqual(patch_dll(dll, FORK_KEY), "patched")
        data = dll.read_bytes()
        self.assertIn(FORK_KEY.encode(), data)
        self.assertNotIn(UPSTREAM_KEY.encode(), data)

    def test_is_idempotent(self):
        dll = self.root / "printer_driver_adapter.dll"
        dll.write_bytes(b"head" + UPSTREAM_KEY.encode() + b"tail")
        patch_dll(dll, FORK_KEY)
        self.assertEqual(patch_dll(dll, FORK_KEY), "already aligned")


if __name__ == "__main__":
    unittest.main()
