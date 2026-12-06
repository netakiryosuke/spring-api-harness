"""Check that the Central bundle guard distinguishes native code from Java classes."""

from pathlib import Path
from runpy import run_path
from unittest import TestCase, main

is_runtime_entry = run_path(str(Path(__file__).with_name("check-release-bundle.py")))["is_runtime_entry"]


class RuntimeEntryTest(TestCase):
    def test_rejects_runtime_files_without_standard_extensions(self):
        for name, header in (
            ("python/bin/python3.12", "7f454c46"),
            ("harness-sql", "cffaedfe"),
            ("harness-sql", "cafebabe"),
            ("python/bin/universal", "cafebabf"),
            ("example/Native.class", "7f454c46"),
        ):
            with self.subTest(name=name, header=header):
                self.assertTrue(is_runtime_entry(name, bytes.fromhex(header)))

    def test_accepts_java_classes_and_rejects_known_binary_extensions(self):
        self.assertFalse(is_runtime_entry("example/Plugin.class", bytes.fromhex("cafebabe")))
        self.assertTrue(is_runtime_entry("runtime.dll", b""))
        self.assertTrue(is_runtime_entry("runtime.zip", b""))


if __name__ == "__main__":
    main()
