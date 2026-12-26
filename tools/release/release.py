#!/usr/bin/env python3
"""The checks around a release. Publishing itself is one command in .github/workflows/release.yml.

  release.py newest                                  prints the newest version in CHANGELOG.md
  release.py check VERSION COMMIT                    may this version be released from this commit?
  release.py pack VERSION COMMIT JAR OUTPUT-FOLDER   looks into the jar and writes checksum and notes

`check` needs the whole history of main, and `gh` with a token that may read Actions.
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tomllib
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
VERSION = re.compile(r'(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)')
COMMIT = re.compile(r'[0-9a-f]{40}')
HEADING = re.compile(r'^## (.+?)\s*$', re.MULTILINE)
CODE = 'io/github/brooswitminecraft/dynamicfoliage/'
# All that may be in the jar, besides folders.
ALLOWED = re.compile(
    r'META-INF/(MANIFEST\.MF|neoforge\.mods\.toml)|LICENSE|pack\.mcmeta|dynamicfoliage\.mixins\.json'
    r'|' + re.escape(CODE) + r'[\w/$-]+\.class|(data|assets)/(dynamicfoliage|minecraft)/[\w/.-]+\.json'
    r'|data/passablefoliage/enchantment/leaf_walker\.json')
NEEDED = ['META-INF/neoforge.mods.toml', 'LICENSE', 'dynamicfoliage.mixins.json', CODE + 'DynamicFoliage.class',
          'data/passablefoliage/enchantment/leaf_walker.json']


class Refused(Exception):
    """Why there is no release."""


def number(version):
    """0.10.0 comes after 0.9.0."""
    match = VERSION.fullmatch(version)
    if not match:
        raise Refused(f'"{version}" is not a version like 0.1.0')
    return tuple(int(part) for part in match.groups())


def sections(changelog):
    """The versions of a changelog in their order, each with its text."""
    marks = list(HEADING.finditer(changelog))
    ends = [mark.start() for mark in marks[1:]] + [len(changelog)]
    found = {}
    for mark, end in zip(marks, ends):
        if mark.group(1) in found:
            raise Refused(f'the changelog has {mark.group(1)} twice')
        found[mark.group(1)] = changelog[mark.end():end].strip()
    return found


def notes(changelog, version):
    text = sections(changelog).get(version)
    if not text:
        raise Refused(f'CHANGELOG.md says nothing about {version}')
    return text


def refuse_old(version, tags):
    """A version is released once, and never after a newer one."""
    released = [tag[1:] for tag in tags if tag.startswith('v') and VERSION.fullmatch(tag[1:])]
    if released:
        newest = max(released, key=number)
        if number(version) <= number(newest):
            raise Refused(f'{version} does not come after {newest}, which is released already')


def refuse_untested(runs, commit):
    """The newest run of the whole CI for this commit on main has to have passed."""
    mine = [run for run in runs if run['head_sha'] == commit and run['event'] == 'push' and run['head_branch'] == 'main']
    if not mine:
        raise Refused(f'CI has not run on {commit} on main')
    newest = max(mine, key=lambda run: run['id'])
    if (newest['status'], newest['conclusion']) != ('completed', 'success'):
        raise Refused(f'CI on {commit} is not green: {newest["html_url"]}')
    return newest['html_url']


def refuse_jar(jar, version):
    """Only this mod, under this version, and nothing that is still missing its values."""
    with zipfile.ZipFile(jar) as archive:
        names = [name for name in archive.namelist() if not name.endswith('/')]
        strange = [name for name in names if not ALLOWED.fullmatch(name)]
        if strange:
            raise Refused(f'these do not belong in the jar: {strange}')
        if len(set(names)) != len(names):
            raise Refused('something is in the jar twice')
        missing = [name for name in NEEDED if name not in names]
        if missing:
            raise Refused(f'these are missing from the jar: {missing}')
        text = archive.read('META-INF/neoforge.mods.toml').decode()
    if '${' in text:
        raise Refused('the mod description still has an empty place in it')
    data = tomllib.loads(text)
    mods = [(mod['modId'], mod['version']) for mod in data['mods']]
    if mods != [('dynamicfoliage', version)]:
        raise Refused(f'the jar says it is {mods}, not dynamicfoliage {version}')
    needs = {need['modId']: need['type'] for need in data['dependencies']['dynamicfoliage']}
    if needs.get('sable') != 'required' or needs.get('sickosobservability') != 'optional':
        raise Refused(f'Sable has to be required and Sickos Observability optional, but the jar says {needs}')


def run(*command):
    return subprocess.run(command, cwd=ROOT, check=True, capture_output=True, text=True).stdout


def check(version, commit):
    number(version)
    if not COMMIT.fullmatch(commit):
        raise Refused('the commit has to be written out in full, 40 characters')
    if subprocess.run(['git', 'merge-base', '--is-ancestor', commit, 'origin/main'], cwd=ROOT).returncode != 0:
        raise Refused(f'{commit} is not on main')
    if not run('git', 'ls-tree', commit, 'CHANGELOG.md'):
        raise Refused(f'{commit} has no CHANGELOG.md yet')
    notes(run('git', 'show', f'{commit}:CHANGELOG.md'), version)
    refuse_old(version, [line.split('refs/tags/')[1] for line in run('git', 'ls-remote', '--refs', '--tags', 'origin').splitlines()])
    runs = json.loads(run('gh', 'api', f'repos/{os.environ["GITHUB_REPOSITORY"]}/actions/workflows/ci.yml/runs?head_sha={commit}&per_page=100'))
    print(f'{version} may be released from {commit}. Its checks: {refuse_untested(runs["workflow_runs"], commit)}')


def pack(version, commit, jar, out):
    number(version)
    refuse_jar(jar, version)
    text = notes((ROOT / 'CHANGELOG.md').read_text(), version)
    out = Path(out)
    out.mkdir(parents=True)
    name = f'dynamicfoliage-{version}.jar'
    shutil.copyfile(jar, out / name)
    digest = hashlib.sha256((out / name).read_bytes()).hexdigest()
    (out / f'{name}.sha256').write_text(f'{digest}  {name}\n')
    (out / 'notes.md').write_text(f'{text}\n\n---\nBuilt from {commit}.\nSHA-256 of `{name}`: `{digest}`\n')
    print(f'{digest}  {name}')


def newest():
    print(next(iter(sections((ROOT / 'CHANGELOG.md').read_text()))))


if __name__ == '__main__':
    commands = {'newest': (newest, 0), 'check': (check, 2), 'pack': (pack, 4)}
    if len(sys.argv) < 2 or sys.argv[1] not in commands or len(sys.argv) - 2 != commands[sys.argv[1]][1]:
        sys.exit(__doc__)
    try:
        commands[sys.argv[1]][0](*sys.argv[2:])
    except Refused as reason:
        sys.exit(f'::error::No release: {reason}')
