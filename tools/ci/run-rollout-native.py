from pathlib import Path
import argparse, sys, subprocess, shutil, http.server, threading, socket, json, gzip, time, hashlib, re
parser=argparse.ArgumentParser(description="Disposable local-only actual Foliage rollout replay (no live project)")
for name in ['out-dir','libraries','eula-file','java','foliage-jar','provider-carrier','observer-jar','sable-jar','probe-jar']:
    parser.add_argument('--'+name,required=True,type=Path)
parser.add_argument('--provider-sha256',required=True)
args=parser.parse_args()
if not re.fullmatch(r"[0-9a-f]{64}",args.provider_sha256) or hashlib.sha256(args.provider_carrier.read_bytes()).hexdigest()!=args.provider_sha256:
    parser.error("provider carrier checksum mismatch")
root=args.out_dir.resolve()
root.mkdir(exist_ok=False,parents=True)
run=root/'runtime'
run.mkdir(); (run/'mods').mkdir(); (run/'home').mkdir()
(run/'libraries').symlink_to(args.libraries.resolve(strict=True),target_is_directory=True)
shutil.copyfile(args.eula_file.resolve(strict=True),run/'eula.txt')
for src in [args.foliage_jar,args.provider_carrier,args.observer_jar,args.sable_jar,args.probe_jar]:
    shutil.copyfile(src.resolve(strict=True),run/'mods'/src.name)
    print('ARTIFACT_SHA256',src.name,hashlib.sha256(src.read_bytes()).hexdigest(),flush=True)
with socket.socket() as s:s.bind(('127.0.0.1',0));gameport=s.getsockname()[1]
(run/'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={gameport}\nonline-mode=false\nenable-rcon=false\nenable-query=false\nview-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\ngenerator-settings={{"layers":[{{"block":"minecraft:bedrock","height":1}},{{"block":"minecraft:dirt","height":2}},{{"block":"minecraft:grass_block","height":1}}],"biome":"minecraft:plains"}}\nlevel-seed=71\nspawn-protection=0\nmax-players=1\n')
events=[]
class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def do_POST(self):
        size=int(self.headers.get('Content-Length','0'))
        if size<=0 or size>65536:self.send_error(413);return
        payload=self.rfile.read(size)
        if self.headers.get('Content-Encoding')=='gzip':payload=gzip.decompress(payload)
        if len(payload)>65536:self.send_error(413);return
        obj=json.loads(payload)
        if isinstance(obj,list):events.extend(obj)
        self.send_response(202);self.end_headers()
sink=http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler)
threading.Thread(target=sink.serve_forever,daemon=True).start()
java=str(args.java.resolve(strict=True))
env={'PATH':'/usr/bin:/bin','HOME':str(run/'home'),'LANG':'C.UTF-8','TZ':'UTC','JAVA_HOME':str(Path(java).parent.parent)}
assert not any(k.startswith(('MCLD_','SICKOS_OBSERVABILITY')) for k in env)
cmd=[java,'-Xmx2G','-XX:ActiveProcessorCount=2','-Ddynamicfoliage.probe=rollout',f'-Dfoliage.rollout.proof.port={sink.server_port}','@libraries/net/neoforged/neoforge/21.1.268/unix_args.txt','nogui']
log=run/'console.log'; complete=False; failure=None
with log.open('wb') as stream:
    proc=subprocess.Popen(cmd,cwd=run,env=env,stdin=subprocess.PIPE,stdout=stream,stderr=subprocess.STDOUT)
    deadline=time.monotonic()+180
    try:
        while time.monotonic()<deadline:
            text=log.read_text(errors='replace')
            if '[PROBE] FAILED' in text:failure='probe failed';break
            if '[PROBE] COMPLETE' in text:complete=True;break
            if proc.poll() is not None:failure=f'premature exit {proc.returncode}';break
            time.sleep(.5)
        if not complete and failure is None:failure='bounded timeout'
    finally:
        if proc.poll() is None:
            proc.stdin.write(b'stop\n');proc.stdin.flush()
            try:proc.wait(timeout=70)
            except subprocess.TimeoutExpired:proc.terminate();proc.wait(timeout=15);failure='normal shutdown failed'
sink.shutdown();sink.server_close()
text=log.read_text(errors='replace')
for line in text.splitlines():
    if '[PROBE]' in line or 'All dimensions are saved' in line or 'Done (' in line:print(line)
(root/'synthetic-events.json').write_text(json.dumps(events,indent=2))
if failure or not complete or proc.returncode!=0:
    print('NATIVE_FAILURE',failure,'exit',proc.returncode);sys.exit(1)
feature={};metric={}
for event in events:
    c=event.get('context',{})
    if event.get('kind')=='feature' and event.get('key')=='foliage-drag-enabled':feature[c.get('key')]=event
    if event.get('kind')=='custom' and event.get('key')=='foliage-tick-duration-ms':metric[c.get('key')]=event
# Only two intentionally configured synthetic server contexts; local disabled fourth round sends neither.
assert len(feature)==len(metric)==2,(list(feature),list(metric))
assert len([x for x in events if x.get('kind')=='feature' and x.get('key')=='foliage-drag-enabled'])==2
for key in feature:
    a,b=feature[key],metric[key]
    assert a['context']==b['context'] and b['metricValue']>0
    print(f"NATIVE_MATCHED_BRANCH variation={a['variation']} measured_ms={b['metricValue']:.4f}")
assert sorted(v['variation'] for v in feature.values())==[0,1]
assert len([x for x in events if x.get('kind')=='custom' and x.get('key')=='foliage-tick-duration-ms'])==2
assert 'All dimensions are saved' in text
print('PASS actual native Foliage/Sable/observer/provider co-install, two actual drag variants, local config wins, two exact synthetic matched events, clean save/exit')
