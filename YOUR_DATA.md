# Your data: a copy of everything, and a safety net for careers (patch 309)

## Why

Everything the game keeps lives in the app's own storage, and uninstalling the app takes all of it. `allowBackup` is false,
so Android keeps no copy either. Before this patch there was no export of any kind, and `careers.json` had no version number
and no repair path, unlike a saved match, which has both. A career is the one thing in the game that is a player's own time.

## Settings > Your data

Two things, both reachable from Home's TalkBack actions as well ("Your data"):

- **Save a copy of your data** writes every store into one JSON file, using Android's own file picker (the Storage Access
  Framework), so the game needs no storage permission and the file can go to Drive, Downloads or a card. The flow is pages,
  not dialogs: Back first, real buttons, a spoken "Saving your data", then a spoken result naming the file.
- **Restore from a copy** reads that file, shows what is in it on its own page (careers, trophies, tournaments, and so on,
  with the date it was made), and only then offers a button that replaces what is on the phone. A copy from a newer version of
  the game is refused whole, never half imported.

Nothing is deleted by an import. A store the copy does not have is renamed `<name>.replaced-<time>` and kept, and every store
that is replaced leaves its previous contents in its `.bak` file.

**In the copy:** careers, the saved match, every saved tournament and each tournament's part-played match, series, trophies,
custom formats, today's challenges, the IPL auction, the full statistics, the custom teams and players, and the player's own
grounds.

**Not in the copy:** settings and the other small preferences, the audio the game unpacks into its storage (it comes back with
the app), and the pictures (a career's profile photo, a team's logo). A restored career with no picture simply shows none.

## How every store writes and reads now (logic/SafeFiles.kt)

Each store used to write a temp file and rename it over the real one. That protects the file from being HALF written, and
nothing else: every load caught its own errors and returned "nothing saved yet", and the next save then replaced a file that
still held the player's data with an empty one.

- `SafeFiles.write` copies the file as it is now to `<name>.bak` before replacing it, so one save always leaves the previous
  good copy behind. A store that rewrites itself very often (the saved match, after every ball) refreshes that copy at most
  every ten minutes instead of on every save.
- `SafeFiles.load` falls back to the `.bak` copy when the file holds something it cannot read, instead of pretending there was
  nothing, and MARKS that file. A marked file is never written over: the next save renames it `<name>.damaged-<time>` and keeps
  it, so its bytes are still on the phone.
- `clear()` and `delete()` on the match, tournament and auction stores remove the `.bak` copy too, or a finished match would come
  back from it.
- Settings > Your data lists any file that was kept aside, so a player can be told his data was kept rather than silently lost.

## Careers

- Each career carries `schemaVersion` (`CareerRepair.CURRENT_VERSION`), stamped on every save.
- `CareerRepair` runs on each career's JSON before it is read: it fills in a list or a map the saved career does not have (the
  usual case when a later version adds one), and copies a field across when a later version renamed it (the `RENAMES` table,
  empty today). `SnapshotRepair` does the same job for a saved match.
- Each career is read on its own, so one career this version cannot read does not take the other four with it.
- A file that holds careers but gives none back is treated as unreadable, not as "no careers yet". That is exactly the case that
  used to wipe a file on the next save.
- A career saved by a NEWER version of the game is read, but the file it came from is never written over.
- The career menu says so when the file on the phone could not be read, rather than showing "No saved careers yet".

## File format of the copy

```json
{
  "format": "cricketsim-data",
  "formatVersion": 1,
  "app": "Accessible Cricket Simulator",
  "appVersion": "0.1.1 (2)",
  "exportedAt": "2026-12-12T03:20:00Z",
  "files": { "careers.json": [ ... ], "saved_match.json": { ... } },
  "unreadable": { "saved_tournament_x.json": "the file's text, as it was" }
}
```

`files` holds each store's own JSON, unchanged. A store that could not be read when the copy was made is carried in
`unreadable` as its raw text, rather than dropped.
