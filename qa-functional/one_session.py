"""One session. Accept only a sealed, run-bound destination. Export only a sealed numeric report."""
from pathlib import Path
import base64, hashlib, hmac, http.client, http.server, ipaddress, json, os, re, sys, threading, time
from urllib.parse import urlsplit
from cryptography.hazmat.primitives import serialization, hashes
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
import features as ui
from studio import PKG
from studio_library import edit
tmp=Path(os.environ["RUNNER_TEMP"])
run=os.environ["GITHUB_RUN_ID"].encode()
oaep=padding.OAEP(mgf=padding.MGF1(hashes.SHA256()),algorithm=hashes.SHA256(),label=run)
row={"stage":"init","login_count":0}
guard=threading.Lock()
auth=None
candidate_names=set()
known_views=set()
def flush():
    key=os.urandom(32)
    nonce=os.urandom(12)
    pub=serialization.load_pem_public_key(Path("qa-functional/return.pub").read_bytes())
    result=pub.encrypt(key,oaep)+nonce+AESGCM(key).encrypt(nonce,json.dumps(row).encode(),run)
    (tmp/"measurement.bin").write_bytes(result)

def read():
    pem=tmp/"receiver.pem"
    private=serialization.load_pem_private_key(pem.read_bytes(),password=None)
    pem.unlink()
    data=private.decrypt(base64.b64decode((tmp/"input.b64").read_bytes()),oaep)
    if not hmac.compare_digest(hashlib.sha256(data[:32]).hexdigest(),"bef2a82e3ffdb22da5c43368cee614960386037f53714034332c9a95390a14c8"):
        raise RuntimeError()
    d=json.loads(data[32:])
    if not ipaddress.IPv4Address(d["host"]).is_global or not 0<int(d["port"])<65536:
        raise RuntimeError()
    return d

def remote(method,path,headers=None,body=None,limit=10<<20):
    # No redirects, retries or DNS. The only destination comes from the approved sealed request.
    c=http.client.HTTPConnection(dest["host"],int(dest["port"]),timeout=17)
    try:
        c.request(method,path,body=body,headers=headers or {})
        res=c.getresponse()
        content=res.read(limit+1)
        if len(content)>limit: raise ValueError()
        return res.status,res.getheader("Content-Type","application/json"),content
    finally:
        c.close()

def friendly():
    for prefix in ("","/emby"):
        code,_,payload=remote("GET",prefix+"/System/Info/Public",limit=131072)
        row["public_code"]=code
        if code in [404,405]:continue
        if code!=200:break
        try:
            info=json.loads(payload)
            if info.get("Id") and info.get("Version"):return prefix
        except ValueError: pass
    raise RuntimeError()

class QuietServer(http.server.ThreadingHTTPServer):
    daemon_threads=True
    def handle_error(self,*args):pass

class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def finish_request(self,code,mime,body):
        self.send_response(code)
        self.send_header("Content-Type",mime)
        self.send_header("Content-Length",str(len(body)))
        self.end_headers()
        if self.command!="HEAD":self.wfile.write(body)
    def send_remote(self):
        global auth
        u=urlsplit(self.path)
        if u.scheme or u.netloc or ".." in u.path or not u.path.startswith("/"):raise ValueError()
        path=re.sub(r"^/emby(?=/)", "",u.path,flags=re.I)
        route=path.lower()
        upstream=prefix+path+("?"+u.query if u.query else "")
        headers={k:v for k,v in self.headers.items() if k.lower() in (
            "authorization","x-emby-authorization","x-emby-token","x-mediabrowser-token","user-agent","accept","content-type")}
        if self.command=="POST" and route=="/users/authenticatebyname":
            length=int(self.headers.get("Content-Length",0))
            if length<2 or length>8192:raise ValueError()
            req=json.loads(self.rfile.read(length))
            if not any(v=="LocalOnly" for v in req.values()): raise ValueError()
            with guard:
                if row["login_count"]!=0: raise ValueError()
                row["login_count"]=1
            body=json.dumps({"Username":dest["user"],"Pw":dest["pw"]}).encode()
            start=time.monotonic()
            code,mime,payload=remote("POST",prefix+"/Users/AuthenticateByName",headers,body)
            row["auth_ms"]=int((time.monotonic()-start)*1000)
            row["auth_code"]=code
            if code==200:
                response=json.loads(payload)
                auth=response.get("AccessToken")
                row["authenticated"]=bool(auth and response.get("User",{}).get("Id"))
            return self.finish_request(code,mime,payload)
        if self.command not in ["GET","HEAD"]:raise ValueError()
        if route=="/users/public":return self.finish_request(200,"application/json",b"[]")
        if route!="/system/info/public":
            if not auth or not re.match(r"^/(users/|items/|items$|shows/|genres|studios|library/|persons|videos/[^/]+/images|playlists|collections|useritems/|displaypreferences/|branding/)",route):
                raise ValueError()
        start=time.monotonic()
        code,mime,payload=remote(self.command,upstream,headers)
        elapsed=int(1000*(time.monotonic()-start))
        if code==200 and auth and self.command=="GET":
            if "/images/" in route:row["images"]=row.get("images",0)+1
            elif "json" in mime.lower():
                try:
                    info=json.loads(payload)
                    if isinstance(info,dict) and route.endswith("/views"):
                        row["views_received"]=bool(info.get("Items"))
                        row.setdefault("views_ms",elapsed)
                        known_views.update(it["Name"] for it in info.get("Items",[]) if it.get("Name"))
                    elif isinstance(info,dict) and info.get("Type") in ("Movie","Episode","Series"):
                        row["detail_response"]=True
                    entries=info if isinstance(info,list) else info.get("Items",[])
                    if isinstance(entries,list):
                        for entry in entries:
                            if entry.get("Type") in ["Movie","Series","Episode"] and entry.get("Name"):
                                candidate_names.add(entry["Name"])
                        row["has_titles"]=bool(candidate_names)
                except Exception:pass
        self.finish_request(code,mime,payload)
    def respond(self):
        try:self.send_remote()
        except Exception:
            try:self.finish_request(502,"application/json",b"{}")
            except Exception:pass
    do_GET=do_HEAD=do_POST=respond

def submit():
    ui.tap(ui.grab("添加服务器"))
    ui.wait("登录服务器",30)
    time.sleep(2.4)
    # Credentials stay off the device. The bridge substitutes them only for a single POST.
    edit("服务器地址","http://127.0.0.1:18196/emby")
    edit("用户名","LocalOnly")
    edit("密码","DisposableOnly")
    ui.hide_keyboard()
    time.sleep(1)
    btn=ui.grab("登录")
    row["stage"]="submit"
    ui.tap(btn)

def matched(tree,names):
    return next((n for n in ui.nodes(tree) if any(len(v)>=2 and v in names for v in ui.labels(n))
            and n.get('package')==PKG and 185<ui.coords(n)[1]<1430),None)

def exercise():
    row["stage"]="device"
    ui.shell("wm","size","720x1660")
    ui.shell("wm","density","260")
    ui.shell("wm","dismiss-keyguard")
    ui.shell("svc","wifi","disable")
    ui.shell("svc","data","disable")
    ui.adb("reverse","tcp:18196","tcp:18196")
    if "Success" not in ui.adb("install","studio.apk",t=150):raise RuntimeError()
    time.sleep(10)
    for attempt in range(2):
        if "Success" not in ui.shell("pm","clear",PKG):raise RuntimeError()
        ui.launch()
        row["stage"]="fields"
        try:
            submit()
            break
        except Exception:
            if attempt or row["stage"]=="submit" or row["login_count"]:raise
    for _ in range(24):
        if auth or "auth_code" in row:break
        time.sleep(1)
    if not row.get("authenticated"):return
    row["stage"]="landing"
    time.sleep(5)
    ui.root("媒体库")
    row["library_nav"]=True
    row["stage"]="library"
    ui.shell("dumpsys","gfxinfo",PKG,"reset")
    for i in range(6):
        tree=ui.snapshot()
        item=matched(tree,candidate_names)
        if item is not None:
            row["title_visible"]=True
            ui.tap(item)
            time.sleep(5)
            tree=ui.snapshot()
            row["detail_visible"]=any(x in ["播放","立即播放","从头播放","继续播放","演职人员","稍后看","资源比较"]
                 for node in ui.nodes(tree) for x in ui.labels(node))
            ui.pressback()
            time.sleep(2)
            break
        view=matched(tree,known_views)
        if view is not None and i==1:ui.tap(view)
        elif i in (2,4):ui.shell("input","swipe",365,1190,365,540,620)
        time.sleep(2)
    row["frame_p50"]=re.findall(r"50th percentile:\s*(\d+)ms",ui.shell("dumpsys","gfxinfo",PKG))
    row["pss"]=re.findall(r"TOTAL PSS:\s*(\d+)",ui.shell("dumpsys","meminfo",PKG))
    row["stage"]="done"

try:
    dest=read()
    row["stage"]="public_info"
    prefix=friendly()
    service=QuietServer(("127.0.0.1",18196),Handler)
    threading.Thread(target=service.serve_forever,daemon=True).start()
    exercise()
except Exception as err:
    row["error"]=type(err).__name__
finally:
    try:
        ui.shell("am","force-stop",PKG)
        row["wiped"]="Success" in ui.shell("pm","clear",PKG)
        ui.adb("reverse","--remove","tcp:18196")
        ui.shell("rm","-f","/sdcard/full-qa.xml")
        ui.shell("logcat","-c")
    except Exception:pass
    if auth:
        try:
            code,_,_=remote("POST",prefix+"/Sessions/Logout",{"X-Emby-Token":auth},b"")
            row["closed"]=code in [200,204]
        except Exception:row["closed"]=False
    flush()
