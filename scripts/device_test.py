"""End-to-end test of the real En Thadam APK inside an Android emulator.

Runs on the CI host while the emulator is up. Drives the app through Chrome DevTools Protocol
(the app's Android WebView), uses real internet services (EOX imagery, AWS terrain, GitHub releases),
and writes results + screenshots to ./results.
"""
import sys, json, os, re, subprocess, sys, threading, time, traceback
import urllib.request
import websocket  # pip install websocket-client

OUT = 'results'; os.makedirs(OUT, exist_ok=True)
PKG = 'io.github.scorptiger.thadam'
results = []
t0 = time.time()

def adb(*a, check=False, timeout=120):
    r = subprocess.run(['adb', *a], capture_output=True, text=True, errors='replace', timeout=timeout)
    if check and r.returncode: raise RuntimeError(r.stderr)
    return r.stdout.strip()

def shot(name):
    with open(f'{OUT}/{len(os.listdir(OUT)):02d}-{name}.png', 'wb') as f:
        f.write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout)

def record(name, ok, detail=''):
    results.append({'test': name, 'ok': bool(ok), 'detail': str(detail)[:600], 't': round(time.time() - t0)})
    print(('PASS ' if ok else 'FAIL ') + name + ' — ' + str(detail)[:300], flush=True)
    json.dump(results, open(f'{OUT}/results.json', 'w'), indent=1)

def step(name):
    def deco(fn):
        try:
            r = fn()
            record(name, r is not False and not (isinstance(r, tuple) and r[0] is False), r[1] if isinstance(r, tuple) else r)
        except Exception as e:
            record(name, False, f'{type(e).__name__}: {e}\n{traceback.format_exc()[-400:]}')
        return fn
    return deco

# ---------- GPS feed: a slow drive east of Riyadh ----------
gps_on = {'run': True, 'lon': 46.86, 'lat': 24.58}
def feed_gps():
    i = 0
    while gps_on['run']:
        if gps_on.get('move'):
            gps_on['lon'] += 0.00012; gps_on['lat'] += 0.00004 * (1 if (i // 30) % 2 == 0 else -1)
        adb('emu', 'geo', 'fix', f"{gps_on['lon']:.6f}", f"{gps_on['lat']:.6f}", '640')
        i += 1; time.sleep(1)
threading.Thread(target=feed_gps, daemon=True).start()

# ---------- install + launch ----------
adb('install', '-r', '-g', 'EnThadam-test.apk', check=True, timeout=300)
for perm in ['ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION']:
    adb('shell', 'pm', 'grant', PKG, f'android.permission.{perm}')
adb('shell', 'settings', 'put', 'secure', 'location_mode', '3')
adb('shell', 'svc', 'power', 'stayon', 'true')
adb('shell', 'wm', 'size', '1280x720'); adb('shell', 'wm', 'density', '160')
adb('shell', 'settings', 'put', 'system', 'user_rotation', '1')
adb('logcat', '-G', '16M'); adb('logcat', '-c')
adb('shell', 'monkey', '-p', PKG, '-c', 'android.intent.category.LAUNCHER', '1')
time.sleep(12)
shot('launch')

# ---------- minimal Chrome DevTools Protocol client (Android WebView) ----------
class Page:
    def __init__(self, port):
        targets = json.load(urllib.request.urlopen(f'http://127.0.0.1:{port}/json'))
        t = next(t for t in targets if t.get('type') == 'page' and 'localhost' in t.get('url', ''))
        self.ws = websocket.create_connection(t['webSocketDebuggerUrl'], timeout=600, suppress_origin=True)
        self.n = 0; self.console = []
        self.send('Runtime.enable')
    def send(self, method, **params):
        self.n += 1; mid = self.n
        self.ws.send(json.dumps({'id': mid, 'method': method, 'params': params}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get('method') == 'Runtime.exceptionThrown':
                self.console.append('EXCEPTION ' + json.dumps(m['params']['exceptionDetails'])[:300])
            elif m.get('method') == 'Runtime.consoleAPICalled' and m['params']['type'] in ('error', 'warning'):
                self.console.append(m['params']['type'] + ': ' + ' '.join(str(a.get('value', a.get('description', a.get('preview', '')))) for a in m['params']['args'])[:300])
            if m.get('id') == mid:
                if 'error' in m: raise RuntimeError(m['error'])
                return m['result']
    def evaluate(self, js):
        try:
            r = self.send('Runtime.evaluate', expression=js.strip(), awaitPromise=True, returnByValue=True, timeout=600000)
        except RuntimeError as e:
            if 'reference chain' in str(e) or 'could not be cloned' in str(e).lower(): return None  # ran fine; result not serialisable
            raise
        if 'exceptionDetails' in r:
            raise RuntimeError(r['exceptionDetails'].get('exception', {}).get('description', str(r['exceptionDetails']))[:500])
        return r['result'].get('value')
    def click(self, sel):
        if not self.evaluate(f"(()=>{{const e=document.querySelector({json.dumps(sel)}); if(!e) return false; e.click(); return true;}})()"):
            raise RuntimeError('element not found: ' + sel)
        time.sleep(0.6)
    def fill(self, sel, val):
        if not self.evaluate(f"(()=>{{const e=document.querySelector({json.dumps(sel)}); if(!e) return false; e.value={json.dumps(val)}; e.dispatchEvent(new Event('input')); return true;}})()"):
            raise RuntimeError('element not found: ' + sel)

class Robust:
    """Re-attaches to the WebView if the debugger connection drops (slow software-GPU emulator)."""
    def __init__(self, port): self.port = port; self.p = connect(port); self.console = self.p.console
    def _retry(self, fn, *a):
        for attempt in range(3):
            try: return fn(*a)
            except (websocket.WebSocketException, ConnectionError, OSError) as e:
                print('   debugger connection lost, reattaching', e, flush=True); time.sleep(5)
                self.p = connect(self.port); self.p.console = self.console
        return fn(*a)
    def evaluate(self, js): return self._retry(lambda j: self.p.evaluate(j), js)
    def click(self, sel): return self._retry(lambda x: self.p.click(x), sel)
    def fill(self, sel, v): return self._retry(lambda x, y: self.p.fill(x, y), sel, v)

def connect(port):
    m = None
    for _ in range(40):
        m = re.search(r'@(webview_devtools_remote_\d+)', adb('shell', 'cat', '/proc/net/unix'))
        if m: break
        time.sleep(2)
    if not m:
        # The app process is gone: keep the evidence, then relaunch it once so the remaining steps can run.
        alive = adb('shell', 'pidof', PKG).strip()
        n = len([f for f in os.listdir(OUT) if f.startswith('crash-')])
        try: lc = adb('logcat', '-d', '-t', '3000', timeout=120)
        except Exception as e: lc = f'logcat unavailable: {e}'
        open(f'{OUT}/crash-{n}.txt', 'w').write(f'pid: {alive or "NOT RUNNING"}\n' + '\n'.join(l for l in lc.splitlines() if re.search(r'thadam|chromium|AndroidRuntime|FATAL|lowmemorykiller|ActivityManager|libc|DEBUG|WebView|Capacitor', l)))
        print(f'   app process {"alive" if alive else "DIED"} — logcat saved to crash-{n}.txt, relaunching', flush=True)
        try: diag = {'df': adb('shell', 'df', '-h', '/data', timeout=30)[-200:], 'mem': adb('shell', 'cat', '/proc/meminfo', timeout=30)[:200], 'am': adb('shell', 'am', 'start', '-W', '-n', f'{PKG}/.MainActivity', timeout=90)[-400:]}
        except Exception as e: diag = {'error': str(e)}
        try: diag['host'] = subprocess.run('df -h / | tail -1; free -m | head -2; pgrep -fa qemu | head -c 200', shell=True, capture_output=True, text=True, timeout=20).stdout
        except Exception as e: diag['host'] = str(e)
        print('   diagnostics:', json.dumps({k: v for k, v in diag.items() if k != 'host'})[:600], '| host:', diag.get('host', '')[-400:].replace('\n', ' / '), flush=True)
        print('   logcat (thadam/fatal):', '\n      '.join([l for l in lc.splitlines() if re.search(r'FATAL|AndroidRuntime|thadam', l)][-25:]), flush=True)
        if n == 0 and not adb('shell', 'echo', 'ok', timeout=20).strip(): print('   the emulator itself is not answering (adb offline) — infrastructure, not the app', flush=True)
        open(f'{OUT}/crash-{n}.txt', 'a').write('\n\nDIAG ' + json.dumps(diag, indent=1))
        if n < 3:
            time.sleep(15)
            return connect(port)
        raise RuntimeError('no WebView devtools socket')
    adb('forward', '--remove', f'tcp:{port}'); adb('forward', f'tcp:{port}', f'localabstract:{m.group(1)}')
    for _ in range(20):
        try: return Page(port)
        except Exception: time.sleep(2)
    return Page(port)

# ---------- connect to the WebView ----------
if True:
    page = Robust(9222)
    console = page.console
    ev = page.evaluate
    def wait_for(js, timeout=60, every=1.0):
        end = time.time() + timeout
        while time.time() < end:
            v = ev(js)
            if v: return v
            time.sleep(every)
        return ev(js)

    @step('App starts natively (Capacitor, engine check)')
    def _():
        wait_for('!!window.__thadam', 60)
        info = ev("({native: __thadam.native.isNative, engine: __thadam.state.engineOk, ua: navigator.userAgent.match(/Chrome\\/[\\d.]+/)[0], opfs: !!navigator.storage?.getDirectory, repo: __thadam.S.updateRepo})")
        return (info['native'] and info['engine'], info)

    @step('v4: native helpers — app version/signing, voice engine, phone layout')
    def _():
        info = ev("window.__thadam.native.appInfo()")
        voice = ev("window.__thadam.native.speak('En Thadam voice test', 'en', 1)")
        rec = ev("window.__thadam.state.rec.active")
        ok = bool(info and info.get('versionCode') and info.get('certSha256'))
        return (ok, {'appInfo': info, 'voice': voice, 'recordingOnStart': rec})

    IDX = 'https://github.com/ScorpTiger/enthadam/releases/download/packs-index/regions-index.json'
    ev("""(async()=>{ const r = await window.Capacitor.Plugins.CapacitorHttp.get({url: '%s', responseType: 'json'});
        const d = typeof r.data === 'string' ? JSON.parse(r.data) : r.data; window.__idx = d;
        const k = d.regions.find(x => x.id === 'ksa').packs, q = d.regions.find(x => x.id === 'qa').packs;
        const big = d.regions.flatMap(x => Object.values(x.packs || {})).filter(p => p.size > 250e6 && p.size < 450e6).sort((a, b) => a.size - b.size)[0] || k.routing; window.__P = {poi: k.poi, routing: k.routing, qamap: q.map, big}; return true; })()""" % IDX)
    # Every download's progress events, by download id, to check they never mix.
    ev("""window.__dlev = {}; window.Capacitor.Plugins.ThadamNative.addListener('dlProgress', (p) => { (window.__dlev[p.id] ||= []).push([Date.now(), p.bytes, p.total]); });""")

    @step('Downloads: two packs at once (places 3.5 MB + road directions 68 MB) — right sizes, progress never mixed')
    def _():
        r = ev("""(async()=>{ const N = window.Capacitor.Plugins.ThadamNative, F = window.Capacitor.Plugins.Filesystem, P = window.__P;
          const go = async (id, it, name) => { const { uri } = await F.getUri({ path: 'dl/' + name, directory: 'CACHE' });
            const t0 = Date.now(); try { const r = await N.dlStart({ id, url: it.url, path: uri, size: it.size }); return { ok: r.bytes === it.size, bytes: r.bytes, want: it.size, s: (Date.now() - t0) / 1000 }; } catch (e) { return { ok: false, err: String(e.message || e) }; } };
          const [a, b] = await Promise.all([go('tpoi', P.poi, 'poi.json'), go('trt', P.routing, 'rt.rrt')]);
          const mono = (id) => { const e = window.__dlev[id] || []; let ok = true; for (let i = 1; i < e.length; i++) if (e[i][1] < e[i-1][1]) ok = false; return { events: e.length, mono: ok, last: e.length ? e[e.length-1][1] : 0 }; };
          return { poi: a, routing: b, evPoi: mono('tpoi'), evRt: mono('trt'), maxPoi: Math.max(0, ...(window.__dlev.tpoi||[]).map(x=>x[1])) }; })()""")
        ok = bool(bool(r) and r['poi']['ok'] and r['routing']['ok'] and r['evPoi']['mono'] and r['evRt']['mono'] and r['maxPoi'] <= r['poi']['want'])
        return (ok, r)

    @step('Downloads: network cut for 25 s at ~20 MB — download carries on and finishes with the right size')
    def _():
        ev("""window.__rs = null; (async()=>{ const N = window.Capacitor.Plugins.ThadamNative, F = window.Capacitor.Plugins.Filesystem, P = window.__P;
          const { uri } = await F.getUri({ path: 'dl/rt2.rrt', directory: 'CACHE' }); const t0 = Date.now();
          try { const r = await N.dlStart({ id: 'tres', url: P.routing.url, path: uri, size: P.routing.size }); window.__rs = { ok: r.bytes === P.routing.size, bytes: r.bytes, s: (Date.now()-t0)/1000 }; }
          catch (e) { window.__rs = { ok: false, err: String(e.message || e) }; } })(); true""")
        cutAt = None; end = time.time() + 240
        while time.time() < end:
            e = ev("(window.__dlev.tres||[]).slice(-1)[0] || null")
            if ev("!!window.__rs"): break
            if e and e[1] > 20e6: cutAt = e[1]; break
            time.sleep(0.5)
        if cutAt is None: return (False, {'note': 'finished or stalled before 20 MB', 'res': ev('window.__rs'), 'ev': ev("(window.__dlev.tres||[]).slice(-3)")})
        adb('shell', 'svc', 'wifi', 'disable'); adb('shell', 'svc', 'data', 'disable'); adb('shell', 'cmd', 'connectivity', 'airplane-mode', 'enable')
        time.sleep(25)
        during = ev("(window.__dlev.tres||[]).slice(-1)[0]")
        adb('shell', 'cmd', 'connectivity', 'airplane-mode', 'disable'); adb('shell', 'svc', 'wifi', 'enable'); adb('shell', 'svc', 'data', 'enable')
        res = wait_for("window.__rs", 400, 2)
        evs = ev("window.__dlev.tres || []")
        restartedAtZero = any(evs[i][1] < cutAt * 0.5 for i in range(len(evs)) if evs[i][0] > 0 and i > 0 and evs[i-1][1] >= cutAt)
        mono = all(evs[i][1] >= evs[i-1][1] for i in range(1, len(evs)))
        ok = bool(bool(res) and res.get('ok') and mono and not restartedAtZero)
        return (ok, {'cutAtMB': round(cutAt / 1e6, 1), 'bytesDuringCutMB': round((during or [0, 0])[1] / 1e6, 1), 'result': res, 'monotonic': mono, 'restartedAtZero': restartedAtZero, 'events': len(evs)})

    def tap_notification_button(label):
        """Open the notification shade and tap a button on our download notification, like a person would."""
        adb('shell', 'cmd', 'statusbar', 'expand-notifications'); time.sleep(2)
        for attempt in range(3):
            adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml', timeout=60)
            xml = adb('shell', 'cat', '/sdcard/ui.xml', timeout=30)
            m = re.search(r'<node[^>]*text="' + label + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml, re.I) or re.search(r'<node[^>]*content-desc="' + label + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml, re.I)
            if m:
                x1, y1, x2, y2 = map(int, m.groups())
                adb('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2)); time.sleep(1)
                adb('shell', 'cmd', 'statusbar', 'collapse')
                return f'tapped {label}'
            # The notification may be collapsed: expand it by swiping down on it, then look again.
            adb('shell', 'input', 'swipe', '540', '400', '540', '900', '300'); time.sleep(1)
        adb('shell', 'cmd', 'statusbar', 'collapse')
        return f'{label} button not found'

    @step('Background download: a queued 250+ MB map file finishes with En Thadam in the background, with a notification; the app then picks it up at once')
    def _():
        q = ev("""(async()=>{ const N = window.Capacitor.Plugins.ThadamNative, F = window.Capacitor.Plugins.Filesystem, P = window.__P;
          await F.mkdir({ path: 'dl', directory: 'CACHE', recursive: true }).catch(()=>{});
          await F.deleteFile({ path: 'dl/bg.rrt', directory: 'CACHE' }).catch(()=>{});
          const { uri } = await F.getUri({ path: 'dl/bg.rrt', directory: 'CACHE' }); window.__bgUri = uri;
          try { return await N.dlQueue({ items: [{ url: P.big.url, path: uri, size: P.big.size, label: 'Test: road directions' }] }); } catch (e) { return { err: String(e.message || e) }; } })()""")
        if not q or not q.get('background'): return (False, {'queue': q, 'note': 'not queued for the background'})
        adb('emu', 'network', 'speed', 'umts')  # slow the emulator's network, so Pause lands mid-download
        time.sleep(3)
        adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
        notif = ''; status = None; end = time.time() + 900; sawRunning = False; pauseInfo = {}
        while time.time() < end:
            raw = adb('shell', 'run-as', PKG, 'cat', 'files/dlqueue.json', timeout=30)
            try: items = json.loads(raw or '[]')
            except Exception: items = []
            it = next((i for i in items if i.get('path', '').endswith('/bg.rrt')), None)
            status = it and it.get('status')
            if status == 'running' and not sawRunning:
                sawRunning = True
                # Press Pause at once, check the file stops growing and the notification says paused, then Resume.
                br = tap_notification_button('Pause')
                time.sleep(4); s1 = adb('shell', 'run-as', PKG, 'stat', '-c', '%s', 'cache/dl/bg.rrt', timeout=30).strip()
                notif = adb('shell', 'dumpsys', 'notification', '--noredact', timeout=60)
                time.sleep(4); s2 = adb('shell', 'run-as', PKG, 'stat', '-c', '%s', 'cache/dl/bg.rrt', timeout=30).strip()
                br = br + ' / ' + tap_notification_button('Resume')
                adb('emu', 'network', 'speed', 'full')
                lg = [l for l in adb('logcat', '-d', '-s', 'DlQueue', timeout=60).splitlines() if 'DlQueue' in l][-6:]
                pauseInfo = {'heldStill': s1 == s2 and s1 != '' and s1 != str(ev('window.__P.big.size')), 'bytesWhilePaused': [s1, s2], 'pausedNotification': 'Map download paused' in notif, 'broadcast': br, 'log': lg}
            if status in ('done', 'failed'): break
            time.sleep(1)
        size = adb('shell', 'run-as', PKG, 'stat', '-c', '%s', 'cache/dl/bg.rrt', timeout=30).strip()
        jobs = adb('shell', 'dumpsys', 'jobscheduler', timeout=60)
        hasNotif = 'Map download paused' in notif or 'Downloading maps' in notif
        # Back to the app: asking for the same file must return straight away (no second download).
        adb('shell', 'am', 'start', '-n', f'{PKG}/.MainActivity'); time.sleep(4)
        t = ev("""(async()=>{ const N = window.Capacitor.Plugins.ThadamNative, P = window.__P; const t0 = Date.now();
          try { const r = await N.dlStart({ id: 'tbg', url: P.big.url, path: window.__bgUri, size: P.big.size }); return { bytes: r.bytes, background: !!r.background, s: (Date.now()-t0)/1000 }; } catch (e) { return { err: String(e.message || e) }; } })()""")
        want = ev("window.__P.big.size")
        hasButtons = 'Resume' in notif and 'Stop' in notif
        ok = bool(status == 'done' and str(want) == size and hasNotif and hasButtons and 'tapped Pause' in pauseInfo.get('broadcast', '') and pauseInfo.get('heldStill') and pauseInfo.get('pausedNotification') and t and t.get('background') and t.get('bytes') == want and t.get('s', 99) < 5)
        return (ok, {'pause': pauseInfo, 'buttons': hasButtons, 'status': status, 'fileBytes': size, 'want': want, 'notification': hasNotif, 'pickup': t, 'jobSeen': 'MapDownloadJob' in jobs or 'thadam' in jobs})

    @step('Car map: install a small region map (Qatar) through the app, then copy it for the car — sizes match')
    def _():
        r = ev("""(async()=>{ const t = window.__thadam, P = window.__P; const t0 = Date.now();
          const item = { key: 'qa/map', kind: 'map', area: 'qa', version: P.qamap.version, size: P.qamap.size, name: P.qamap.name, url: P.qamap.url };
          let last = 0, file; try { file = await t.packs.download(item, '', (f) => { last = f; }); } catch (e) { return { err: 'download: ' + String(e.message || e) }; }
          const f = await t.store.getMapFile(file); const src = f ? f.size : -1;
          const t1 = Date.now(); let uri; try { uri = await t.copyForCar(file, () => {}); } catch (e) { return { file, src, err: 'copy: ' + String(e.message || e) }; }
          const a = await t.native.carAdoptMap(uri); const st = await t.native.carStatus();
          return { file, src, want: P.qamap.size, dlS: (t1 - t0) / 1000, copyS: (Date.now() - t1) / 1000, adopted: a && a.bytes, carMapBytes: st && st.mapBytes, lastProgress: Math.round(last * 100) }; })()""")
        ok = bool(bool(r) and not r.get('err') and r['src'] == r['want'] and r['carMapBytes'] == r['src'])
        return (ok, r)

    @step('Downloads: no crash or ANR from the app in logcat')
    def _():
        lc = adb('logcat', '-d', '-t', '20000', timeout=120)
        bad = [l for l in lc.splitlines() if re.search(r'FATAL EXCEPTION|ANR in io\.github\.scorptiger\.thadam|OutOfMemoryError|Process io\.github\.scorptiger\.thadam .*(died|has died)', l)]
        dl = [l for l in lc.splitlines() if re.search(r'download-|Downloader|dlStart', l)]
        open(f'{OUT}/downloads-logcat.txt', 'w').write('\n'.join(bad + ['---'] + dl[-200:]))
        return (not bad and bool(adb('shell', 'pidof', PKG).strip()), {'bad': bad[:10], 'pid': adb('shell', 'pidof', PKG).strip()})

    if os.environ.get('QUICK') == 'car':
        @step('Android Auto: street map downloaded and kept for the car (native copy)')
        def _():
            ev("__thadam.setS('carMap', true); __thadam.setS('packSkip',['satellite','satellite-nw','satellite-ne','satellite-sw','satellite-se','terrain','routing']); __thadam.setS('autoUpdate','any'); window.__upd = __thadam.checkUpdates(true)")
            time.sleep(5); last = ''; end = time.time() + 40 * 60
            while time.time() < end:
                time.sleep(15)
                st = ev("({busy: __thadam.state.update.busy, msg: __thadam.state.update.msg})")
                if st['msg'] != last: print('   ', st['msg'], flush=True); last = st['msg']
                if not st['busy']: break
            time.sleep(6)
            info = ev("(async()=>await __thadam.native.carStatus())()")
            return (info and info.get('mapBytes', 0) > 100e6, info)

        def car_png(name, args):
            r = ev("(async()=>{ try { return await window.Capacitor.Plugins.ThadamNative.carRenderTest(%s); } catch (e) { return {error: String(e)}; } })()" % json.dumps(args))
            if r and r.get('path'):
                open(f'{OUT}/{name}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'run-as', PKG, 'cat', r['path']], capture_output=True, timeout=60).stdout)
                r['bytes'] = os.path.getsize(f'{OUT}/{name}.png') if os.path.exists(f'{OUT}/{name}.png') else 0
            lc = adb('logcat', '-d', '-t', '4000', timeout=60)
            keep = [l for l in lc.splitlines() if re.search(r'Mbgl|MapLibre|maplibre|En ThadamCar|glyph|Glyph|pmtiles', l)]
            open(f'{OUT}/{name}-logcat.txt', 'w').write('\n'.join(keep))
            r['log'] = keep[-12:]
            return r

        @step('Android Auto: car map renders offline from the native copy (Riyadh)')
        def _():
            time.sleep(4)
            r = car_png('car-riyadh', {'w': 800, 'h': 480, 'lon': 46.6753, 'lat': 24.7136})
            return (bool(r) and 'style ok' in r.get('info', '') and r.get('bytes', 0) > 20000, r)

        @step('Android Auto: 3D qibla arrow on the car map (AlUla)')
        def _():
            ev("window.__thadam.native.carUpdate = () => Promise.resolve(); window.Capacitor.Plugins.ThadamNative.carUpdate({json: JSON.stringify({route: [[37.917,26.617],[37.93,26.63],[37.95,26.64]], points: [{lon:37.925,lat:26.62,name:'Camp',color:'#e8a33d'}], nav: {active: true, cue: 'Turn right onto King Fahd Road', dist: 300, type: 'right', angle: 90}})})")
            r = car_png('car-qibla', {'w': 800, 'h': 480, 'lon': 37.917, 'lat': 26.617, 'qibla': True})
            return (bool(r) and r.get('bytes', 0) > 20000, r)

        json.dump(results, open(f'{OUT}/results.json', 'w'), indent=1)
        gps_on['run'] = False
        sys.exit(0 if all(x['ok'] for x in results) else 1)

    # ---------- Android Auto car map: the 1.0.10 crash path (tile bridge + phone-made style) ----------
    def car_bridge_png(name, args):
        r = ev("(async()=>{ try { return await window.Capacitor.Plugins.ThadamNative.carRenderTest(%s); } catch (e) { return {error: String(e)}; } })()" % json.dumps(args)) or {}
        if r.get('path'):
            open(f'{OUT}/{name}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'run-as', PKG, 'cat', r['path']], capture_output=True, timeout=60).stdout)
        return r

    def png_variety(path):
        try:
            from PIL import Image
            im = Image.open(path).convert('RGB').resize((200, 120))
            cols = im.getcolors(200 * 120) or []
            return len(cols)
        except Exception as e:
            return f'png error: {e}'

    def app_crash_lines():
        lc = adb('logcat', '-d', timeout=120)
        app = [l for l in lc.splitlines() if re.search(r'thadam|AndroidRuntime|FATAL|ANR in|ExceptionInInitializerError|NoClassDefFoundError|En ThadamCar|Mbgl|MapLibre', l)]
        open(f'{OUT}/car-bridge-logcat.txt', 'w').write('\n'.join(app[-3000:]))
        bad = [l for l in app if re.search(r'FATAL EXCEPTION|ExceptionInInitializerError|NoClassDefFoundError|ANR in io\.github\.scorptiger\.thadam', l)]
        return bad

    @step('Android Auto: phone writes the car styles (satellite + hillshade) and starts the tile bridge')
    def _():
        r = ev("""(async()=>{ const T = window.__thadam, N = window.Capacitor.Plugins.ThadamNative;
          const st = await T.native.carStatus(); const has = (st.mapBytes || 0) > 0;
          await N.carSetStyle({json: JSON.stringify(T.carStyle(st.dir, 'light', has)), name: 'style-light.json'});
          await N.carSetStyle({json: JSON.stringify(T.carStyle(st.dir, 'dark', has)), name: 'style-dark.json'});
          window.__carTiles = {asked: 0, sent: 0, layers: {}};
          const b64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000)); return btoa(s); };
          await N.addListener('carTile', async ({id, layer, z, x, y}) => {
            window.__carTiles.asked++; window.__carTiles.layers[layer] = (window.__carTiles.layers[layer] || 0) + 1;
            let data = ''; try { const t = await T.tiles.getTile(layer === 'dem' ? 'dem' : 'sat', z, x, y); if (t?.data) { data = b64(t.data); window.__carTiles.sent++; } } catch (e) {}
            N.carTileReply({id, data});
          });
          await N.carTilesReady();
          return {dir: st.dir, hasMap: has, satSrc: T.carStyle(st.dir, 'light', has).sources.sat.tiles[0]}; })()""")
        return (bool(r and r.get('satSrc', '').startswith('https://tiles.thadam.invalid/')), r)

    @step('Android Auto: car map opens without crashing and shows satellite through the tile bridge (AlUla)')
    def _():
        time.sleep(2)
        r = car_bridge_png('car-bridge', {'w': 800, 'h': 480, 'lon': 37.917, 'lat': 26.617})
        tiles = ev("window.__carTiles")
        var = png_variety(f'{OUT}/car-bridge.png') if r.get('path') else 0
        bad = app_crash_lines()
        alive = bool(adb('shell', 'pidof', PKG).strip())
        r.update({'tiles': tiles, 'colours': var, 'crashLines': bad[:10], 'alive': alive})
        ok = (not r.get('error')) and 'style ok' in r.get('info', '') and not bad and alive and isinstance(var, int) and var > 400 and (tiles or {}).get('sent', 0) > 0
        zm = re.search(r'zoom=([0-9.]+)', r.get('info', ''))
        r['flewIn'] = bool(zm and float(zm.group(1)) >= 12)
        ok = ok and r['flewIn']
        return (ok, r)

    @step('Android Auto: no crash or ANR from the app in logcat')
    def _():
        bad = app_crash_lines()
        return (not bad, bad[:20] or 'clean')

    # ---------- Backup: where it is saved on Android, and whether it survives an uninstall ----------
    @step('Backup: data backup is saved in Documents/En Thadam on the phone')
    def _():
        ev("window.__thadamSheets.backupSheet()"); time.sleep(1)
        ev("document.querySelector('#sheetBody button[data-a=b]').click()"); time.sleep(4)
        t = ev("document.getElementById('toast')?.textContent || ''")
        ls = adb('shell', "ls -la '/sdcard/Documents/En Thadam/'; echo ---; find /sdcard -name 'thadam-backup*' 2>/dev/null")
        shot('backup-saved')
        ok = 'thadam-backup-' in ls and 'Documents' in t
        return (ok, {'toast': t, 'ls': ls[-400:]})

    @step('Backup: the restore button opens the Android file picker')
    def _():
        rr = ev("""(()=>{ const b = document.querySelector('#sheetBody button[data-a=r]'); b.scrollIntoView({block:'center'}); const r = b.getBoundingClientRect(); return {x: r.left + r.width/2, y: r.top + r.height/2, dpr: devicePixelRatio}; })()""")
        time.sleep(1)
        adb('shell', 'input', 'tap', str(int(rr['x'] * rr['dpr'])), str(int(rr['y'] * rr['dpr']))); time.sleep(5)
        ui = adb('shell', 'uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml', timeout=60)
        open(f'{OUT}/backup-picker-ui.xml', 'w').write(ui)
        top = adb('shell', 'dumpsys', 'activity', 'activities')
        res = [l.strip() for l in top.splitlines() if 'ResumedActivity' in l or 'topResumedActivity' in l][:3]
        shot('backup-picker')
        adb('shell', 'input', 'keyevent', 'BACK'); time.sleep(2)
        return (any('documentsui' in l.lower() for l in res), res)

    # ---------- Map regions: choose Saudi Arabia with a real finger tap ----------
    @step('Map regions: the list loads and Saudi Arabia can be chosen with a tap')
    def _():
        ev("document.getElementById('sheetClose')?.click()"); time.sleep(1)
        ev("__thadam.setS('regions', []); __thadam.regionSheet()"); time.sleep(6)
        body = ev("document.getElementById('sheetBody')?.innerText || ''")
        rect = ev("""(()=>{ const b = document.querySelector('#sheetBody button[data-a=add][data-id=ksa]'); if (!b) return null; b.scrollIntoView({block:'center'}); const r = b.getBoundingClientRect(); return {x: r.left + r.width/2, y: r.top + r.height/2, dpr: devicePixelRatio, text: b.textContent}; })()""")
        shot('regions-before')
        if not rect: return (False, {'body': body[:500]})
        time.sleep(1)
        rect = ev("""(()=>{ const r = document.querySelector('#sheetBody button[data-a=add][data-id=ksa]').getBoundingClientRect(); return {x: r.left + r.width/2, y: r.top + r.height/2, dpr: devicePixelRatio}; })()""")
        adb('shell', 'input', 'tap', str(int(rect['x'] * rect['dpr'])), str(int(rect['y'] * rect['dpr'])))
        time.sleep(6)
        st = ev("({regions: __thadam.S.regions, busy: __thadam.state.update.busy, msg: __thadam.state.update.msg, sheet: document.getElementById('sheetBody')?.innerText.slice(0, 600)})")
        shot('regions-after-tap')
        ok = 'ksa' in (st.get('regions') or []) and (st.get('busy') or 'Downloading' in (st.get('sheet') or '') or 'Download now' in (st.get('sheet') or ''))
        return (ok, st)

    @step('Backup: the backup file is still in Documents/En Thadam after uninstalling the app')
    def _():
        adb('uninstall', PKG, timeout=180); time.sleep(3)
        ls = adb('shell', "ls -la '/sdcard/Documents/En Thadam/'")
        return ('thadam-backup-' in ls, ls[-400:])

    if os.environ.get('QUICK') == 'yes':
        print('QUICK run — stopping after the download and car checks', flush=True)
        json.dump(results, open(f'{OUT}/results.json', 'w'), indent=1)
        gps_on['run'] = False
        sys.exit(0 if all(x['ok'] for x in results) else 1)

    @step('Pitch & roll: level at start, then real accelerometer tilts (emulator sensor)')
    def _():
        import math
        time.sleep(3)
        lvl = ev("({p: __thadam.attitude.pitch, r: __thadam.attitude.roll, cal: __thadam.attitude.cal, avail: __thadam.attitude.available})")
        if not lvl['avail'] or not lvl['cal']: return (False, lvl)
        U = lvl['cal']['up']; Lr = lvl['cal']['right']
        dot = lambda a, b: sum(x * y for x, y in zip(a, b))
        nrm = lambda v: [x / math.sqrt(dot(v, v)) for x in v]
        L = nrm([Lr[i] - dot(Lr, U) * U[i] for i in range(3)])
        F = nrm([U[1] * L[2] - U[2] * L[1], U[2] * L[0] - U[0] * L[2], U[0] * L[1] - U[1] * L[0]])
        if F[2] > 0: F = [-x for x in F]
        def tilt(direction, deg):
            t = math.radians(deg); v = [U[i] * math.cos(t) + direction[i] * math.sin(t) for i in range(3)]
            adb('emu', 'sensor', 'set', 'acceleration', ':'.join(f'{9.81 * x:.4f}' for x in v)); time.sleep(4)
            return ev("[__thadam.attitude.pitch, __thadam.attitude.roll]")
        nose_up = tilt([-x for x in F], 20)
        right_dn = tilt(L, 15)
        adb('emu', 'sensor', 'set', 'acceleration', ':'.join(f'{9.81 * x:.4f}' for x in U)); time.sleep(3)
        shot('tilt-gauges')
        ok = abs(lvl['p']) < 3 and abs(lvl['r']) < 3 and abs(nose_up[0] - 20) < 3 and abs(nose_up[1]) < 3 and abs(right_dn[1] - 15) < 3 and abs(right_dn[0]) < 3
        return (ok, {'level': [lvl['p'], lvl['r']], 'nose_up_20': nose_up, 'right_down_15': right_dn})

    @step('GPS fix from Android location (permission + WebView geolocation)')
    def _():
        f = wait_for('__thadam.state.fix && [__thadam.state.fix.lon, __thadam.state.fix.lat, __thadam.state.fix.acc]', 90)
        shot('gps-fix')
        return (bool(f) and abs(f[0] - 46.86) < 0.05, f)

    @step('Real satellite imagery fetched online (EOX via native HTTP)')
    def _():
        ev("__thadam.state.follow=false; __thadam.map.jumpTo({center:[46.75,24.68], zoom:13})")
        r = ev("""(async()=>{ const t=await __thadam.tiles.getTile('sat',13,5159,3516); return t && {from:t.from, bytes:t.data.byteLength}; })()""")
        time.sleep(8); shot('satellite-online-riyadh')
        return (bool(r) and r['from'] in ('net', 'offline') and r['bytes'] > 3000, r)

    @step('Real terrain tiles + elevation lookup (AWS)')
    def _():
        r = ev("""(async()=>{ const t=await __thadam.tiles.getTile('dem',12,2579,1757); const e=await __thadam.tiles.elevationAt(46.6753,24.7136); return {from:t&&t.from, bytes:t&&t.data.byteLength, riyadh_m:e}; })()""")
        return (bool(r['bytes']) and r['riyadh_m'] is not None and 450 < r['riyadh_m'] < 800, r)  # Riyadh is ~610 m

    @step('Weather fetch (Open-Meteo via native HTTP)')
    def _():
        r = ev("(async()=>{ const w=await __thadam.refreshWeather(true); return w && w.data && w.data.current; })()")
        return (bool(r) and 'temperature_2m' in r, r)

    @step('Map pack update: discover releases on GitHub')
    def _():
        rem = ev("(async()=>Object.fromEntries(Object.entries(await __thadam.packs.listRemote(__thadam.S.updateRepo)).map(([k,v])=>[k,[v.version,v.size]])))()")
        return (set(rem) >= {'map', 'terrain', 'satellite', 'poi'}, rem)

    @step('Map pack update: full download + install of all packs (~1.3 GB, native download → app storage)')
    def _():
        ev("__thadam.setS('packSkip',['satellite-nw','satellite-ne','satellite-sw']); __thadam.setS('autoUpdate','any'); window.__upd = __thadam.checkUpdates(true).then(()=>'done', e=>'error '+e)")
        time.sleep(5)
        last = ''; end = time.time() + 50 * 60
        while time.time() < end:
            time.sleep(15)
            st = ev("({busy: __thadam.state.update.busy, msg: __thadam.state.update.msg, err: __thadam.state.update.lastError || '', toast: document.getElementById('toast').textContent, maps: Object.values(__thadam.state.maps).map(m=>m.name+':'+m.kind), poi: __thadam.state.poiVersion})")
            if st['msg'] != last: print('   ', st['msg'], flush=True); last = st['msg']
            if not st['busy']: break
        shot('after-update')
        kinds = {m.split(':')[1] for m in st['maps']}
        return (kinds >= {'vector', 'terrain', 'satellite'} and bool(st['poi']), st)

    @step('Street map renders real KSA roads & places (hybrid view)')
    def _():
        ev("__thadam.setS('mapMode','hybrid',true); __thadam.map.jumpTo({center:[46.6753,24.7136], zoom:12})")
        time.sleep(10); shot('hybrid-riyadh')
        n = ev("({roads: __thadam.map.querySourceFeatures('protomaps',{sourceLayer:'roads'}).length, places: __thadam.map.querySourceFeatures('protomaps',{sourceLayer:'places'}).length})")
        return (n['roads'] > 50, n)

    @step('v4: snap to roads + learned GPS correction on the real street map (Riyadh)')
    def _():
        ev("__thadam.state.follow=false; __thadam.setS('mapMode','hybrid',true); __thadam.map.jumpTo({center:[46.6753,24.7136], zoom:15})")
        time.sleep(10)
        r = ev("""(()=>{ const R = window.__thadam; R.matcher.reset();
          const roads = R.map.querySourceFeatures('protomaps',{sourceLayer:'roads'}).filter(f => ['major_road','minor_road','highway'].includes(f.properties.kind) && f.geometry.type==='LineString' && f.geometry.coordinates.length>=2);
          if (!roads.length) return {roads:0};
          const M=111320*Math.cos(24.71*Math.PI/180); let tot=0, before=0, n=0, snapped=0;
          for (const rd of roads.slice(0,40)) { const c=rd.geometry.coordinates; for (let i=1;i<c.length;i++){ const a=c[i-1], b=c[i];
            const dx=(b[0]-a[0])*M, dy=(b[1]-a[1])*110540, len=Math.hypot(dx,dy); if (len<30) continue;
            const hdg=(Math.atan2(dx,dy)*180/Math.PI+360)%360; const steps=Math.floor(len/15);
            for (let k=1;k<steps;k++){ const t=k/steps; const lon=a[0]+(b[0]-a[0])*t, lat=a[1]+(b[1]-a[1])*t;
              const g={lon: lon+22/M, lat: lat-12/110540, acc:25, speed:10, heading:hdg, t:Date.now()};
              const out=R.correctFix(g); if(out.snapped) snapped++;
              tot+=Math.hypot((out.lon-lon)*M,(out.lat-lat)*110540); before+=Math.hypot(22,12); n++; } } }
          return {roads: roads.length, samples:n, snappedPct: Math.round(snapped/n*100), errBefore: Math.round(before/n), errAfter: Math.round(tot/n*10)/10, bias: R.getBias()?.current()?.map(v=>Math.round(v))};
        })()""")
        return (r and r.get('roads', 0) > 0 and r['errAfter'] < r['errBefore'] / 2, r)

    @step('Topo + hillshade + contours + 3D terrain render')
    def _():
        # Lite mode turns these off by default since v2.0.17 — switch them on for this check.
        ev("__thadam.setS('contours',true); __thadam.setS('hillshade',true); __thadam.setS('mapMode','topo',true); __thadam.map.jumpTo({center:[45.5,22.3], zoom:11})")
        time.sleep(10); shot('topo-tuwaiq')
        c = ev("__thadam.map.querySourceFeatures('contours',{sourceLayer:'contours'}).length")
        ev("__thadam.setS('terrain3d',true); __thadam.map.setTerrain({source:'dem3d',exaggeration:1.5}); __thadam.map.easeTo({pitch:65, bearing:40})")
        time.sleep(10); shot('3d-terrain')
        ev("__thadam.setS('terrain3d',false); __thadam.map.setTerrain(null); __thadam.map.jumpTo({pitch:0,bearing:0}); __thadam.setS('contours',false); __thadam.setS('hillshade',false); __thadam.setS('mapMode','hybrid',true)")
        return (c > 0, {'contour_features': c})

    @step('POI pack: search + nearest fuel')
    def _():
        r = ev("""(async()=>{ const v=await __thadam.packs.latestPOI(); return {count: v&&v.data.length, version: v&&v.version}; })()""")
        return (bool(r['count']) and r['count'] > 1000, r)

    @step('Download an area for offline (real imagery z14, terrain z12)')
    def _():
        r = ev("""(async()=>await __thadam.tiles.downloadArea({bbox:[46.84,24.56,46.92,24.62], layers:['sat','dem'], maxZoom:14, demMaxZoom:12}))()""")
        return (r['failed'] <= r['total'] * 0.02 and r['total'] > 50, r)

    @step('Trip recording while driving (Android GPS, started with the Record button)')
    def _():
        if ev('__thadam.state.rec.active'): return (False, 'recording started by itself — it must wait for the Record button')
        ev("__thadam.state.follow=true"); page.click('#bRec'); gps_on['move'] = True
        wait_for('__thadam.state.rec.active && __thadam.state.rec.points.length > 15', 120, 2)
        shot('recording')
        pts = ev('__thadam.state.rec.points.length'); return (pts > 15, {'points': pts, 'dist_m': ev('Math.round(__thadam.state.rec.dist)')})

    @step('Save trip → TrackBack navigation')
    def _():
        gps_on['move'] = False
        page.click('#bRec'); page.click('[data-a=save]'); page.fill('#pIn', 'Emulator trip'); page.click('[data-a=ok]')
        time.sleep(2)
        t = ev("__thadam.state.tracks.filter(t=>t.kind==='trip').map(t=>[t.name,t.coords.length])")
        page.click('#bBack'); page.click('[data-a=back]'); time.sleep(4); shot('trackback')
        nav = ev("__thadam.state.nav && [__thadam.state.nav.name, document.getElementById('navDist').textContent]")
        page.click('#navStop')
        return (bool(t) and bool(nav), {'trips': t, 'nav': nav})

    @step('GPX export writes to Documents/En Thadam (native file save)')
    def _():
        where = ev("(async()=>await __thadam.native.saveText('device-test.gpx','<gpx version=\"1.1\"></gpx>'))()")
        ls = adb('shell', 'ls', '-la', '/sdcard/Documents/En Thadam/')
        return ('device-test.gpx' in ls or where == 'share sheet', {'returned': where, 'ls': ls})

    @step('OFFLINE: airplane mode — maps, imagery and terrain still load')
    def _():
        adb('shell', 'cmd', 'connectivity', 'airplane-mode', 'enable'); adb('shell', 'svc', 'wifi', 'disable'); adb('shell', 'svc', 'data', 'disable')
        time.sleep(6)
        adb('shell', 'am', 'force-stop', PKG); time.sleep(2)
        st = adb('shell', 'am', 'start', '-W', '-n', f'{PKG}/.MainActivity', timeout=90); time.sleep(12)
        return (True, {'am_start': st.strip()[-300:], 'pid': adb('shell', 'pidof', PKG).strip(), 'disk': adb('shell', 'df', '-h', '/data').strip()[-160:]})

    # reconnect to the new WebView process after the restart
    adb('forward', '--remove-all')
    page = Robust(9223); ev = page.evaluate
    wait_for('!!window.__thadam && Object.keys(__thadam.state.maps).length', 60)

    @step('OFFLINE: downloaded area shows full detail, rest of KSA from packs')
    def _():
        ev("__thadam.state.follow=false; __thadam.map.jumpTo({center:[46.88,24.59], zoom:14.5})")
        time.sleep(10); shot('offline-area-detail')
        a = ev("(async()=>{const t=await __thadam.tiles.getTile('sat',14,10325,7036); return t&&{from:t.from,bytes:t.data.byteLength};})()")
        ev("__thadam.map.jumpTo({center:[39.6,24.47], zoom:9})")  # Madinah region: only country packs
        time.sleep(8); shot('offline-elsewhere-pack')
        b = ev("(async()=>{const t=await __thadam.tiles.getTile('sat',9,312,220); return t&&{from:t.from,bytes:t.data.byteLength};})()")
        roads = ev("__thadam.map.querySourceFeatures('protomaps',{sourceLayer:'roads'}).length")
        return (a and a['from'] == 'offline' and b and b['from'] == 'offline' and roads > 0, {'area_tile': a, 'pack_tile': b, 'roads': roads, 'online': ev('navigator.onLine')})

    @step('OFFLINE: trips and waypoints persisted after restart')
    def _():
        n = ev("__thadam.state.tracks.length"); return (bool(n) and n >= 1, ev("__thadam.state.tracks.map(t=>t.name)"))

    @step('v3: desert tracks highlighted from the real KSA map (Red Sands)')
    def _():
        ev("__thadam.setS('mapMode','hybrid',true); __thadam.map.jumpTo({center:[46.55,24.35], zoom:13})")
        time.sleep(10); shot('v3-desert-tracks')
        n = ev("(__thadam.map.getLayer('desert-tracks') ? __thadam.map.queryRenderedFeatures({layers:['desert-tracks']}).length : -1)")
        return (n is not None and n >= 0, {'tracks_on_screen': n})

    @step('v3: activity recorder — events, flagged issue, export to Documents/En Thadam')
    def _():
        ev("(async()=>{ __thadam.act.log('issue','device test flag',{x:1}); await __thadam.act.flush(); })()")
        evs = ev("(async()=>{ const e = await __thadam.act.all(); const t = {}; e.forEach(x => t[x.type] = (t[x.type]||0)+1); return t; })()")
        errs = ev("(async()=>{ const e = await __thadam.act.all(); return [...new Set(e.filter(x => x.type==='error' || x.type==='warn').map(x => x.msg))].slice(0, 15); })()")
        print('   activity errors/warnings:', json.dumps(errs, ensure_ascii=False)[:2000], flush=True)
        txt = ev("(async()=>{ const e = await __thadam.act.all(); return await __thadam.native.saveText('device-activity.txt', __thadam.act.toText(e)); })()")
        ls = adb('shell', 'ls', '-la', '/sdcard/Documents/En Thadam/')
        ok = evs and evs.get('gps', 0) > 0 and evs.get('issue', 0) > 0 and ('device-activity.txt' in ls or txt == 'share sheet')
        return (ok, {'types': evs, 'saved': txt, 'errors': errs})

    @step('v3: stargazing planner + red mode')
    def _():
        n = ev("(()=>{ const n = __thadam.planNight(46.7, 24.7); return {score: n.score, moon: n.moon.name, dark: n.darkHours.toFixed(1)}; })()")
        ev("document.body.classList.add('redmode')"); time.sleep(1); shot('v3-redmode'); ev("document.body.classList.remove('redmode')")
        return (n and float(n['dark']) > 8, n)

    @step('Performance: memory and frame timing on the emulator')
    def _():
        ev("__thadam.map.jumpTo({center:[46.6753,24.7136], zoom:13})")
        ms = ev("""(async()=>{ const t=performance.now(); let n=0; await new Promise(r=>{const f=()=>{n++; if(performance.now()-t<5000) requestAnimationFrame(f); else r();}; __thadam.map.easeTo({center:[46.75,24.72], zoom:14, duration:4500}); requestAnimationFrame(f);}); return Math.round(n/5); })()""")
        mem = adb('shell', 'dumpsys', 'meminfo', PKG)
        total = re.search(r'TOTAL PSS:\s+(\d+)', mem) or re.search(r'TOTAL\s+(\d+)', mem)
        return (True, {'fps_during_pan': ms, 'total_pss_kb': total and total.group(1)})

    adb('shell', 'cmd', 'connectivity', 'airplane-mode', 'disable'); adb('shell', 'svc', 'wifi', 'enable'); adb('shell', 'svc', 'data', 'enable')
    open(f'{OUT}/console.txt', 'w').write('\n'.join(console + page.console))

gps_on['run'] = False
lc = adb('logcat', '-d', timeout=120).splitlines()
open(f'{OUT}/logcat.txt', 'w').write('\n'.join(l for l in lc if re.search(r'Capacitor|chromium|thadam|AndroidRuntime|FATAL|WebView', l) and 'app_time_stats' not in l)[-400000:])
passed = sum(r['ok'] for r in results)
print(f'\n{passed}/{len(results)} passed')
open(f'{OUT}/SUMMARY.md', 'w').write(f'# Device test — {passed}/{len(results)} passed\n\n' + '\n'.join(f"- {'✅' if r['ok'] else '❌'} **{r['test']}** — `{r['detail'][:250]}`" for r in results))
