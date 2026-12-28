import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import io
import json
import os
from pathlib import Path
import re
import shlex
import socket
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

from PIL import Image

sys.path.insert(0, 'qa-arm-matrix')
import engine

mode = sys.argv[1]
assert mode in ('weak', 'normal')
weak = mode == 'weak'
duration = 600 if weak else 3700
media = Path(os.environ['RUNNER_TEMP']) / f'media-{duration}.mp4'
out = Path('evidence') / mode
out.mkdir(parents=True, exist_ok=True)
active = None
rate_lock = threading.Lock()
next_send = 0.0
ledger = {'bytes': 0, 'slowBytes': 0, 'interruptions': 0, 'ranges': 0}
qoe_file = '/data/user/0/com.yfuse/no_backup/diagnostics/diagnostic-*.jsonl'


def record(file, data):
    with (out / file).open('a') as stream:
        stream.write(json.dumps(data, ensure_ascii=False) + '\n')


class Video(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.serve(True)

    def do_HEAD(self):
        self.serve(False)

    def serve(self, body):
        if self.path != f'/{mode}.mp4':
            self.send_error(404)
            return
        size = media.stat().st_size
        raw = self.headers.get('Range', '')
        rng = re.fullmatch(r'bytes=(\d+)-(\d*)', raw)
        if raw and not rng:
            self.send_error(416)
            return
        lo = int(rng[1]) if rng else 0
        hi = min(size - 1, int(rng[2])) if rng and rng[2] else size - 1
        if lo > hi:
            self.send_error(416)
            return
        self.send_response(206 if rng else 200)
        self.send_header('Content-Type', 'video/mp4')
        self.send_header('Accept-Ranges', 'bytes')
        self.send_header('Content-Length', str(hi - lo + 1))
        if rng:
            self.send_header('Content-Range', f'bytes {lo}-{hi}/{size}')
        self.end_headers()
        if not body:
            return
        with rate_lock:
            ledger['ranges'] += int(bool(rng))
        global next_send
        try:
            with media.open('rb') as stream:
                stream.seek(lo)
                while lo <= hi:
                    now = time.monotonic()
                    since = now - active if active is not None else -1
                    if weak and 55 <= since < 70:
                        with rate_lock:
                            ledger['interruptions'] += 1
                        self.close_connection = True
                        return
                    slow = weak and 0 <= since < 55
                    chunk = stream.read(min(8192 if slow else 65536, hi - lo + 1))
                    if not chunk:
                        return
                    rate = 40960 if slow else (1500000 if weak else 8000000)
                    with rate_lock:
                        due = max(time.monotonic(), next_send)
                        next_send = due + len(chunk) / rate
                    time.sleep(max(0, due - time.monotonic()))
                    self.wfile.write(chunk)
                    lo += len(chunk)
                    with rate_lock:
                        ledger['bytes'] += len(chunk)
                        ledger['slowBytes'] += len(chunk) if slow else 0
        except (BrokenPipeError, ConnectionResetError, socket.timeout):
            return


def adb(*args, raw=False, check=True):
    p = subprocess.run(['adb', *map(str, args)], capture_output=True, timeout=18, check=check)
    return p.stdout if raw else p.stdout.decode(errors='replace').strip()


def picture():
    im = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p', raw=True))).convert('RGB')
    w, h = im.size
    pixels = im.crop((w // 8, h // 5, w * 7 // 8, h * 4 // 5)).resize((64, 32))
    return hashlib.sha256(pixels.tobytes()).hexdigest()


def rows(full=False):
    cmd = f'cat {qoe_file} 2>/dev/null'
    if not full:
        cmd += ' | tail -n 380'
    data = adb('shell', cmd)
    result = []
    for line in data.splitlines():
        try:
            obj = json.loads(line)
            if obj.get('session') == session:
                result.append(obj)
        except ValueError:
            continue
    return result


def ui():
    adb('shell', 'uiautomator dump /sdcard/soak-window.xml >/dev/null', check=False)
    xml = adb('shell', 'cat /sdcard/soak-window.xml', check=False)
    try:
        return list(ET.fromstring(xml).iter('node'))
    except ET.ParseError:
        return []


def tap_target(nodes, predicate):
    for node in nodes:
        if predicate(node):
            coords = list(map(int, re.findall(r'\d+', node.get('bounds', ''))))
            if len(coords) == 4:
                x0, y0, x1, y1 = coords
                adb('shell', 'input', 'tap', (x0 + x1) // 2, (y0 + y1) // 2)
                return True
    return False


def seek_to_resume():
    for attempt in range(5):
        history = rows()
        found = next((r['attributes'] for r in reversed(history) if r.get('event') == 'rail_layout'), None)
        if found:
            x0, x1, y = (int(found[k]) for k in ('leftpx', 'rightpx', 'centerypx'))
            adb('shell', 'input', 'tap', int(x0 + (x1 - x0) * 94.849 / duration), y)
            start = time.monotonic()
            while time.monotonic() - start < 4:
                for row in rows():
                    if 'seek' in row['event'] and abs(int(row['attributes'].get('targetus', '0')) / 1000 - 94849) < 5000:
                        return
                time.sleep(.5)
        im = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p', raw=True)))
        adb('shell', 'input', 'tap', im.width // 2, im.height // 3)
        time.sleep(.5)
    raise RuntimeError('Could not verify UI seek to the resume position')


def play():
    global active, session
    engine.configure('YCore')
    adb('reverse', 'tcp:18389', 'tcp:18389')
    adb('shell', 'settings', 'put', 'system', 'screen_off_timeout', '9000000')
    adb('shell', 'svc', 'power', 'stayon', 'true')
    adb('shell', 'wm', 'dismiss-keyguard', check=False)
    adb('shell', 'input', 'keyevent', '224')
    launch = time.monotonic()
    previous = adb('shell', 'cat '+qoe_file+' 2>/dev/null | grep session_started | tail -n 1', check=False)
    prev_id = json.loads(previous)['session'] if previous.startswith('{') else None
    adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-n',
        'com.yfuse/com.yfuse.feature.player.ExternalPlaybackActivity', '-t', 'video/mp4',
        '-d', f'http://127.0.0.1:18389/{mode}.mp4')
    accepted = False
    seen = set()
    first = None
    frame_total = 0
    prior_frames = 0
    prior_position = None
    pid = None
    last_picture = None
    picture_changes = 0
    seek_verified = False
    while True:
        elapsed = time.monotonic() - launch
        if not session:
            latest = adb('shell', 'cat '+qoe_file+' 2>/dev/null | grep session_started | tail -n 1', check=False)
            if latest.startswith('{'):
                sid = json.loads(latest)['session']
                if sid != prev_id:
                    session = sid
        current = rows() if session else []
        for ev in current:
            key = ev['timestamp'], ev['event']
            if key in seen:
                continue
            seen.add(key)
            attr = ev.get('attributes', {})
            if ev['event'] in ('native_direct_failed', 'native_enhanced_failed', 'transport_range_failed', 'transport_read_recovery',
                              'premature_eof_recovery', 'native_direct_qoe', 'initial_audio_track_selected', 'output_resumed'):
                record('events.jsonl', {'time':ev['timestamp'], 'event':ev['event'], 'attrs':attr})
            if ev['event'] == 'native_direct_qoe':
                pos = int(attr.get('positionms', '0'))
                frames = int(attr.get('renderedframes','0'))
                frame_total += frames - prior_frames if frames >= prior_frames else frames
                prior_frames = frames
                if frames > 0 and pos > 0 and first is None:
                    first = time.monotonic()
                    result['firstVerifiedFrameSeconds'] = round(first - launch, 2)
                    pid = adb('shell', 'pidof', 'com.yfuse')
                    result['pid'] = pid
                prior_position = pos
                result.update(positionMs=pos, renderedFramesAcrossResets=frame_total,
                              peakRebufferMs=max(result.get('peakRebufferMs',0),int(attr.get('rebufferdurationms','0'))),
                              longestRebufferMs=max(result.get('longestRebufferMs',0),int(attr.get('longestrebufferms','0'))))
        if not first and elapsed > 4 and not accepted:
            accepted = tap_target(ui(), lambda n:n.get('resource-id')=='android:id/button1' and n.get('text','').casefold() in ('打开','open'))
        if not first and elapsed > 120:
            raise RuntimeError('No verified YCore NativeDirect video output within 120 s')
        if first and weak and not seek_verified:
            seek_to_resume()
            seek_verified = True
            result['uiSeekVerified'] = True
            active = time.monotonic()
        if first:
            if adb('shell','pidof','com.yfuse') != pid:
                raise RuntimeError('Player process changed')
            pic = picture()
            if last_picture and last_picture != pic:
                picture_changes += 1
            last_picture = pic
            run_sec = time.monotonic() - first
            result.update(wallSeconds=round(run_sec,2), pictureChanges=picture_changes, network=dict(ledger))
            record('samples.jsonl', dict(result))
            if weak and active is not None and time.monotonic()-active > 220 and (prior_position or 0)>290000 and picture_changes>=10:
                assert ledger['slowBytes'] > 0 and ledger['interruptions'] > 0, 'Network fault did not reach the media reader'
                break
            if weak and run_sec > 400:
                raise RuntimeError('Playback did not advance beyond 04:50 after restoring bandwidth')
            if not weak and run_sec >= 3600:
                assert prior_position is not None and prior_position >= 3570000, 'Hour elapsed with insufficient media progress'
                assert frame_total >= 3600*12 and picture_changes >= 160, 'Insufficient actual frame progression'
                break
        if int(elapsed)//60 != result.get('minute'):
            result['minute'] = int(elapsed)//60
            print(json.dumps(result), flush=True)
        time.sleep(5 if first else 1)
    result['passed'] = True


session = None
result = {'scenario': mode, 'passed': False}
if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
    raise RuntimeError("Use a disposable Android emulator for this test")

server = ThreadingHTTPServer(('127.0.0.1', 18389), Video)
server.daemon_threads = True
threading.Thread(target=server.serve_forever, daemon=True).start()
try:
    play()
except Exception as exc:
    result['error'] = str(exc)
    raise
finally:
    if session:
        events = rows(full=True)
        (out/'playback.jsonl').write_text(''.join(json.dumps(r,ensure_ascii=False)+'\n' for r in events if r['category'].startswith('player') or r['event']=='session_started'))
    (out/'summary.json').write_text(json.dumps(result,indent=2))
    print(json.dumps(result), flush=True)
    server.shutdown()
