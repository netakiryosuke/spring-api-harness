"""Ensure the Central bundle contains only the plugin and its documentation and sources."""

from io import BytesIO
from pathlib import Path
import re
import sys
from zipfile import ZipFile

ARTIFACT = "spring-api-harness-maven-plugin"
LICENSE = Path(__file__).resolve().parents[2] / "LICENSE"
RUNTIME_ENTRY = re.compile(r"\.(?:exe|dll|pyd|so(?:\.\d+)*|dylib|whl|jar|zip|tgz|gz|tar)$", re.IGNORECASE)


def check(version):
    prefix = f"io/github/netakiryosuke/{ARTIFACT}/{version}/{ARTIFACT}-{version}"
    jars = {f"{prefix}{suffix}.jar" for suffix in ("", "-sources", "-javadoc")}
    expected = jars | {f"{prefix}.pom"}
    signed = {file + ".asc" for file in expected}
    sidecars = signed | {file + "." + digest for file in expected | signed
                         for digest in ("md5", "sha1", "sha256", "sha512")}
    with ZipFile("target/central-publishing/central-bundle.zip") as bundle:
        entries = [entry.filename for entry in bundle.infolist() if not entry.is_dir()]
        files = set(entries)
        if len(entries) != len(files) or not expected <= files or files - expected - sidecars:
            raise ValueError(f"Unexpected Central contents: missing {expected - files}, extra {files - expected - sidecars}")
        for file in sorted(jars):
            with ZipFile(BytesIO(bundle.read(file))) as jar:
                for name in jar.namelist():
                    if not name.endswith("/") and RUNTIME_ENTRY.search(name):
                        raise ValueError(f"Unexpected binary or archive in {file}: {name}")
                if file == prefix + ".jar" and jar.read("META-INF/LICENSE") != LICENSE.read_bytes():
                    raise ValueError("The plugin JAR is missing the project license")
            print(f"Verified {Path(file).name}")
        print(f"Verified {ARTIFACT}-{version}.pom")


if __name__ == "__main__":
    check(sys.argv[1])
