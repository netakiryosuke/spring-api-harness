import json
from importlib.metadata import version
from pathlib import Path
import sys

from sqlfluff.core import FluffConfig, Linter

SUPPORTED_VERSION = "4.5.0"
CONFIG = """
[sqlfluff]
templater = raw
disable_noqa = True
large_file_skip_byte_limit = 0
[sqlfluff:rules:capitalisation.keywords]
capitalisation_policy = upper
[sqlfluff:rules:aliasing.length]
min_alias_length = 2
"""


def inspect(source, dialect):
    if version("sqlfluff") != SUPPORTED_VERSION:
        raise ValueError(f"SQLFluff {SUPPORTED_VERSION} is required")
    lines = source.splitlines()
    if any(line.lstrip().lower().startswith(("-- sqlfluff", "--sqlfluff")) for line in lines):
        raise ValueError("Inline SQLFluff configuration requires review")
    config = FluffConfig.from_string(CONFIG, overrides={"dialect": dialect, "rules": "CP01,AL06"})
    result = Linter(config=config).lint_string(source)
    findings = []
    for diagnostic in result.get_violations():
        code = diagnostic.rule_code()
        if code not in {"CP01", "AL06"}:
            raise ValueError(f"{code} at {diagnostic.line_no}:{diagnostic.line_pos}: {diagnostic.desc()}")
        line, column = diagnostic.line_no, diagnostic.line_pos
        findings.append(dict(code="sqlfluff." + code, line=line, column=column, message=diagnostic.desc(),
                             target=f"{line}:{column} {lines[line - 1].strip()}"))
    return findings


if __name__ == "__main__":
    source = Path(sys.argv[1]).read_text(encoding="utf-8")
    json.dump(inspect(source, sys.argv[2]), sys.stdout, ensure_ascii=True)
