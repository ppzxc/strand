#!/usr/bin/env python3
"""Validate the native XML from the Maven consumer's SpotBugs run."""

import sys
from pathlib import Path
from xml.etree import ElementTree


def main(report: Path) -> int:
    try:
        collection = ElementTree.parse(report).getroot()
    except (OSError, ElementTree.ParseError) as error:
        print(f"Cannot read SpotBugs report {report}: {error}", file=sys.stderr)
        return 1

    errors = collection.find("Errors")
    if (
        collection.tag != "BugCollection"
        or errors is None
        or errors.get("errors") != "0"
        or errors.get("missingClasses") != "0"
    ):
        print(f"Incomplete SpotBugs analysis: {report}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1])))
