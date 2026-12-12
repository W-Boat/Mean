"""Remote-only JUnit gate. Report only aggregate counts in the Actions summary."""
import os
from pathlib import Path
import sys
from xml.etree import ElementTree

if os.environ.get("GITHUB_ACTIONS") != "true":
    raise SystemExit("GitHub Actions only")

root, prefix = Path(sys.argv[1]), sys.argv[2]
minimum_reports = int(sys.argv[3]) if len(sys.argv) > 3 else 1
report_dirs = set()
count = skipped = failures = 0
for report in root.rglob("*.xml"):
    if not report.name.startswith(("TEST-", "test_result", "test-result")):
        continue
    for case in ElementTree.parse(report).iter("testcase"):
        if not case.get("classname", "").startswith(prefix):
            continue
        report_dirs.add(report.parent)
        count += 1
        skipped += int(case.find("skipped") is not None or case.get("status") == "notrun")
        failures += int(case.find("failure") is not None or case.find("error") is not None)

result = f"`{prefix}*` 共 {count} 个用例，跳过 {skipped} 个，失败 {failures} 个。"
print(result)
with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
    print(result, file=summary)
if count == 0 or skipped or failures or len(report_dirs) < minimum_reports:
    raise SystemExit(f"Missing, skipped or failed Mean tests under {root}")
