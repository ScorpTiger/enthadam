/**
 * Import a user's own map file (MBTiles or an ArcGIS tile package .tpkx) by converting it into the app's
 * map format (PMTiles), so it works offline like any other map pack. Image (raster) maps only.
 *
 * Rights: the app can't prove who owns a file. It reads the credits stored inside the file and refuses files
 * that say they come from a commercial basemap whose terms forbid use outside its own apps (Esri basemaps,
 * Google, Bing, Maxar …), and asks the user to confirm they made the map or may use it.
 */
import { zxyToTileId } from 'pmtiles';
import { openWriter } from './storage.js';

/* ---------- rights check on the credits inside the file ---------- */
const BLOCK = [
  [/(services|server|tiledbasemaps|basemaps)\.arcgis(online)?\.com|world[ _-]?imagery|world[ _-]?street[ _-]?map|world[ _-]?topo(_| )?map|esri[ ,]+(maxar|earthstar|here|garmin|usgs)|arcgis online basemap/i, 'an Esri ArcGIS basemap. Esri allows its basemaps offline only inside Esri\'s own apps'],
  [/google/i, 'Google Maps. Google does not allow its maps or imagery to be copied for offline use in other apps'],
  [/\bbing\b|microsoft|virtual ?earth/i, 'Bing / Microsoft maps, which may not be copied for use in other apps'],
  [/maxar|digitalglobe|vantor|airbus|planet labs/i, 'commercial satellite imagery whose licence does not allow copying into other apps'],
  [/mapbox|here\.com|\bhere maps\b|tomtom|apple maps/i, 'a commercial map service whose terms do not allow copying its tiles'],
];
/** { blocked: reason | null, mentionsEsri: bool } from the file's own credit/description text. */
export function rightsCheck(text) {
  const t = String(text || '');
  for (const [re, why] of BLOCK) if (re.test(t)) return { blocked: why, mentionsEsri: /esri|arcgis/i.test(t) };
  return { blocked: null, mentionsEsri: /\besri\b|arcgis/i.test(t) };
}

/* ---------- PMTiles writer (raster) ---------- */
const HEADER = 127, ROOT_MAX = 16384;
function varints(nums) {
  const out = [];
  for (let v of nums) { v = Math.floor(v); while (v >= 0x80) { out.push((v % 0x80) | 0x80); v = Math.floor(v / 0x80); } out.push(v); }
  return out;
}
function dirBytes(entries) {
  const v = [entries.length]; let last = 0;
  for (const e of entries) { v.push(e.tileId - last); last = e.tileId; }
  for (const e of entries) v.push(e.runLength);
  for (const e of entries) v.push(e.length);
  entries.forEach((e, i) => { v.push(i > 0 && e.offset === entries[i - 1].offset + entries[i - 1].length ? 0 : e.offset + 1); });
  return new Uint8Array(varints(v));
}
function u64(dv, o, n) { dv.setUint32(o, n % 0x100000000, true); dv.setUint32(o + 4, Math.floor(n / 0x100000000), true); }
const TYPE = { png: 2, jpg: 3, jpeg: 3, webp: 4 };
const sniff = (b) => (b[0] === 0x89 && b[1] === 0x50 ? 'png' : b[0] === 0xff && b[1] === 0xd8 ? 'jpg' : b[0] === 0x52 && b[1] === 0x49 ? 'webp' : null);

/**
 * Write tiles into maps/<name>. `tiles` is an async iterable of {z, x, y, data:Uint8Array} in any order.
 * Returns {tiles, bytes, minZoom, maxZoom, bounds}.
 */
export async function writePmtiles(name, tiles, { metadata = {}, onProgress } = {}) {
  const w = await openWriter(name);
  try {
    let at = ROOT_MAX, n = 0, type = null;
    const seen = new Map(), entries = [];
    let minZ = 99, maxZ = -1, bx = [Infinity, Infinity, -Infinity, -Infinity];
    for await (const t of tiles) {
      if (!t?.data?.length) continue;
      const k = sniff(t.data);
      if (!k) throw new Error('this file has map data that is not an image (vector maps can\'t be imported, only image maps)');
      type ||= k;
      // Same picture (e.g. empty sea tiles) is stored once.
      let h = 2166136261; for (let i = 0; i < t.data.length; i += Math.max(1, t.data.length >> 9)) h = Math.imul(h ^ t.data[i], 16777619);
      const key = `${t.data.length}:${h}`;
      let off = seen.get(key);
      if (off == null) { off = at - ROOT_MAX; await w.writeAt(t.data, at); at += t.data.length; seen.set(key, off); }
      entries.push({ tileId: zxyToTileId(t.z, t.x, t.y), offset: off, length: t.data.length, runLength: 1 });
      minZ = Math.min(minZ, t.z); maxZ = Math.max(maxZ, t.z);
      { const s = 2 ** t.z, lon = (x) => (x / s) * 360 - 180, lat = (y) => (Math.atan(Math.sinh(Math.PI * (1 - (2 * y) / s))) * 180) / Math.PI;
        bx = [Math.min(bx[0], lon(t.x)), Math.min(bx[1], lat(t.y + 1)), Math.max(bx[2], lon(t.x + 1)), Math.max(bx[3], lat(t.y))]; }
      if (++n % 500 === 0) onProgress?.(n);
    }
    if (!n) throw new Error('no map tiles found in this file');
    entries.sort((a, b) => a.tileId - b.tileId);
    // Merge runs of the same picture on consecutive tiles.
    const merged = [];
    for (const e of entries) {
      const p = merged[merged.length - 1];
      if (p && e.tileId === p.tileId + p.runLength && e.offset === p.offset && e.length === p.length) p.runLength++;
      else if (p && e.tileId === p.tileId) continue; else merged.push({ ...e });
    }
    const dataLen = at - ROOT_MAX;
    const meta = new TextEncoder().encode(JSON.stringify({ ...metadata, thadam_kind: 'satellite' }));
    const metaOff = at; await w.writeAt(meta, metaOff); at += meta.length;
    // Root directory (in the first 16 KB) and, when needed, leaf directories after the metadata.
    let root = dirBytes(merged), leafOff = at, leafLen = 0;
    if (HEADER + root.length > ROOT_MAX) {
      for (let size = 4096; ; size *= 2) {
        const rootEntries = []; let pos = 0; const leaves = [];
        for (let i = 0; i < merged.length; i += size) {
          const chunk = merged.slice(i, i + size), b = dirBytes(chunk);
          leaves.push(b); rootEntries.push({ tileId: chunk[0].tileId, offset: pos, length: b.length, runLength: 0 }); pos += b.length;
        }
        root = dirBytes(rootEntries);
        if (HEADER + root.length <= ROOT_MAX) { for (const b of leaves) { await w.writeAt(b, at); at += b.length; } leafLen = at - leafOff; break; }
      }
    }
    const hb = new ArrayBuffer(HEADER), dv = new DataView(hb), u8 = new Uint8Array(hb);
    u8.set(new TextEncoder().encode('PMTiles'), 0); dv.setUint8(7, 3);
    u64(dv, 8, HEADER); u64(dv, 16, root.length); u64(dv, 24, metaOff); u64(dv, 32, meta.length);
    u64(dv, 40, leafOff); u64(dv, 48, leafLen); u64(dv, 56, ROOT_MAX); u64(dv, 64, dataLen);
    u64(dv, 72, entries.length); u64(dv, 80, merged.length); u64(dv, 88, seen.size);
    dv.setUint8(96, 0); dv.setUint8(97, 1); dv.setUint8(98, 1); dv.setUint8(99, TYPE[type]); dv.setUint8(100, minZ); dv.setUint8(101, maxZ);
    const e7 = (v) => Math.round(Math.max(-180, Math.min(180, v)) * 1e7);
    dv.setInt32(102, e7(bx[0]), true); dv.setInt32(106, e7(Math.max(-85, bx[1])), true); dv.setInt32(110, e7(bx[2]), true); dv.setInt32(114, e7(Math.min(85, bx[3])), true);
    dv.setUint8(118, Math.max(minZ, maxZ - 3)); dv.setInt32(119, e7((bx[0] + bx[2]) / 2), true); dv.setInt32(123, e7((bx[1] + bx[3]) / 2), true);
    await w.writeAt(u8, 0); await w.writeAt(root, HEADER);
    await w.close();
    return { tiles: n, bytes: at, minZoom: minZ, maxZoom: maxZ, bounds: bx };
  } catch (e) { await w.abort(); throw e; }
}

/* ---------- ArcGIS tile package (.tpkx): a zip with tile bundles ---------- */
async function zipEntries(file) {
  const tail = new DataView(await file.slice(Math.max(0, file.size - 65558)).arrayBuffer());
  let p = -1; for (let i = tail.byteLength - 22; i >= 0; i--) if (tail.getUint32(i, true) === 0x06054b50) { p = i; break; }
  if (p < 0) throw new Error('not a valid .tpkx file');
  let count = tail.getUint16(p + 10, true), cdSize = tail.getUint32(p + 12, true), cdOff = tail.getUint32(p + 16, true);
  if (cdOff === 0xffffffff || count === 0xffff) { // zip64
    const base = Math.max(0, file.size - 65558), loc = p - 20;
    const z64 = Number(tail.getBigUint64(loc + 8, true)) - base;
    const r = new DataView(await file.slice(base + z64, base + z64 + 56).arrayBuffer());
    count = Number(r.getBigUint64(32, true)); cdSize = Number(r.getBigUint64(40, true)); cdOff = Number(r.getBigUint64(48, true));
  }
  const cd = new DataView(await file.slice(cdOff, cdOff + cdSize).arrayBuffer()), dec = new TextDecoder();
  const out = new Map(); let q = 0;
  for (let i = 0; i < count; i++) {
    const method = cd.getUint16(q + 10, true); let csize = cd.getUint32(q + 20, true), size = cd.getUint32(q + 24, true);
    const nl = cd.getUint16(q + 28, true), el = cd.getUint16(q + 30, true), cl = cd.getUint16(q + 32, true);
    let off = cd.getUint32(q + 42, true);
    const name = dec.decode(new Uint8Array(cd.buffer, q + 46, nl));
    for (let e = q + 46 + nl; e < q + 46 + nl + el;) { // zip64 extra field
      const id = cd.getUint16(e, true), len = cd.getUint16(e + 2, true); let f = e + 4;
      if (id === 1) { if (size === 0xffffffff) { size = Number(cd.getBigUint64(f, true)); f += 8; } if (csize === 0xffffffff) { csize = Number(cd.getBigUint64(f, true)); f += 8; } if (off === 0xffffffff) off = Number(cd.getBigUint64(f, true)); }
      e += 4 + len;
    }
    out.set(name.replace(/\\/g, '/'), { method, csize, size, off });
    q += 46 + nl + el + cl;
  }
  return out;
}
async function entryData(file, e, start = 0, len = null) {
  const lh = new DataView(await file.slice(e.off, e.off + 30).arrayBuffer());
  const dataAt = e.off + 30 + lh.getUint16(26, true) + lh.getUint16(28, true);
  if (e.method === 0) return new Uint8Array(await file.slice(dataAt + start, dataAt + start + (len ?? e.size - start)).arrayBuffer());
  if (e.method !== 8) throw new Error('unsupported compression in .tpkx');
  const s = file.slice(dataAt, dataAt + e.csize).stream().pipeThrough(new DecompressionStream('deflate-raw'));
  const all = new Uint8Array(await new Response(s).arrayBuffer());
  return len == null ? all.subarray(start) : all.subarray(start, start + len);
}
const findEntry = (m, re) => [...m.keys()].find((k) => re.test(k));

/** Read the package description: {credits, info, levels, zoomOf(level)}. */
export async function tpkxInfo(file) {
  const m = await zipEntries(file);
  const rootKey = findEntry(m, /(^|\/)root\.json$/i), confKey = findEntry(m, /conf\.xml$/i), infoKey = findEntry(m, /iteminfo\.xml$/i);
  const text = async (k) => (k ? new TextDecoder().decode(await entryData(file, m.get(k))) : '');
  const rootTxt = await text(rootKey), confTxt = await text(confKey), info = await text(infoKey);
  let wkid = null, originX = null, lods = [];
  if (rootTxt) {
    const j = JSON.parse(rootTxt); const ti = j.tileInfo || j;
    wkid = ti.spatialReference?.latestWkid || ti.spatialReference?.wkid; originX = ti.origin?.x; lods = (ti.lods || []).map((l) => ({ level: l.level, res: l.resolution }));
  } else if (confTxt) {
    wkid = +(confTxt.match(/<LatestWKID>(\d+)/)?.[1] || confTxt.match(/<WKID>(\d+)/)?.[1]); originX = +(confTxt.match(/<TileOrigin[^>]*>\s*<X>([-\d.e]+)/)?.[1]);
    lods = [...confTxt.matchAll(/<LODInfo[^>]*>\s*<LevelID>(\d+)<\/LevelID>\s*<Scale>[^<]*<\/Scale>\s*<Resolution>([\d.e-]+)/g)].map((x) => ({ level: +x[1], res: +x[2] }));
  }
  if (![3857, 102100, 102113, 900913].includes(+wkid) || Math.abs(Math.abs(originX) - 20037508.34) > 1) throw new Error('this tile package is not in the standard web map layout (Web Mercator), so it can\'t be used');
  const zoomOf = new Map(lods.map((l) => [l.level, Math.round(Math.log2(156543.0339 / l.res))]));
  const strip = (s) => s.replace(/<[^>]+>/g, ' ').replace(/&[a-z]+;/g, ' ').replace(/\s+/g, ' ').trim();
  const credits = strip([info.match(/<accessinformation>([\s\S]*?)<\/accessinformation>/i)?.[1], info.match(/<licenseinfo>([\s\S]*?)<\/licenseinfo>/i)?.[1]].filter(Boolean).join(' · '));
  const title = strip(info.match(/<title>([\s\S]*?)<\/title>/i)?.[1] || '');
  return { m, credits, title, allText: `${title} ${credits} ${strip(info)} ${rootTxt.slice(0, 4000)}`, zoomOf };
}
/** Tiles from a .tpkx (Compact Cache V2 bundles). */
export async function* tpkxTiles(file, info) {
  for (const [k, e] of info.m) {
    const mm = k.match(/L(\d+)\/R([0-9a-f]+)C([0-9a-f]+)\.bundle$/i);
    if (!mm) continue;
    const z = info.zoomOf.get(+mm[1]) ?? +mm[1], r0 = parseInt(mm[2], 16), c0 = parseInt(mm[3], 16);
    // A compressed bundle is unpacked once; a stored one (the usual case) is read tile by tile.
    const whole = e.method === 8 ? await entryData(file, e) : null;
    const get = (o, n) => (whole ? Promise.resolve(whole.subarray(o, o + n)) : entryData(file, e, o, n));
    const idx = await get(64, 128 * 128 * 8), dv = new DataView(idx.buffer, idx.byteOffset, idx.byteLength);
    for (let i = 0; i < 128 * 128; i++) {
      const lo = dv.getUint32(i * 8, true), hi = dv.getUint32(i * 8 + 4, true);
      const off = lo + (hi & 0xff) * 0x100000000, size = hi >>> 8;
      if (!size) continue;
      const row = r0 + Math.floor(i / 128), col = c0 + (i % 128);
      yield { z, x: col, y: row, data: await get(off, size) };
    }
  }
}

/* ---------- MBTiles (a SQLite file): read through the phone's own SQLite ---------- */
/** Tiles from an MBTiles file already copied to `path` (app cache). MBTiles rows count from the bottom (TMS). */
export async function* mbtilesTiles(native, path, onTotal) {
  const info = await native.mbtilesInfo(path);
  onTotal?.(info.count);
  for (let off = 0; off < info.count; off += 300) {
    const r = await native.mbtilesRead(path, off, 300);
    for (const t of r.tiles) {
      const b = atob(t.d), u = new Uint8Array(b.length); for (let i = 0; i < b.length; i++) u[i] = b.charCodeAt(i);
      yield { z: t.z, x: t.x, y: (2 ** t.z) - 1 - t.y, data: u };
    }
    if (r.tiles.length < 300) break;
  }
}
