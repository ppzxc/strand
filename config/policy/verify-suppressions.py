#!/usr/bin/env python3
"""Compare analyzer suppressions with a reviewed baseline.

The baseline records language, path, rule, and occurrence count. It does not
track the enclosing member, reasons, approvals, or expiry dates. New, removed,
or changed suppressions fail the check so they are visible in review.
"""

import argparse
import hashlib
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

SOURCE_SUFFIXES = {".java", ".kt", ".kts"}
EXCLUDED_DIRS = {"build", ".gradle", ".git", "generated", "vendor", "third-party", "third_party"}


def tokenize(source):
    tokens = []
    i = 0
    n = len(source)
    while i < n:
        c = source[i]
        if c.isspace():
            i += 1
        elif source.startswith("//", i):
            end = source.find("\n", i + 2)
            i = n if end < 0 else end + 1
        elif source.startswith("/*", i):
            end = source.find("*/", i + 2)
            i = n if end < 0 else end + 2
        elif source.startswith('"""', i):
            end = source.find('"""', i + 3)
            content = source[i + 3:end] if end >= 0 else source[i + 3:]
            tokens.append(("string", content))
            i = n if end < 0 else end + 3
        elif c == '"':
            j = i + 1
            value = []
            while j < n:
                if source[j] == "\\":
                    value.append(source[j:j + 2])
                    j += 2
                    continue
                if source[j] == '"':
                    break
                value.append(source[j])
                j += 1
            tokens.append(("string", "".join(value)))
            i = j + 1
        elif c == "'":
            j = i + 1
            while j < n:
                if source[j] == "\\":
                    j += 2
                    continue
                if source[j] == "'":
                    break
                j += 1
            tokens.append(("char", ""))
            i = j + 1
        elif c.isalpha() or c == "_" or ord(c) > 127:
            j = i + 1
            while j < n and (source[j].isalnum() or source[j] == "_" or ord(source[j]) > 127):
                j += 1
            tokens.append(("id", source[i:j]))
            i = j
        else:
            tokens.append((c, c))
            i += 1
    return tokens


def split_args(tokens):
    args = []
    current = []
    depth = 0
    for token in tokens:
        kind = token[0]
        if kind in ("(", "{", "["):
            depth += 1
        elif kind in (")", "}", "]"):
            depth -= 1
        if kind == "," and depth == 0:
            args.append(current)
            current = []
        else:
            current.append(token)
    if current:
        args.append(current)
    return args


def values_from_arg(tokens):
    inner = tokens
    if len(tokens) >= 2 and (
        (tokens[0][0] == "{" and tokens[-1][0] == "}")
        or (tokens[0][0] == "[" and tokens[-1][0] == "]")
    ):
        inner = tokens[1:-1]
    values = []
    for element in split_args(inner):
        if not element:
            continue
        if all(kind == "string" for kind, _ in element):
            values.extend(value for _, value in element)
        else:
            text = "".join(value for _, value in element)
            raise ValueError(f"non-literal suppression value: {text}")
    return values


def annotation_values(name, body):
    args = split_args(body)
    selected = []
    if name == "SuppressFBWarnings":
        value_args = [
            arg for arg in args
            if len(arg) >= 2 and arg[0] == ("id", "value") and arg[1][0] == "="
        ]
        if value_args:
            selected = [arg[2:] for arg in value_args]
        else:
            positional = [
                arg for arg in args
                if not (len(arg) >= 2 and arg[0][0] == "id" and arg[1][0] == "=")
            ]
            if not positional:
                return ["*"]
            selected = positional
    else:
        named = []
        for arg in args:
            if len(arg) >= 2 and arg[0][0] == "id" and arg[0][1] in ("value", "names") and arg[1][0] == "=":
                named.append(arg[2:])
        selected = named if named else args
    values = []
    for arg in selected:
        values.extend(values_from_arg(arg))
    if name == "SuppressFBWarnings" and not values:
        return ["*"]
    return values


def annotation_attribute(body, attribute):
    for arg in split_args(body):
        if len(arg) >= 2 and arg[0] == ("id", attribute) and arg[1][0] == "=":
            return "".join(value for _, value in arg[2:])
    return None


def kotlin_aliases(tokens):
    aliases = set()
    for i in range(len(tokens) - 4):
        if (tokens[i] == ("id", "import")
                and tokens[i + 1] == ("id", "kotlin")
                and tokens[i + 2][0] == "."
                and tokens[i + 3] == ("id", "Suppress")
                and tokens[i + 4] == ("id", "as")
                and i + 5 < len(tokens)
                and tokens[i + 5][0] == "id"):
            aliases.add(tokens[i + 5][1])
    return aliases


def scan_source(path, text, language):
    tokens = tokenize(text)
    targets = {"SuppressWarnings", "SuppressFBWarnings", "Suppress"}
    if language == "kotlin":
        targets |= kotlin_aliases(tokens)
    counts = Counter()
    i = 0
    while i < len(tokens) - 1:
        if tokens[i][0] != "@":
            i += 1
            continue
        j = i + 1
        if j + 1 < len(tokens) and tokens[j][0] == "id" and tokens[j + 1][0] == ":":
            j += 2
        parts = []
        while j < len(tokens) and tokens[j][0] == "id":
            parts.append(tokens[j][1])
            j += 1
            if j < len(tokens) and tokens[j][0] == ".":
                j += 1
                continue
            break
        name = parts[-1] if parts else ""
        if not parts or j >= len(tokens) or tokens[j][0] != "(":
            if name == "SuppressFBWarnings":
                counts[(language, path, "*")] += 1
            i += 1
            continue
        depth = 0
        end = j
        while end < len(tokens):
            kind = tokens[end][0]
            if kind == "(":
                depth += 1
            elif kind == ")":
                depth -= 1
                if depth == 0:
                    break
            end += 1
        if end >= len(tokens):
            i += 1
            continue
        if name in targets:
            body = tokens[j + 1:end]
            try:
                values = annotation_values(name, body)
            except ValueError as error:
                raise ValueError(f"{path}: {error}") from error
            suffix = ""
            if name == "SuppressFBWarnings":
                match_type = annotation_attribute(body, "matchType")
                if match_type:
                    suffix = "#matchType:" + match_type
            for rule in values:
                if rule.lower() == "all" or rule in ("PMD", "PMD.*"):
                    raise ValueError(f"{path}: blanket suppression is forbidden: {rule}")
                counts[(language, path, rule + suffix)] += 1
        i = end + 1
    return counts


def canonical_xml(element):
    return (
        element.tag,
        tuple(sorted(element.attrib.items())),
        (element.text or "").strip(),
        tuple(canonical_xml(child) for child in list(element)),
    )


def scan_spotbugs(path, text):
    root = ET.fromstring(text)
    counts = Counter()
    for match in root.iter("Match"):
        if match.get("classregex") is not None:
            raise ValueError(f"{path}: wildcard SpotBugs class patterns are not allowed: classregex")
        for clazz in match.iter("Class"):
            class_name = clazz.get("name", "")
            if class_name.startswith("~"):
                raise ValueError(f"{path}: wildcard SpotBugs class patterns are not allowed: {class_name}")
        for bug in match.iter("Bug"):
            pattern = bug.get("pattern", "")
            if pattern in (".*", "^.*$", ".+", "^.+$"):
                raise ValueError(f"{path}: blanket SpotBugs patterns are not allowed: {pattern}")
        digest = hashlib.sha256(repr(canonical_xml(match)).encode("utf-8")).hexdigest()[:16]
        counts[("spotbugs", path, digest)] += 1
    return counts


def pmd_property_value(path, element):
    attribute = element.get("value")
    children = [child for child in list(element) if child.tag.rsplit("}", 1)[-1] == "value"]
    if attribute is not None and children:
        raise ValueError(f"{path}: ambiguous property value with both attribute and child value")
    if attribute is not None:
        value = attribute
    elif len(children) == 1 and not list(children[0]):
        value = children[0].text or ""
    else:
        raise ValueError(f"{path}: unsupported property value representation")
    if not value.strip():
        raise ValueError(f"{path}: empty property value")
    return value


def scan_pmd_xpath(path, text):
    root = ET.fromstring(text)
    parents = {child: parent for parent in root.iter() for child in list(parent)}
    counts = Counter()
    for element in root.iter():
        if element.get("name") == "violationSuppressRegex":
            raise ValueError(f"{path}: violationSuppressRegex is not supported; use violationSuppressXPath")
        if element.get("name") != "violationSuppressXPath":
            continue
        rule = parents.get(element)
        while rule is not None and rule.tag.rsplit("}", 1)[-1] != "rule":
            rule = parents.get(rule)
        rule_ref = rule.get("ref", "") if rule is not None else ""
        digest = hashlib.sha256(pmd_property_value(path, element).encode("utf-8")).hexdigest()[:16]
        counts[("pmd-xpath", path, f"{rule_ref}:{digest}")] += 1
    return counts


def scan_repository(root):
    counts = Counter()
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(root)
        if any(part in EXCLUDED_DIRS for part in relative.parts):
            continue
        if path.suffix in (".java", ".kt", ".kts"):
            language = "java" if path.suffix == ".java" else "kotlin"
            counts.update(scan_source(relative.as_posix(), path.read_text(encoding="utf-8"), language))
        elif relative.as_posix() == "config/spotbugs/exclude-filter.xml":
            counts.update(scan_spotbugs(relative.as_posix(), path.read_text(encoding="utf-8")))
        elif relative.match("config/pmd/*.xml"):
            counts.update(scan_pmd_xpath(relative.as_posix(), path.read_text(encoding="utf-8")))
    return counts


HEADER = """# Reviewed analyzer suppression baseline.
# Format: kind|path|rule-or-hash|count
# Regenerate: python3 config/policy/verify-suppressions.py --root . --baseline config/policy/suppressions.baseline --write
# Scope: file/rule counts only; moving a suppression to another member in the same file is not detected.
# Reasons, approvals, and expiry are intentionally not tracked here.
"""


def format_counts(counts):
    lines = [HEADER.rstrip("\n")]
    for (kind, path, key), count in sorted(counts.items()):
        lines.append(f"{kind}|{path}|{key}|{count}")
    return "\n".join(lines) + "\n"


def parse_baseline(text):
    counts = Counter()
    for line in text.splitlines():
        if not line or line.startswith("#"):
            continue
        kind, path, key, count = line.split("|", 3)
        counts[(kind, path, key)] = int(count)
    return counts


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True)
    parser.add_argument("--baseline", required=True)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    root = Path(args.root).resolve()
    baseline_path = Path(args.baseline)
    try:
        current = scan_repository(root)
    except ValueError as error:
        print(f"suppression scan failed: {error}", file=sys.stderr)
        return 2
    if args.write:
        baseline_path.parent.mkdir(parents=True, exist_ok=True)
        baseline_path.write_text(format_counts(current), encoding="utf-8")
        print(f"wrote {baseline_path} ({sum(current.values())} suppressions)")
        return 0
    if not baseline_path.is_file():
        print(f"missing baseline: {baseline_path}", file=sys.stderr)
        return 2
    expected = parse_baseline(baseline_path.read_text(encoding="utf-8"))
    if current == expected:
        print(f"Suppression baseline OK ({sum(current.values())} suppressions)")
        return 0
    print("Suppression baseline mismatch:", file=sys.stderr)
    for key in sorted(set(expected) | set(current)):
        old = expected.get(key, 0)
        new = current.get(key, 0)
        if old != new:
            kind, path, rule = key
            print(f"  {kind} {path} {rule}: baseline {old}, current {new}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())