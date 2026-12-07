# Online mode: plan and progress

Last updated 2026-12-06. Read this first in a new chat about online mode.

## Goal
Players sign in with Google, have a friend list with requests, play online matches against each other, and see leaderboards. **No cheating possible in results.**

## Decisions
- **The server decides every result.** It runs the same match engine as the app, from the same source files (no second copy). Phones send only their choices; the server turns them into outcomes, so nobody can fake a score, stat, rating or result. Bots and auto-clickers cannot be ruled out by any online game; the server measures timing, limits speed, and checks odd results statistically.
- **Sign in:** native Google sign-in. The APK is already signed with one fixed key (`tools/debug-keystore.b64`), version 0.1.1 (code 2), internet permission present. Needs a free Google Cloud project for the OAuth client ids (the Android one uses the key's SHA-1; the server checks the ID token against the web client id).
- **Hosting (no card available):**
  - Floot free plan: no. A one-time credit of about 2 dollars, a daily cap of 0.30, TypeScript-only serverless backend, polling keeps its database awake and costs money.
  - Google Cloud Run: needs a card. No.
  - **Render free web service: yes.** Tested 2026-12-06: Docker service created on the Free plan with no card (Singapore region, `https://cricket-hello.onrender.com`, service id `srv-dcao8td9el5s73a59cqg`, built from `tools/server/Dockerfile`). Awake: about 250 ms per request. After 19 idle minutes: the first request took 14.5 s (a cold start), then under a second. 512 MB memory (the test JVM had 290 MB), one CPU shared (about a tenth on the free plan, not measured). Free disk is wiped on sleep, so nothing can be kept on it. An old failed service "Cricket test" (Ohio) can be deleted in the dashboard. Auto-deploy is OFF on cricket-hello (a manual deploy or `trigger_deploy` is needed after the server code changes).
  - **Database: Neon (free Postgres), no card, no time limit** (sources disagree on storage, 0.5 or 1 GB per project; 100 compute-hours a month per project; it scales to zero after 5 minutes idle, so the first query after quiet is slower). Supabase pauses after 7 days idle; Render's free database expires after 30 days. Not yet signed up. The connection string is a secret: it goes into the Render service's environment variables, never into a chat.
- **Design to keep the database cheap:** a live match's state lives in the server's memory while it is played (the engine takes about 33 ms for a full match, so CPU is not the problem) and is saved to the database at checkpoints (each over, each wicket) and at the end. Accounts, friends, requests, results and leaderboards live in the database.
- **The app must say "Waking the server" and wait up to about 15 to 20 seconds** on the first call after a quiet period.

## What the engine check proved (patches 188, 189; `tools/engine_check_report.txt`)
The engine (all of `logic/` except `Challenges.kt` and `PitchReport.kt`, plus `ui/match/MatchSimulation.kt`, `ui/match/AiSituation.kt`, `audio/UmpireLines.kt`) compiles with plain Java, no Android: 106 files, 946 classes, no errors. `tools/engine_smoke/Smoke.kt` then plays six full T20 matches ball by ball (three with the live engine, three with the quick model): all finished, about 33 ms per match. `Customisation.init(dir: File)` and `CustomStadiums.init(dir: File)` take a folder instead of Android's Context (patch 188). `tools/engine_exclude.txt` lists files the server leaves out. Re-run the check from the Actions tab (workflow "Engine check", script `tools/engine_check.sh`).

## What a phone sends (found in the code; the protocol will be built on it)
- Batting: `BattingDecision(footwork, shot, intent, timingTier, timingDeltaFraction)`. The timing tier comes from `BattingSystem.computeTimingTier(actualTapTimeMs, expectedFifthPulseTimeMs, intervalMs)`; the pulse interval from `computeTimingIntervalMs(speedKmh)`. These are plain functions the server can call itself.
- Bowling: `ResolvedBowlingDecision(angle, line, variation, bowlingStyle, speedKmh, intendedLength, actualLength, swingType, quality...)`, resolved from the bowler's raw inputs (see `PitchingScreen.kt`, `BowlingSystem.kt`).
- Principle: the phone sends RAW inputs (the shot chosen, the tap offset, the bowler's choices), never resolved results. The server calls the resolving functions itself, then `MatchSimulation.simulateOneBall(...)` with the preset decisions.
- Timing without trusting the phone: the server sends "pulses start", the phone reports its tap offset measured on its own clock, and the server accepts it only if the offset fits the real time between its message and the tap's arrival (within the measured network jitter). A phone cannot claim a perfect tap it did not make in time. A bot that taps at exactly the right moment is not stopped by this; the server watches for inhuman consistency across many balls.

## Next
1. Sign up for Neon (free) and make a project; the server will get its connection string through Render's environment settings.
2. The real server (Kotlin, one Docker image on Render): health check, Google sign-in token check, accounts, friends and requests, then matches. Starts from `tools/server/` (Hello.java is the test server).
3. Create the free Google Cloud project for sign-in; put the Android client id (package `com.cricketsim`, SHA-1 of the fixed key) and the web client id in place.
4. The Online screens in the app (waking message, sign-in, profile, friends, challenge, match, leaderboards), then testing with two phones.
5. Later: result checks, rating, blocking and reporting, reconnecting after a dropped connection.

## Notes for the assistant
- The patch engine cannot write outside `app/`, `tools/`, `patches/` and top-level `*.md`, so server files live under `tools/server/` (Render's Dockerfile path `./tools/server/Dockerfile`, context `.`). Workflow files (`.github/`) must be uploaded by the user by hand.
- The Render MCP tools can list and create services, read logs, trigger deploys and set environment variables; they cannot edit a service's Docker path or delete a service.
