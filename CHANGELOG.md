# En Thadam – changes in every version

Newest first.

## 1.0.28 – 2026-12-27
### New
- Map download notification: Pause, Resume and Stop buttons, right from the pull-down notifications

## 1.0.27 – 2026-12-27
### New
- Map downloads carry on in the background when you leave or close En Thadam (Android 14 and newer), with a progress notification; open the app afterwards and they install by themselves

## 1.0.26 – 2026-12-27
### New
- Map regions: the list refreshes by itself when opened online, so newly added countries appear straight away

## 1.0.22 – 2026-12-13
### New
- Rename downloaded areas, restored area files and map files (✎ button); names are kept in the backup

## 1.0.21 – 2026-12-13
### New
- Saved areas brought back from a backup now appear under Maps → Satellite & areas → Downloaded areas, with View and delete
- View (on downloaded areas and on every map file) zooms to the area and outlines exactly what is downloaded in yellow

## 1.0.18 – 2026-12-12
### New
- Your vehicle stands up in 3D when the map is tilted, so it no longer looks like a flat picture when you turn the map
- Android Auto: your vehicle is shown in 3D in your chosen colour, instead of a blue dot
- Android Auto: the car map opens on the world view and flies in to where you are
- Android Auto: zoom buttons are a clear plus and minus
### Removed
- Android Auto: the large black box of speed, heading, distance and arrival time over the map — Why: it covered the view; speed, heading and altitude are now in one slim strip along the bottom, and distance and arrival time stay in the car's own cards
- Android Auto: the "Open En Thadam on the phone" card in free drive — Why: it covered the map without adding anything

## 1.0.16 – 2026-12-12
### New
- Own maps from restricted sources (for example Esri basemap packages): testers can import them at their own risk after accepting a disclaimer with their name. The acceptance is recorded on the phone, in backups, and in Documents/En Thadam/map-permissions-log.json.

## 1.0.15 – 2026-12-12
### New
- Import your own image maps: .mbtiles files and ArcGIS tile packages (.tpkx) from your own drone, survey or scanned maps (Maps → Import map files, or Backup → Restore from file). You confirm you made the map or may use it; files whose credits show they come from Esri basemaps, Google, Bing or other map services are refused. The map's credit is shown on the map.

## 1.0.14 – 2026-12-10
### New
- Custom voices: navigation can speak in a family member's recorded voice, in English or Tamil (Settings → Voice guidance → Voices). Record here, import a voice file, or send the recording page to someone far away (it works on any phone, tablet or iPad, with no app needed). Place names and anything not recorded are read by the phone's own voice. Every voice is also kept as a file in Documents/En Thadam, so it survives an uninstall.

## 1.0.13 – 2026-12-10
### New
- Fixed: the pitch & roll warning beep kept sounding after the gauges were turned off. Hiding the gauges now silences it, and Pitch & roll has its own "Warning beep" switch.

## 1.0.12 – 2026-12-10
### New
- Map downloads now carry on after a weak or dropped signal instead of failing or starting again from 0%, and each download shows its own progress (no more jumping percentages).
- The car map is now copied from the region map already on your phone, instead of downloading the same 1 GB again.
- Map regions: a region whose download failed or is waiting now shows "Download now", so you can always start it again (before, only "Remove" was shown). Regions picked while another download is running are queued, and the download progress shows in the regions list.
- Backup: one "Restore from file" button brings back both the data backup and saved area files, with steps for finding them after a reinstall. The backup screen now says clearly that offline map packs are not in the backup and download again.

## 1.0.11 – 2026-12-10
### New
- Fixed: Android Auto crashed ("unexpected error" / "isn't responding") as soon as it opened in 1.0.10.

## 1.0.10 – 2026-12-09
### New
- The nav card on phones is now about half as tall: the buttons sit in one row at the top and the numbers in two columns.
- TrackBack: the way back along tracks now reads "Back via tracks ↩ 300 m", so it fits on the small card.

## 1.0.9 – 2026-12-09
### New
- Android Auto: the car screen now shows the same map as the phone (satellite imagery, the shape of the land, roads and desert tracks) instead of a plain blank map.
- Android Auto: speed, heading, altitude, distance to go, ETA and which way to steer are shown on the car screen, and the car's trip card shows the arrival time.
- Android Auto: the distance on the car screen was wrong (it showed metres as kilometres, for example 18322 km for 18 km). Fixed, and it now shows the distance still to drive along the track.
- Android Auto: night-vision (red) and night colours now follow the phone, and the car map turns dark when the car screen is in night mode.
- TrackBack and Follow: when you are away from the trip, En Thadam now finds a way back along existing tracks and roads (pink dashed line) instead of a straight line through the desert. This needs the road directions download.
- The nav card can be made small with the ▴ button, so you can see most of the map. Tap the small card to open it again.
- The ✕ on the nav card now asks before stopping, so a mistaken tap no longer ends your TrackBack.
- The red OFF TRACK warning now appears under the nav card instead of covering it.
- Qibla: while driving, it now opens in Car (3D) view, which uses the GPS driving direction (the same as the car screen). The phone compass is not reliable inside a moving car, and the app now warns you if you use it there.

## 1.0.8 – 2026-12-08
### New
- Offline maps keep working when you switch to another app and come back (Android could pause reading the map files, and the map showed errors).
- Deleting a downloaded area now happens straight away: it leaves the list at once, shows its progress and is never restarted in the background.
- An area with missing tiles has a "Get missing" button that downloads only the tiles that failed, so you don't have to delete it and start again.
- Download this area: your installed region maps already include satellite imagery (up to zoom 13 in Saudi Arabia), so the area download now only offers and fetches the extra detail above that, and says so.

## 1.0.7 – 2026-12-08
### New
- Weather now sends only your rough area (about 11 km) to the forecast service, never your exact position.

## 1.0.6 – 2026-12-08
### New
- The En Thadam camp logo now shows as the app icon on every screen, including low-resolution car screens (some showed an old picture).

## 1.0.4 – 2026-12-08
### New
- First version of En Thadam ("My Footprint"): offline off-road navigation for driving and hiking, with offline street and track maps, satellite imagery and terrain for Saudi Arabia, the UAE, Qatar, India, Australia and the United States; trip recording that keeps going with the screen locked; Go To and road directions; TrackBack; Track focus close-up with steer left/right; waypoints and GPX; weather; Qibla; emergency numbers; fuel log and service checklist; convoy over LoRa radios; Android Auto.
