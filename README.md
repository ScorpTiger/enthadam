# En Thadam: Offline Off-Road Navigator

**En Thadam** is Tamil for **“My Footprint”**.

En Thadam is a private app for the owner, family and friends. It is distributed only through a **Google Play internal test** (invited testers only). It is not sold, has no ads and is not listed publicly.

En Thadam is an offline-first GPS navigator for off-road driving and hiking, on Android car head units, phones and tablets. It began in Saudi Arabia and offers map regions for Saudi Arabia, the UAE, Qatar, India, Australia and the United States (`regions/regions.json`). It is not meant for everyday road navigation. Satellite imagery is the default view, maps update themselves whenever the unit is online, and the previous map version is always kept so you have full detail with no signal.

## Features

**Maps and imagery**
- **Satellite view by default.** Choose *Satellite + roads* (hybrid), *Satellite only*, or *Topo*, using the map's layer button.
- **3D terrain, terrain shading and contour lines.** Contours are computed on the unit from elevation data, so they work offline.
- **Every tile you view online is kept** for offline use.
- **Download an area** for full offline detail, choosing the imagery zoom. Downloads resume after an interruption, and **Update** refreshes them later.
- **Never a blank map.** Where you've zoomed past what's stored, En Thadam enlarges the best lower-zoom tile it has.
- **Imagery sources:**
  - **Sentinel-2 cloudless (EOX), 10 m.** Free for non-commercial use, worldwide. Shows dunes, wadis and escarpments.
  - **Any custom tile URL.**

**Automatic map updates**
- Cloud jobs rebuild the packs every month: Saudi Arabia on the 1st (street & track map, terrain, satellite, places & POIs, road directions) and the other regions on the 3rd (street & track map, terrain, satellite overview, road directions).
- Whenever the unit has internet (Wi-Fi only by default), En Thadam checks for new versions, downloads them in the background, verifies them, and switches over.
- **The previous version is always kept.** If a download is damaged or cut off, the current version stays in use. The newest two versions of each pack stay on the unit.

**Trips**
- Recording starts automatically when you move, and saves each point instantly, so a crash or power cut loses nothing.
- A trip records distance, moving time, total time, average and max speed, and climb, with an elevation profile, notes, and the waypoints you marked along the way.
- **Continue a trip** across several days (multi-leg expeditions).
- Export a trip as GPX, including its waypoints.

**Navigation**
- **TrackBack** retraces a trip, and **Follow** drives any trip or route forwards. Both have an off-track alarm.
- **Go To** a waypoint, or to coordinates in any format (decimal, DM, DMS, UTM, Google Maps links).
- **Project a point** by bearing and distance.
- **Route planner and measure tool**: tap points on the map.

**Places**
- **Search** works offline: towns, wells, fuel, camps, mechanics, hospitals, police, mosques and sights, with Arabic and English names.
- **Nearest by category**: tap a category to list the closest ones.

**Vehicle and safety**
- **Pitch and roll gauges**, using the head unit's motion sensor if it has one. Calibrate to level, then set warning angles with a sound alert.
- **Fuel range**: set your full-tank range for a low-fuel alert, the distance to the nearest station, and turn-back / full-range rings on the map.
- **Alerts**: proximity alerts on waypoints (soft sand, hazards, camp), a speed alert, and a sunset warning.
- **SOS screen**: your position in every format, the nearest town, buttons to call 911 or 997, and SMS of your location.
- **Weather**: shown when online, with the last forecast kept for offline. It flags strong gusts (risk of blowing sand).

**Interface and data**
- **Configurable dashboard**: tap any data box to choose what it shows (21 fields).
- **Backup & restore** in one file. Import GPX, KML and GeoJSON.
- Night mode, English or Arabic map labels, metric or imperial units, and layouts for 1024×600 and larger screens, small screens, and portrait.

---

## Setup (owner)

1. **Upload key.** Add two repository secrets (Settings → Secrets and variables → Actions): `UPLOAD_KEYSTORE_B64` (the upload keystore, base64) and `UPLOAD_KEY_PASS`. Keep the keystore and its password private and backed up; never commit them.
2. **Maps.** Run the *Build map packs* and *Build map regions* workflows once (Actions tab). After that they rebuild every month.
3. **App.** Every push to `main` builds `EnThadam.aab` and the user manual and publishes them on the `play-latest` release. Upload the `.aab` in Play Console → Testing → Internal testing → Create new release.
4. **Testers.** Add family and friends' Google account emails to the internal testing list and send them the opt-in link.

### Install the maps from a laptop (USB), no internet needed in the car
1. On your laptop, open **https://github.com/ScorpTiger/enthadam/releases** and download:
   - `ksa-map.pmtiles` (street & track map, ~1 GB)
   - `ksa-terrain.pmtiles` (terrain)
   - `ksa-poi.json` (places, fuel, water…)
   - `ksa-satellite-nw/ne/sw/se.pmtiles` (all of KSA in satellite imagery at zoom 13, four regions; you can take only the regions you drive in)
2. Copy them to a USB stick formatted **exFAT** or **FAT32** (every file is under 2 GB).
3. In En Thadam: **Maps → Updates & files → 📁 Import map files from USB**, select all the files at once, and wait for "Import finished".

### Pack sizes (all of KSA)
| pack | detail | size |
|---|---|---|
| Street & track map | zoom 15 | about 0.5–1.5 GB |
| Terrain | zoom 10 (contours ~every 20–50 m; area downloads go to zoom 12) | about 150–300 MB |
| Satellite overview | zoom 10 (~150 m per pixel) | about 80–150 MB |
| Satellite, all of KSA in 4 regions | zoom 13 (~17 m per pixel, close to Sentinel-2's native 10 m) | about 3 GB in total |
| Places & POIs | — | about 3–10 MB |

High-detail imagery comes from **area downloads**, not the country-wide pack. One 50 × 50 km area at zoom 16 is about 25–40 MB.

### Requirements
- Android 7+ with Android System WebView 100 or newer. Update it if the app says the web engine is too old.
- Free storage of about twice the largest pack while it installs.
- Keep En Thadam in the foreground while recording.
- Pitch/roll needs a head unit that exposes a motion sensor. Many do; some don't, and then the gauges stay hidden.

## Data sources and licences
- Map data © OpenStreetMap contributors (ODbL), served via Protomaps.
- Imagery: Sentinel-2 cloudless by EOX IT Services GmbH (contains modified Copernicus Sentinel data). Free for non-commercial use with attribution.
- Terrain: Mapzen / AWS Open Data Terrain Tiles.
- Weather: Open-Meteo.

Using custom imagery is subject to that provider's terms.

## Project layout
```
src/main.js      UI, map styles, trips, navigation, tools
src/tiles.js     imagery & terrain tiles: packs → on-device cache → internet → upscaled fallback; area downloads; elevation
src/packs.js     map-pack updates: check, download, verify, keep previous version
src/sensors.js   pitch / roll / compass
src/extras.js    sun times, weather cache, POI search, elevation profile
src/geo.js       geodesy, coordinate formats, route matching
src/gpx.js  src/gps.js  src/storage.js  src/native.js
scripts/         pack builders used by the cloud job
.github/workflows/build-apk.yml     builds the Google Play bundle (.aab) and manual
.github/workflows/build-packs.yml   monthly offline map packs
android/         Android (Capacitor) project
```

## Remote off switch

Every copy of En Thadam from 4.0.74 on reads `remote-config.json` (in this repository, `main` branch) when online, at start and every 6 hours, and keeps the last copy for offline use. Edit that file on GitHub to switch features off for everyone:

```json
{
  "disabled": ["areaDownload"],
  "disabledBelow": { "weather": 180 },
  "minVersionCode": 0,
  "message": "",
  "imageryOff": []
}
```

- `disabled`: features to switch off for every version: `areaDownload`, `mapUpdates`, `weather`, `convoy`, `appUpdate`, `customImagery`.
- `disabledBelow`: switch a feature off only for versions older than this version code (version 4.0.N has code 100 + N).
- `minVersionCode`: older versions stop all downloads and ask the user to update.
- `message`: a notice shown once to every user.
- `imageryOff`: satellite sources to switch off (`eox`, `custom`, …).

Navigation, recording and maps already on the phone always keep working. Versions before 4.0.74 do not have the switch.

## Release notes

Before each build, write what is new and what was removed (with the reason) in `release-notes.md`. The build publishes them on the release page, in the app's update screen and in the user manual, then moves them into `CHANGELOG.md`.
