#!/usr/bin/env python3
"""python3 -m unittest discover -s tools/release -p 'test*.py'"""
import tempfile
import json
import os
from unittest.mock import patch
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
PROPERTIES = 'org.gradle.daemon=false\n\nmod_version=0.2.0-SNAPSHOT\nsable_version=2.0.7\n'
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
        # The source has to be prepared for the newest one, or no tag could ever release it.
        release.require_prepared(log, (release.ROOT / 'gradle.properties').read_text(), next(iter(release.sections(log))))

    def test_only_the_version_the_source_is_prepared_for(self):
        release.require_prepared(LOG, PROPERTIES, '0.2.0')
        for log, properties, version in (
                (LOG, PROPERTIES, '0.1.0'), (LOG, PROPERTIES.replace('0.2.0', '0.1.0'), '0.1.0'),
                (LOG, PROPERTIES, '0.3.0'), (LOG, PROPERTIES.replace('0.2.0', '0.3.0'), '0.2.0'),
                (LOG, PROPERTIES.replace('-SNAPSHOT', ''), '0.2.0'), (LOG, PROPERTIES * 2, '0.2.0'), (LOG, '', '0.2.0')):
            with self.subTest(properties=properties, version=version), self.assertRaises(Refused):
                release.require_prepared(log, properties, version)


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


from test_main_ci import Fake, run as main_run
from main_ci import SOURCE


class TaggedChecks(unittest.TestCase):
    def check(self, *, main=SHA, tag=SHA, kind='commit', tags='v0.2.0\n', runs=None, changelog=LOG,
              properties=PROPERTIES):
        def fake(*args):
            responses = {
                ('git', 'rev-parse', 'refs/remotes/origin/main'): main,
                ('git', 'cat-file', '-t', 'refs/tags/v0.2.0'): kind,
                ('git', 'rev-parse', 'refs/tags/v0.2.0'): tag,
                ('git', 'show', f'{SHA}:CHANGELOG.md'): changelog,
                ('git', 'show', f'{SHA}:gradle.properties'): properties,
                ('git', 'tag', '--list'): tags,
            }
            if args[:2] == ('gh','api'):
                return json.dumps(ci(args[2].removeprefix(f'repos/{SOURCE}/')))
            return responses[args]
        ci=Fake(runs)
        with patch.object(release, 'run', side_effect=fake), patch.dict(os.environ, {'GITHUB_REPOSITORY':SOURCE}):
            release.check_tagged('0.2.0', SHA)

    def test_existing_approved_tag_does_not_refuse_itself(self):
        self.check(tags='v0.1.0\nv0.2.0\n')

    def test_wrong_or_stale_release_refused(self):
        for wrong in ({'main':'b'*40}, {'tag':'b'*40}, {'kind':'tag'},
                      {'tags':'v0.2.0\nv0.3.0\n'}, {'runs':[]},
                      {'runs':[main_run(conclusion='failure')]},
                      {'changelog':'# No approved section'},
                      {'changelog':LOG.replace('## 0.2.0', '## 0.3.0\n\nNewer.\n\n## 0.2.0')},
                      {'properties':PROPERTIES.replace('0.2.0', '0.3.0')}):
            with self.subTest(wrong=wrong), self.assertRaises(Refused):
                self.check(**wrong)


class Jar(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def jar(self, version='0.1.0', sable='required', more=(), less=(), needs=''):
        path = self.folder / 'some.jar'
        with zipfile.ZipFile(path, 'w') as archive:
            archive.writestr('META-INF/', '')
            for name in [*release.NEEDED, 'META-INF/MANIFEST.MF', 'data/dynamicfoliage/tags/block/drag.json', *more]:
                if name not in less:
                    archive.writestr(name, TOML.format(version=version, sable=sable) + needs if name.endswith('.toml') else 'x')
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

    def test_layered_blocks_and_others_stay_optional(self):
        need = '[[dependencies.dynamicfoliage]]\nmodId="{}"\ntype="{}"\n'
        for name in ('neoforge', 'minecraft', 'sablecompanion'):
            release.refuse_jar(self.jar(needs=need.format(name, 'required')), '0.1.0')
        release.refuse_jar(self.jar(needs=need.format('layeredslopes', 'optional')), '0.1.0')
        for name in ('layeredslopes', 'anything'):
            with self.assertRaises(Refused, msg=name):
                release.refuse_jar(self.jar(needs=need.format(name, 'required')), '0.1.0')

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
