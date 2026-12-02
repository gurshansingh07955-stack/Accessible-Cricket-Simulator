# Stadium horn and drum celebrations (patch 175)

The two stadium horns and drum 1 and drum 4 (the user's choices; drums 2, 3, 5 and 6 and the unused clips stay on the web app only) play **together** as a quiet celebration:

* **A star's entrance**: any player rated 90 or more, a batter at the crease or a bowler bowling, once per player per innings, at the first delivery he is part of (700 ms after it, so the delivery's own sounds go first). `MatchAudioDirector.onDelivery(state)` (the call in MatchScreen now passes the state).
* **Milestones**, a few moments after the ball (400 ms, with the other sounds): a batter's 50, 100, 150, 200, 250; the team's every 50 runs (new: there was no team milestone before); one celebration if both come on the same ball.
* **Partnership milestones** (50, 100, 150, 200): 3.5 seconds after the ball, so after the batter's or team's own milestone.

**How it sounds.** One horn (clip 1 or 2) and one drum (clip 1 or 4), chosen at random, start together; the horn plays 2 or 3 times and the drum plays 2 or 3 times (each chosen at random), the horn repeating every 2.2 s and the drum every 3.8 s, each repeat 18% quieter and a touch different in pitch (so it is not a machine loop). **Stereo**: the horn is in one speaker and the drum in the other, and they swap sides on every repeat (the side it starts on is random). The sound clips are real stereo, so each is moved by lowering the volume of the opposite speaker (`STADIUM_PAN` 0.7: the far speaker at 30%).

**Calibration.** The four clips were decoded and measured: the horns were much louder than the drums (average level -8.5 and -7.7 dBFS against -17.9 and -16.5) and peaked over full scale. Each is scaled to the level of drum 1 (`HORN_NORM_1/2`, `DRUM_NORM_1/4`), so any pick is equally loud, and then `HORN_LEVEL` (0.42) and `DRUM_LEVEL` (0.55) set the overall volume: roughly 6 dB under the crowd's cheer, so the game and the commentary stay clear. The horn is a little lower than the drum because its tone cuts through more. These levels were worked out from numbers, not heard: if it is too loud or too quiet, change the two LEVEL constants in `SoundEngine.kt`.

Dials: `USE_STADIUM_CELEBRATION` (off switch), the two LEVELs, `HORN_GAP_MS`, `DRUM_GAP_MS`, `STADIUM_REP_FALLOFF`, `STADIUM_PAN` in `SoundEngine`; `STAR_RATING` (90), `STAR_ENTRANCE_DELAY_MS`, `TEAM_MILESTONE_STEP` (50), `PARTNERSHIP_CELEBRATION_DELAY_MS` in `MatchAudioDirector.kt`.

Only live matches you play have these sounds (computer-v-computer matches are not played with sound). It is off when sound effects are off in Settings.

Needs the audio step: run "Fetch audio into the app", then "Build APK".
