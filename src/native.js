// Thin layer over native (Android app) vs. browser capabilities.
import { Capacitor } from '@capacitor/core';
import { Filesystem, Directory, Encoding } from '@capacitor/filesystem';
import { Share } from '@capacitor/share';
import { KeepAwake } from '@capacitor-community/keep-awake';
import { registerPlugin } from '@capacitor/core';

// En Thadam's own native helpers (android/app/src/main/java/io/github/scorptiger/thadam/ThadamNativePlugin.java).
const ThadamNative = registerPlugin('ThadamNative');

const isNative = Capacitor.isNativePlatform();
let wakeLock;

export const native = {
  isNative,
  platform: Capacitor.getPlatform(),

  async keepAwake() {
    try {
      if (isNative) return await KeepAwake.keepAwake();
      if ('wakeLock' in navigator) {
        const req = async () => { try { wakeLock = await navigator.wakeLock.request('screen'); } catch { /* ignore */ } };
        await req();
        document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') req(); });
      }
    } catch { /* ignore */ }
  },

  /** Save a text file. Returns a human-readable location (native) or null (browser download). */
  async saveText(filename, text, { quiet = false } = {}) {
    if (isNative) {
      try {
        await Filesystem.writeFile({ path: `En Thadam/${filename}`, data: text, directory: Directory.Documents, encoding: Encoding.UTF8, recursive: true });
        return `Documents/En Thadam/${filename}`;
      } catch {
        if (quiet) return null;
        // Fall back to app storage + share sheet (send to USB / Files / WhatsApp, etc.)
        const r = await Filesystem.writeFile({ path: filename, data: text, directory: Directory.Cache, encoding: Encoding.UTF8 });
        try { await Share.share({ title: filename, url: r.uri, dialogTitle: 'Save or send GPX' }); } catch { /* ignore */ }
        return 'share sheet';
      }
    }
    if (quiet) return null;
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([text], { type: 'application/gpx+xml' }));
    a.download = filename;
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 5000);
    return null;
  },

  /** Android Auto bridge. */
  async carStatus() { if (!isNative || Capacitor.getPlatform() !== 'android') return null; try { return await ThadamNative.carStatus(); } catch { return null; } },
  carUpdate(obj) { if (!isNative || Capacitor.getPlatform() !== 'android') return; return ThadamNative.carUpdate({ json: JSON.stringify(obj) }).catch(() => {}); },
  carSetStyle(obj, name = 'style.json') { if (!isNative || Capacitor.getPlatform() !== 'android') return; return ThadamNative.carSetStyle({ json: JSON.stringify(obj), name }).catch(() => {}); },
  /** The car map asks the phone for imagery/terrain tiles; handler({id, layer, z, x, y}). */
  carTiles(handler) { if (!isNative || Capacitor.getPlatform() !== 'android') return; ThadamNative.addListener('carTile', handler); ThadamNative.carTilesReady().catch(() => {}); },
  carTileReply(id, data) { return ThadamNative.carTileReply({ id, data }).catch(() => {}); },
  carAdoptMap(path) { return ThadamNative.carAdoptMap({ path }); },
  carRemoveMap() { return ThadamNative.carRemoveMap(); },

  /** USB GPS receiver (Android): status, start (calls onLine for each NMEA sentence), stop. */
  async usbGpsStatus() { if (!isNative || Capacitor.getPlatform() !== 'android') return { found: false, unsupported: true }; try { return await ThadamNative.usbGpsStatus(); } catch (e) { return { found: false, error: e.message }; } },
  async usbGpsStart(onLine, baud = 9600) {
    if (!isNative || Capacitor.getPlatform() !== 'android') throw new Error('USB GPS works in the Android app only');
    this._usbL?.remove?.(); this._usbL = await ThadamNative.addListener('usbGpsLine', (e) => onLine(e.line));
    return ThadamNative.usbGpsStart({ baud });
  },
  async usbGpsStop() { try { this._usbL?.remove?.(); this._usbL = null; if (isNative) await ThadamNative.usbGpsStop(); } catch { /* ignore */ } },

  /** Android 13+: ask to show notifications (needed to see the background-location notice). */
  async askNotifications() {
    if (!isNative || Capacitor.getPlatform() !== 'android') return null;
    try { return await ThadamNative.askNotifications(); } catch { return null; }
  },

  /** Installed app version and signing certificate (Android). */
  async appInfo() {
    if (!isNative || Capacitor.getPlatform() !== 'android') return null;
    try { return await ThadamNative.appInfo(); } catch { return null; }
  },

  /** Write a large binary file to Documents/En Thadam in pieces. Returns { write(u8), close() → where }. */
  async binaryWriter(filename) {
    if (!isNative) { const parts = []; return { write: async (u8) => { parts.push(u8); }, close: async () => { const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob(parts)); a.download = filename; a.click(); return 'downloaded'; } }; }
    await this.ensureDownloadPermission();
    const path = `En Thadam/${filename}`; let first = true;
    const b64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000)); return btoa(s); };
    return {
      write: async (u8) => { if (first) { await Filesystem.writeFile({ path, data: b64(u8), directory: Directory.Documents, recursive: true }); first = false; } else await Filesystem.appendFile({ path, data: b64(u8), directory: Directory.Documents }); },
      close: async () => `Documents/En Thadam/${filename}`,
    };
  },

  /** Android 10 and older need storage permission before the download plugin will run. */
  async ensureDownloadPermission() {
    if (!isNative || Capacitor.getPlatform() !== 'android') return true;
    try { const p = await Filesystem.checkPermissions(); if (p.publicStorage === 'granted') return true; const r = await Filesystem.requestPermissions(); return r.publicStorage === 'granted'; } catch { return true; }
  },

  /**
   * Download a big file into app storage. Carries on after a dropped connection; each download reports
   * only its own progress (onProgress(fraction, bytes)). Returns the file:// address of the result.
   */
  async fetchFile(url, path, { headers, size, onProgress } = {}) {
    await this.ensureDownloadPermission();
    const { uri } = await Filesystem.getUri({ path, directory: Directory.Cache });
    const id = `dl${Date.now().toString(36)}${Math.random().toString(36).slice(2, 7)}`;
    const h = await ThadamNative.addListener('dlProgress', (p) => { if (p.id === id) onProgress?.(p.bytes / (p.total > 0 ? p.total : size || 1), p.bytes); });
    try { await ThadamNative.dlStart({ id, url, path: uri, headers: headers || {}, size: size || 0 }); }
    finally { await h.remove(); }
    return uri;
  },
  /** Queue downloads to carry on when the app is closed (Android 14+). items: [{url, path (Cache-relative), size, label, headers}]. */
  async dlQueue(items) {
    if (!isNative || Capacitor.getPlatform() !== 'android') return { background: false };
    const out = [];
    for (const it of items) out.push({ ...it, path: (await Filesystem.getUri({ path: it.path, directory: Directory.Cache })).uri });
    try { return await ThadamNative.dlQueue({ items: out }); } catch { return { background: false }; }
  },
  async dlState() { if (!isNative || Capacitor.getPlatform() !== 'android') return { items: [], running: false }; try { return await ThadamNative.dlState(); } catch { return { items: [], running: false }; } },
  async dlDrop(part) { if (isNative && Capacitor.getPlatform() === 'android') await ThadamNative.dlDrop({ part }).catch(() => {}); },
  /** Download a file into app cache with progress; returns the native file path. */
  async download(url, name, onProgress, size) {
    try { await Filesystem.deleteFile({ path: name, directory: Directory.Cache }); } catch { /* none */ }
    return this.fetchFile(url, name, { size, onProgress });
  },

  /** Open a file (e.g. the PDF manual) in the device's viewer. */
  openFile(path, mime = 'application/pdf') { return ThadamNative.openFile({ path, mime }); },

  /** Voice guidance through the device's own text-to-speech engine (no download needed). */
  mbtilesInfo: (path) => ThadamNative.mbtilesInfo({ path }),
  mbtilesRead: (path, offset, limit) => ThadamNative.mbtilesRead({ path, offset, limit }),
  /** Copy a picked file into the app cache (for files the phone itself must open, like MBTiles). Returns file:// path. */
  async copyToCache(file, path, onProgress) {
    const CH = 8 * 1024 * 1024;
    const b64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000)); return btoa(s); };
    for (let at = 0; at < file.size; at += CH) {
      const data = b64(new Uint8Array(await file.slice(at, at + CH).arrayBuffer()));
      if (at === 0) await Filesystem.writeFile({ path, directory: Directory.Cache, data });
      else await Filesystem.appendFile({ path, directory: Directory.Cache, data });
      onProgress?.(Math.min(1, (at + CH) / file.size));
    }
    return (await Filesystem.getUri({ path, directory: Directory.Cache })).uri;
  },
  removeCache: (path) => Filesystem.deleteFile({ path, directory: Directory.Cache }).catch(() => {}),
  /** Recorded-voice playback: items [{file}|{text}] in order (Android). */
  async playVoice(items, lang = 'en', rate = 1) { if (isNative && Capacitor.getPlatform() === 'android') { try { await ThadamNative.playVoice({ items, lang, rate }); } catch { /* */ } } },
  async speak(text, lang = 'en', rate = 1) {
    if (isNative && Capacitor.getPlatform() === 'android') { try { return await ThadamNative.speak({ text, lang, rate }); } catch { return null; } }
    try { const u = new SpeechSynthesisUtterance(text); u.lang = lang.startsWith('ar') ? 'ar-SA' : 'en-GB'; u.rate = rate; speechSynthesis.speak(u); return { languageOk: true }; } catch { return null; }
  },
  stopSpeaking() { if (isNative && Capacitor.getPlatform() === 'android') return ThadamNative.stopSpeaking().catch(() => {}); try { speechSynthesis.cancel(); } catch { /* none */ } },

  /** Share a short message (WhatsApp, SMS, email…). */
  async shareMessage(text) {
    if (isNative) return Share.share({ text, dialogTitle: 'Send' });
    if (navigator.share) return navigator.share({ text });
    throw new Error('no share');
  },
  /** Send a text file through the share menu (Bluetooth, WhatsApp, email, Drive…). */
  async shareText(filename, text) {
    if (!isNative) return this.saveText(filename, text);
    const r = await Filesystem.writeFile({ path: filename, data: text, directory: Directory.Cache, encoding: Encoding.UTF8 });
    await Share.share({ title: filename, files: [r.uri], dialogTitle: 'Send ' + filename });
    return 'shared';
  },
};
