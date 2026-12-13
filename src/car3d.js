// 3D vehicle on the map. When the map is tilted, the flat top-down marker picture is swapped for a small
// 3D model, so it stands up like a real car whichever way the map is turned. The model is built from
// plain page elements with CSS 3D (not the map's WebGL), at a fixed size on screen at every zoom.

const MODELS = {
  // len, wid: footprint (m). body: top of the lower body. cab: [rear, front] of the cabin along the car,
  // cabTop: roof height. bed: open load bed behind the cabin (pickup). nose: front corner bevel.
  cruiser: { len: 4.9, wid: 1.95, body: 1.05, cab: [-2.25, 0.85], cabTop: 1.85, nose: 0.25 },
  suv: { len: 5.2, wid: 2.0, body: 1.1, cab: [-2.45, 0.95], cabTop: 1.9, nose: 0.3 },
  short: { len: 4.0, wid: 1.85, body: 1.05, cab: [-1.85, 0.6], cabTop: 1.85, nose: 0.2 },
  pickup: { len: 5.4, wid: 1.95, body: 1.05, cab: [-0.55, 1.05], cabTop: 1.85, nose: 0.25, bed: true },
  van: { len: 5.6, wid: 2.05, body: 1.0, cab: [-2.7, 1.9], cabTop: 2.5, nose: 0.35 },
  utv: { len: 3.0, wid: 1.6, body: 0.75, cab: [-1.0, 0.55], cabTop: 1.75, nose: 0.15, open: true },
};
export const has3D = (t) => !!MODELS[t || 'cruiser'];

function shade(hex, f) {
  const n = parseInt(hex.slice(1), 16);
  const ch = (v) => Math.max(0, Math.min(255, Math.round(f < 0 ? v * (1 + f) : v + (255 - v) * f)));
  return `#${((1 << 24) | (ch(n >> 16) << 16) | (ch((n >> 8) & 255) << 8) | ch(n & 255)).toString(16).slice(1)}`;
}

/** The model's parts in car metres: x to the right, y forwards, heights from the ground. */
export function parts(type, color) {
  const m = MODELS[type] || MODELS.cruiser;
  const c = /^#[0-9a-f]{6}$/i.test(color || '') ? color : '#f4f4f2';
  const W = m.wid / 2, L = m.len / 2, n = m.nose;
  const glass = '#1c2630', dark = '#2a2a2a', tyre = '#141414';
  const P = [];
  const box = (x0, x1, y0, y1, base, top, col, bevel = 0) => P.push({ ring: bevel
    ? [[x0, y0], [x1, y0], [x1, y1 - bevel], [x1 - bevel, y1], [x0 + bevel, y1], [x0, y1 - bevel]]
    : [[x0, y0], [x1, y0], [x1, y1], [x0, y1]], base, top, col });
  const wy = m.len * 0.29, wl = Math.min(0.42, m.len * 0.08);
  for (const y of [wy, -wy]) for (const s of [-1, 1]) box(s < 0 ? -W - 0.03 : W - 0.27, s < 0 ? -W + 0.27 : W + 0.03, y - wl, y + wl, 0, 0.74, tyre);
  box(-W + 0.08, W - 0.08, -L + 0.06, L - 0.06, 0.22, 0.36, dark); // underbody
  box(-W, W, -L, L, 0.36, m.body, c, n); // lower body
  if (m.open) {
    box(-W + 0.1, W - 0.1, m.cab[0], m.cab[1], m.body, m.body + 0.08, dark); // seats area
    for (const x of [-W + 0.08, W - 0.2]) for (const y of [m.cab[0], m.cab[1] - 0.12]) box(x, x + 0.12, y, y + 0.12, m.body, m.cabTop, dark); // roll cage
    box(-W + 0.08, W - 0.08, m.cab[0], m.cab[1], m.cabTop - 0.06, m.cabTop, dark);
  } else {
    box(-W + 0.1, W - 0.1, m.cab[0], m.cab[1], m.body, m.cabTop - 0.14, glass); // windows
    box(-W + 0.13, W - 0.13, m.cab[0] + 0.05, m.cab[1] - 0.05, m.cabTop - 0.14, m.cabTop, c); // roof
    if (!m.bed) box(-W + 0.25, W - 0.25, m.cab[0] + 0.3, m.cab[1] - 0.4, m.cabTop, m.cabTop + 0.07, dark); // roof rack
  }
  if (m.bed) { box(-W + 0.12, W - 0.12, -L + 0.12, m.cab[0] - 0.05, m.body - 0.25, m.body - 0.2, shade(c, -0.35)); }
  for (const s of [-1, 1]) {
    box(s < 0 ? -W + 0.12 : W - 0.42, s < 0 ? -W + 0.42 : W - 0.12, L - 0.05, L + 0.02, 0.7, 0.88, '#fff4c4'); // headlights
    box(s < 0 ? -W + 0.08 : W - 0.3, s < 0 ? -W + 0.3 : W - 0.08, -L - 0.02, -L + 0.05, 0.7, 0.9, '#c4141c'); // tail lights
  }
  return P;
}

function shadeFace(hex, f) { return /^#[0-9a-f]{6}$/i.test(hex) ? shade(hex, f) : hex; }

/** Page elements for the model: one 3D stage, each part a box of five faces (no bottom). k = pixels per metre. */
export function buildModel(type, color, k = 13) {
  const stage = document.createElement('div');
  stage.className = 'car3d-stage';
  const face = (w, h, tf, bg) => {
    const d = document.createElement('div');
    d.style.cssText = `position:absolute;left:0;top:0;width:${w.toFixed(1)}px;height:${h.toFixed(1)}px;transform-origin:0 0;transform:${tf};background:${bg}`;
    stage.appendChild(d);
  };
  const halo = document.createElement('div'); halo.className = 'car3d-halo'; stage.appendChild(halo);
  const shadow = document.createElement('div'); shadow.className = 'car3d-shadow';
  const m = MODELS[type] || MODELS.cruiser;
  shadow.style.cssText = `width:${(m.wid * k + 8).toFixed(0)}px;height:${(m.len * k + 8).toFixed(0)}px;margin:${(-(m.len * k + 8) / 2).toFixed(0)}px 0 0 ${(-(m.wid * k + 8) / 2).toFixed(0)}px`;
  stage.appendChild(shadow);
  for (const p of parts(type, color)) {
    const xs = p.ring.map((q) => q[0]), ys = p.ring.map((q) => q[1]);
    const x0 = Math.min(...xs) * k, x1 = Math.max(...xs) * k, Y0 = -Math.max(...ys) * k, Y1 = -Math.min(...ys) * k;
    const w = x1 - x0, d = Y1 - Y0, B = p.base * k, h = (p.top - p.base) * k;
    face(w, d, `translate3d(${x0}px,${Y0}px,${p.top * k}px)`, shadeFace(p.col, 0.12)); // roof / top
    face(w, h, `translate3d(${x0}px,${Y0}px,${B}px) rotateX(90deg)`, shadeFace(p.col, -0.08)); // front
    face(w, h, `translate3d(${x0}px,${Y1}px,${B}px) rotateX(90deg)`, shadeFace(p.col, -0.3)); // back
    face(h, d, `translate3d(${x0}px,${Y0}px,${B}px) rotateY(-90deg)`, shadeFace(p.col, -0.22)); // left
    face(h, d, `translate3d(${x1}px,${Y0}px,${B}px) rotateY(-90deg)`, shadeFace(p.col, -0.14)); // right
  }
  return stage;
}

/** Keeps the 3D vehicle on `map` in step with the position. `opts()` gives {type, color, stale, hide}. */
export function attachCar3D(map, opts, maplibregl) {
  let at = null, key = '', stage = null;
  const el = document.createElement('div');
  el.className = 'car3d';
  el.style.display = 'none';
  const marker = new maplibregl.Marker({ element: el, rotationAlignment: 'viewport', pitchAlignment: 'viewport' });
  // Not while the app is in the background, nor for a moment after it comes back (the screen is being rebuilt).
  let resumeAt = 0;
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) { el.style.display = 'none'; api.onChange?.(false); }
    else { resumeAt = Date.now() + 1500; setTimeout(soon, 1600); }
  });
  const on3D = () => { const o = opts(); return !!at && !o.hide && has3D(o.type) && map.getPitch() > 12 && !document.hidden && Date.now() >= resumeAt; };
  const draw = () => {
    const use = on3D();
    el.style.display = use ? '' : 'none';
    if (!use) return false;
    const o = opts();
    const k2 = `${o.type}|${o.stale ? 'stale' : o.color}`;
    if (k2 !== key || !stage) {
      key = k2;
      el.textContent = '';
      stage = buildModel(o.type, o.stale ? '#8a8a8a' : o.color, 64 / (MODELS[o.type] || MODELS.cruiser).len);
      el.appendChild(stage);
    }
    const rel = (at.heading || 0) - map.getBearing();
    stage.style.transform = `rotateX(${map.getPitch().toFixed(1)}deg) rotateZ(${rel.toFixed(1)}deg)`;
    return true;
  };
  let raf = 0;
  const soon = () => { if (!raf) raf = requestAnimationFrame(() => { raf = 0; api.onChange?.(draw()); }); };
  map.on('rotate', soon); map.on('pitch', soon);
  const api = {
    set(lon, lat, heading) {
      at = { lon, lat, heading: heading ?? at?.heading ?? 0 };
      marker.setLngLat([lon, lat]);
      if (!marker._map) marker.addTo(map);
      soon();
    },
    refresh: () => { key = ''; soon(); },
    active: () => on3D(),
    element: el,
    onChange: null,
  };
  return api;
}
