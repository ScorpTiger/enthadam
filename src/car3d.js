// 3D vehicle on the map. When the map is tilted, the flat top-down marker picture is swapped for a small
// 3D model built from map extrusions, so it stands up like a real car whichever way the map is turned.
// The model is drawn at a fixed size on screen (about the size of the flat marker) at every zoom.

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

/** Map features for the model at lon/lat, heading (degrees from north) and scale (map metres per car metre). */
export function features(type, color, lon, lat, heading, scale) {
  const h = ((heading || 0) * Math.PI) / 180, ch = Math.cos(h), sh = Math.sin(h);
  const kx = 1 / (111320 * Math.cos((lat * Math.PI) / 180)), ky = 1 / 110574;
  const pt = ([x, y]) => [lon + (x * ch + y * sh) * scale * kx, lat + (-x * sh + y * ch) * scale * ky];
  return parts(type, color).map((p) => ({
    type: 'Feature', properties: { base: p.base * scale, top: p.top * scale, color: p.col },
    geometry: { type: 'Polygon', coordinates: [[...p.ring.map(pt), pt(p.ring[0])]] },
  }));
}

/** Map metres per car metre so the model is `px` pixels long at this zoom (and never smaller than real size). */
export function scaleFor(type, lat, zoom, px = 76) {
  const mpp = (40075016.686 * Math.cos((lat * Math.PI) / 180)) / (512 * 2 ** zoom);
  return Math.max(1, (px * mpp) / (MODELS[type] || MODELS.cruiser).len);
}

/** Keeps the 3D vehicle on `map` in step with the position. `opts()` gives {type, color, stale, hide}. */
export function attachCar3D(map, opts) {
  let at = null;
  const empty = { type: 'FeatureCollection', features: [] };
  const ensure = () => {
    if (!map.isStyleLoaded?.() && !map.getStyle?.()) return false;
    if (!map.getSource('me3d')) {
      try {
        map.addSource('me3d', { type: 'geojson', data: empty });
        map.addSource('me3d-pt', { type: 'geojson', data: empty });
        map.addLayer({ id: 'me3d-halo', type: 'circle', source: 'me3d-pt', paint: { 'circle-radius': 40, 'circle-color': '#2f9bff', 'circle-opacity': 0.22, 'circle-blur': 0.6, 'circle-pitch-alignment': 'map' } });
        map.addLayer({ id: 'me3d', type: 'fill-extrusion', source: 'me3d', paint: { 'fill-extrusion-color': ['get', 'color'], 'fill-extrusion-base': ['get', 'base'], 'fill-extrusion-height': ['get', 'top'], 'fill-extrusion-opacity': 1, 'fill-extrusion-vertical-gradient': true } });
      } catch { return false; }
    }
    return true;
  };
  const on3D = () => { const o = opts(); return !o.hide && has3D(o.type) && map.getPitch() > 12 && map.getZoom() >= 7; };
  const draw = () => {
    const use = !!at && on3D();
    if (!ensure()) return use;
    const o = opts();
    const data = use ? { type: 'FeatureCollection', features: features(o.type, o.stale ? '#8a8a8a' : o.color, at.lon, at.lat, at.heading, scaleFor(o.type, at.lat, map.getZoom())) } : empty;
    map.getSource('me3d').setData(data);
    map.getSource('me3d-pt').setData(use ? { type: 'Feature', properties: {}, geometry: { type: 'Point', coordinates: [at.lon, at.lat] } } : empty);
    return use;
  };
  let raf = 0;
  const soon = () => { if (!raf) raf = requestAnimationFrame(() => { raf = 0; api.onChange?.(draw()); }); };
  map.on('zoom', soon); map.on('pitch', soon); map.on('styledata', soon);
  const api = {
    set(lon, lat, heading) { at = { lon, lat, heading: heading ?? at?.heading ?? 0 }; soon(); },
    refresh: soon,
    active: () => !!at && on3D(),
    onChange: null,
  };
  return api;
}
