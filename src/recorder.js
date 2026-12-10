/**
 * The recording screen: one phrase at a time (Record, Play, Redo, Next), or one long recording that is cut
 * into phrases at the pauses. Used inside the app and on the stand-alone recording page.
 * Recordings are kept on this device only (IndexedDB) so the work can be finished later.
 */
import { LANGS, script, decode, clean, split, wav, samples, coverage } from './voicekit.js';

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/* tiny IndexedDB store for the work in progress */
const DB = 'thadam-voice-rec';
function db() { return new Promise((res, rej) => { const r = indexedDB.open(DB, 1); r.onupgradeneeded = () => r.result.createObjectStore('clips'); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error); }); }
async function tx(mode, fn) { const d = await db(); return new Promise((res, rej) => { const t = d.transaction('clips', mode); const s = t.objectStore('clips'); const out = fn(s); t.oncomplete = () => res(out?.result ?? out); t.onerror = () => rej(t.error); }); }
export const draft = {
  async all(prefix) { const d = await db(); return new Promise((res) => { const out = {}; const r = d.transaction('clips').objectStore('clips').openCursor(); r.onsuccess = () => { const c = r.result; if (!c) return res(out); if (String(c.key).startsWith(prefix)) out[String(c.key).slice(prefix.length)] = c.value; c.continue(); }; r.onerror = () => res(out); }); },
  put: (k, v) => tx('readwrite', (s) => s.put(v, k)),
  del: (k) => tx('readwrite', (s) => s.delete(k)),
  async clear(prefix) { const all = await this.all(prefix); for (const k of Object.keys(all)) await this.del(prefix + k); },
};

function play(bytes) {
  return new Promise((res) => {
    const a = new Audio(URL.createObjectURL(new Blob([bytes], { type: 'audio/wav' })));
    a.onended = () => { URL.revokeObjectURL(a.src); res(); }; a.onerror = () => res();
    a.play().catch(() => res());
  });
}

/**
 * Open the recorder in `root`. opts: { draftId, name, langs, onSave(name, clips) , saveLabel, intro }.
 * clips are { 'en:turn_left': Uint8Array(wav) }.
 */
export async function openRecorder(root, opts) {
  const prefix = `${opts.draftId || 'voice'}/`;
  let clips = await draft.all(prefix);
  let name = opts.name || '';
  let lang = (opts.langs || ['en'])[0];
  let idx = 0, rec = null, chunks = [], stream = null, busy = false, review = null;
  const langs = opts.langs || Object.keys(LANGS);

  const list = () => script(lang);
  const firstMissing = () => Math.max(0, list().findIndex((p) => !clips[`${lang}:${p.key}`]));

  async function setClip(key, bytes) { clips[key] = bytes; await draft.put(prefix + key, bytes); }

  function render() {
    const s = list(), p = s[idx], cov = coverage(clips, lang);
    const have = !!clips[`${lang}:${p.key}`];
    root.innerHTML = `
      <div class="vr">
        ${opts.intro ? `<p class="vr-note">${opts.intro}</p>` : ''}
        <label class="vr-name">Name of this voice <input id="vrName" maxlength="40" value="${esc(name)}" placeholder="e.g. Grandpa's voice"></label>
        <div class="vr-tabs">${langs.map((l) => { const c = coverage(clips, l); return `<button data-l="${l}" class="${l === lang ? 'on' : ''}">${esc(LANGS[l])} <small>${c.have}/${c.need}</small></button>`; }).join('')}</div>
        ${review ? reviewHtml() : `
        <div class="vr-card">
          <div class="vr-group">${esc(p.group)} · ${idx + 1} of ${s.length}</div>
          <div class="vr-phrase" lang="${lang}">${esc(p.text)}</div>
          <div class="vr-state">${rec ? '● Recording… tap Stop when done' : have ? '✓ Recorded' : 'Not recorded yet'}</div>
          <div class="vr-btns">
            ${rec ? '<button class="vr-big vr-stop" data-a="stop">■ Stop</button>' : `<button class="vr-big vr-rec" data-a="rec">● ${have ? 'Redo' : 'Record'}</button>`}
            <button data-a="play" ${have && !rec ? '' : 'disabled'}>▶ Play</button>
          </div>
          <div class="vr-nav"><button data-a="prev" ${idx ? '' : 'disabled'}>◀ Back</button><button data-a="next">${idx < s.length - 1 ? 'Next ▶' : 'First ⟲'}</button><button data-a="gap">Next not recorded ⏭</button></div>
        </div>
        <div class="vr-bar"><div style="width:${Math.round((cov.have / cov.need) * 100)}%"></div></div>
        <p class="vr-note">${cov.have} of ${cov.need} phrases recorded in ${esc(LANGS[lang])}. Speak clearly at a normal pace in a quiet room; hold the phone about a hand's length away. Any phrase that is missing is spoken by the phone's own voice.</p>
        <details class="vr-more"><summary>Or upload one long recording</summary>
          <p class="vr-note">Record the whole list below in any voice-memo app, in this order, pausing about one second between phrases. Then choose the file here: it is cut into phrases at the pauses and you can check each one.</p>
          <ol class="vr-script">${s.map((x) => `<li lang="${lang}">${esc(x.text)}</li>`).join('')}</ol>
          <label class="vr-file">Choose recording<input type="file" id="vrUp" accept="audio/*,video/*,.m4a,.mp3,.wav,.aac,.ogg,.opus,.amr,.3gp,.webm"></label>
        </details>`}
        <div class="vr-save"><button class="vr-big" data-a="save" ${Object.keys(clips).length ? '' : 'disabled'}>${esc(opts.saveLabel || 'Save voice')}</button></div>
        <p class="vr-note" id="vrMsg"></p>
      </div>`;
    root.querySelectorAll('[data-l]').forEach((b) => { b.onclick = () => { lang = b.dataset.l; review = null; idx = firstMissing(); render(); }; });
    root.querySelectorAll('[data-a]').forEach((b) => { b.onclick = () => act(b.dataset.a, b); });
    const nm = root.querySelector('#vrName'); nm.oninput = () => { name = nm.value; };
    const up = root.querySelector('#vrUp'); if (up) up.onchange = () => up.files[0] && upload(up.files[0]);
  }
  const msg = (t) => { const m = root.querySelector('#vrMsg'); if (m) m.textContent = t; };

  function reviewHtml() {
    const s = list();
    return `<div class="vr-card"><div class="vr-group">Check the phrases (${review.parts.length} pieces found, ${s.length} phrases)</div>
      <p class="vr-note">Play a few. If they are shifted by one, use ⇡/⇣ on the first wrong line to move everything from there on.</p>
      <div class="vr-review">${s.map((p, i) => { const j = i + review.offset[i]; const ok = j >= 0 && j < review.parts.length; return `<div class="vr-row"><span lang="${lang}">${esc(p.text)}</span>${ok ? `<button data-a="rplay" data-i="${i}">▶</button>` : '<em>—</em>'}<button data-a="rup" data-i="${i}" title="Use the piece before">⇡</button><button data-a="rdown" data-i="${i}" title="Use the piece after">⇣</button></div>`; }).join('')}</div>
      <div class="vr-btns"><button class="vr-big" data-a="rok">Use these</button><button data-a="rcancel">Cancel</button></div></div>`;
  }

  async function upload(file) {
    msg('Reading the recording…');
    try {
      const x = await decode(file);
      const parts = split(x).map((y) => wav(y));
      if (!parts.length) return msg('No speech found in that file.');
      review = { parts, offset: list().map(() => 0) };
      render(); msg(`${parts.length} pieces found.`);
    } catch (e) { msg(`Could not read that file (${e.message || e}). Try an .m4a, .mp3 or .wav recording.`); }
  }

  async function act(a, b) {
    if (busy) return;
    const s = list(), p = s[idx], key = `${lang}:${p?.key}`;
    if (a === 'rec') {
      try {
        stream ||= await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
        chunks = [];
        rec = new MediaRecorder(stream);
        rec.ondataavailable = (e) => e.data.size && chunks.push(e.data);
        rec.onstop = async () => {
          busy = true; msg('Cleaning up…');
          try {
            const x = clean(await decode(new Blob(chunks, { type: rec?.mimeType || chunks[0]?.type })));
            if (x.length < 0.15 * 16000) msg('That was too short or too quiet — try again.');
            else { await setClip(key, wav(x)); msg(''); await play(clips[key]); }
          } catch (e) { msg(`Could not use that recording: ${e.message || e}`); }
          rec = null; busy = false; render();
        };
        rec.start(); render();
      } catch (e) { msg(`The microphone is not available: ${e.message || e}. Allow microphone access and try again.`); }
    } else if (a === 'stop') { rec?.stop(); }
    else if (a === 'play') { if (clips[key]) await play(clips[key]); }
    else if (a === 'prev') { idx = Math.max(0, idx - 1); render(); }
    else if (a === 'next') { idx = idx < s.length - 1 ? idx + 1 : 0; render(); }
    else if (a === 'gap') { const j = s.findIndex((x, i) => i > idx && !clips[`${lang}:${x.key}`]); idx = j >= 0 ? j : firstMissing(); render(); }
    else if (a === 'rplay' || a === 'rup' || a === 'rdown') {
      const i = +b.dataset.i;
      if (a === 'rplay') { const j = i + review.offset[i]; if (review.parts[j]) await play(review.parts[j]); return; }
      const d = a === 'rup' ? -1 : 1; for (let k = i; k < review.offset.length; k++) review.offset[k] += d; render();
    } else if (a === 'rok') {
      busy = true; let n = 0;
      for (let i = 0; i < s.length; i++) { const j = i + review.offset[i]; if (review.parts[j]) { await setClip(`${lang}:${s[i].key}`, review.parts[j]); n++; } }
      busy = false; review = null; idx = firstMissing(); render(); msg(`${n} phrases saved.`);
    } else if (a === 'rcancel') { review = null; render(); }
    else if (a === 'save') {
      if (!name.trim()) { msg('Give the voice a name first.'); root.querySelector('#vrName').focus(); return; }
      busy = true; msg('Saving…');
      try { await opts.onSave(name.trim(), { ...clips }); } catch (e) { msg(`Could not save: ${e.message || e}`); }
      busy = false;
    }
  }

  idx = firstMissing();
  render();
  return { close() { try { rec?.stop(); } catch { /* */ } stream?.getTracks().forEach((t) => t.stop()); stream = null; }, clearDraft: () => draft.clear(prefix) };
}
export { samples };
