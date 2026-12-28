#!/usr/bin/env python3
"""python3 -m unittest discover -s tools/release -p 'test*.py'"""
import base64
import contextlib
import copy
import gzip
import io
import json
import os
import random
import re
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import adapter
import handoff
import main_ci
import receive
import release
from release import Refused
from test_release import TOML

SHA, BLOB, TAG = 'a' * 40, 'b' * 40, 'v0.1.1'
RUN, ATTEMPT, PREFLIGHT, JOB = 7001, 1, 6001, 9001
KNOWN = (SHA, TAG, BLOB, RUN, ATTEMPT, PREFLIGHT)
NAME = 'dynamicfoliage-0.1.1.jar'


def jar(version='0.1.1', more=()):
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as archive:
        for name in [*release.NEEDED, *more]:
            # Something that doesn't get small, so that there are enough records to play with.
            text = TOML.format(version=version, sable='required') if name.endswith('.toml') else random.Random(name).randbytes(300).hex()
            archive.writestr(zipfile.ZipInfo(name), text)
    return out.getvalue()


def files(raw=None, kind='release', known=KNOWN):
    raw = jar() if raw is None else raw
    return handoff.files_of(raw, handoff.receipt(kind, raw, *known))


def stamped(lines):
    """As GitHub gives a log: a mark at the very start, a time before each line, and other steps around it."""
    around = ['##[group]Run python3 tools/release/handoff.py emit release release-output', '##[endgroup]', *lines, 'Cleaning up']
    return ('\ufeff' + ''.join(f'2026-12-28T18:14:{at % 60:02}.4812742Z {line}\r\n' for at, line in enumerate(around))).encode()


class Log(unittest.TestCase):
    def setUp(self):
        self.files = files()
        self.lines = handoff.records('release', self.files)

    def take(self, lines, kind='release', known=KNOWN):
        return handoff.take(kind, stamped(lines), *known)

    def refuse(self, lines, why, **wrong):
        with self.assertRaisesRegex(Refused, why):
            self.take(lines, **wrong)

    def test_comes_out_as_it_went_in(self):
        self.assertGreater(len(self.lines), 20)
        self.assertEqual(self.take(self.lines), self.files)
        self.assertEqual(handoff.take('release', '\n'.join(self.lines).encode(), *KNOWN), self.files)
        self.assertEqual(sorted(self.files), ['build.json', NAME, NAME + '.sha256'])
        # Every length of the last record, with and without padding.
        for size in range(1, 160):
            raw = bytes(range(size))
            self.assertEqual(self.take(handoff.records('release', files(raw)))[NAME], raw)

    def test_missing(self):
        self.refuse([], 'no handover')
        for at in (0, 1, 7, len(self.lines) - 1):
            self.refuse(self.lines[:at] + self.lines[at + 1:], 'missing')

    def test_double(self):
        for at in (0, 7, len(self.lines) - 1):
            self.refuse(self.lines[:at + 1] + self.lines[at:], 'double')
        self.refuse(self.lines * 2, 'double')
        self.refuse([*self.lines, 'other', *self.lines], 'between')

    def test_cut_short(self):
        for much in (1, 2, len(self.lines) // 2, len(self.lines) - 1):
            self.refuse(self.lines[:-much], 'missing')
        self.refuse([*self.lines[:-1], self.lines[-1][:-4]], 'receipt')
        self.refuse([*self.lines[:5], self.lines[5][:-4], *self.lines[6:]], 'cut wrongly')
        whole = stamped(self.lines)
        for much in range(60, len(whole), 97):
            with self.assertRaises(Refused):
                handoff.take('release', whole[:-much], *KNOWN)

    def test_out_of_order(self):
        for one, other in ((0, 1), (4, 5), (3, len(self.lines) - 1)):
            lines = list(self.lines)
            lines[one], lines[other] = lines[other], lines[one]
            self.refuse(lines, 'out of order')
        # Right numbers on the wrong pieces.
        text = [line.split(' ', 3) for line in self.lines]
        text[4][3], text[5][3] = text[5][3], text[4][3]
        self.refuse([' '.join(line) for line in text], 'receipt')

    def test_from_elsewhere(self):
        self.refuse(handoff.records('rehearsal', files(kind='rehearsal', known=(*KNOWN[:5], 0))), 'elsewhere')
        self.refuse([*self.lines, f'{handoff.MARK} release 0/0 x'], 'elsewhere')
        self.refuse([f'{handoff.MARK} hello', *self.lines], 'elsewhere')
        self.refuse([f'error: {self.lines[0]}', *self.lines[1:]], 'elsewhere')
        self.refuse([*self.lines[:5], 'a word of another program', *self.lines[5:]], 'between')
        self.refuse([*self.lines[:5], '', *self.lines[5:]], 'between')
        self.refuse([*self.lines, 'later', f'see {handoff.MARK}'], 'between')

    def test_wrong_run_attempt_commit_tag_preflight_or_workflow(self):
        for at, wrong in enumerate(('c' * 40, 'v0.1.2', 'c' * 40, RUN + 1, ATTEMPT + 1, PREFLIGHT + 1)):
            known = [*KNOWN]
            known[at] = wrong
            self.refuse(self.lines, 'another build', known=known)
        for at, wrong in enumerate(('a' * 39, '0.1.1', 'B' * 40, 0, 0, 0)):
            known = [*KNOWN]
            known[at] = wrong
            with self.assertRaises(Refused):
                self.take(self.lines, known=known)

    def test_no_receipt_for_half_an_order(self):
        handoff.receipt('release', b'x', *KNOWN)
        for at, wrong in ((0, 'a' * 39), (0, 'A' * 40), (1, '0.1.1'), (1, 'v0.1.1-a'), (2, 'b' * 41), (3, 0), (4, 0), (5, 0)):
            known = [*KNOWN]
            known[at] = wrong
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                handoff.receipt('release', b'x', *known)
        for kind, preflight in (('other', PREFLIGHT), ('rehearsal', PREFLIGHT), ('release', 0)):
            with self.subTest(kind=kind), self.assertRaises(Refused):
                handoff.receipt(kind, b'x', *KNOWN[:5], preflight)

    def test_terminal_escapes(self):
        """Every real log has colours in it. Outside of the records they mean nothing. In or at a record they make it a
        wrong one, and are never taken out to make it right."""
        red, plain = '\x1b[31m', '\x1b[0m'
        self.assertEqual(self.take([f'{red}before{plain}', *self.lines, f'{red}after{plain}', '\x1b]0;title\x07']), self.files)
        for at in (0, 1, 7, len(self.lines) - 1):
            line = self.lines[at]
            for wrong in (red + line, line + plain, red + line + plain, line.replace(' ', f'{red} ', 1), line.replace('FOLIAGE', f'FOLIAGE{plain}'),
                          line[:-5] + red + line[-5:], line[:-5] + '\x1b' + line[-5:], line[:-5] + '\b' + line[-5:], line + '\r', '\x1b[2K\r' + line):
                with self.subTest(at=at, wrong=wrong[:20]), self.assertRaises(Refused):
                    self.take([*self.lines[:at], wrong, *self.lines[at + 1:]])
            with self.assertRaisesRegex(Refused, 'between'):
                self.take([*self.lines[:at + 1], plain, *self.lines[at + 1:], f'{handoff.MARK}'])

    def test_wrong_bytes(self):
        for at in (1, 9, len(self.lines) - 1):
            start, text = self.lines[at].rsplit(' ', 1)
            for wrong in ('A' + text[1:] if text[0] != 'A' else 'B' + text[1:], '*' + text[1:], '***' + text[3:], '\u00e4' + text[1:], '=' + text[1:]):
                with self.assertRaises(Refused, msg=wrong):
                    self.take([*self.lines[:at], f'{start} {wrong}', *self.lines[at + 1:]])

    def test_only_one_way_to_write_it(self):
        lines = handoff.records('release', files(b'1234'))
        self.assertTrue(lines[-1].endswith(' MTIzNA=='))
        self.refuse([lines[0], lines[1].replace('NA==', 'NB==')], 'unusual')
        for wrong in (lines[1] + ' ', lines[1].replace('MTIz', 'MTIz '), lines[1].replace(' 1/1 ', ' 01/1 '), lines[1].replace(' 1/1 ', '  1/1 ')):
            with self.assertRaises(Refused, msg=wrong):
                self.take([lines[0], wrong])

    def test_receipt_word_for_word(self):
        start = f'{handoff.MARK} release 0/{len(self.lines) - 1} '
        said = json.loads(self.files['build.json'])
        self.assertEqual(tuple(said), handoff.KEYS)
        self.assertEqual(said['sha256'], said['rebuild_sha256'])
        for key, value in said.items():
            for wrong in ({**said, key: 'other'}, {name: it for name, it in said.items() if name != key}, {**said, key: [value]}):
                self.refuse([start + json.dumps(wrong), *self.lines[1:]], 'receipt')
        for wrong in ('', '{', json.dumps(said, indent=1).replace('\n', ' '), json.dumps({**said, 'more': 1}),
                      json.dumps(said)[:-1] + f', "tag": "{TAG}"}}', json.dumps(said) + ' '):
            self.refuse([start + wrong, *self.lines[1:]], 'receipt')

    def test_never_too_much(self):
        with self.assertRaisesRegex(Refused, 'not handed over'):
            files(bytes(handoff.MOST + 1))
        self.assertEqual(len(self.take(handoff.records('release', files(bytes(handoff.MOST))))[NAME]), handoff.MOST)
        many = [f'{handoff.MARK} release {at}/{20000} {"A" * 100}' for at in range(20001)]
        self.refuse(many, 'too big')
        with self.assertRaisesRegex(Refused, 'too long'):
            handoff.take('release', bytes(handoff.MOST_LOG + 1), *KNOWN)


class Making(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        for name in ('one', 'two'):
            self.pack(name, jar())

    def pack(self, name, raw):
        handoff.write(self.folder / name, {NAME: raw, f'{NAME}.sha256': f'{handoff.digest(raw)}  {NAME}\n'.encode(), 'notes.md': b'Words.\n'})

    def make(self, first='one', second='two', kind='release', **env):
        env = dict(GITHUB_SHA=SHA, TAG=TAG, GITHUB_RUN_ID=str(RUN), GITHUB_RUN_ATTEMPT='1', PREFLIGHT_RUN=str(PREFLIGHT)) | env
        with patch.dict(os.environ, env), patch.object(release, 'run', return_value=BLOB + '\n') as run:
            handoff.make(kind, self.folder / first, self.folder / second, self.folder / 'out')
        run.assert_called_once_with('git', 'rev-parse', f'{SHA}:{handoff.WORKFLOWS[kind]}')
        return handoff.contents(self.folder / 'out')

    def test_two_same_builds(self):
        self.assertEqual(self.make(), files())
        with contextlib.redirect_stdout(io.StringIO()) as log:
            handoff.emit('release', self.folder / 'out')
        self.assertEqual(handoff.take('release', stamped(log.getvalue().splitlines()), *KNOWN), files())
        with self.assertRaises(FileExistsError):
            self.make()

    def test_two_other_builds(self):
        self.pack('three', jar(more=['pack.mcmeta']))
        with self.assertRaisesRegex(Refused, 'not the same'):
            self.make(second='three')
        (self.folder / 'two' / 'notes.md').write_text('Other words.\n')
        with self.assertRaisesRegex(Refused, 'not the same'):
            self.make()
        self.assertFalse((self.folder / 'out').exists())

    def test_strange_folders_and_checksums(self):
        for name in ('one', 'two'):
            (self.folder / name / f'{NAME}.sha256').write_text(f'{"0" * 64}  {NAME}\n')
        with self.assertRaisesRegex(Refused, 'another jar'):
            self.make()
        for name in ('one', 'two'):
            (self.folder / name / 'more').write_text('x')
        with self.assertRaisesRegex(Refused, 'the builds hold'):
            self.make()

    def test_a_release_has_a_tag_check_and_a_rehearsal_has_none(self):
        for wrong in (dict(PREFLIGHT_RUN='0'), dict(PREFLIGHT_RUN='6001x'), dict(kind='rehearsal'), dict(GITHUB_RUN_ID='-1')):
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                self.make(**wrong)
        self.make(kind='rehearsal', PREFLIGHT_RUN='0')

    def test_a_changed_folder_is_not_printed(self):
        self.make()
        out = self.folder / 'out'
        for change in (lambda: (out / NAME).write_bytes(jar(more=['pack.mcmeta'])), lambda: (out / 'more').write_text('x')):
            change()
            with contextlib.redirect_stdout(io.StringIO()) as log, self.assertRaises(Refused):
                handoff.emit('release', out)
            self.assertEqual(log.getvalue(), '')
            (out / NAME).write_bytes(jar())


class Kept(unittest.TestCase):
    """What `read` and `receive` write down."""

    def keep(self, raw):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()) as said:
            log, out = Path(folder) / 'log', Path(folder) / 'out'
            log.write_bytes(stamped(handoff.records('release', files(raw))))
            try:
                handoff.read('release', log, out, SHA, TAG, str(RUN), str(ATTEMPT), str(PREFLIGHT), BLOB)
            except Refused:
                self.assertFalse(out.exists())
                self.assertEqual(said.getvalue(), '')
                raise
            self.assertEqual(said.getvalue(), f'{handoff.digest(raw)}  {NAME}\n')
            return handoff.contents(out)

    def test_ours(self):
        self.assertEqual(self.keep(jar()), files())

    def test_a_jar_that_may_not_go_out(self):
        damaged = bytearray(jar())
        damaged[jar().index(b'modLoader')] ^= 1
        for raw in (jar(more=['dev/ryanhcode/sable/A.class']), jar(more=['META-INF/jarjar/a.jar']), jar(version='0.1.0'),
                    b'no jar', jar()[:-30], bytes(damaged)):
            with self.assertRaises(Refused):
                self.keep(raw)


class Bounds(unittest.TestCase):
    """A jar is measured before anything in it is unpacked."""

    def refuse(self, raw, why):
        self.assertLessEqual(len(raw), handoff.MOST)
        with patch.object(zipfile.ZipFile, 'open', side_effect=AssertionError('unpacked')), self.assertRaisesRegex(Refused, why):
            release.refuse_bytes(raw, '0.1.1')

    def packed(self, entries, **how):
        out = io.BytesIO(jar())
        with zipfile.ZipFile(out, 'a', zipfile.ZIP_DEFLATED) as archive:
            for name, size in entries:
                archive.writestr(name, bytes(size), **how)
        return out.getvalue()

    def test_too_much(self):
        code = release.CODE
        self.refuse(self.packed([(f'{code}A{at}.class', 0) for at in range(release.MOST_ENTRIES)]), 'too much')
        self.refuse(self.packed([(f'{code}Bomb.class', 1 << 28)]), 'too much')
        self.refuse(self.packed([(f'{code}A{at}.class', release.MOST_UNPACKED // 8) for at in range(8)]), 'too much')
        self.refuse(self.packed([('META-INF/MANIFEST.MF', release.MOST_MANIFEST + 1)]), 'too long')
        self.refuse(self.packed([(f'{code}A.class', 9)], compress_type=zipfile.ZIP_BZIP2), 'unusual')
        locked = bytearray(jar())
        locked[locked.rindex(b'PK\x01\x02') + 8] |= 1
        self.refuse(bytes(locked), 'unusual')
        release.refuse_bytes(self.packed([(f'{code}A.class', 1 << 20), ('META-INF/MANIFEST.MF', release.MOST_MANIFEST)]), '0.1.1')

    def test_a_description_that_is_longer_than_it_says(self):
        name, text = 'META-INF/neoforge.mods.toml', TOML.format(version='0.1.1', sable='required')
        out = io.BytesIO()
        with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as archive:
            for needed in release.NEEDED:
                archive.writestr(needed, text + '\n' * (1 << 24) if needed == name else 'x')
            archive.getinfo(name).file_size = len(text)
        self.assertLess(len(out.getvalue()), handoff.MOST)
        asked = []
        read = zipfile.ZipExtFile.read
        with patch.object(zipfile.ZipExtFile, 'read', lambda file, much=-1: asked.append(much) or read(file, much)), self.assertRaises(Refused):
            release.refuse_bytes(out.getvalue(), '0.1.1')
        self.assertEqual(asked, [release.MOST_MANIFEST + 1])


class RealLog(unittest.TestCase):
    """The log of a real job on GitHub, as downloaded: run 52359006595, job 161945801121, with all its colours."""

    KNOWN = ('7629bac995d93bfb552acbc29c7c9c776a77eac0', 'v0.1.1', '77948b6c7ec35eeef815a91075f6976f307cbbfc', 52359006595, 1, 0)

    @classmethod
    def setUpClass(cls):
        cls.log = gzip.decompress((Path(__file__).parent / 'testdata/rehearsal-log.gz').read_bytes())

    def test_the_jar_comes_out(self):
        self.assertGreater(self.log.count(b'\x1b['), 100)
        found = handoff.take('rehearsal', self.log, *self.KNOWN)
        self.assertEqual(handoff.digest(found[NAME]), '05659cc615f782779eaf4a3f22621944947d8855b3b4c716e8c203b790d06031')
        self.assertEqual(len(found[NAME]), 108555)
        release.refuse_bytes(found[NAME], '0.1.1')

    def test_never_as_a_release(self):
        with self.assertRaisesRegex(Refused, 'elsewhere'):
            handoff.take('release', self.log, *self.KNOWN[:5], PREFLIGHT)

    def test_with_one_colour_more(self):
        for at in (0, 700, 1448):
            for mark in (f'{handoff.MARK} rehearsal {at}/1448 '.encode(),):
                self.assertEqual(self.log.count(mark), 1)
                for wrong in (b'\x1b[36;1m' + mark, mark + b'\x1b[0m'):
                    with self.subTest(at=at), self.assertRaises(Refused):
                        handoff.take('rehearsal', self.log.replace(mark, wrong), *self.KNOWN)


REPOSITORY = {'id': main_ci.SOURCE_ID, 'full_name': main_ci.SOURCE, 'private': True}
BOT = {'id': 41898282, 'login': 'github-actions[bot]', 'type': 'Bot'}
OWNER = {'id': 10604446, 'login': 'brooswit', 'type': 'User'}
CHECKED, FIRST = 'd' * 40, 8001
POLICY = dict(workflow_blob=BLOB, preflight_blob=CHECKED, runner_id=21, runner_name='the-machine', runner_group_id=1)


class GitHub:
    """GitHub's answers about one right run. `later` changes them once the log was read."""

    def __init__(self):
        self.blob = dict(type='file', path=receive.PATH, sha=BLOB)
        self.check_blob = dict(type='file', path=receive.PREFLIGHT_PATH, sha=CHECKED)
        self.check = dict(id=PREFLIGHT, run_attempt=1, head_sha=SHA, workflow_id=receive.PREFLIGHT_ID, path=receive.PREFLIGHT_PATH, event='push',
                          head_branch=TAG, referenced_workflows=[], repository=dict(REPOSITORY), head_repository=dict(REPOSITORY),
                          actor=dict(OWNER), triggering_actor=dict(OWNER), status='completed', conclusion='success')
        self.check_job = dict(id=FIRST, name=receive.PREFLIGHT_JOB, run_id=PREFLIGHT, run_attempt=1, head_sha=SHA, status='completed',
                              conclusion='success', labels=['ubuntu-24.04'],
                              steps=[dict(name=name, status='completed', conclusion='success') for name in ('Set up job', *receive.PREFLIGHT_STEPS)])
        self.check_jobs = dict(total_count=1, jobs=[self.check_job])
        self.run = dict(id=RUN, run_attempt=ATTEMPT, head_sha=SHA, workflow_id=receive.WORKFLOW_ID, path=receive.PATH, event='workflow_dispatch',
                        head_branch='main', referenced_workflows=[], repository=dict(REPOSITORY), head_repository=dict(REPOSITORY),
                        actor=dict(BOT), triggering_actor=dict(BOT), status='completed', conclusion='success')
        steps = ['Set up job', *receive.STEPS, 'Complete job']
        self.job = dict(id=JOB, name=receive.JOB, run_id=RUN, run_attempt=ATTEMPT, head_sha=SHA, status='completed', conclusion='success',
                        labels=[main_ci.RUNNER], runner_id=21, runner_name='the-machine', runner_group_id=1, steps=[dict(name=name, status='completed', conclusion='success') for name in steps])
        self.jobs = dict(total_count=1, jobs=[self.job])
        self.log = stamped(handoff.records('release', files()))
        self.later = lambda: None

    def ask(self, path):
        return copy.deepcopy({
            f'contents/{receive.PATH}?ref={SHA}': self.blob,
            f'contents/{receive.PREFLIGHT_PATH}?ref={SHA}': self.check_blob,
            f'actions/runs/{PREFLIGHT}': self.check,
            f'actions/runs/{PREFLIGHT}/attempts/1/jobs?per_page=100': self.check_jobs,
            f'actions/runs/{RUN}': self.run,
            f'actions/runs/{RUN}/attempts/{ATTEMPT}/jobs?per_page=100': self.jobs,
        }[path])

    def log_of(self, job):
        assert job == JOB
        self.later()
        return self.log


class Received(unittest.TestCase):
    def receive(self, github, known=(SHA, TAG, RUN, ATTEMPT, PREFLIGHT), policy=POLICY):
        return receive.receive(github.ask, github.log_of, policy, *known)

    def test_the_right_run(self):
        github = GitHub()
        found = self.receive(github)
        self.assertEqual(found.files, files())
        self.assertEqual(found.provenance, dict(
            transport='job-log', source=main_ci.SOURCE, source_id=main_ci.SOURCE_ID, source_sha=SHA, tag=TAG,
            preflight=dict(run_id=PREFLIGHT, run_attempt=1, workflow_id=470591127, workflow_blob=CHECKED, job_id=FIRST),
            build=dict(run_id=RUN, run_attempt=1, workflow_id=470591125, workflow_blob=BLOB, job_id=JOB, runner_id=21),
            log=dict(sha256=handoff.digest(github.log), size=len(github.log))))

    def test_another_machine_with_the_same_label(self):
        for wrong in (dict(runner_id=22), dict(runner_id=None), dict(runner_name='the-machine-2'), dict(runner_group_id=2)):
            github = GitHub()
            github.job.update(wrong)
            with self.subTest(wrong=wrong), self.assertRaisesRegex(Refused, 'another machine'):
                self.receive(github)
            github = GitHub()
            github.later = lambda: github.job.update(wrong)
            with self.subTest(later=wrong), self.assertRaisesRegex(Refused, 'another machine'):
                self.receive(github)

    def test_a_tag_that_failed_stays_finished(self):
        self.assertIn('v0.1.0', receive.FINISHED)
        with self.assertRaisesRegex(Refused, 'had its one build'):
            self.receive(GitHub(), known=(SHA, 'v0.1.0', RUN, ATTEMPT, PREFLIGHT))
        # Even with everything else right.
        raw = jar(version='0.1.0')
        old = handoff.files_of(raw, handoff.receipt('release', raw, SHA, 'v0.1.0', *KNOWN[2:]))
        came = self.receive(GitHub()).provenance | {'tag': 'v0.1.0'}
        with self.assertRaisesRegex(Refused, 'had its one build'):
            adapter.order(receive.Received(old, came), adapter.ROUTE)

    def test_a_commit_that_is_not_named_in_full(self):
        for wrong in ('main', SHA[:39], ''):
            with self.assertRaisesRegex(Refused, 'in full'):
                self.receive(GitHub(), known=(wrong, TAG, RUN, ATTEMPT, PREFLIGHT))

    def test_wrong_tag_checks(self):
        for wrong in (dict(id=1), dict(run_attempt=2), dict(head_sha='c' * 40), dict(workflow_id=receive.WORKFLOW_ID), dict(path=receive.PATH),
                      dict(event='workflow_dispatch'), dict(head_branch='v0.1.0'), dict(head_branch='main'), dict(referenced_workflows=[{}]),
                      dict(repository={}), dict(head_repository={}), dict(actor=BOT), dict(triggering_actor=BOT), dict(conclusion='failure')):
            for late in (False, True):
                github = GitHub()
                if late:
                    github.later = lambda: github.check.update(wrong)
                else:
                    github.check.update(wrong)
                with self.subTest(wrong=wrong, late=late), self.assertRaises(Refused):
                    self.receive(github)
        for wrong in (dict(name='other'), dict(run_id=RUN), dict(labels=[main_ci.RUNNER]), dict(steps=[]), dict(conclusion='failure'), dict(id=0)):
            github = GitHub()
            github.check_job.update(wrong)
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                self.receive(github)
        for wrong in (dict(sha='c' * 40), dict(path=receive.PATH), dict(type='dir')):
            github = GitHub()
            github.check_blob.update(wrong)
            with self.subTest(wrong=wrong), self.assertRaisesRegex(Refused, 'approved'):
                self.receive(github)
        github = GitHub()
        github.later = lambda: github.check_job.update(id=FIRST + 1)
        with self.assertRaisesRegex(Refused, 'meanwhile'):
            self.receive(github)

    def test_policy(self):
        self.assertEqual(receive.policy_of(json.dumps(POLICY)), POLICY)
        for wrong in ([], {}, POLICY | {'more': 1}, {key: value for key, value in POLICY.items() if key != 'runner_id'}, POLICY | {'runner_id': '21'},
                      POLICY | {'runner_id': 0}, POLICY | {'runner_group_id': True}, POLICY | {'runner_name': ''}, POLICY | {'workflow_blob': 'main'},
                      POLICY | {'preflight_blob': 'D' * 40}):
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                receive.policy_of(json.dumps(wrong))
        for wrong in ('', '{', json.dumps(POLICY)[:-1] + ', "runner_id": 22}'):
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                receive.policy_of(wrong)

    def test_a_jar_that_may_not_go_out(self):
        github = GitHub()
        github.log = stamped(handoff.records('release', files(jar(version='0.1.2'))))
        with self.assertRaisesRegex(Refused, 'not dynamicfoliage 0.1.1'):
            self.receive(github)

    def test_another_workflow_than_the_approved_one(self):
        for wrong in (dict(sha='c' * 40), dict(type='symlink'), dict(path='other')):
            github = GitHub()
            github.blob.update(wrong)
            with self.assertRaisesRegex(Refused, 'approved'):
                self.receive(github)

    def test_wrong_runs(self):
        user = dict(id=1, login='brooswit', type='User')
        for wrong in (dict(id=1), dict(run_attempt=2), dict(head_sha='c' * 40), dict(workflow_id=main_ci.WORKFLOW_ID), dict(path='other'),
                      dict(event='push'), dict(head_branch='other'), dict(referenced_workflows=[{}]), dict(repository={}),
                      dict(head_repository=REPOSITORY | {'id': 1}), dict(repository=REPOSITORY | {'private': False}), dict(actor=user),
                      dict(triggering_actor=user), dict(actor=None), dict(status='in_progress'), dict(conclusion='failure'), dict(conclusion='cancelled')):
            github = GitHub()
            github.run.update(wrong)
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                self.receive(github)
            # The same, but only after the log was read.
            github = GitHub()
            github.later = lambda: github.run.update(wrong)
            with self.subTest(later=wrong), self.assertRaises(Refused):
                self.receive(github)

    def test_wrong_jobs(self):
        for wrong in (dict(name='other'), dict(run_id=1), dict(run_attempt=2), dict(head_sha='c' * 40), dict(status='in_progress'),
                      dict(conclusion='failure'), dict(conclusion='skipped'), dict(labels=['ubuntu-24.04']), dict(labels=[main_ci.RUNNER, 'x']),
                      dict(id=0), dict(id=None), dict(steps=[])):
            github = GitHub()
            github.job.update(wrong)
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                self.receive(github)
        for change in (lambda jobs: jobs.update(jobs=[]), lambda jobs: jobs.update(jobs=jobs['jobs'] * 2, total_count=2),
                       lambda jobs: jobs.update(total_count=2), lambda jobs: jobs.clear()):
            github = GitHub()
            change(github.jobs)
            with self.assertRaises(Refused):
                self.receive(github)
        github = GitHub()
        github.later = lambda: github.job.update(id=JOB + 1)
        with self.assertRaisesRegex(Refused, 'meanwhile'):
            self.receive(github)

    def test_wrong_steps(self):
        for at in range(1, len(receive.STEPS) + 1):
            for change in (lambda steps: steps.pop(at), lambda steps: steps.append(steps[at]), lambda steps: steps[at].update(conclusion='skipped'),
                           lambda steps: steps[at].update(conclusion='failure'), lambda steps: steps[at].update(status='in_progress')):
                github = GitHub()
                change(github.job['steps'])
                with self.subTest(at=at), self.assertRaises(Refused):
                    self.receive(github)

    def test_a_right_run_with_a_wrong_log(self):
        lines = handoff.records('release', files())
        for log in (b'', stamped(lines[:-1]), stamped(lines * 2), stamped(handoff.records('release', files(known=(*KNOWN[:3], RUN - 1, 1, PREFLIGHT))))):
            github = GitHub()
            github.log = log
            with self.assertRaises(Refused):
                self.receive(github)


class Asking(unittest.TestCase):
    """How GitHub is asked, with a pretended `gh`."""

    GH = '''#!/usr/bin/env bash
echo "$*" >> "$CALLS"
if [ "$*" = "api --help" ]; then echo "  --cache duration $OPTION"; exit; fi
case "$*" in *--allow-escape-sequences) raw=yes ;; esac
if [ "$MODE" = new ] && [ -z "$raw" ]; then echo "the response contains terminal escape sequences" >&2; exit 1; fi
if [ "$MODE" = old ] && [ -n "$raw" ]; then echo "unknown flag" >&2; exit 1; fi
if [ "$MODE" = fails ]; then printf half; printf '\\033[31mno\\n' >&2; exit 4; fi
if [ "$MODE" = endless ]; then exec yes; fi
if [ "$MODE" = silent ]; then exec sleep 60; fi
printf '\\033[31mred\\r\\n\\377'
'''

    def github(self, mode, *asked, option='', **more):
        with tempfile.TemporaryDirectory() as folder:
            gh, calls = Path(folder) / 'gh', Path(folder) / 'calls'
            gh.write_text(self.GH)
            gh.chmod(0o755)
            with patch.dict(os.environ, PATH=f'{folder}:{os.environ["PATH"]}', MODE=mode, OPTION=option, CALLS=str(calls)), \
                    contextlib.redirect_stdout(io.StringIO()) as out, contextlib.redirect_stderr(io.StringIO()) as err:
                try:
                    return receive.github(*asked, **more)
                finally:
                    self.assertEqual(out.getvalue() + err.getvalue(), '')
                    self.calls = calls.read_text().splitlines()

    def test_a_log_byte_for_byte(self):
        path = f'api repos/{main_ci.SOURCE}/actions/jobs/1/logs'
        self.assertEqual(self.github('new', 'actions/jobs/1/logs', 99, raw=True, option=receive.RAW), b'\x1b[31mred\r\n\xff')
        self.assertEqual(self.calls, ['api --help', f'{path} --allow-escape-sequences'])
        self.assertEqual(self.github('old', 'actions/jobs/1/logs', 99, raw=True), b'\x1b[31mred\r\n\xff')
        self.assertEqual(self.calls, ['api --help', path])

    def test_everything_else_without_that_option(self):
        with self.assertRaisesRegex(Refused, 'gh ended with 1'):
            self.github('new', 'actions/runs/1', option=receive.RAW)
        self.assertEqual(len(self.calls), 1)

    def test_no_answer(self):
        with self.assertRaisesRegex(Refused, r"gh ended with 4 about x: '\\x1b\[31mno\\n'"):
            self.github('fails', 'x')

    def test_never_more_than_asked_for(self):
        for much in (1, 100000):
            with self.assertRaisesRegex(Refused, f'more than {much} bytes'):
                self.github('endless', 'x', much)
        self.assertEqual(len(self.github('', 'x', 11)), 11)
        with self.assertRaisesRegex(Refused, 'more than 10 bytes'):
            self.github('', 'x', 10)

    def test_never_waits_for_ever(self):
        with patch.object(receive, 'SECONDS', 0.5), self.assertRaisesRegex(Refused, 'gh ended with -9'):
            self.github('silent', 'x')

    def test_answers_that_are_none(self):
        for answer in (b'', b'{', b'[]', b'\xff'):
            with patch.object(receive, 'github', return_value=answer), self.assertRaises(Refused):
                receive.ask_github('x')


class DryRun(unittest.TestCase):
    """The whole way from GitHub's answers to the order for the controller."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        (self.folder / 'route').write_text(json.dumps(adapter.ROUTE))
        (self.folder / 'policy').write_text(json.dumps(POLICY))
        self.github = GitHub()
        self.known = (self.folder / 'policy', SHA, TAG, str(RUN), str(ATTEMPT), str(PREFLIGHT))

    def answer(self, path, most=0, raw=False):
        log = path == f'actions/jobs/{JOB}/logs'
        self.assertEqual((most, raw), (handoff.MOST_LOG, True) if log else (0, False))
        return self.github.log_of(JOB) if log else json.dumps(self.github.ask(path)).encode()

    def run_it(self, what, *asked):
        before = sorted(self.folder.iterdir())
        with patch.object(receive, 'github', self.answer), contextlib.redirect_stdout(io.StringIO()) as said:
            try:
                what(*asked)
            except Refused:
                self.assertEqual((said.getvalue(), sorted(self.folder.iterdir())), ('', before))
                raise
        return said.getvalue()

    def test_the_order(self):
        before = sorted(self.folder.iterdir())
        said = json.loads(self.run_it(adapter.main, self.folder / 'route', *self.known))
        self.assertEqual(sorted(self.folder.iterdir()), before)
        self.assertEqual(list(said), ['schema', 'version', 'route', 'provenance', 'receipt', 'files'])
        self.assertEqual((said['version'], said['route']), ('0.1.1', adapter.ROUTE))
        self.assertEqual(said['receipt'], json.loads(files()['build.json']))
        self.assertEqual(said['files'][NAME], dict(size=len(jar()), sha256=handoff.digest(jar())))
        self.assertEqual(sorted(said['files']), sorted(files()))
        self.assertEqual(said['provenance']['build']['job_id'], JOB)
        self.assertEqual(said['provenance']['log'], dict(sha256=handoff.digest(self.github.log), size=len(self.github.log)))
        self.assertNotIn('artifact', json.dumps(said))

    def test_the_folder(self):
        self.assertEqual(self.run_it(receive.main, *self.known[:1], self.folder / 'out', *self.known[1:]), f'{handoff.digest(jar())}  {NAME}\n')
        found = handoff.contents(self.folder / 'out')
        self.assertEqual(json.loads(found.pop('provenance.json'))['build']['job_id'], JOB)
        self.assertEqual(found, files())
        with self.assertRaises(FileExistsError):
            self.run_it(receive.main, *self.known[:1], self.folder / 'out', *self.known[1:])

    def test_nothing_from_a_wrong_run(self):
        self.github.job.update(runner_id=22)
        with self.assertRaises(Refused):
            self.run_it(adapter.main, self.folder / 'route', *self.known)
        with self.assertRaises(Refused):
            self.run_it(receive.main, *self.known[:1], self.folder / 'out', *self.known[1:])

    def test_wrong_routes(self):
        for wrong in ({}, [], adapter.ROUTE | {'public': 'brooswit-minecraft/other'}, adapter.ROUTE | {'public_id': 1}, adapter.ROUTE | {'more': 1},
                      adapter.ROUTE | {'source_id': float(main_ci.SOURCE_ID)}, adapter.ROUTE | {'public': main_ci.SOURCE, 'public_id': main_ci.SOURCE_ID}):
            (self.folder / 'route').write_text(json.dumps(wrong))
            with self.subTest(wrong=wrong), self.assertRaisesRegex(Refused, 'route'):
                self.run_it(adapter.main, self.folder / 'route', *self.known)
        for wrong in ('', json.dumps(adapter.ROUTE)[:-1] + ', "public_id": 1}'):
            (self.folder / 'route').write_text(wrong)
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                self.run_it(adapter.main, self.folder / 'route', *self.known)

    def test_parts_of_two_releases(self):
        right = receive.receive(self.github.ask, self.github.log_of, POLICY, SHA, TAG, RUN, ATTEMPT, PREFLIGHT)
        adapter.order(right, adapter.ROUTE)

        def came(part=None, **other):
            new = copy.deepcopy(right.provenance)
            (new[part] if part else new).update(other)
            return right._replace(provenance=new)

        for wrong in (came(tag='v0.1.2'), came(tag='v0.1.0'), came(source_sha='c' * 40), came(transport='artifact'), came(source='x'), came(source_id=1),
                      came(more=1), came('build', run_id=RUN + 1), came('build', run_attempt=2), came('build', workflow_blob='c' * 40),
                      came('build', job_id=0), came('build', job_id=None), came('build', runner_id=0), came('preflight', run_id=1), came('preflight', job_id=0),
                      came('log', sha256=''), came('log', size=0),
                      right._replace(files=files(jar(more=['pack.mcmeta'])) | {'build.json': files()['build.json']}),
                      right._replace(files=files(jar(version='0.1.2'))), right._replace(files=right.files | {'more': b''}),
                      right._replace(files={name: raw for name, raw in right.files.items() if name != NAME})):
            with self.subTest(wrong=wrong.provenance), self.assertRaises(Refused):
                adapter.order(wrong, adapter.ROUTE)


def steps_of(text):
    """The names GitHub shows for the steps of a workflow, as far as they are written down."""
    return re.findall(r'^      - (?:name|run): (.+)$', text, re.MULTILINE)


class Workflows(unittest.TestCase):
    """What the scripts expect of the workflows has to be in them. GitHub gives no error for a step with another name."""

    def setUp(self):
        folder = release.ROOT / '.github/workflows'
        self.ci, self.build, self.tag = ((folder / name).read_text() for name in ('ci.yml', 'private-release-build.yml', 'private-release-tag.yml'))

    def test_expected_steps(self):
        self.assertEqual(sorted(set(receive.STEPS) & set(steps_of(self.build))), sorted(receive.STEPS))
        build = self.ci[self.ci.index('\n  build:'):self.ci.index('\n  checks:')]
        for name in main_ci.REQUIRED['Build and unit tests']:
            self.assertEqual(steps_of(build).count(name.removeprefix('Run ')), 1, name)
        self.assertIn(f'\n  {receive.JOB}:\n', self.build)
        self.assertIn(f'\n  {receive.PREFLIGHT_JOB}:\n', self.tag)
        self.assertEqual(self.tag.count('runs-on: ubuntu-24.04'), 1)
        for name in receive.PREFLIGHT_STEPS:
            self.assertEqual(steps_of(self.tag).count(name), 1, name)

    def test_the_machine_is_looked_at_before_anything_is_built(self):
        for text, first in ((self.build, 'Verify main and exact approved tag'), (self.ci, 'gradle --no-daemon --stacktrace clean build')):
            self.assertLess(text.index('run: tools/release/runner-ready.sh'), text.index(first))

    def test_a_release_only_reads_and_stores_nothing(self):
        permissions = re.findall(r'^\s*permissions:.*(?:\n {2,}[\w-]+: \w+$)*', self.build, re.MULTILINE)
        self.assertEqual(permissions, ['permissions:\n  contents: read\n  actions: read'])
        self.assertNotIn('artifact@', self.build)
        for text in (self.ci, self.build):
            self.assertNotIn('secrets.', text)
            self.assertNotIn(': write', text)

    def test_main_does_not_need_the_artifact_storage(self):
        self.assertNotIn('download-artifact@', self.ci)
        uploads = self.ci.split('- uses: actions/upload-artifact@')[1:]
        self.assertGreater(len(uploads), 3)
        for upload in uploads:
            step = upload.split('\n      - ')[0]
            self.assertRegex(step, r"\n        if: [^\n]*github\.event_name == 'pull_request'")
            self.assertIn('\n        continue-on-error: true\n', step)


class Machine(unittest.TestCase):
    """runner-ready.sh with a pretended `gh`."""

    GH = '''#!/usr/bin/env bash
case "$1" in
  --version) echo gh version 2 ;;
  auth) [ -n "$SAVED" ] && [ -z "${GH_TOKEN:-}${GITHUB_TOKEN:-}" ] && echo saved ;;
  api) [ "$2 $3 $4" = "repos/o/r --jq .id" ] && [ "${GH_TOKEN:-}" = of-the-job ] && echo "$ANSWER" ;;
esac
'''

    def ready(self, gh=GH, without=(), **env):
        with tempfile.TemporaryDirectory() as folder:
            script = (release.ROOT / 'tools/release/runner-ready.sh')
            names = re.search(r'for program in (.+); do', script.read_text())[1].split()
            self.assertIn('gh', names)
            for name in names:
                if name in without:
                    continue
                path = Path(folder) / name
                if name in ('gh', 'java'):
                    path.write_text(gh if name == 'gh' else '#!/usr/bin/env bash\n')
                    path.chmod(0o755)
                else:
                    real = subprocess.run(['bash', '-c', f'command -v {name}'], capture_output=True, text=True).stdout.strip()
                    path.symlink_to(real or '/bin/true')
            (Path(folder) / 'env').symlink_to('/usr/bin/env')
            env = dict(PATH=folder, GITHUB_REPOSITORY='o/r', GITHUB_REPOSITORY_ID='5', GH_TOKEN='of-the-job', SAVED='', ANSWER='5') | env
            done = subprocess.run(['/usr/bin/env', 'bash', str(script)], env=env, capture_output=True, text=True)
            self.assertNotIn('of-the-job', done.stdout + done.stderr)
            self.assertEqual(done.returncode == 0, 'RELEASE_RUNNER_READY' in done.stdout)
            return done

    def test_ready(self):
        done = self.ready()
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)

    def test_not_ready(self):
        for wrong, why in ((dict(without=['gh']), 'not installed .*: gh$'), (dict(without=['java', 'unzip']), 'not installed .*: java unzip$'),
                           (dict(SAVED='yes'), 'saved login'), (dict(ANSWER='6'), "repository '6'"), (dict(GH_TOKEN=''), 'can not ask'),
                           (dict(gh='#!/usr/bin/env bash\nexit 1\n'), 'gh does not start')):
            with self.subTest(wrong=wrong):
                done = self.ready(**wrong)
                self.assertEqual(done.returncode, 1)
                self.assertRegex(re.sub(r'\n(?!.*::error)', '\n', done.stdout), re.compile(why, re.MULTILINE))


if __name__ == '__main__':
    unittest.main()
