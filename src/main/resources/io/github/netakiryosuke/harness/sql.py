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


# SQLFluff maps placeholder substitutions back to positions in the original SQL.
JDBC_PLACEHOLDERS = r"""
[sqlfluff:templater:placeholder]
param_regex = (?<![:\w]):[a-zA-Z_]\w*|(?<!\w)\?[0-9]*
"""


def lint(source, config, expected):
    linter = Linter(config=config)
    rules = linter.get_rulepack()
    active = {rule.code for rule in rules.rules}
    if active != expected:
        raise ValueError(f"SQLFluff active rules {sorted(active)} differ from configured rules {sorted(expected)}")
    return linter.lint_parsed(linter.parse_string(source), rules)


def inspect(source, dialect, rule_codes, jdbc=False):
    if version("sqlfluff") != SUPPORTED_VERSION:
        raise ValueError(f"SQLFluff {SUPPORTED_VERSION} is required")
    lines = source.splitlines()
    if any(line.lstrip().lower().startswith(("-- sqlfluff", "--sqlfluff")) for line in lines):
        raise ValueError("Inline SQLFluff configuration requires review")
    expected = set(rule_codes.split(","))
    config = FluffConfig.from_string(CONFIG, overrides={"dialect": dialect, "rules": rule_codes})
    result = lint(source, config, expected)
    if jdbc and ("?" in source or ":" in source) and any(item.rule_code() == "PRS" for item in result.get_violations()):
        config = FluffConfig.from_string(CONFIG + JDBC_PLACEHOLDERS, overrides={
            "dialect": dialect, "rules": rule_codes, "templater": "placeholder",
        })
        result = lint(source, config, expected)
    findings = []
    for diagnostic in result.get_violations():
        code = diagnostic.rule_code()
        if code not in expected:
            raise ValueError(f"{code} at {diagnostic.line_no}:{diagnostic.line_pos}: {diagnostic.desc()}")
        line, column = diagnostic.line_no, diagnostic.line_pos
        findings.append(dict(code="sqlfluff." + code, line=line, column=column, message=diagnostic.desc(),
                             target=f"{line}:{column} {lines[line - 1].strip()}"))
    return findings


if __name__ == "__main__":
    source = Path(sys.argv[1]).read_text(encoding="utf-8")
    dialect, rule_codes = sys.argv[2:4]
    if sys.argv[4:] == ["java"]:
        results = []
        for statement in json.loads(source):
            try:
                results.append({"findings": inspect(statement, dialect, rule_codes, jdbc=True)})
            except ValueError as error:
                results.append({"error": str(error)})
    else:
        results = inspect(source, dialect, rule_codes)
    json.dump(results, sys.stdout, ensure_ascii=True)
