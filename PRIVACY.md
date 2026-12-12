# Privacy policy

This policy covers the En Thadam off-road navigator app for Android (including Android Auto). Last updated: 8 December 2026.

## Short version

En Thadam has no account, no ads, no analytics and no tracking. Your position, trips, photos, logs and settings stay on your device. Nothing about you is collected by the app's maker.

## What stays on your device

- Your GPS position, recorded trips, waypoints, routes and imported tracks
- Photos you take in the app
- Fuel log, service checklist, trip checklist and settings
- The activity log (a record of app events for finding bugs), kept for 14 days

None of this is sent anywhere. You can export or share it yourself (backup file, GPX, activity log), and you choose where it goes.

## Location

En Thadam uses your device's location to show where you are, record trips you start, guide you along a route, and show the map on Android Auto. While you record a trip, navigate (Go To, a route or a trip) or use Android Auto, En Thadam keeps using location with the screen locked, and Android shows a notification while it does. En Thadam does not use location for anything else.

## When En Thadam goes online

En Thadam downloads only what it needs, from these services:

| Service | What for | What the request contains |
|---|---|---|
| GitHub (github.com, raw.githubusercontent.com) | Map packs and a small settings file the owner can use to switch a feature off | The file being downloaded |
| EOX (tiles.maps.eox.at) | Satellite imagery | The map tile being viewed or downloaded |
| Amazon Web Services open data | Terrain (heights) | The map tile being viewed or downloaded |
| Open-Meteo (api.open-meteo.com) | Weather forecast | Your rough area (position rounded to about 11 km) |

These services receive your internet address, as with any download, under their own privacy policies. En Thadam sends nothing else.

If you enter your own imagery address in Maps → Satellite & areas, En Thadam downloads map tiles from that address instead of EOX. That server is chosen by you and works under its own terms.

When you tap Share or Send location by SMS, the message you send contains a map link to your position (maps.google.com). It goes only to the person you choose.

## Microphone and recorded voices

En Thadam uses the microphone only when you tap **Record** on the voice recording screen, to record a voice for spoken navigation. The recordings are cleaned up and kept on your phone (inside the app, and as a voice file in Documents/En Thadam). They are never uploaded or sent anywhere by the app. A voice file leaves your phone only if you choose to share it yourself.

The voice recording web page (scorptiger.github.io/enthadam/record.html) works the same way: recording happens in your browser, nothing is uploaded, and the voice file it makes is shared only by you. If you record a child's voice, please do it with the parent's or guardian's agreement.

## Your own map files

Map files you import (.pmtiles, .mbtiles, .tpkx) are converted and kept on your phone only; they are never uploaded. You are responsible for having the right to use them: En Thadam reads the credits inside a file and asks you to accept a disclaimer before importing a file whose credits say it comes from a map service whose terms limit its use (such as Esri, Google or Bing). If you accept, your name, the file name, the source and the date are recorded on your phone (in the app, in your backups and in Documents/En Thadam/map-permissions-log.json). This record is not sent anywhere.

## Convoy

The convoy feature shares your position with your group over your own LoRa radio (Meshtastic). En Thadam itself does not send convoy positions over the internet. If you set up your Meshtastic radios to forward messages over the internet (MQTT), that is done by the radios and the Meshtastic network, under their own terms.

## Children

En Thadam is not directed at children.

## Contact

Questions about this policy: open an issue on https://github.com/ScorpTiger/enthadam

## Contact

Questions about this policy: use the developer email shown on En Thadam's Google Play page.
