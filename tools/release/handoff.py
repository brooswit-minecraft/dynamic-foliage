#!/usr/bin/env python3
"""Hands a finished build over through the job's own log, so nothing has to be stored as an artifact.

  handoff.py make KIND PACKED PACKED-AGAIN FOLDER   compares two folders of `release.py pack`, and puts the jar, its
                                                    checksum and the receipt into a new folder
  handoff.py emit KIND FOLDER                       prints that folder as records
  handoff.py read KIND LOG FOLDER SOURCE_SHA TAG RUN_ID RUN_ATTEMPT PREFLIGHT_RUN WORKFLOW_BLOB
                                                    takes the records out of a downloaded log and writes the same files

KIND is `release`, or `rehearsal` for what CI prints on every run. `make` takes TAG, PREFLIGHT_RUN and GitHub's own
variables from the environment. No command needs a key.

One record is one line of the log: `FOLIAGE-HANDOFF KIND NUMBER/LAST TEXT`. Record 0 is the receipt, the others are the
jar in base64, 100 characters each. A log holds all of them once, in order, with nothing in between, or nothing is read.
`read` does not know whose log it gets. `receive.py` does, and is the one to use for a release.
"""
import base64
import hashlib
import json
import os
import re
import sys
from pathlib import Path

import release
from release import Refused

MARK = 'FOLIAGE-HANDOFF'
WORKFLOWS = {'release': '.github/workflows/private-release-build.yml', 'rehearsal': '.github/workflows/ci.yml'}
KEYS = ('schema', 'source_sha', 'tag', 'filename', 'size', 'sha256', 'rebuild_sha256', 'workflow_blob', 'run_id',
        'run_attempt', 'preflight_run')
TAG = re.compile(r'v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)')
SHA1 = re.compile(r'[0-9a-f]{40}')
NUMBER = re.compile(r'0|[1-9][0-9]{0,18}')
STAMP = re.compile(r'[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]+Z ')
WIDTH = 100
# The jar has about 100 kB today. Far more than that is not this mod.
MOST = 1 << 20
MOST_LOG = 1 << 25


def require(good, why):
    if not good:
        raise Refused(why)


def number(text):
    require(NUMBER.fullmatch(text), f'"{text}" is not a plain number')
    return int(text)


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def receipt(kind, raw, sha, tag, blob, run, attempt, preflight):
    """What a right build says about this jar. The second build has the same checksum, or there is no handover."""
    require(kind in WORKFLOWS, f'"{kind}" is neither {" nor ".join(WORKFLOWS)}')
    require(SHA1.fullmatch(sha) and SHA1.fullmatch(blob), 'the commit and the workflow file have to be named in full')
    require(TAG.fullmatch(tag), f'"{tag}" is not a tag like v0.1.1')
    require(run > 0 and attempt > 0, 'the run and its attempt have to be known')
    # A release always has a tag check behind it, a rehearsal never.
    require((preflight > 0) == (kind == 'release'), f'preflight run {preflight} does not go with a {kind}')
    require(0 < len(raw) <= MOST, f'a jar of {len(raw)} bytes is not handed over')
    return dict(zip(KEYS, (3, sha, tag, f'dynamicfoliage-{tag[1:]}.jar', len(raw), digest(raw), digest(raw), blob, run,
                           attempt, preflight), strict=True))


def files_of(raw, said):
    name = said['filename']
    return {name: raw, f'{name}.sha256': f'{said["sha256"]}  {name}\n'.encode(), 'build.json': (json.dumps(said) + '\n').encode()}


def write(folder, files):
    folder = Path(folder)
    folder.mkdir(parents=True)
    for name, raw in files.items():
        with open(folder / name, 'xb') as out:
            out.write(raw)


def contents(folder):
    return {path.name: path.read_bytes() for path in Path(folder).iterdir()}


def make(kind, first, second, folder):
    first, second = contents(first), contents(second)
    require(first == second, 'the two builds are not the same')
    env = os.environ
    name = f'dynamicfoliage-{env["TAG"][1:]}.jar'
    require(set(first) == {name, f'{name}.sha256', 'notes.md'}, f'the builds hold {sorted(first)}')
    blob = release.run('git', 'rev-parse', f'{env["GITHUB_SHA"]}:{WORKFLOWS[kind]}').strip()
    files = files_of(first[name], receipt(kind, first[name], env['GITHUB_SHA'], env['TAG'], blob, number(env['GITHUB_RUN_ID']),
                                          number(env['GITHUB_RUN_ATTEMPT']), number(env['PREFLIGHT_RUN'])))
    require(files[f'{name}.sha256'] == first[f'{name}.sha256'], 'the checksum file is about another jar')
    write(folder, files)


def records(kind, files):
    """The lines for the log. They are read back once before anything is printed."""
    said = json.loads(files['build.json'])
    require(tuple(said) == KEYS, 'the receipt has other fields than it should')
    text = base64.b64encode(files[said['filename']]).decode()
    parts = [json.dumps(said), *(text[at:at + WIDTH] for at in range(0, len(text), WIDTH))]
    lines = [f'{MARK} {kind} {at}/{len(parts) - 1} {part}' for at, part in enumerate(parts)]
    again = take(kind, '\n'.join(lines).encode(), *(said[key] for key in (
        'source_sha', 'tag', 'workflow_blob', 'run_id', 'run_attempt', 'preflight_run')))
    require(again == files, 'the folder does not hold exactly the jar, its checksum and its receipt')
    return lines


def take(kind, log, sha, tag, blob, run, attempt, preflight):
    """The three files out of a log, or Refused. Everything but the jar is known before, so it is compared, not believed."""
    require(len(log) <= MOST_LOG, 'the log is too long')
    text = log.decode('utf-8-sig', errors='replace')
    lines = [STAMP.sub('', line, count=1) for line in text.replace('\r\n', '\n').split('\n')]
    at = [index for index, line in enumerate(lines) if MARK in line]
    require(at, 'the log holds no handover')
    require(at == list(range(at[0], at[0] + len(at))), 'something stands between the records')
    parts = []
    for index, line in enumerate(lines[at[0]:at[-1] + 1]):
        start = f'{MARK} {kind} {index}/{len(at) - 1} '
        require(line.startswith(start), f'record {index} of {len(at) - 1} is missing, double, out of order or from elsewhere')
        parts.append(line[len(start):])
    body = parts[1:]
    require(body and all(len(part) == WIDTH for part in body[:-1]) and 0 < len(body[-1]) <= WIDTH, 'the jar is cut wrongly')
    require(len(body) * WIDTH <= MOST * 4 // 3 + 2 * WIDTH, 'the jar is too big')
    try:
        raw = base64.b64decode(''.join(body), validate=True)
    except ValueError:
        raise Refused('the jar is damaged') from None
    require(base64.b64encode(raw).decode() == ''.join(body), 'the jar is written in an unusual way')
    said = receipt(kind, raw, sha, tag, blob, run, attempt, preflight)
    require(parts[0] == json.dumps(said), 'the receipt is about another build, or does not fit the jar')
    return files_of(raw, said)


def keep(folder, files, tag):
    """Writes them only when the jar is one that `release.py` lets out."""
    name = f'dynamicfoliage-{tag[1:]}.jar'
    release.refuse_bytes(files[name], tag[1:])
    write(folder, files)
    print(files[f'{name}.sha256'].decode(), end='')


def emit(kind, folder):
    print('\n'.join(records(kind, contents(folder))), flush=True)


def read(kind, log, folder, sha, tag, run, attempt, preflight, blob):
    keep(folder, take(kind, Path(log).read_bytes(), sha, tag, blob, number(run), number(attempt), number(preflight)), tag)


if __name__ == '__main__':
    commands = {'make': (make, 4), 'emit': (emit, 2), 'read': (read, 9)}
    if len(sys.argv) < 2 or sys.argv[1] not in commands or len(sys.argv) - 2 != commands[sys.argv[1]][1]:
        sys.exit(__doc__)
    try:
        commands[sys.argv[1]][0](*sys.argv[2:])
    except Refused as reason:
        sys.exit(f'::error::No handover: {reason}')
