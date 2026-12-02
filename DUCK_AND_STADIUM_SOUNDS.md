# The duck sound (patch 174)

When a batter is out for no runs the duck quacks: **once for a duck, three times for a golden duck** (out on the first ball he faced). It plays in every live match, whoever the batter is, a moment after the wicket sound (the crowd's roar comes first), and a run out of either batter counts. The decision is in `MatchAudioDirector.onBallResolved` (the batter who is out now and was not before, with 0 runs; `ballsFaced == 1` is golden), the sound in `SoundEngine.playDuck`. Dials in `SoundEngine`: `USE_DUCK_SOUND`, `DUCK_START_DELAY_MS` (1200), `DUCK_GAP_MS` (1100, the pause between quacks).

The quack is an ElevenLabs sound effect (`duck_quack`, made with the web app's `sfx_generate`, which now tries the ElevenLabs keys in turn and skips one whose credits are used up). **Stereo:** measured by decoding the clips, ElevenLabs sound effects are real two-channel, 44.1 kHz, 128 kbps stereo (the duck's left and right channels differ: correlation 0.84). The audio step packs them unchanged, so nothing is lost; do not convert them to mono (the gavel is the only mono effect, by design). A clip can still be nearly mono if the sound itself is centred (stadium_drum_1 measured 0.999).

Needs the audio step: run "Fetch audio into the app", then "Build APK".

## Stadium horn and drums: for listening only, not in the game
Candidate sounds were generated on the web app (`stadium_horn_1`, `stadium_horn_2`, `stadium_drum_1` to `stadium_drum_6`, at /_cdn/sfx/<id>.mp3) for the user to listen to first. They are NOT in the game, the audio pack or the code. Wire them in only after the user has listened and chosen.
