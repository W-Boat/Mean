"""Index fresh, synthetic frames from one manual Actions job. Never reuse a previous render."""
from datetime import datetime, timezone
from hashlib import sha256
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import time
import zlib


NATIVE = """
01-writing 02-format 03-cursor 06-quote 07-answer 08-inline 09-replace 11-drawer 12-context
13-reading 14-model 15-manage 16-personality 18-settings 19-appearance 20-night-markdown
21-night-deck 22-blank 23-library 24-tasks 25-setup 26-keys 27-motion 28-privacy 29-desktop 30-advanced
narrow-01-writing narrow-02-format narrow-03-cursor narrow-11-drawer narrow-12-context
31-reading-fourth 32-library-results 33-memory-saved 34-model-ready 35-cleanup
36-cleanup-undo 37-return 38-oled 39-landscape 40-tablet 41-large-text 42-accessible
43-toolbox 44-utilities narrow-43-toolbox narrow-44-utilities 45-examples 46-gestures 47-about
48-typing 49-intent 50-answers 51-feedback 52-summary 53-mode 54-memos 55-learning 56-tools
57-access 58-window 59-listening
60-voice 61-strip 62-template 63-persona 64-description 65-signals 66-why 67-learned 68-review
69-mind-backup 70-learning-feedback 71-reader
""".split()
WEB = [f"phone-{w}-{route}" for w in (320, 390)
       for route in ("home", "chat", "context", "library", "tasks", "settings", "last-line")]
WEB.extend(f"{mode}-{view}" for mode in ("desktop", "compact", "offline")
           for view in ("guide", "guide-sample", "search", "blank", "reader", "export"))
WEB.extend(("poster", "desktop-chat"))


def utc(ns):
    return datetime.fromtimestamp(ns / 1e9, timezone.utc).isoformat()


def source(name):
    if name.startswith("phone-"):
        script = "web/test/mobile-browser.cjs" if name.endswith("-last-line.png") else ".github/ci/mobile-preview.cjs"
        return f"Chrome · synthetic MessageChannel · {script}"
    if name == "poster.png":
        return "Chrome · Canvas PNG export · web/export/index.js"
    if name == "desktop-chat.png":
        return "Chrome · intercepted synthetic HTTPS · .github/ci/web-preview.cjs"
    return f"Chrome · {'file' if name.startswith('offline-') else 'localhost'} · .github/ci/web-preview.cjs"


def dimensions(data):
    if not data.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"):
        raise ValueError("Missing PNG header")
    width, height = struct.unpack_from(">II", data, 16)
    offset, payload = 8, 0
    while offset + 12 <= len(data):
        size, kind = struct.unpack_from(">I4s", data, offset)
        end = offset + 8 + size
        if end + 4 > len(data) or zlib.crc32(data[offset + 4:end]) != struct.unpack_from(">I", data, end)[0]:
            raise ValueError("Truncated or corrupt PNG chunk")
        if kind == b"IDAT":
            payload += size
        offset = end + 4
        if kind == b"IEND" and size == 0 and offset == len(data) and min(width, height, payload) > 0:
            return width, height
    raise ValueError("Incomplete PNG")


def main():
    if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("GITHUB_EVENT_NAME") != "workflow_dispatch":
        raise SystemExit("Manual GitHub Actions only")
    action, group = sys.argv[1:]
    folder, names = {
        "native": (Path("app/build/reports/mean-paper"), NATIVE),
        "web": (Path("web-preview"), WEB),
    }[group]
    run = {key.lower(): os.environ["GITHUB_" + key] for key in
           ("REPOSITORY", "REF", "SHA", "RUN_ID", "RUN_ATTEMPT", "WORKFLOW", "JOB")}
    if (run["repository"] != "W-Boat/Mean" or run["ref"] != "refs/heads/main" or
            subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() != run["sha"]):
        raise SystemExit("Unexpected checkout")
    marker = Path(os.environ["RUNNER_TEMP"]) / f"mean-{group}-start.json"
    if folder.is_symlink() or not folder.resolve().is_relative_to(Path.cwd()):
        raise SystemExit("Unexpected report directory")
    if action == "start":
        if folder.exists() and any(folder.iterdir()):
            raise SystemExit(f"Expected a clean report directory: {folder}")
        with marker.open("x", encoding="utf-8") as f:
            json.dump({"run": run, "start_ns": time.time_ns()}, f)
        return
    start = json.loads(marker.read_text())
    if action != "verify" or start["run"] != run:
        raise SystemExit("Unexpected run or attempt")
    finished = time.time_ns()
    expected = {name + ".png" for name in names}
    images, errors = [], []
    for path in sorted(folder.glob("*.png")):
        try:
            if path.is_symlink() or not path.is_file():
                raise ValueError("Not a regular file")
            modified = path.stat().st_mtime_ns
            if not start["start_ns"] <= modified <= finished:
                raise ValueError("Outside this render interval")
            data = path.read_bytes()
            width, height = dimensions(data)
            images.append({**run, "path": str(path), "generated_utc": utc(modified),
                           "source": "Robolectric · NativePaperRenderTest · synthetic" if group == "native" else source(path.name),
                           "width_px": width, "height_px": height, "bytes": len(data), "sha256": sha256(data).hexdigest()})
            expected.discard(path.name)
        except (OSError, ValueError, struct.error) as exc:
            errors.append(f"{path.name}: {exc}")
    if expected:
        errors.append("Missing valid images: " + ", ".join(sorted(expected)))
    folder.mkdir(parents=True, exist_ok=True)
    manifest = {**run, "group": group, "start_utc": utc(start["start_ns"]), "end_utc": utc(finished),
                "time_source": "runner file mtime", "required": names, "images": images, "errors": errors}
    with (folder / "manifest.json").open("x", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        print(f"{group} · {len(images)} PNG · {run['sha']} · {run['run_id']} / {run['run_attempt']} · "
              f"{'清单不完整' if errors else '清单齐全'}，详见 `{folder}/manifest.json`。", file=summary)
    if errors:
        raise SystemExit("\n".join(errors))


if __name__ == "__main__":
    main()
