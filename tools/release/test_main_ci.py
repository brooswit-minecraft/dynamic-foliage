import copy, unittest
from main_ci import SOURCE,SOURCE_ID,WORKFLOW_ID,WORKFLOW_PATH,RUNNER,GUARD,REQUIRED,verified_main_ci
SHA='a'*40
REPO={'id':SOURCE_ID,'full_name':SOURCE,'private':True}
def run(**changes):
    return dict(id=101,run_number=5,run_attempt=1,workflow_id=WORKFLOW_ID,path=WORKFLOW_PATH,
                head_sha=SHA,head_branch='main',event='push',status='completed',conclusion='success',
                repository=dict(REPO),head_repository=dict(REPO),referenced_workflows=[]) | changes
def job_rows(r):
    return [dict(name=name,run_id=r['id'],run_attempt=r['run_attempt'],head_sha=SHA,status='completed',
                 conclusion='success',labels=[RUNNER],steps=[dict(name=step,status='completed',conclusion='success')
                 for step in (GUARD,*required)]) for name,required in REQUIRED.items()]
class Fake:
    def __init__(self, rows=None):
        rows = [run()] if rows is None else rows
        self.pages = dict(workflow_runs=rows,total_count=len(rows))
        self.detail = copy.deepcopy(max(rows,key=lambda r:r['run_number'])) if rows else run()
        self.jobs = dict(jobs=job_rows(self.detail),total_count=len(REQUIRED))
        self.recheck = self.pages
        self.calls=[]
    def __call__(self,path):
        self.calls.append(path)
        if path.startswith('actions/workflows/'):
            assert path == f'actions/workflows/{WORKFLOW_ID}/runs?branch=main&event=push&head_sha={SHA}&per_page=100'
            return self.pages if len(self.calls)==1 else self.recheck
        if path == f'actions/runs/{self.detail["id"]}':
            return self.detail
        if path == f'actions/runs/{self.detail["id"]}/attempts/{self.detail["run_attempt"]}/jobs?per_page=100':
            return self.jobs
        raise AssertionError(path)
class Checks(unittest.TestCase):
    def good(self,f=None):
        return verified_main_ci(SHA,f or Fake())
    def reject(self,f):
        with self.assertRaises(ValueError):self.good(f)
    def test_exact_latest_green(self):
        self.assertEqual(self.good(),(101,1))
        self.assertEqual(self.good(Fake([run(id=100,run_number=4,conclusion='failure'),run(id=101,run_attempt=2)])),(101,2))
    def test_wrong_identity_and_failed_latest(self):
        for changes in [dict(workflow_id=0),dict(path='wrong'),dict(repository={'id':0}),dict(head_repository={}),
                        dict(head_sha='b'*40),dict(head_branch='branch'),dict(event='pull_request'),
                        dict(run_attempt=0),dict(run_number=0),dict(referenced_workflows=[{}]),
                        dict(status='in_progress'),dict(conclusion='failure'),dict(conclusion='cancelled')]:
            with self.subTest(changes=changes):self.reject(Fake([run(**changes)]))
        self.reject(Fake([]))
        self.reject(Fake([run(id=100,run_number=4),run(id=101,run_number=5,conclusion='failure')]))
        self.reject(Fake([run(),run(id=102)]))
    def test_missing_duplicate_failed_or_wrong_runner_job(self):
        for change in (lambda a:a.pop(), lambda a:a.append(copy.deepcopy(a[0])),
                       lambda a:a.__setitem__(0,copy.deepcopy(a[1])),
                       lambda a:a[0].update(labels=['ubuntu-24.04']),
                       lambda a:a[0].update(run_attempt=2),lambda a:a[0].update(run_id=1),
                       lambda a:a[0].update(head_sha='b'*40),lambda a:a[0].update(conclusion='skipped'),
                       lambda a:a[0].update(status='in_progress'),
                       lambda a:a[0]['steps'][0].update(conclusion='skipped'),
                       lambda a:a[0]['steps'].pop(),lambda a:a[0]['steps'].append(copy.deepcopy(a[0]['steps'][0]))):
            f=Fake();change(f.jobs['jobs']);f.jobs['total_count']=len(f.jobs['jobs']);self.reject(f)
    def test_pagination_attempt_and_concurrent_run(self):
        f=Fake();f.pages['total_count']=2;self.reject(f)
        f=Fake();f.jobs['total_count']=10;self.reject(f)
        f=Fake();f.detail['run_attempt']=2;self.reject(f)
        f=Fake();f.detail['status']='in_progress';self.reject(f)
        f=Fake();f.recheck=dict(total_count=1,workflow_runs=[run(run_attempt=2)]);self.reject(f)
        f=Fake();f.recheck=dict(total_count=2,workflow_runs=[run(),run(id=102,run_number=6,status='in_progress')]);self.reject(f)
if __name__=='__main__': unittest.main()
