/**
 * Custom voices: the phrases a voice records, audio clean-up, splitting one long recording into phrases,
 * and the voice pack file (.thadamvoice). Used by the app and by the stand-alone recording page.
 * Everything runs on the device: nothing is uploaded anywhere.
 */

const NUMS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 25, 30, 40, 50, 60, 70, 80, 90, 100, 150, 200, 250, 300, 400, 500, 600, 700, 800, 900];
const EN_NUM = { 1: 'one', 2: 'two', 3: 'three', 4: 'four', 5: 'five', 6: 'six', 7: 'seven', 8: 'eight', 9: 'nine', 10: 'ten', 11: 'eleven', 12: 'twelve', 13: 'thirteen', 14: 'fourteen', 15: 'fifteen', 16: 'sixteen', 17: 'seventeen', 18: 'eighteen', 19: 'nineteen', 20: 'twenty', 25: 'twenty-five', 30: 'thirty', 40: 'forty', 50: 'fifty', 60: 'sixty', 70: 'seventy', 80: 'eighty', 90: 'ninety', 100: 'one hundred', 150: 'one hundred and fifty', 200: 'two hundred', 250: 'two hundred and fifty', 300: 'three hundred', 400: 'four hundred', 500: 'five hundred', 600: 'six hundred', 700: 'seven hundred', 800: 'eight hundred', 900: 'nine hundred' };
const TA_NUM = { 1: 'ஒன்று', 2: 'இரண்டு', 3: 'மூன்று', 4: 'நான்கு', 5: 'ஐந்து', 6: 'ஆறு', 7: 'ஏழு', 8: 'எட்டு', 9: 'ஒன்பது', 10: 'பத்து', 11: 'பதினொன்று', 12: 'பன்னிரண்டு', 13: 'பதின்மூன்று', 14: 'பதினான்கு', 15: 'பதினைந்து', 16: 'பதினாறு', 17: 'பதினேழு', 18: 'பதினெட்டு', 19: 'பத்தொன்பது', 20: 'இருபது', 25: 'இருபத்தைந்து', 30: 'முப்பது', 40: 'நாற்பது', 50: 'ஐம்பது', 60: 'அறுபது', 70: 'எழுபது', 80: 'எண்பது', 90: 'தொண்ணூறு', 100: 'நூறு', 150: 'நூற்றைம்பது', 200: 'இருநூறு', 250: 'இருநூற்றைம்பது', 300: 'முந்நூறு', 400: 'நானூறு', 500: 'ஐநூறு', 600: 'அறுநூறு', 700: 'எழுநூறு', 800: 'எண்ணூறு', 900: 'தொள்ளாயிரம்' };

/** Each phrase: key, English, Tamil (null = not used in that language), group (for the recording screen). */
const PHRASES = [
  ['greeting', "Let's go! Have a safe trip.", 'போகலாம்! பாதுகாப்பான பயணம்.', 'Start'],
  ['voice_on', 'Voice guidance on.', 'குரல் வழிகாட்டல் இயக்கப்பட்டது.', 'Start'],
  ['going_to', 'Going to', 'செல்லும் இடம்', 'Start'],
  ['along_roads', 'along roads,', 'சாலைகள் வழியாக,', 'Start'],
  ['straight_line', 'Straight line, not along roads.', 'நேர்கோட்டில், சாலை வழியாக அல்ல.', 'Start'],
  ['about', 'about', 'சுமார்', 'Start'],
  ['minutes', 'minutes.', 'நிமிடங்கள்.', 'Start'],
  ['turn_left', 'Turn left.', 'இடது பக்கம் திரும்பவும்.', 'Turns'],
  ['turn_right', 'Turn right.', 'வலது பக்கம் திரும்பவும்.', 'Turns'],
  ['slight_left', 'Bear slightly left.', 'சற்று இடது பக்கம் திரும்பவும்.', 'Turns'],
  ['slight_right', 'Bear slightly right.', 'சற்று வலது பக்கம் திரும்பவும்.', 'Turns'],
  ['sharp_left', 'Turn sharp left.', 'கூர்மையாக இடது பக்கம் திரும்பவும்.', 'Turns'],
  ['sharp_right', 'Turn sharp right.', 'கூர்மையாக வலது பக்கம் திரும்பவும்.', 'Turns'],
  ['keep_left', 'Keep left.', 'இடது பக்கமாகவே செல்லவும்.', 'Turns'],
  ['keep_right', 'Keep right.', 'வலது பக்கமாகவே செல்லவும்.', 'Turns'],
  ['straight', 'Go straight on.', 'நேராகச் செல்லவும்.', 'Turns'],
  ['uturn', 'Make a U-turn.', 'யூ-டர்ன் எடுக்கவும்.', 'Turns'],
  ['exit_left', 'Take the exit on the left.', 'இடது பக்க வெளியேற்றத்தில் செல்லவும்.', 'Turns'],
  ['exit_right', 'Take the exit on the right.', 'வலது பக்க வெளியேற்றத்தில் செல்லவும்.', 'Turns'],
  ['merge', 'Merge onto the highway.', 'நெடுஞ்சாலையில் இணையவும்.', 'Turns'],
  ['roundabout_at', 'At the roundabout, take the', 'ரவுண்டானாவில்', 'Turns'],
  ['ord1', 'first', 'முதல்', 'Turns'], ['ord2', 'second', 'இரண்டாவது', 'Turns'], ['ord3', 'third', 'மூன்றாவது', 'Turns'],
  ['ord4', 'fourth', 'நான்காவது', 'Turns'], ['ord5', 'fifth', 'ஐந்தாவது', 'Turns'],
  ['exit_word', 'exit.', 'வெளியேற்றத்தில் செல்லவும்.', 'Turns'],
  ['arrive_dest', 'Arrive at the destination.', 'இலக்கை அடைவீர்கள்.', 'Turns'],
  ['in', 'In', null, 'Distances'],
  ['metres', 'metres', 'மீட்டர்', 'Distances'],
  ['kilometres', 'kilometres', 'கிலோமீட்டர்', 'Distances'],
  ['metres_in', null, 'மீட்டரில்', 'Distances'],
  ['km_in', null, 'கிலோமீட்டரில்', 'Distances'],
  ['point_five', 'point five', null, 'Distances'],
  ['away', null, 'தூரத்தில்', 'Distances'],
  ['one_adj', null, 'ஒரு (as in ஒரு கிலோமீட்டர்)', 'Distances'],
  ...NUMS.map((n) => [`n${n}`, `${EN_NUM[n]} (${n})`, `${TA_NUM[n]} (${n})`, 'Numbers']),
  ['to', 'to', null, 'Directions'],
  ['heading', 'heading', null, 'Directions'],
  ['towards', null, 'நோக்கி', 'Directions'],
  ['north', 'north', 'வடக்கு', 'Directions'], ['north_east', 'north-east', 'வடகிழக்கு', 'Directions'],
  ['east', 'east', 'கிழக்கு', 'Directions'], ['south_east', 'south-east', 'தென்கிழக்கு', 'Directions'],
  ['south', 'south', 'தெற்கு', 'Directions'], ['south_west', 'south-west', 'தென்மேற்கு', 'Directions'],
  ['west', 'west', 'மேற்கு', 'Directions'], ['north_west', 'north-west', 'வடமேற்கு', 'Directions'],
  ['off_track', 'You are off the track.', 'நீங்கள் பாதையை விட்டு விலகிவிட்டீர்கள்.', 'Alerts'],
  ['back_on_track', 'Back on the track.', 'மீண்டும் பாதையில் வந்துவிட்டீர்கள்.', 'Alerts'],
  ['steer_left', 'Steer left.', 'இடது பக்கம் செல்லவும்.', 'Alerts'],
  ['steer_right', 'Steer right.', 'வலது பக்கம் செல்லவும்.', 'Alerts'],
  ['rejoin', 'Back to the track along existing tracks.', 'இருக்கும் பாதைகள் வழியாக மீண்டும் பாதைக்குச் செல்வோம்.', 'Alerts'],
  ['recalculated', 'Route recalculated.', 'வழி மீண்டும் கணக்கிடப்பட்டது.', 'Alerts'],
  ['arrived', 'You have arrived.', 'நீங்கள் வந்து சேர்ந்துவிட்டீர்கள்.', 'Alerts'],
  ['well_done', 'Well done, we made it!', 'சூப்பர், நாம் வந்து சேர்ந்துவிட்டோம்!', 'Alerts'],
  ['speed_warn', 'Slow down, you are over the speed limit.', 'வேகத்தைக் குறைக்கவும், வேக வரம்பை மீறுகிறீர்கள்.', 'Alerts'],
  ['waypoint_ahead', 'Warning point ahead.', 'முன்னால் எச்சரிக்கை இடம் உள்ளது.', 'Alerts'],
  ['low_fuel', 'Fuel is running low.', 'எரிபொருள் குறைவாக உள்ளது.', 'Alerts'],
  ['no_gps', 'No GPS position yet.', 'இன்னும் ஜிபிஎஸ் இடம் கிடைக்கவில்லை.', 'Alerts'],
  ['message_from', 'Message from', 'செய்தி அனுப்பியவர்', 'Alerts'],
];

export const LANGS = { en: 'English', ta: 'தமிழ் (Tamil)' };
/** The phrases to record for one language, in recording order: [{key, text, group}]. */
export function script(lang) {
  const i = lang === 'ta' ? 2 : 1;
  return PHRASES.filter((p) => p[i]).map((p) => ({ key: p[0], text: p[i], group: p[3] }));
}

/* ---------- audio clean-up: mono, 16 kHz, silence trimmed, level evened out, WAV ---------- */
const RATE = 16000;
let ctx;
const audioCtx = () => (ctx ||= new (window.AudioContext || window.webkitAudioContext)());

export async function decode(blobOrBuf) {
  const buf = blobOrBuf instanceof ArrayBuffer ? blobOrBuf : await blobOrBuf.arrayBuffer();
  const ab = await new Promise((res, rej) => { const p = audioCtx().decodeAudioData(buf.slice(0), res, rej); if (p?.then) p.then(res, rej); });
  // To mono at 16 kHz.
  const len = Math.ceil(ab.duration * RATE);
  const off = new OfflineAudioContext(1, Math.max(1, len), RATE);
  const src = off.createBufferSource(); src.buffer = ab; src.connect(off.destination); src.start();
  const out = await off.startRendering();
  return out.getChannelData(0).slice();
}

const frameRms = (x, i, n) => { let s = 0; const e = Math.min(x.length, i + n); for (let k = i; k < e; k++) s += x[k] * x[k]; return Math.sqrt(s / Math.max(1, e - i)); };
function noiseFloor(x) {
  const n = 320, v = [];
  for (let i = 0; i < x.length; i += n) v.push(frameRms(x, i, n));
  v.sort((a, b) => a - b);
  return { floor: v[Math.floor(v.length * 0.1)] || 0, peak: v[Math.floor(v.length * 0.98)] || 0 };
}
/** Trim the silence at both ends (keeping a little air) and even out the level. */
export function clean(x) {
  if (!x.length) return x;
  const { floor, peak } = noiseFloor(x), th = Math.max(0.01, floor * 3, peak * 0.08), n = 160;
  let a = 0, b = x.length;
  while (a < x.length && frameRms(x, a, n) < th) a += n;
  while (b > a && frameRms(x, b - n, n) < th) b -= n;
  a = Math.max(0, a - 0.06 * RATE); b = Math.min(x.length, b + 0.12 * RATE);
  const y = x.slice(a, b);
  let m = 0; for (const s of y) m = Math.max(m, Math.abs(s));
  const g = m > 0 ? Math.min(6, 0.9 / m) : 1;
  for (let i = 0; i < y.length; i++) y[i] *= g;
  // Short fades so clips join without clicks.
  const f = Math.min(y.length >> 1, 0.01 * RATE);
  for (let i = 0; i < f; i++) { y[i] *= i / f; y[y.length - 1 - i] *= i / f; }
  return y;
}
/**
 * Split one long recording (the phrases read in order, with a pause between them) into pieces of speech.
 * Pauses of 0.45 s or more separate phrases.
 */
export function split(x) {
  const { floor, peak } = noiseFloor(x), th = Math.max(0.012, floor * 3.5, peak * 0.1), n = 160, gap = Math.round(0.45 * RATE / n);
  const parts = []; let start = -1, quiet = 0;
  for (let i = 0, f = 0; i < x.length; i += n, f++) {
    const loud = frameRms(x, i, n) >= th;
    if (loud) { if (start < 0) start = i; quiet = 0; } else if (start >= 0 && ++quiet >= gap) { parts.push([start, i - (quiet - 1) * n]); start = -1; quiet = 0; }
  }
  if (start >= 0) parts.push([start, x.length]);
  return parts.filter(([a, b]) => b - a > 0.12 * RATE).map(([a, b]) => clean(x.slice(Math.max(0, a - 0.05 * RATE), Math.min(x.length, b + 0.1 * RATE))));
}

export function wav(x) {
  const b = new ArrayBuffer(44 + x.length * 2), v = new DataView(b);
  const w = (o, s) => [...s].forEach((c, i) => v.setUint8(o + i, c.charCodeAt(0)));
  w(0, 'RIFF'); v.setUint32(4, 36 + x.length * 2, true); w(8, 'WAVE'); w(12, 'fmt '); v.setUint32(16, 16, true);
  v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, RATE, true); v.setUint32(28, RATE * 2, true);
  v.setUint16(32, 2, true); v.setUint16(34, 16, true); w(36, 'data'); v.setUint32(40, x.length * 2, true);
  for (let i = 0; i < x.length; i++) v.setInt16(44 + i * 2, Math.max(-1, Math.min(1, x[i])) * 0x7fff, true);
  return new Uint8Array(b);
}
/** WAV bytes → samples (for joining clips). */
export function samples(wavBytes) {
  const v = new DataView(wavBytes.buffer, wavBytes.byteOffset, wavBytes.byteLength), n = (wavBytes.byteLength - 44) >> 1, x = new Float32Array(n);
  for (let i = 0; i < n; i++) x[i] = v.getInt16(44 + i * 2, true) / 0x7fff;
  return x;
}
/** Join clips with a short natural pause between them. */
export function join(list, pause = 0.09) {
  const gap = Math.round(pause * RATE), total = list.reduce((t, x) => t + x.length, 0) + gap * Math.max(0, list.length - 1);
  const y = new Float32Array(total); let at = 0;
  list.forEach((x, i) => { y.set(x, at); at += x.length + (i < list.length - 1 ? gap : 0); });
  return y;
}

/* ---------- voice pack file ---------- */
export const b64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000)); return btoa(s); };
export const unb64 = (s) => { const b = atob(s), u = new Uint8Array(b.length); for (let i = 0; i < b.length; i++) u[i] = b.charCodeAt(i); return u; };
/** clips: { 'en:turn_left': Uint8Array(wav), … } */
export function packText(name, clips) {
  const langs = [...new Set(Object.keys(clips).map((k) => k.split(':')[0]))];
  const out = { thadamVoice: 1, name, langs, made: new Date().toISOString(), clips: {} };
  for (const [k, v] of Object.entries(clips)) out.clips[k] = b64(v);
  return JSON.stringify(out);
}
export const packFileName = (name) => `${String(name).replace(/[^\p{L}\p{N} _-]/gu, '').trim().replace(/\s+/g, '-') || 'voice'}.thadamvoice`;
export function packFile(name, clips) {
  const langs = [...new Set(Object.keys(clips).map((k) => k.split(':')[0]))];
  const out = { thadamVoice: 1, name, langs, made: new Date().toISOString(), clips: {} };
  for (const [k, v] of Object.entries(clips)) out.clips[k] = b64(v);
  return new Blob([JSON.stringify(out)], { type: 'application/json' });
}
export async function readPack(file) {
  const j = JSON.parse(await file.text());
  if (j?.thadamVoice !== 1 || !j.clips) throw new Error('This is not an En Thadam voice file');
  const clips = {};
  for (const [k, v] of Object.entries(j.clips)) if (/^(en|ta):[a-z0-9_]+$/.test(k)) clips[k] = unb64(v);
  return { name: String(j.name || 'Custom voice').slice(0, 60), langs: (j.langs || []).filter((l) => LANGS[l]), clips };
}
/** How complete a voice is for one language: {have, need, missing: [keys]}. */
export function coverage(clips, lang) {
  const s = script(lang), missing = s.filter((p) => !clips[`${lang}:${p.key}`]).map((p) => p.key);
  return { have: s.length - missing.length, need: s.length, missing };
}

/* ---------- turning what the app wants to say into phrases ---------- */
const NUM_SET = NUMS;
const nearest = (v, set) => set.reduce((b, n) => (Math.abs(n - v) < Math.abs(b - v) ? n : b), set[0]);
/** Distance in metres → phrase parts, or null when the voice can't say it (then the phone voice is used). */
export function distParts(m, lang, locative = false) {
  if (!(m >= 0)) return null;
  let nums, unit;
  if (m < 950) { nums = [`n${nearest(Math.max(10, m), m < 100 ? [10, 20, 30, 40, 50, 60, 70, 80, 90] : [100, 150, 200, 250, 300, 400, 500, 600, 700, 800, 900])}`]; unit = 'm'; }
  else {
    const km = m / 1000;
    if (km > 105) return null;
    unit = 'km';
    if (km < 10) {
      if (lang === 'en') { const h = Math.round(km * 2) / 2; nums = [`n${Math.floor(h)}`]; if (h % 1) nums.push('point_five'); }
      else nums = [`n${Math.max(1, Math.round(km))}`];
    } else nums = [`n${nearest(km, NUM_SET.filter((n) => n >= 10 && n <= 100))}`];
  }
  if (lang === 'ta' && nums[0] === 'n1') nums[0] = 'one_adj';
  if (lang === 'ta') return [...nums, locative ? (unit === 'm' ? 'metres_in' : 'km_in') : unit === 'm' ? 'metres' : 'kilometres'];
  return [...(locative ? ['in'] : []), ...nums, unit === 'm' ? 'metres' : 'kilometres'];
}
const CARD8 = { N: 'north', NNE: 'north', NE: 'north_east', ENE: 'east', E: 'east', ESE: 'east', SE: 'south_east', SSE: 'south', S: 'south', SSW: 'south', SW: 'south_west', WSW: 'west', W: 'west', WNW: 'west', NW: 'north_west', NNW: 'north' };
const ACTION = { left: 'turn_left', right: 'turn_right', 'slight left': 'slight_left', 'slight right': 'slight_right', 'sharp left': 'sharp_left', 'sharp right': 'sharp_right', 'keep left': 'keep_left', 'keep right': 'keep_right', straight: 'straight', uturn: 'uturn', merge: 'merge', arrive: 'arrive_dest' };
/** A road step (from the router) → action phrases. */
function stepParts(s) {
  if (!s) return null;
  if (s.type === 'roundabout') return ['roundabout_at', `ord${Math.min(5, Math.max(1, s.exit || 1))}`, 'exit_word'];
  if (s.type === 'exit') return [s.side === 'left' ? 'exit_left' : 'exit_right'];
  const k = ACTION[s.type]; return k ? [k] : null;
}
/**
 * A cue is what the app wants to say, as data: {say: 'step', dist, step} etc. Returns the parts:
 * strings are recorded phrases, {text} is said by the phone voice (names), or null when it can't be built.
 */
export function compose(cue, lang) {
  const D = (m, loc) => distParts(m, lang, loc);
  const T = (text) => ({ text });
  const all = (...xs) => (xs.some((x) => x == null) ? null : xs.flat());
  switch (cue.say) {
    case 'step': return all(cue.dist != null ? D(cue.dist, true) : [], stepParts(cue.step));
    case 'callout': return lang === 'ta' ? all(D(cue.dist), 'away', T(cue.name), CARD8[cue.card] || [], cue.card ? 'towards' : []) : all(D(cue.dist), 'to', T(cue.name), cue.card ? ['heading', CARD8[cue.card]] : []);
    case 'goingTo': return all('going_to', T(cue.name), D(cue.dist), cue.minutes ? ['along_roads', 'about', ...(distNum(cue.minutes) || []), 'minutes'] : ['straight_line']);
    case 'offTrack': return all('off_track', cue.side ? (cue.side === 'left' ? 'steer_left' : 'steer_right') : []);
    case 'rejoin': return all('rejoin', D(cue.dist));
    case 'arrived': return ['arrived', 'well_done'];
    case 'waypoint': return all('waypoint_ahead', T(cue.name), D(cue.dist));
    case 'message': return all('message_from', T(cue.from), T(cue.text));
    default: return [cue.say];
  }
}
function distNum(n) { const v = nearest(Math.round(n), NUM_SET.filter((x) => x <= 100)); return Math.abs(v - n) > 5 && n > 20 ? null : [`n${v}`]; }
