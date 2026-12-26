#!/usr/bin/env python3
"""python3 tools/release/test_release.py"""
import tempfile
import unittest
import zipfile
from pathlib import Path

import release
from release import Refused

TOML = '''modLoader="javafml"
[[mods]]
modId="dynamicfoliage"
version="{version}"
[[dependencies.dynamicfoliage]]
modId="sable"
type="{sable}"
[[dependencies.dynamicfoliage]]
modId="sickosobservability"
type="optional"
'''
LOG = '# Changelog\n\nWords.\n\n## 0.2.0\n\nNew.\n\n### More\n\n- a\n\n## 0.1.0\n\nFirst.\n'
SHA = 'a' * 40


class Changelog(unittest.TestCase):
    def test_a_section_goes_out_word_for_word(self):
        self.assertEqual(release.notes(LOG, '0.2.0'), 'New.\n\n### More\n\n- a')
        self.assertEqual(release.notes(LOG, '0.1.0'), 'First.')
        self.assertEqual(list(release.sections(LOG)), ['0.2.0', '0.1.0'])

    def test_no_text_no_release(self):
        for log in (LOG, LOG + '\n## 0.3.0\n', ''):
            with self.assertRaises(Refused):
                release.notes(log, '0.3.0')
        with self.assertRaises(Refused):
            release.notes(LOG + '\n## 0.1.0\n\nAgain.\n', '0.1.0')

    def test_the_real_one(self):
        log = (release.ROOT / 'CHANGELOG.md').read_text()
        for version in release.sections(log):
            release.number(version)
            release.notes(log, version)
        order = [release.number(version) for version in release.sections(log)]
        self.assertEqual(order, sorted(order, reverse=True))


class Versions(unittest.TestCase):
    def test_only_plain_versions(self):
        for wrong in ('v0.1.0', '0.1', '0.1.0-SNAPSHOT', '01.0.0', '0.1.0\n', '', '0.1.0; ls', '../0.1.0'):
            with self.assertRaises(Refused, msg=wrong):
                release.number(wrong)

    def test_each_once_and_in_order(self):
        release.refuse_old('0.1.0', [])
        release.refuse_old('0.10.0', ['v0.9.0', 'v0.2.0', 'other', 'v1'])
        for version in ('0.9.0', '0.8.9'):
            with self.assertRaises(Refused):
                release.refuse_old(version, ['v0.9.0', 'v0.2.0'])


class Checks(unittest.TestCase):
    def one(self, **changes):
        return {'id': 1, 'head_sha': SHA, 'event': 'push', 'head_branch': 'main', 'status': 'completed',
                'conclusion': 'success', 'html_url': 'here'} | changes

    def test_green_on_main(self):
        self.assertEqual(release.refuse_untested([self.one()], SHA), 'here')
        self.assertEqual(release.refuse_untested([self.one(conclusion='failure'), self.one(id=2, html_url='later')], SHA), 'later')

    def test_anything_else_is_refused(self):
        wrong = [[], [self.one(conclusion='failure')], [self.one(status='in_progress', conclusion=None)],
                 [self.one(conclusion='cancelled')], [self.one(event='pull_request')], [self.one(head_branch='x')],
                 [self.one(head_sha='b' * 40)], [self.one(), self.one(id=2, conclusion='failure')]]
        for runs in wrong:
            with self.assertRaises(Refused, msg=runs):
                release.refuse_untested(runs, SHA)


class Jar(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def jar(self, version='0.1.0', sable='required', more=(), less=()):
        path = self.folder / 'some.jar'
        with zipfile.ZipFile(path, 'w') as archive:
            archive.writestr('META-INF/', '')
            for name in [*release.NEEDED, 'META-INF/MANIFEST.MF', 'data/dynamicfoliage/tags/block/drag.json', *more]:
                if name not in less:
                    archive.writestr(name, TOML.format(version=version, sable=sable) if name.endswith('.toml') else 'x')
        return path

    def test_ours_is_fine(self):
        release.refuse_jar(self.jar(), '0.1.0')

    def test_strangers_and_gaps_are_not(self):
        strangers = ['dev/ryanhcode/sable/A.class', 'META-INF/jarjar/a.jar', release.CODE + 'a.jar', 'a.class',
                     'io/github/brooswitminecraft/dynamicfoliageprobe/Probe.class']
        for name in strangers:
            with self.assertRaises(Refused, msg=name):
                release.refuse_jar(self.jar(more=[name]), '0.1.0')
        for name in release.NEEDED:
            with self.assertRaises(Refused, msg=name):
                release.refuse_jar(self.jar(less=[name]), '0.1.0')

    def test_version_and_needs_have_to_be_right(self):
        for jar in (dict(version='0.1.0-SNAPSHOT'), dict(version='${mod_version}'), dict(sable='optional')):
            with self.assertRaises(Refused, msg=jar):
                release.refuse_jar(self.jar(**jar), '0.1.0')

    def test_pack(self):
        version = next(iter(release.sections((release.ROOT / 'CHANGELOG.md').read_text())))
        out = self.folder / 'out'
        release.pack(version, SHA, self.jar(version=version), out)
        name = f'dynamicfoliage-{version}.jar'
        self.assertEqual(sorted(file.name for file in out.iterdir()), [name, name + '.sha256', 'notes.md'])
        digest = (out / (name + '.sha256')).read_text().split()[0]
        self.assertIn(digest, (out / 'notes.md').read_text())
        self.assertIn(SHA, (out / 'notes.md').read_text())


if __name__ == '__main__':
    unittest.main()
