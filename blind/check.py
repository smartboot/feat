"""Same independent black-box assertions for both submissions. JDK 17, empty database."""
import json, os, secrets, subprocess, time, urllib.request, urllib.error, http.cookiejar
from contextlib import contextmanager
from pathlib import Path

passwords = {name: secrets.token_hex(18) for name in ('alice', 'bob')}
env = dict(os.environ, **{n.upper() + '_PASSWORD': p for n, p in passwords.items()})
subprocess.run(['mvn','-B','-ntp','clean','package','-DfailIfNoTests=true'], check=True, env=env)
assert Path('target/app.jar').is_file()
base = 'http://127.0.0.1:8080'
def client():
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

@contextmanager
def running():
    with open('server.log','a') as log:
        p = subprocess.Popen(['java','-jar','target/app.jar'],env=env,stdout=log,stderr=log)
        try:
            for _ in range(120):
                if p.poll() is not None:
                    raise RuntimeError('jar exited')
                try:
                    import socket
                    with socket.create_connection(('127.0.0.1',8080),timeout=1):
                        break
                except OSError:
                    time.sleep(.2)
            else:
                raise RuntimeError('no listener')
            yield
        except Exception:
            tail = Path('server.log').read_text()[-2300:]
            for pw in passwords.values():
                tail=tail.replace(pw,'[redacted]')
            print(tail)
            raise
        finally:
            if p.poll() is None:
                p.terminate()
                try: p.wait(12)
                except subprocess.TimeoutExpired:
                    p.kill()
                    p.wait()

count=0
def call(c,method,path,expected,body=None):
    global count
    payload=json.dumps(body,ensure_ascii=False).encode() if body is not None else None
    req=urllib.request.Request(base+path,payload,{'Content-Type':'application/json'},method=method)
    with c.open(req,timeout=5) as r:
        assert r.status==200
        result=json.load(r)
    assert result.get('success') is expected, (method,path,expected,result.get('success'))
    assert 'data' in result, (path,'missing data')
    count+=1
    print('PASS',count,method,path,expected,flush=True)
    return result.get('data')

def login(c,user):
    call(c,'POST','/login',True,{'user':user,'password':passwords[user]})

def create(c,title):
    note=call(c,'POST','/notes',True,{'title':'  '+title+'  '})
    assert note['title']==title and isinstance(note['id'],str) and note['id']
    return note['id']

def ids(c):
    rows=call(c,'GET','/notes',True)
    assert isinstance(rows,list)
    return [r['id'] for r in rows]

with running():
    a,b=client(),client()
    call(a,'GET','/notes',False)
    call(a,'POST','/notes',False,{'title':'anonymous'})
    call(a,'POST','/login',False,{'user':'alice','password':'invalid'})
    call(a,'GET','/notes',False)
    login(a,'alice')
    login(b,'bob')
    call(a,'POST','/notes',False,{'title':'   '})
    item=create(a,'周五复盘')
    other=create(b,'travel')
    path='/notes/'+item
    assert ids(a)==[item]
    assert ids(b)==[other]
    call(b,'GET',path,False)
    call(b,'DELETE',path,False)
    assert call(a,'GET',path,True)['title']=='周五复盘'
    call(a,'POST','/logout',True)
    call(a,'GET',path,False)
    call(a,'DELETE',path,False)
    call(a,'GET','/notes',False)
with running():
    a=client()
    login(a,'alice')
    assert call(a,'GET',path,True)['title']=='周五复盘'
    call(a,'DELETE',path,True)
    call(a,'GET',path,False)
    call(a,'DELETE',path,False)
    assert item not in ids(a)
print('ALL PASS',count,flush=True)
