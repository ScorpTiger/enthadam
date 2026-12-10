import './voice.css';
import { openRecorder } from './recorder.js';
import { packFile } from './voicekit.js';

const root = document.getElementById('app');
const q = new URLSearchParams(location.search);
const langs = (q.get('lang') || 'en,ta').split(',').filter((l) => l === 'en' || l === 'ta');

openRecorder(root, {
  draftId: 'page', name: q.get('name') || '', langs: langs.length ? langs : ['en', 'ta'],
  saveLabel: '📦 Make the voice file',
  async onSave(name, clips) {
    const blob = packFile(name, clips);
    const fname = `${name.replace(/[^\p{L}\p{N} _-]/gu, '').trim().replace(/\s+/g, '-') || 'voice'}.thadamvoice`;
    const file = new File([blob], fname, { type: 'application/json' });
    let shared = false;
    if (navigator.canShare?.({ files: [file] })) { try { await navigator.share({ files: [file], title: name }); shared = true; } catch (e) { if (e?.name === 'AbortError') return; } }
    if (!shared) { const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = fname; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 60000); }
    const m = document.getElementById('vrMsg');
    m.innerHTML = `<div class="done">✅ <b>${fname}</b> is ready (${(blob.size / 1e6).toFixed(1)} MB). ${shared ? 'Pick WhatsApp or Mail to send it.' : 'It was saved to your downloads — send it by WhatsApp or email.'} You can come back to this page any time to add or redo phrases; your recordings are kept here.</div>`;
  },
});
