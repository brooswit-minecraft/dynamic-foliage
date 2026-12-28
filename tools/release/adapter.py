#!/usr/bin/env python3
"""Turns what `receive.py` got into one plain order for the publishing controller. It publishes nothing.

  adapter.py ROUTE POLICY SOURCE_SHA TAG RUN_ID RUN_ATTEMPT PREFLIGHT_RUN
                                     a dry run: receives, and prints the order as JSON. Writes nothing.

ROUTE is the controller's own entry for this source, a JSON file that has to be the same as ROUTE below. A controller in
Python calls `order(receive(…), route)` and takes the bytes from `received.files`.

There was no artifact, so there is no artifact id or digest, and none is made up. In their place stand the id of the job
and the SHA-256 of the log that the jar was read from. The order says nothing about the gates that belong to the
controller: that main and its CI are still right, that the tag did not fail before, that nothing is published yet.
"""
import json
import subprocess
import sys
from pathlib import Path

from handoff import digest, files_of, receipt, require
from main_ci import SOURCE, SOURCE_ID
from receive import FINISHED, from_github, once
from release import Refused, refuse_bytes

ROUTE = {'source': SOURCE, 'source_id': SOURCE_ID, 'public': 'brooswit-minecraft/dynamic-foliage', 'public_id': 1513990725}


def same(one, other):
    """Also the same kind of value: 1 is not True and not 1.0."""
    return json.dumps(one, sort_keys=True) == json.dumps(other, sort_keys=True)


def order(received, route):
    files, came = received
    require(same(route, ROUTE), 'the route is not the one of this source')
    require(set(came) == {'transport', 'source', 'source_id', 'source_sha', 'tag', 'preflight', 'build', 'log'} and came['transport'] == 'job-log',
            'the jar came another way')
    require(same([came['source'], came['source_id']], [route['source'], route['source_id']]), 'the jar is of another source')
    tag, build, preflight = came['tag'], came['build'], came['preflight']
    require(tag not in FINISHED, f'{tag} had its one build')
    for number in (build['job_id'], build['runner_id'], preflight['job_id'], came['log']['size']):
        require(type(number) is int and number > 0, 'the jar came from nowhere')
    require(len(came['log']['sha256']) == 64, 'the log has no checksum')
    # Worked out once more from the bytes alone, so files and provenance can't be of two releases.
    name = f'dynamicfoliage-{tag[1:]}.jar'
    require(name in files, f'there is no {name}')
    said = receipt('release', files[name], came['source_sha'], tag, build['workflow_blob'], build['run_id'], build['run_attempt'], preflight['run_id'])
    require(files == files_of(files[name], said), 'the files, the receipt and where they came from do not fit together')
    refuse_bytes(files[name], tag[1:])
    return {'schema': 1, 'version': tag[1:], 'route': dict(route), 'provenance': came, 'receipt': said,
            'files': {name: dict(size=len(raw), sha256=digest(raw)) for name, raw in sorted(files.items())}}


def main(route, *release):
    try:
        route = json.loads(Path(route).read_bytes(), object_pairs_hook=once)
    except ValueError as wrong:
        raise Refused('the route is no JSON') from wrong
    print(json.dumps(order(from_github(*release), route), indent=2))


if __name__ == '__main__':
    if len(sys.argv) != 8:
        sys.exit(__doc__)
    try:
        main(*sys.argv[1:])
    except (Refused, OSError, subprocess.SubprocessError) as reason:
        sys.exit(f'No order: {reason}')
