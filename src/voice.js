/**
 * Custom voices in the app: saved voices, the active one, and speaking a cue with it.
 * Voices are stored on this phone only (IndexedDB). Missing phrases fall back to the phone's own voice.
 */
import * as store from './storage.js';
import { native } from './native.js';
import { compose, samples, join, wav, b64, coverage, packText, packFileName } from './voicekit.js';
import { Filesystem, Directory } from '@capacitor/filesystem';

const OPTIONAL = new Set(['well_done', 'greeting']);
let cache = { id: null, voice: null };

export async function list() { return (await store.get('kv', 'voices')) || []; }
export async function load(id) {
  if (!id) return null;
  if (cache.id === id && cache.voice) return cache.voice;
  const v = await store.get('kv', `voice:${id}`);
  cache = { id, voice: v || null };
  return cache.voice;
}
export async function save(name, clips, id) {
  id ||= `v${Date.now().toString(36)}`;
  const langs = [...new Set(Object.keys(clips).map((k) => k.split(':')[0]))];
  await store.put('kv', { id, name, clips, langs, at: Date.now() }, `voice:${id}`);
  const all = (await list()).filter((v) => v.id !== id);
  all.push({ id, name, langs, at: Date.now(), cov: Object.fromEntries(langs.map((l) => [l, coverage(clips, l)])) });
  await store.put('kv', all, 'voices');
  cache = { id: null, voice: null };
  // Also keep the voice as a file outside the app (Documents/En Thadam), so it survives an uninstall.
  let where = null;
  try { where = await native.saveText(packFileName(name), packText(name, clips), { quiet: true }); } catch { /* still saved in the app */ }
  return { id, where };
}
export async function remove(id) {
  await store.del('kv', `voice:${id}`).catch(() => {});
  await store.put('kv', (await list()).filter((v) => v.id !== id), 'voices');
  cache = { id: null, voice: null };
}

/**
 * Speak a cue with the voice `id` in `lang`. Returns false when the voice can't say it (then the caller uses
 * the phone voice for the whole sentence instead, so a sentence never mixes in a half-missing phrase).
 */
let n = 0;
export async function speak(cue, { id, lang, rate = 1 }) {
  const v = await load(id);
  if (!v) return false;
  const parts = compose(cue, lang);
  if (!parts) return false;
  const items = [];
  let run = [];
  const flush = async () => {
    if (!run.length) return;
    const bytes = wav(join(run));
    const path = `voice-${(n = (n + 1) % 8)}.wav`;
    if (native.isNative) {
      await Filesystem.writeFile({ path, directory: Directory.Cache, data: b64(bytes) });
      items.push({ file: (await Filesystem.getUri({ path, directory: Directory.Cache })).uri });
    } else items.push({ blob: new Blob([bytes], { type: 'audio/wav' }) });
    run = [];
  };
  for (const p of parts) {
    if (typeof p === 'string') {
      const c = v.clips[`${lang}:${p}`];
      if (!c) { if (OPTIONAL.has(p)) continue; return false; }
      run.push(samples(c));
    } else if (p?.text) { await flush(); items.push({ text: p.text }); }
  }
  await flush();
  if (!items.length) return false;
  if (native.isNative) { await native.playVoice(items, lang, rate); return true; }
  // Browser version: play in order.
  for (const it of items) {
    if (it.blob) await new Promise((res) => { const a = new Audio(URL.createObjectURL(it.blob)); a.onended = res; a.onerror = res; a.play().catch(res); });
    else await new Promise((res) => { try { const u = new SpeechSynthesisUtterance(it.text); u.lang = 'en-GB'; u.onend = res; u.onerror = res; speechSynthesis.speak(u); } catch { res(); } });
  }
  return true;
}
