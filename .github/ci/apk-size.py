"""Check ZIP payload equivalence and report the contribution of each group in Actions."""
import hashlib
import os
import sys
import zipfile
from collections import Counter
from pathlib import Path

if os.getenv('GITHUB_ACTIONS') != 'true':
    raise SystemExit('GitHub Actions only')

before, after, debug = map(Path, sys.argv[1:])
groups = Counter()
with zipfile.ZipFile(before) as old, zipfile.ZipFile(after) as new:
    if old.namelist() != new.namelist() or len(new.namelist()) != len(set(new.namelist())):
        raise ValueError('ZIP entries differ')
    for info in new.infolist():
        name = info.filename
        if old.getinfo(name).compress_type != info.compress_type:
            raise ValueError('ZIP storage method differs')
        with old.open(name) as a, new.open(name) as b:
            if hashlib.file_digest(a, 'sha256').digest() != hashlib.file_digest(b, 'sha256').digest():
                raise ValueError('ZIP content differs')
        group = 'DEX' if name.endswith('.dex') else name.split('/')[0] if '/' in name else '其他'
        groups[group] += info.compress_size

rows = ['## Mean APK 大小', '', '| 项目 | MiB |', '|---|---:|']
for label, value in [('Debug（重签前）', debug.stat().st_size), ('Release（压缩前）', before.stat().st_size),
                     ('Release（待签）', after.stat().st_size), ('重压缩节省', before.stat().st_size - after.stat().st_size),
                     *groups.most_common()]:
    rows.append(f'| {label} | {value / 1048576:.3f} |')
report = '\n'.join(rows) + '\n'
Path('apk-size.md').write_text(report, encoding='utf-8')
with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as out:
    out.write(report)
