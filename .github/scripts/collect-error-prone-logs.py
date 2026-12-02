#!/usr/bin/env python3
"""Extract javac diagnostics for the tracked Java source sets from a fresh Gradle check."""

import re
import subprocess
import sys
from pathlib import Path

JAVA_SOURCE_SET = re.compile(r"(build-logic|strand-[^/]+)/src/([^/]+)/java/.*\.java")
TASK = re.compile(r"> Task (:\S+)(?: (\S+))?")
TRUNCATED_WARNINGS = re.compile(r"(?m)^only showing the first \d+ warnings")
EXCLUDED_DIRS = {"generated", "generated-sources", "vendor", "third-party", "third_party"}


def main(log: Path, output: Path) -> int:
    sources = subprocess.check_output(["git", "ls-files", "-z", "--", "*.java"], text=True)
    targets = {}
    for path in sources.split("\0"):
        source = JAVA_SOURCE_SET.fullmatch(path)
        if source and EXCLUDED_DIRS.isdisjoint(Path(path).parts):
            module, source_set = source.groups()
            suffix = "" if source_set == "main" else source_set[0].upper() + source_set[1:]
            targets[f":{module}:compile{suffix}Java"] = output / module / f"{source_set}.log"

    sections = {}
    outcomes = {}
    active = None
    for line in log.read_text(errors="replace").splitlines():
        task = TASK.fullmatch(line)
        if task:
            name, outcome = task.groups()
            active = name if name in targets else None
            if active:
                outcomes[active] = outcome
        if active:
            sections.setdefault(active, []).append(line)

    errors = []
    for task, report in sorted(targets.items()):
        report.parent.mkdir(parents=True, exist_ok=True)
        if task not in sections:
            errors.append(f"{task} missing from Gradle log")
            report.write_text(f"{task} missing from Gradle log\n")
            continue
        text = "\n".join(sections[task]) + "\n"
        report.write_text(text)
        if outcomes[task]:
            errors.append(f"{task} {outcomes[task]}")
        if TRUNCATED_WARNINGS.search(text):
            errors.append(f"{task} warnings were truncated")

    if not targets:
        errors.append("No tracked Gradle Java source sets found")
    for error in errors:
        print(error, file=sys.stderr)
    if errors:
        return 1
    print(f"Collected Error Prone logs for {len(targets)} Gradle Java source sets")
    return 0


if __name__ == "__main__":
    log_file, report_directory = map(Path, sys.argv[1:])
    raise SystemExit(main(log_file, report_directory))
