<!--
Notes for the NEXT app build. Every build publishes them on the release page and in the user manual,
then moves them into CHANGELOG.md and empties this file. Paste the "New" list into Play Console's
release notes too. Write for the people using the app. For anything removed, always say why.
Format:  - What was removed — Why: the reason
-->
## New

- Offline maps keep working when you switch to another app and come back (Android could pause reading the map files, and the map showed errors).
- Deleting a downloaded area now happens straight away: it leaves the list at once, shows its progress and is never restarted in the background.
- An area with missing tiles has a "Get missing" button that downloads only the tiles that failed, so you don't have to delete it and start again.
- Download this area: your installed region maps already include satellite imagery (up to zoom 13 in Saudi Arabia), so the area download now only offers and fetches the extra detail above that, and says so.

## Removed
