set -e
rm -rf /tmp/reh && mkdir -p /tmp/reh && cd /tmp/reh
git clone -q --bare /home/claude/cheat-check origin.git
git clone -q origin.git repo && cd repo && git checkout -q -B claude/new-judge origin/claude/new-judge
cp -r /home/claude/cheat-check/{tools,docs,cheatcheck,tests} . 
cp /tmp/cc/config.toml config.toml
mkdir -p cache data/exam; cp -r /tmp/examwork/cache/exam-design cache/exam-design; rm -rf cache/exam-design/{STOP,claims,part,logs}
# two players of today and one sealed one, still unread
mkdir -p cache/exam-active/in cache/exam-sealed/in
ls /home/claude/exam/cache/exam-active/in | head -1 | xargs -I{} cp /home/claude/exam/cache/exam-active/in/{} cache/exam-active/in/
python3 - <<'PY'
import gzip,json,glob
f=glob.glob('/tmp/reh/repo/cache/exam-active/in/*')[0]; d=json.loads(gzip.open(f).read()); d['games']=d['games'][:9]; open(f,'wb').write(gzip.compress(json.dumps(d).encode()))
f2=glob.glob('/home/claude/exam/cache/exam-sealed/in/*')[0]; d=json.loads(gzip.open(f2).read()); d['games']=d['games'][:4]; open('/tmp/reh/repo/cache/exam-sealed/in/'+f2.split('/')[-1],'wb').write(gzip.compress(json.dumps(d).encode()))
PY
cp /home/claude/exam/data/exam/index.jsonl data/exam/
