#!/usr/bin/env python3
"""Validate source files without printing potentially private contents."""
import ast
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
PRIVATE = re.compile(
    r'/(?:home|Users)/[^/\s"\']+(?:/|$|["\'\s])'
    r'|BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY'
    r'|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}'
    r'|[\w.+-]+@[\w.-]+\.[a-zA-Z]{2,}\b'
    r'|\b(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}\b'
)


def sources():
    if (ROOT / '.git').exists():
        # Include force-added files even when they match .gitignore.
        names = subprocess.check_output(
            ['git', 'ls-files', '-z', '--cached', '--others', '--exclude-standard'], cwd=ROOT
        )
        for name in names.split(b'\0'):
            if name:
                yield ROOT / name.decode(errors='surrogateescape')
    else:
        for path in ROOT.rglob('*'):
            if not any(part == '__pycache__' or part.startswith('staged-home')
                       for part in path.relative_to(ROOT).parts):
                yield path


def validate(path):
    rel = path.relative_to(ROOT)
    if path.is_symlink():
        return 'Unexpected symlink'
    if not path.is_file():
        return
    if any(part.startswith('staged-home') for part in rel.parts):
        return 'Rendered installation file'
    try:
        source = path.read_text()
    except UnicodeError:
        return 'Unexpected binary'
    if PRIVATE.search(source):
        return 'Potential private data'
    if path.suffix == '.json':
        try:
            json.loads(source)
        except ValueError:
            return 'Invalid JSON'
    if path.suffix == '.py' or re.match(r'^#!.*\bpython[0-9.]*\b', source):
        try:
            ast.parse(source)
        except SyntaxError as exc:
            return f'Invalid Python on line {exc.lineno}'
    if path.suffix == '.sh' or re.match(r'^#!.*\b(?:ba)?sh\b', source):
        shell = 'sh' if source.startswith('#!/bin/sh') else 'bash'
        if subprocess.run([shell, '-n', str(path)], capture_output=True).returncode:
            return 'Invalid shell syntax'


if __name__ == '__main__':
    errors = []
    for path in sources():
        error = validate(path)
        if error:
            errors.append(f'{error}: {path.relative_to(ROOT)}')
    if errors:
        raise SystemExit('\n'.join(errors))
    print('Source syntax, JSON, shell syntax and private-data pattern checks passed.')
