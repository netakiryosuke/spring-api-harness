"""Check that Central will receive the exact runtime ZIPs tested by the native runners."""

import hashlib
from pathlib import Path
import sys
from zipfile import ZipFile

ARTIFACT = "spring-api-harness-maven-plugin"
CLASSIFIERS = ("sqlfluff-linux-x86_64", "sqlfluff-macos-aarch64", "sqlfluff-windows-x86_64")


def check(version):
    directory = Path("target")
    prefix = f"io/github/netakiryosuke/{ARTIFACT}/{version}/{ARTIFACT}-{version}-"
    with ZipFile(directory / "central-publishing/central-bundle.zip") as bundle:
        expected = sorted(f"{prefix}{name}.zip" for name in CLASSIFIERS)
        actual = sorted(name for name in bundle.namelist() if name.endswith(".zip"))
        if actual != expected:
            raise ValueError(f"Expected runtime artifacts {expected}, found {actual}")
        for classifier in CLASSIFIERS:
            archive = directory / "sql-runtimes" / f"{classifier}.zip"
            with archive.open("rb") as tested, bundle.open(f"{prefix}{classifier}.zip") as staged:
                if hashlib.file_digest(tested, "sha256").digest() != hashlib.file_digest(staged, "sha256").digest():
                    raise ValueError(f"Staged artifact differs from tested archive: {classifier}")
            print(f"Verified {classifier}")


if __name__ == "__main__":
    check(sys.argv[1])
