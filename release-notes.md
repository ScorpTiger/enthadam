<!--
Notes for the NEXT app build. Every build publishes them on the release page and in the user manual,
then moves them into CHANGELOG.md and empties this file. Paste the "New" list into Play Console's
release notes too. Write for the people using the app. For anything removed, always say why.
Format:  - What was removed — Why: the reason
-->
## New

- Map downloads now carry on after a weak or dropped signal instead of failing or starting again from 0%, and each download shows its own progress (no more jumping percentages).
- The car map is now copied from the region map already on your phone, instead of downloading the same 1 GB again.
- Map regions: a region whose download failed or is waiting now shows "Download now", so you can always start it again (before, only "Remove" was shown). Regions picked while another download is running are queued, and the download progress shows in the regions list.
- Backup: one "Restore from file" button brings back both the data backup and saved area files, with steps for finding them after a reinstall. The backup screen now says clearly that offline map packs are not in the backup and download again.

## Removed
