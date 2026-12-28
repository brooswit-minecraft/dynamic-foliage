"""Exact Dynamic Foliage private-main CI prerequisite, independent of product code."""
import re
SOURCE = 'brooswit-minecraft/dynamic-foliage-private'
SOURCE_ID = 1511860926
WORKFLOW_ID = 468516304
WORKFLOW_PATH = '.github/workflows/ci.yml'
RUNNER = 'dynamic-foliage-private-1511860926'
GUARD = 'Verify private main runner and exact checkout'
REQUIRED = {
    'Build and unit tests': ('Everything a release needs is on this machine', 'Run gradle --no-daemon --stacktrace clean build', 'The jar holds only this mod',
                             'What a release of this commit would hold', 'Hand that jar over in the log, as a release does'),
    'In-game checks (on)': ('Run tools/ci/run-server.sh checks "checks-on.log" ',),
    'In-game checks (off)': ('Run tools/ci/run-server.sh checks "checks-off.log" ',),
    'In-game checks (absent)': ('Run tools/ci/run-server.sh checks "checks-absent.log" -PomitFoliage',),
    'In-game results': ('Run python3 tools/ci/check_probe.py checks-on.log checks-off.log checks-absent.log',),
    'Two players (on)': ('Verify preinstalled private headless rendering tools', 'Run xvfb-run -a -s "-screen 0 1280x720x24" tools/ci/players.sh on'),
    'Two players (absent)': ('Verify preinstalled private headless rendering tools', 'Run xvfb-run -a -s "-screen 0 1280x720x24" tools/ci/players.sh absent'),
    'Refuses to load without Sable': ('Run tools/ci/refuses-without-sable.sh without-sable.log',),
    'Server cost, observability absent, off and on': ('Run tools/ci/cost.sh sickos-observability-server-0.1.0.jar',),
}

def require(ok, why):
    if not ok:
        raise ValueError(why)

def positive_int(n):
    return type(n) is int and n > 0

def identity(r, sha):
    require(r.get('workflow_id') == WORKFLOW_ID and r.get('path') == WORKFLOW_PATH
            and r.get('head_sha') == sha and r.get('event') == 'push'
            and r.get('head_branch') == 'main' and r.get('referenced_workflows') == [],
            'unexpected main CI workflow, branch, or SHA')
    for key in ('repository', 'head_repository'):
        repo = r.get(key, {})
        require((repo.get('id'), repo.get('full_name'), repo.get('private')) ==
                (SOURCE_ID, SOURCE, True), 'unexpected main CI repository')
    require(all(positive_int(r.get(k)) for k in ('id', 'run_number', 'run_attempt')),
            'invalid main CI run identity')

def latest(result, sha):
    rows = result.get('workflow_runs', [])
    require(isinstance(rows, list) and result.get('total_count') == len(rows)
            and 0 < len(rows) <= 100, 'missing or paginated main CI results')
    for r in rows:
        identity(r, sha)
    require(len({r['id'] for r in rows}) == len(rows) and
            len({r['run_number'] for r in rows}) == len(rows), 'ambiguous main CI runs')
    run = max(rows, key=lambda r: (r['run_number'], r['run_attempt']))
    require((run.get('status'), run.get('conclusion')) == ('completed', 'success'),
            'latest exact private main CI is not green')
    return run

def receipt(run):
    return (run['id'], run['run_number'], run['run_attempt'])

def check_jobs(result, run, sha):
    rows = result.get('jobs', [])
    require(isinstance(rows, list) and result.get('total_count') == len(rows) == len(REQUIRED)
            and {j.get('name') for j in rows} == set(REQUIRED), 'missing, extra, duplicate or paginated main CI jobs')
    for j in rows:
        require((j.get('run_id'), j.get('run_attempt'), j.get('head_sha')) ==
                (run['id'], run['run_attempt'], sha), 'stale or mismatched main CI job')
        require((j.get('status'), j.get('conclusion')) == ('completed', 'success') and
                j.get('labels') == [RUNNER], 'main CI job not green on exact private runner')
        steps = j.get('steps', [])
        require(all(s.get('status') == 'completed' and s.get('conclusion') in ('success', 'skipped')
                    for s in steps), 'main CI job has unfinished or failing steps')
        for name in (GUARD, *REQUIRED[j['name']]):
            # GitHub can trim trailing whitespace of inferred step labels.
            matched = [s for s in steps if s.get('name', '').rstrip() == name.rstrip()]
            require(len(matched) == 1 and matched[0].get('conclusion') == 'success',
                    'required main CI step not green: ' + name.rstrip())

def verified_main_ci(sha, api):
    """Read exact recent CI, exact latest attempt jobs, then recheck run/list consistency."""
    require(isinstance(sha, str) and re.fullmatch(r'[a-f0-9]{40}', sha), 'invalid main SHA')
    listing = f'actions/workflows/{WORKFLOW_ID}/runs?branch=main&event=push&head_sha={sha}&per_page=100'
    run = latest(api(listing), sha)
    detail_path = f'actions/runs/{run["id"]}'
    current = api(detail_path)
    identity(current, sha)
    require(receipt(current) == receipt(run) and
            (current.get('status'), current.get('conclusion')) == ('completed', 'success'),
            'latest main CI attempt drifted')
    check_jobs(api(f'{detail_path}/attempts/{run["run_attempt"]}/jobs?per_page=100'), run, sha)
    # A rerun or a newer check may begin while the jobs endpoint is read.
    require(receipt(latest(api(listing), sha)) == receipt(run), 'main CI changed during verification')
    return (run['id'], run['run_attempt'])
