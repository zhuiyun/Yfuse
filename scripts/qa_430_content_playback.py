import json
import pathlib
import re
import subprocess
import sys
import time

sys.path.insert(0, 'qa-functional')
from ext_run import adb, dump, marker, nodes, rail, screen, tap

out = pathlib.Path('evidence')
out.mkdir(exist_ok=True)
report = {}
def save():
    (out / 'playback.json').write_text(json.dumps(report, indent=2))

if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
    raise RuntimeError("Use a disposable Android emulator for this test")

adb('shell', 'input keyevent KEYCODE_WAKEUP')
adb('shell', 'wm dismiss-keyguard')
adb('shell', 'wm size 720x1280')
adb('shell', 'wm density 280')
adb('install', '-r', sys.argv[1], timeout=130)
adb('push', 'qa-media/ProbeA.mp4', '/sdcard/Movies/ProbeA.mp4', timeout=90)
adb('shell', 'am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/ProbeA.mp4')
for _ in range(25):
    rows = adb('shell', 'content query --uri content://media/external/video/media --projection _id:_display_name')
    row = next((line for line in rows.splitlines() if 'ProbeA.mp4' in line), '')
    found = re.search(r'_id=(\d+)', row)
    if found:
        break
    time.sleep(1)
else:
    raise RuntimeError('MediaStore did not index the fixture')
uri = 'content://media/external/video/media/' + found[1]
started = time.monotonic()
adb('shell', 'am start -a android.intent.action.VIEW --grant-read-uri-permission -t video/mp4 -d ' + uri + ' -n com.yfuse/com.yfuse.feature.player.ExternalPlaybackActivity')
seen = []
def accept_dialog():
    tree = dump()
    for node, rect in nodes(tree):
        if node.get('text', '').strip().lower() in ['打开', 'open', '确定', 'ok', '继续', 'continue', '知道了', 'got it', 'allow', '允许']:
            tap((rect[0]+rect[2])//2, (rect[1]+rect[3])//2)
            return
while time.monotonic() - started < 90:
    im = screen()
    pts = marker(im)
    if pts is not None:
        seen.append([round(time.monotonic()-started, 3), pts])
        if len(seen) == 1:
            im.save(out / 'first-picture.png')
        if seen[-1][1] > seen[0][1] + 0.2:
            im.save(out / 'moving-picture.png')
            break
    elif len(seen) == 0 and int(time.monotonic()-started) % 6 == 0:
        accept_dialog()
    time.sleep(.3)
im.save(out / 'launch-state.png')
report['observed_video_markers'] = seen
save()
if len(seen) < 2 or seen[-1][1] <= seen[0][1]:
    raise RuntimeError('Moving timecode not detected in the local source')
def visible_rail(frame):
    # The fixture's quiet lower area makes the neutral seek track visible on both sides of the thumb.
    w, h = frame.size
    xs = range(w * 32 // 100, w * 74 // 100, max(1, w // 80))
    candidates = []
    for y in range(h * 72 // 100, h * 85 // 100):
        score = sum(
            all(frame.getpixel((x, y))[i] > frame.getpixel((x, y-9))[i] + t for i,t in ((0,20),(1,10)))
            for x in xs
        ) / len(xs)
        if score > .85:
            candidates.append(y)
    if not candidates:
        return None
    y = candidates[len(candidates)//2]
    return (w * 10 // 100, y-1, w * 90 // 100, y+1)

import numpy as np
def thumbTimes(im):
    height = im.height
    y = int(.78*height)
    # Search only for miniature synthetic video markers. The full-screen video's bit spacing is far larger.
    arr=np.asarray(im.convert('L')).astype(np.int16);ans={}
    for gap in np.arange(8.5,12,.25):
        delta=np.rint(np.arange(18)*gap).astype(int)
        n=arr.shape[1]-delta[-1]
        if n<=0:continue
        for yy in range(max(15,int(height*.1)),min(y-3,height),4):
            row=arr[yy];seed=(row[:n]>175)&(row[delta[1]:delta[1]+n]<70)&(row[delta[2]:delta[2]+n]>175)&(row[delta[15]:delta[15]+n]<70)&(row[delta[16]:delta[16]+n]>175)&(row[delta[17]:delta[17]+n]<70)
            for xx in np.flatnonzero(seed)[::2]:
                vals=row[xx+delta]
                if np.any((vals>70)&(vals<175)):continue
                bits=vals>140
                if int(bits[3:14].sum())%2!=int(bits[14]):continue
                val=sum(int(b)*(2**(10-k)) for k,b in enumerate(bits[3:14]))/8
                if val<0 or val>=150:continue
                # Both sides of the strip are the known blue fixture background (reject buttons/text).
                xa=int(xx-1.3*gap);xb=int(xx+18.4*gap)
                if xa<0 or xb>=im.width:continue
                rgb=[im.getpixel((i,yy)) for i in (xa,xb)]
                if not all(b-r>12 and g-r>7 for r,g,b in rgb):continue
                key=(val,round(yy/15),round(xx/25));ans[key]=ans.get(key,0)+1
    return sorted({k[0] for k,c in ans.items() if c>=6})

rect = None
for attempt in range(8):
    im = screen()
    rect = visible_rail(im)
    if rect:
        break
    im.save(out / ('rail-probe-%d.png' % attempt))
    tap(im.width * .52, im.height * .4)
    time.sleep(.3)
if not rect:
    raise RuntimeError('Visible seek control not found')
x0,y0,x1,y1=rect
y=(y0+y1)//2
def at(frac):
    return round(x0+(x1-x0-1)*frac)
report['rail'] = rect
screen().save(out/'before-drag.png')
adb('shell', 'input motionevent DOWN %d %d' % (at(.15),y))
try:
    for step in range(1,9):
        adb('shell', 'input motionevent MOVE %d %d' % (at(.15+.19*step/8),y))
    settle = time.monotonic()
    moments = []
    held_markers = []
    for index in range(8):
        snap = screen()
        moments.append(round(time.monotonic()-settle,3))
        snap.save(out / ('preview-%02d.png' % index))
        held_markers.append(thumbTimes(snap))
        time.sleep(.12)
    report['preview_capture_seconds_after_last_move'] = moments
    report['preview_frame_seconds'] = held_markers
finally:
    adb('shell', 'input motionevent UP %d %d' % (at(.34),y))
save()
if not held_markers[-1]:
    raise RuntimeError('No timecoded preview survived the held drag')
target = held_markers[-1][0]
for _ in range(28):
    snap = screen()
    pts = marker(snap)
    if pts is not None and abs(pts - target) <= 3.5:
        report['seek_landed_at_seconds'] = pts
        snap.save(out/'after-seek.png')
        save()
        break
    time.sleep(.35)
else:
    snap.save(out/'seek-state.png')
    raise RuntimeError('Seek target did not show its expected timecode')
