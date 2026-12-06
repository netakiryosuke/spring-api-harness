"""Ensure the Central bundle contains only the plugin and its documentation and sources."""

from io import BytesIO
from pathlib import Path
import re
import sys
from zipfile import ZipFile

ARTIFACT = "spring-api-harness-maven-plugin"
LICENSE = Path(__file__).resolve().parents[2] / "LICENSE"
RUNTIME_ENTRY = re.compile(r"\.(?:exe|dll|pyd|so(?:\.\d+)*|dylib|whl|jar|zip|tgz|gz|tar)$", re.IGNORECASE)
NATIVE_HEADERS = {
    b"\x7fELF",
    bytes.fromhex("feedface"), bytes.fromhex("cefaedfe"),
    bytes.fromhex("feedfacf"), bytes.fromhex("cffaedfe"),
    bytes.fromhex("bebafeca"), bytes.fromhex("cafebabf"), bytes.fromhex("bfbafeca"),
}
JAVA_OR_MACH_O = bytes.fromhex("cafebabe")
PE_POINTER_OFFSET = 0x3C
PE_SIGNATURE = b"PE\0\0"


def is_runtime_entry(name, entry, size):
    if RUNTIME_ENTRY.search(name):
        return True
    header = entry.read(4)
    if header in NATIVE_HEADERS or (header == JAVA_OR_MACH_O and not name.endswith(".class")):
        return True
    if not header.startswith(b"MZ") or size < PE_POINTER_OFFSET + 4:
        return False
    # The DOS header points to the PE signature, so MZ alone is insufficient.
    entry.seek(PE_POINTER_OFFSET)
    offset = int.from_bytes(entry.read(4), "little")
    if offset + len(PE_SIGNATURE) > size:
        return False
    entry.seek(offset)
    return entry.read(len(PE_SIGNATURE)) == PE_SIGNATURE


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
                for item in jar.infolist():
                    if item.is_dir():
                        continue
                    with jar.open(item) as entry:
                        if is_runtime_entry(item.filename, entry, item.file_size):
                            raise ValueError(f"Unexpected binary or archive in {file}: {item.filename}")
                if file == prefix + ".jar" and jar.read("META-INF/LICENSE") != LICENSE.read_bytes():
                    raise ValueError("The plugin JAR is missing the project license")
            print(f"Verified {Path(file).name}")
        print(f"Verified {ARTIFACT}-{version}.pom")


if __name__ == "__main__":
    check(sys.argv[1])
