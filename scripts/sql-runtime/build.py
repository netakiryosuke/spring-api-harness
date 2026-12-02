"""Build the Maven classifier ZIP with the Python interpreter used to run this script."""

import argparse
import os
from pathlib import Path
import platform
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parents[2]
ADAPTER = ROOT / "src/main/resources/io/github/netakiryosuke/harness/sql.py"


def classifier():
    system = {"Darwin": "macos", "Linux": "linux", "Windows": "windows"}[platform.system()]
    cpu = {"x86_64": "x86_64", "amd64": "x86_64", "arm64": "aarch64", "aarch64": "aarch64"}
    return f"sqlfluff-{system}-{cpu[platform.machine().lower()]}"


def build(output):
    output.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output) as temporary:
        work = Path(temporary)
        subprocess.run([sys.executable, "-m", "PyInstaller", "--onedir", "--name", "harness-sql",
                        "--collect-all", "sqlfluff", "--recursive-copy-metadata", "sqlfluff",
                        "--specpath", work, "--workpath", work / "build", "--distpath", work / "dist", ADAPTER],
                       cwd=work, env={**os.environ, "PYINSTALLER_CONFIG_DIR": str(work / "cache")}, check=True)
        bundle = work / "dist/harness-sql"
        archive = work / f"{classifier()}.zip"
        with ZipFile(archive, "w", ZIP_DEFLATED) as zip_file:
            # Store the contents of PyInstaller's symlinks so Java can unpack ordinary files on every OS.
            for directory, subdirs, files in os.walk(bundle, followlinks=True):
                subdirs.sort()
                for name in sorted(files):
                    path = Path(directory, name)
                    zip_file.write(path, path.relative_to(bundle))
        destination = output / archive.name
        archive.replace(destination)
        return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "target/sql-runtimes")
    print(build(parser.parse_args().output.resolve()))
