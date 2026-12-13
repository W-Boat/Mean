"""Bind each Test Lab recording and synthetic measurement to its own result directory."""
from hashlib import file_digest
from html import escape
import json
import os
from pathlib import Path
import sys
from urllib.parse import quote
from xml.etree import ElementTree


if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("GITHUB_EVENT_NAME") != "workflow_dispatch":
    raise SystemExit("Manual GitHub Actions only")

mode = sys.argv[1]
if mode not in ("instrumentation", "robo"):
    raise SystemExit("Unexpected device job")
root = Path("evidence")
identity = {key.lower(): os.environ["GITHUB_" + key] for key in ("SHA", "RUN_ID", "RUN_ATTEMPT")}
selection = [json.loads(line) for line in (root / "selection.jsonl").read_text().splitlines()]
videos = sorted(p for p in root.rglob("*.mp4") if p.is_file() and p.stat().st_size)
errors = []
rows = []
measurements = []
required = {
    "writingInterruptionsCleanupAndQuietReturn", "longChineseDocumentsRemainEditableWhileIndexed",
    "sharedTextCanLeaveTheFourthCardWithoutLosingTheDiscussion", "quotedReminderAndDiscussionNeverCreateAnAppointment",
    "cleanupSkipsMixedRangesAndUndoRestoresTheExactMarks", "cancelledInstructionNeverEntersTheEncryptedJournal",
    "syntheticParentIsBoundToTheSelectedExchangeBeforeOfflineFallback",
}


def asset(path):
    with path.open("rb") as data:
        return {"path": path.relative_to(root).as_posix(), "bytes": path.stat().st_size,
                "sha256": file_digest(data, "sha256").hexdigest()}


def verify_frames(report, record):
    totals = record.get("frame_total_ns", [])
    deadlines = record.get("frame_deadline_ns", [])
    if (len(totals) != len(deadlines) or not totals or len(totals) != record.get("frames")
            or any(n <= 0 for n in totals + deadlines) or record.get("lost_frame_metrics") != 0):
        errors.append(f"{report}: missing frame metrics")
        return
    missed = sum(t > d for t, d in zip(totals, deadlines))
    if missed != record.get("missed_frames") or missed / len(totals) != record.get("miss_rate"):
        errors.append(f"{report}: summary disagrees with frame samples")
    if missed / len(totals) >= 0.03 or not record.get("miss_target_below_3pct"):
        errors.append(f"{report}: missed frames >= 3%")


def validate(directory, device):
    cases = set()
    hardware = set()
    for xml in directory.rglob("*.xml"):
        if xml.name.startswith(("TEST-", "test_result", "test-result")):
            cases.update(case.get("name") for case in ElementTree.parse(xml).iter("testcase")
                         if case.get("classname", "").startswith("io.github.mangi.eta.mean."))
    if not required.issubset(cases):
        errors.append(f"{directory}: missing JUnit cases {sorted(required - cases)}")
    for name in ("story", "pressure-100000", "pressure-300000"):
        matches = list(directory.rglob(name + ".json"))
        if len(matches) != 1:
            errors.append(f"{directory}: expected one {name}.json")
            continue
        report = matches[0]
        record = json.loads(report.read_text())
        hardware.add((record.get("model"), record.get("api"), record.get("manufacturer")))
        if (any(record.get(k) != v for k, v in identity.items()) or record.get("abi") != "arm64-v8a"
                or record.get("api", 0) < 34 or record.get("api") != device.get("apiLevel")
                or not record.get("model") or not record.get("generated_utc")):
            errors.append(f"{report}: wrong attempt, missing metadata or unsupported device")
        if name == "story":
            motion = record.get("card_motion", {})
            verify_frames(report, motion)
            measurements.append({**motion, "model": record.get("model"), "api": record.get("api"), "length_utf16": "切卡"})
            if (not record.get("complete") or not record.get("events") or record.get("quiet_new_encounters") != 0
                    or record.get("paper_tasks") != 0):
                errors.append(f"{report}: incomplete story")
        else:
            measurements.append(record)
            inputs = record.get("input_only_ns", [])
            commits = record.get("input_to_frame_commit_ns", [])
            verify_frames(report, record)
            if (record.get("length_utf16") != int(name.split("-")[1]) or record.get("samples") != 60
                    or len(inputs) != 60 or len(commits) != 60 or record.get("index_passes", 0) < 1
                    or record.get("stream_packets", 0) < 1 or any(n <= 0 for n in inputs + commits)):
                errors.append(f"{report}: missing stress samples")
            elif (sorted(commits)[56] / 1e6 != record.get("input_to_frame_commit_p95_ms")
                    or sorted(inputs)[56] / 1e6 != record.get("input_only_p95_ms")):
                errors.append(f"{report}: summary disagrees with raw latency samples")
            if not record.get("commit_target_50ms") or record.get("input_to_frame_commit_p95_ms", 51) > 50:
                errors.append(f"{report}: frame commit P95 > 50 ms")
        yield asset(report)
    if len(hardware) != 1:
        errors.append(f"{directory}: missing or inconsistent device identity")


if not selection or len({p.parent for p in videos}) != len(selection):
    errors.append("Missing a nonempty recording directory for each selected device")
page = ['<!doctype html><html lang="zh-CN"><meta charset="utf-8">',
        '<meta name="viewport" content="width=device-width,initial-scale=1"><title>Mean · 原始录像</title>',
        '<style>body{max-width:60rem;margin:2rem auto;padding:0 1rem;font:16px/1.6 system-ui;overflow-wrap:anywhere}',
        'video{display:block;max-height:75vh;max-width:100%;background:#111}button{min-height:48px;padding:0 1rem}</style>',
        f'<h1>Mean · Test Lab · {mode}</h1><p>{identity["sha"]} · {identity["run_id"]} / {identity["run_attempt"]}</p>',
        '<p>速度控制仅改变原片播放速率。仪器场景使用合成候选和离线引擎，事件时间相对于测试开始。</p>']
seen = set()
for directory in sorted({p.parent for p in videos}):
    devices = [item for item in selection if directory.name.startswith(f'{item["id"]}-{item["version"]}-')]
    device = devices[0] if len(devices) == 1 else {}
    key = (device.get("id"), device.get("version"))
    if not device or key in seen:
        errors.append(f"{directory}: result directory does not uniquely identify a selected device")
    seen.add(key)
    records = list(validate(directory, device)) if mode == "instrumentation" else []
    clips = [asset(p) for p in videos if p.parent == directory]
    rows.append({"directory": directory.relative_to(root).as_posix(), "device": device, "clips": clips, "measurements": records})
    for clip in clips:
        page.append(f'<section><h2>{escape(clip["path"])}</h2><video controls playsinline preload="metadata" '
                    f'src="{quote(clip["path"])}"></video>')
        for speed in (1, 0.5, 0.25):
            page.append(f'<button onclick="this.parentNode.querySelector(\'video\').playbackRate={speed}">{speed}×</button>')
        for record in records:
            page.append(f' <a href="{quote(record["path"])}">{escape(Path(record["path"]).name)}</a>')
        page.append('</section>')
(root / "replay.html").write_text("\n".join(page) + "</html>", encoding="utf-8")
(root / "device-manifest.json").write_text(json.dumps({**identity, "mode": mode, "selection": selection,
    "results": rows, "errors": errors}, ensure_ascii=False, indent=2), encoding="utf-8")
with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
    print(f"{len(rows)} 组设备录像，详见 `replay.html` 与 `device-manifest.json`。帧提交时延不含屏幕扫描输出。", file=summary)
    if measurements:
        print("\n| 型号 | API | 场景或字数 | 帧提交 P95 (ms) | 错帧率 | 窗口帧/秒 | 抽样峰值 PSS (KiB) |", file=summary)
        print("|---|---|---|---|---|---|---|", file=summary)
        for entry in measurements:
            fields = ("model", "api", "length_utf16", "input_to_frame_commit_p95_ms", "miss_rate", "observed_fps", "sampled_peak_pss_kib")
            print("| " + " | ".join(escape(str(entry.get(k, "未测"))) for k in fields) + " |", file=summary)
if errors:
    raise SystemExit("\n".join(errors))
