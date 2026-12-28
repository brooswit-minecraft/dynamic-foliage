#!/usr/bin/env python3
"""Takes the finished build of one exact release run out of its log. For the publisher; it only reads from GitHub.

  receive.py POLICY FOLDER SOURCE_SHA TAG RUN_ID RUN_ATTEMPT PREFLIGHT_RUN

Everything but FOLDER is what the publisher already knows and trusts. POLICY is a file of the publisher's own, which holds
what was approved, never what GitHub says just now:

  {"workflow_blob": "…", "preflight_blob": "…", "runner_id": 1, "runner_name": "…", "runner_group_id": 1}

The first two are the git blobs of private-release-build.yml and private-release-tag.yml, the others the one machine that
may build a release. Needs `gh` with a token that may read the private repository's contents and
Actions. FOLDER must not exist: it is written last, and only when everything fits. The publisher keeps its own approved
copy of the scripts in this folder and never runs those of the commit it publishes. Its other checks (the tag, main, main's
CI, a tag that failed before) stay its own.
"""
import json
import subprocess
import sys
import tempfile
import threading
from pathlib import Path
from typing import NamedTuple

from handoff import MOST_LOG, SHA1, WORKFLOWS, digest, number, require, take, write
from main_ci import RUNNER, SOURCE, SOURCE_ID
from release import Refused, refuse_bytes

POLICY = {'workflow_blob': str, 'preflight_blob': str, 'runner_id': int, 'runner_name': str, 'runner_group_id': int}
WORKFLOW_ID = 470591125
PATH = WORKFLOWS['release']
BOT = (41898282, 'github-actions[bot]', 'Bot')
JOB = 'release-build'
STEPS = ('Everything a release needs is on this machine', 'Verify main and exact approved tag', 'Build exact release and run tests',
         'Exact version build and reproducibility', 'Produce immutable asset and receipt', 'Hand the asset and receipt over in this log')
PREFLIGHT_ID = 470591127
PREFLIGHT_PATH = '.github/workflows/private-release-tag.yml'
OWNER = (10604446, 'brooswit', 'User')
PREFLIGHT_JOB = 'dispatch'
PREFLIGHT_STEPS = ('Verify exact approved private tag against main and dispatch',)
GREEN = ('completed', 'success')
# Tags whose one build failed. They stay as they are, and nothing is ever taken from them.
FINISHED = ('v0.1.0',)
MOST_ANSWER = 1 << 22
SECONDS = 120
RAW = '--allow-escape-sequences'


class Received(NamedTuple):
    files: dict       # name: bytes, the jar, its checksum and the receipt
    provenance: dict  # where they came from, as GitHub says it


def once(pairs):
    require(len(dict(pairs)) == len(pairs), 'something is said twice')
    return dict(pairs)


def policy_of(raw):
    try:
        policy = json.loads(raw, object_pairs_hook=once)
    except ValueError as wrong:
        raise Refused('the policy is no JSON') from wrong
    require(type(policy) is dict and {key: type(value) for key, value in policy.items()} == POLICY, f'the policy needs exactly {list(POLICY)}')
    require(SHA1.fullmatch(policy['workflow_blob']) and SHA1.fullmatch(policy['preflight_blob']), 'the policy has to name both workflow files in full')
    require(policy['runner_id'] > 0 and policy['runner_group_id'] > 0 and policy['runner_name'], 'the policy has to name the machine')
    return policy


def of(row, *keys):
    return tuple(row.get(key) for key in keys)


def check_file(found, path, blob):
    require(of(found, 'type', 'path', 'sha') == ('file', path, blob), f'the commit holds another {path} than the approved one')


def check_run(row, run, attempt, sha, workflow, starter):
    """`workflow` is its id, path, event and branch or tag."""
    require(of(row, 'id', 'run_attempt', 'head_sha') == (run, attempt, sha), 'this is another run, attempt or commit')
    require(of(row, 'workflow_id', 'path', 'event', 'head_branch') == workflow and row.get('referenced_workflows') == [],
            f'the run is not one of {workflow[1]} on {workflow[3]}')
    for key in ('repository', 'head_repository'):
        require(of(row.get(key) or {}, 'id', 'full_name', 'private') == (SOURCE_ID, SOURCE, True), 'the run is of another repository')
    for key in ('actor', 'triggering_actor'):
        require(of(row.get(key) or {}, 'id', 'login', 'type') == starter, f'the run was not started by {starter[1]}')
    require(of(row, 'status', 'conclusion') == GREEN, 'the run is not finished and green')


def check_job(listing, run, attempt, sha, name, label, steps):
    """The run's only job."""
    rows = listing.get('jobs')
    require(isinstance(rows, list) and len(rows) == 1 and listing.get('total_count') == 1, 'the run has another number of jobs than one')
    job = rows[0]
    require(of(job, 'name', 'run_id', 'run_attempt', 'head_sha') == (name, run, attempt, sha), 'the job is of another run or attempt')
    require(of(job, 'status', 'conclusion') == GREEN and job.get('labels') == [label], 'the job is not green on the right kind of machine')
    require(type(job.get('id')) is int and job['id'] > 0, 'the job has no id')
    done = job.get('steps') or []
    require(all(step.get('status') == 'completed' and step.get('conclusion') in ('success', 'skipped') for step in done),
            'the job has a step that is not finished and green')
    for wanted in steps:
        require([step['conclusion'] for step in done if step.get('name') == wanted] == ['success'], f'not exactly one green step "{wanted}"')
    return job


def look(ask, policy, sha, tag, run, attempt, preflight):
    """The ids of the two jobs, when both runs are right."""
    # The tag check runs once for a tag. A second attempt of it would be a second try of the same tag.
    check_run(ask(f'actions/runs/{preflight}'), preflight, 1, sha, (PREFLIGHT_ID, PREFLIGHT_PATH, 'push', tag), OWNER)
    first = check_job(ask(f'actions/runs/{preflight}/attempts/1/jobs?per_page=100'), preflight, 1, sha, PREFLIGHT_JOB, 'ubuntu-24.04', PREFLIGHT_STEPS)
    check_run(ask(f'actions/runs/{run}'), run, attempt, sha, (WORKFLOW_ID, PATH, 'workflow_dispatch', 'main'), BOT)
    job = check_job(ask(f'actions/runs/{run}/attempts/{attempt}/jobs?per_page=100'), run, attempt, sha, JOB, RUNNER, STEPS)
    machine = ('runner_id', 'runner_name', 'runner_group_id')
    require(of(job, *machine) == of(policy, *machine), 'the job ran on another machine than the approved one')
    return first['id'], job['id']


def receive(ask, log_of, policy, sha, tag, run, attempt, preflight):
    """`ask` gives GitHub's answer to a path in the repository, `log_of` the bytes of a job's log."""
    require(SHA1.fullmatch(sha), 'the commit has to be named in full')
    require(tag not in FINISHED, f'{tag} had its one build')
    check_file(ask(f'contents/{PREFLIGHT_PATH}?ref={sha}'), PREFLIGHT_PATH, policy['preflight_blob'])
    check_file(ask(f'contents/{PATH}?ref={sha}'), PATH, policy['workflow_blob'])
    jobs = look(ask, policy, sha, tag, run, attempt, preflight)
    log = log_of(jobs[1])
    files = take('release', log, sha, tag, policy['workflow_blob'], run, attempt, preflight)
    refuse_bytes(files[f'dynamicfoliage-{tag[1:]}.jar'], tag[1:])
    # Somebody may have started a run again meanwhile.
    require(look(ask, policy, sha, tag, run, attempt, preflight) == jobs, 'a job changed meanwhile')
    return Received(files, {
        'transport': 'job-log', 'source': SOURCE, 'source_id': SOURCE_ID, 'source_sha': sha, 'tag': tag,
        'preflight': dict(run_id=preflight, run_attempt=1, workflow_id=PREFLIGHT_ID, workflow_blob=policy['preflight_blob'], job_id=jobs[0]),
        'build': dict(run_id=run, run_attempt=attempt, workflow_id=WORKFLOW_ID, workflow_blob=policy['workflow_blob'], job_id=jobs[1],
                      runner_id=policy['runner_id']),
        'log': dict(sha256=digest(log), size=len(log))})


def github(path, most=MOST_ANSWER, raw=False):
    """GitHub's answer, never more than `most` bytes of it, and never on the screen."""
    command = ['gh', 'api', f'repos/{SOURCE}/{path}']
    # Every log of Actions has colours in it. Newer versions of gh give such an answer only when asked to, older ones
    # always do and don't know the option. The bytes stay as they are: a colour in a record makes it a wrong record.
    if raw and RAW in subprocess.run(['gh', 'api', '--help'], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=SECONDS).stdout:
        command.append(RAW)
    with tempfile.TemporaryFile() as said:
        with subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=said) as gh:
            late = threading.Timer(SECONDS, gh.kill)
            late.start()
            try:
                answer = gh.stdout.read(most + 1)
                if len(answer) > most:
                    gh.kill()
            finally:
                late.cancel()
        require(len(answer) <= most, f'GitHub says more than {most} bytes about {path}')
        said.seek(0)
        require(gh.returncode == 0, f'gh ended with {gh.returncode} about {path}: {ascii(said.read(300).decode(errors="replace"))}')
    return answer


def ask_github(path):
    try:
        answer = json.loads(github(path))
    except ValueError as wrong:
        raise Refused(f'GitHub gives no JSON about {path}') from wrong
    require(type(answer) is dict, f'GitHub gives something else about {path}')
    return answer


def from_github(policy, sha, tag, run, attempt, preflight):
    return receive(ask_github, lambda job: github(f'actions/jobs/{job}/logs', MOST_LOG, raw=True), policy_of(Path(policy).read_bytes()),
                   sha, tag, number(run), number(attempt), number(preflight))


def main(policy, folder, sha, tag, run, attempt, preflight):
    received = from_github(policy, sha, tag, run, attempt, preflight)
    write(folder, {**received.files, 'provenance.json': (json.dumps(received.provenance) + '\n').encode()})
    print(received.files[f'dynamicfoliage-{tag[1:]}.jar.sha256'].decode(), end='')


if __name__ == '__main__':
    if len(sys.argv) != 8:
        sys.exit(__doc__)
    try:
        main(*sys.argv[1:])
    except (Refused, OSError, subprocess.SubprocessError) as reason:
        sys.exit(f'Nothing received: {reason}')
