#!/usr/bin/env python3
"""Writes runtime/termux.lock: the Termux packages of the APK and all they depend on, at today's versions."""
import pathlib, re, subprocess

WANTED = ['nodejs', 'npm', 'bash', 'coreutils', 'git', 'ripgrep', 'openssh', 'which', 'procps', 'ca-certificates',
          'termux-licenses']
REPO = 'https://packages-cf.termux.dev/apt/termux-main/'
text = subprocess.check_output(['curl', '-fsS', REPO + 'dists/stable/main/binary-aarch64/Packages'], text=True)
index = {}
for block in text.split('\n\n'):
    fields = dict(line.split(': ', 1) for line in block.split('\n') if ': ' in line and line[0] != ' ')
    if 'Package' in fields:
        index[fields['Package']] = fields
queue, seen = list(WANTED), set()
while queue:
    name = queue.pop()
    if name in seen or name not in index:
        if name in WANTED and name not in index:
            raise SystemExit(f'{name} is not in the repository')
        continue
    seen.add(name)
    for dependency in index[name].get('Depends', '').split(','):
        dependency = re.sub(r'\(.*?\)', '', dependency.split('|')[0]).strip()
        if dependency:
            queue.append(dependency)
lock = pathlib.Path(__file__).resolve().parent.parent / 'runtime/termux.lock'
lock.write_text('# sha256  path on packages-cf.termux.dev/apt/termux-main (scripts/lock-termux.py writes this)\n'
                + ''.join(f"{index[p]['SHA256']}  {index[p]['Filename']}\n" for p in sorted(seen, key=lambda p: index[p]['Filename'])))
print(f'{len(seen)} packages, nodejs {index["nodejs"]["Version"]}')
