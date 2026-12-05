"""Build the Maven classifier ZIP with the Python interpreter used to run this script."""

import argparse
from importlib.metadata import version
import os
from pathlib import Path
import platform
import subprocess
import sys
import sysconfig
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parents[2]
ADAPTER = ROOT / "src/main/resources/io/github/netakiryosuke/harness/sql.py"


def classifier():
    system = {"Darwin": "macos", "Linux": "linux", "Windows": "windows"}[platform.system()]
    cpu = {"x86_64": "x86_64", "amd64": "x86_64", "arm64": "aarch64", "aarch64": "aarch64"}
    return f"sqlfluff-{system}-{cpu[platform.machine().lower()]}"


def python_license():
    # Windows installers place LICENSE.txt at the installation root. Unix installs
    # and virtual environments can find the base interpreter's copy in the stdlib.
    for directory in (Path(sys.base_prefix), Path(sysconfig.get_path("stdlib"))):
        for filename in ("LICENSE.txt", "LICENSE"):
            candidate = directory / filename
            if candidate.is_file() and b"PYTHON SOFTWARE FOUNDATION LICENSE" in candidate.read_bytes().upper():
                return candidate
    raise FileNotFoundError("The CPython installation's license text is required to build the runtime ZIP")


def build(output):
    interpreter_license = python_license()
    output.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output) as temporary:
        work = Path(temporary)
        exclusions = []
        if platform.system() == "Linux":
            # The adapter reads a supplied file and does not use terminal editing.
            exclusions = ["--exclude-module", "readline", "--exclude-module", "curses", "--exclude-module", "termios"]
        subprocess.run([sys.executable, "-m", "PyInstaller", "--onedir", "--name", "harness-sql",
                        *exclusions,
                        "--collect-all", "sqlfluff", "--recursive-copy-metadata", "sqlfluff",
                        "--specpath", work, "--workpath", work / "build", "--distpath", work / "dist", ADAPTER],
                       cwd=work, env={**os.environ, "PYINSTALLER_CONFIG_DIR": str(work / "cache")}, check=True)
        bundle = work / "dist/harness-sql"
        archive = work / f"{classifier()}.zip"
        with ZipFile(archive, "w", ZIP_DEFLATED) as zip_file:
            zip_file.write(ROOT / "LICENSE", "licenses/spring-api-harness.txt")
            zip_file.write(interpreter_license, "licenses/CPython.txt")
            tqdm_version = version("tqdm")
            zip_file.writestr("licenses/source-notices.txt",
                              f"CPython {platform.python_version()} is packaged with PyInstaller.\n"
                              "Spring API Harness does not modify the CPython source code.\n"
                              f"The tqdm {tqdm_version} source distribution is available at "
                              f"https://pypi.org/project/tqdm/{tqdm_version}/#files\n"
                              "See the bundled tqdm .dist-info directory for its license notice.\n")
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
