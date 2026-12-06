# Online mode: plan and progress

## Decisions (December 2026)
- **No cheating:** the server runs the match engine and decides every result. Phones send only choices (shot, delivery, timing). Nobody can fake a score, stat or rating. Bots and auto-clickers cannot be ruled out by any online game; the server measures timing, limits speed and checks odd results.
- **Sign in:** native Google sign-in. The app is already signed with one fixed key (`tools/debug-keystore.b64`), version 0.1.1, internet permission present.
- **Hosting:** the Floot free plan cannot do it (one-time credit of about 2 dollars, a daily cap, TypeScript-only backend). No card is available, so Google Cloud Run is out. The chosen host is a free no-card service (Render looked best in December 2026: it sleeps after 15 minutes idle and takes about a minute to wake). Re-check before deploying; free tiers change.
- **One engine, no copy:** the server compiles the same source files the app uses, so the two cannot drift apart.

## Engine check (done)
`tools/engine_check_report.txt` (workflow "Engine check") compiled 108 engine files with no Android. Result: 18 errors in 4 files only; everything else compiles on a plain Java machine.
- `logic/Customisation.kt`, `logic/CustomStadium.kt`: used Android's `Context` only to find the files folder. Patch 188 passes the folder in instead (`init(dir: File)`).
- `logic/Challenges.kt`, `logic/PitchReport.kt`: used only by screens; the server leaves them out (`tools/engine_exclude.txt`).

## Next
1. Re-run the engine check after patch 188 and confirm it compiles and `engine.jar` exists.
2. Prove the engine runs on a server: a small program that plays a match with no Android.
3. The server: a Kotlin web service with accounts, friends, matches and leaderboards, on the free host.
4. Google sign-in (a free Google Cloud project for the sign-in keys, no card needed as far as known).
5. The Online screens in the app, then live matches, leaderboards and testing with two phones.
