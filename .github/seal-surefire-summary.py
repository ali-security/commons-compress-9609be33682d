"""Print a surefire test summary plus every skipped test with its reason.

Added by the sealed build so the job log ends with the pass count and a skip
report: surefire itself only prints a skip count.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

SRC = os.path.join("src", "test", "java")


def source_reason(classname, name):
    """Fall back to the @Disabled / assume line in the test source."""
    path = os.path.join(SRC, *classname.split(".")) + ".java"
    if not os.path.exists(path):
        return ""
    with open(path, encoding="utf-8", errors="replace") as fh:
        lines = fh.read().splitlines()
    method = re.split(r"[\[(]", name, 1)[0].strip()
    start = None
    for i, line in enumerate(lines):
        if re.search(r"\b" + re.escape(method) + r"\s*\(", line) and ("void" in line or "public" in line):
            start = i
            break
    if start is None:
        for line in lines:
            if "@Disabled" in line or "@Ignore" in line:
                return line.strip()
        return ""
    for j in range(max(0, start - 4), start):
        if "@Disabled" in lines[j] or "@Ignore" in lines[j] or "@EnabledOn" in lines[j] or "@DisabledOn" in lines[j]:
            return lines[j].strip()
    depth = 0
    for j in range(start, min(len(lines), start + 80)):
        if "assume" in lines[j].lower():
            return lines[j].strip()
        depth += lines[j].count("{") - lines[j].count("}")
        if j > start and depth <= 0:
            break
    for line in lines:
        if line.strip().startswith(("@Disabled", "@DisabledOn", "@EnabledOn")):
            return "class-level " + line.strip()
    return ""


def main(report_dir):
    files = sorted(glob.glob(os.path.join(report_dir, "TEST-*.xml")))
    total = failures = errors = skipped = 0
    skips = []
    for f in files:
        root = ET.parse(f).getroot()
        for case in root.iter("testcase"):
            total += 1
            if case.find("failure") is not None:
                failures += 1
            elif case.find("error") is not None:
                errors += 1
            else:
                sk = case.find("skipped")
                if sk is not None:
                    skipped += 1
                    cls = case.get("classname", "")
                    name = case.get("name", "")
                    msg = (sk.get("message") or (sk.text or "")).strip().splitlines()
                    msg = msg[0] if msg else ""
                    src = source_reason(cls, name)
                    skips.append((cls, name, msg, src))
    print("=" * 72)
    print("SKIPPED TESTS (%d), one line each with reason:" % skipped)
    for cls, name, msg, src in skips:
        reason = msg or "(no message)"
        if src and (not msg or len(msg) < 40):
            reason += " | source: " + src
        print("SKIPPED %s#%s -- %s" % (cls, name, reason))
    passed = total - failures - errors - skipped
    print("=" * 72)
    print(
        "SUREFIRE SUMMARY: suites=%d tests=%d passed=%d failures=%d errors=%d skipped=%d"
        % (len(files), total, passed, failures, errors, skipped)
    )
    if not files:
        print("No surefire reports found in %s" % report_dir)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "target/surefire-reports")
