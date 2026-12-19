#!/usr/bin/env bash
# Downloads every audio file the game uses and packs them into ONE
# encrypted resource, app/src/main/res/raw/audio_pack.bin, instead of
# committing individually-named, directly-playable files.
#
# See app/src/main/java/com/cricketsim/audio/AudioPack.kt for how the pack
# is read back on-device, and that file's doc comment for an honest
# account of what this protects against and what it does not — in short:
# it stops a casual unzip/adb-pull from handing someone playable audio,
# but the key below is committed to this PUBLIC repository, so it is not
# real secrecy against anyone who reads this file or decompiles the APK.
#
# Run by .github/workflows/fetch-audio.yml (unchanged by this rewrite — it
# just does `git add app/src/main/res/raw app/src/main/assets/commentary
# ...`, which already covers both the new pack file below and the removal
# of the old loose files this script used to leave in those two paths).
# Safe to re-run by hand: bash tools/fetch_audio.sh
#
# The list of commentary clips is read from CommentaryLibrary.kt's
# audioUrl values, so it can't drift from the code.
#
# THE COMMENTARY COMES FROM THE SHIPPED ARCHIVE, and from nowhere else.
#
# It did not, for one day. Patch 401 made the web app's host the first source and
# the archive the fallback, on the belief that the host carried the voices chosen
# on 11 December. It does not: the host still serves the ElevenLabs recordings the
# web app was built with, so the rebuild of 14 December put the old voice back on
# 422 of the 528 lines, and the rebuild of 15 December did it again, both times
# reporting success. The archive holds every line the code asks for, so the host is
# not a source for commentary at all now, not even as a fallback: the only thing it
# has ever contributed to this pack is the wrong recording.
#
# The clips are the ones generated once, offline, and shipped as
# tools/commentary_clips.b64.part01..04 (and _extra for lines added later).
# tools/commentary_overrides still wins over the archive, for a single line that has
# to be redone.
#
# AND EVERY CLIP IS CHECKED. tools/commentary_voice_manifest.txt records the
# converted recording of each line by hash, and tools/check_commentary_voice.py
# compares the clips this run produced against that record before anything is
# levelled or packed. A clip that is not the converted recording is named and the
# run fails, so a green run can no longer mean a wrong pack.
#
# The six drs_* sound recordings (and, on the commentary side, the 30
# clips that used to be listed as "pending generation" plus the 16 new
# REVIEW_* lines — see CommentaryLibrary.kt's doc comment) were generated
# via ElevenLabs' sound-generation and text-to-speech endpoints
# (endpoints/sfx_generate_POST.ts and commentary_tts_generate_POST.ts on
# the Floot side) and uploaded to the same $BASE_URL host as everything
# else here — see DRS_NOTES.md for exactly what was generated and why.
# They need no special handling below: they fetch and pack exactly like
# every other recording and clip.
#
# FIX (this pass): this was the first time fetch-audio.yml had ever
# actually run end to end. Its commit step does an unconditional
# `git add .../commentary`, and this script used to `rm -rf` that whole
# directory — a missing pathspec fails git add outright, and GitHub
# Actions' default `bash -e` turns that into an instant, silent failure
# of the whole step before it even checks whether there's anything to
# commit. Fixed below by emptying the directory instead of removing it.

set -u

BASE_URL="${BASE_URL:-https://5764.floot.app}"
SCRATCH_DIR="tools/.audio_scratch"
OUT_FILE="app/src/main/res/raw/audio_pack.bin"
OLD_CLIP_DIR="app/src/main/assets/commentary"
LIBRARY="app/src/main/java/com/cricketsim/logic/CommentaryLibrary.kt"
REPORT="tools/audio_fetch_report.txt"

# Must exactly match app/build.gradle.kts's default AUDIO_PACK_KEY_HEX /
# AUDIO_PACK_IV_HEX (read by AudioPack.kt). Raw AES-256-CBC, no salt, no
# key-derivation function — deliberately the simplest possible scheme, with
# no ambiguity between what openssl and Kotlin's javax.crypto each derive.
KEY_HEX="df49894bbeb5bc80ee17563f080390e2eae82814a6d58bcf8315519abc24ec66"
IV_HEX="48b415240d5285efe644906d4b4a3b2a"

# ffmpeg is needed from the commentary step onwards, not only for the anthems at the
# end, so it is made available here before anything that uses it. The GitHub runner
# does not always have it. Without this the commentary levelling finds nothing to do
# and the build stops at the half-levelled guard, which is what happened on the first
# run of this script: the guard refused to pack an unlevelled set, correctly, but the
# reason was three hundred lines further down than it should have been.
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "ffmpeg not found, installing it..."
  (sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg) >/dev/null 2>&1 || true
fi
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "FAILED: ffmpeg is required to level the commentary clips and could not be installed." >&2
  exit 1
fi

rm -rf "$SCRATCH_DIR"
mkdir -p "$SCRATCH_DIR" "$(dirname "$OUT_FILE")"

got=0
missing=()

# fetch <url> <destination>
fetch() {
  local url="$1" dest="$2"
  # -f: an HTTP error (the host answers 403 for a file that doesn't exist)
  # is a failure rather than a saved error page.
  if curl -fsSL --retry 3 --retry-delay 2 --max-time 60 -o "$dest.part" "$url" && [ -s "$dest.part" ]; then
    mv "$dest.part" "$dest"
    got=$((got + 1))
    return 0
  fi
  rm -f "$dest.part"
  missing+=("$(basename "$dest")")
  return 1
}

echo "== Downloading sound recordings =="
while IFS='|' read -r name path; do
  [ -z "$name" ] && continue
  fetch "$BASE_URL$path" "$SCRATCH_DIR/$name.mp3"
done <<'EOF'
crowd_ambience|/_cdn/static/1dd47f8a-7a8c-4ede-acef-ca28b4493556-arunangshubanerjee-live-football-match-stadium-crowd-cheering-5634.mp3
small_crowd_cheer|/_cdn/sfx/small_crowd_cheer.mp3
big_crowd_roar|/_cdn/sfx/big_crowd_roar.mp3
coin_flip|/_cdn/sfx/coin_flip.mp3
bat_hit|/_cdn/static/90a609ea-4f7c-42a2-aa68-e04a150e343c-NoiseFree_1788362501831.mp3
rain_ambience|/_cdn/sfx/rain_ambience.mp3
thunder_crack|/_cdn/sfx/thunder_crack.mp3
drs_third_umpire_check|/_cdn/sfx/drs_third_umpire_check.mp3
drs_heartbeat|/_cdn/sfx/drs_heartbeat.mp3
drs_bgm|/_cdn/sfx/drs_bgm.mp3
drs_firecracker|/_cdn/sfx/drs_firecracker.mp3
drs_lose|/_cdn/sfx/drs_lose.mp3
drs_umpires_call_against|/_cdn/sfx/drs_umpires_call_against.mp3
drinks_break_drinking|/_cdn/sfx/drinks_break_drinking.mp3
press_camera|/_cdn/sfx/press_camera.mp3
press_murmur|/_cdn/sfx/press_murmur.mp3
press_hush|/_cdn/sfx/press_hush.mp3
press_applause|/_cdn/sfx/press_applause.mp3
appeal_1|/_cdn/sfx/appeal_1.mp3
appeal_2|/_cdn/sfx/appeal_2.mp3
appeal_3|/_cdn/sfx/appeal_3.mp3
appeal_4|/_cdn/sfx/appeal_4.mp3
appeal_5|/_cdn/sfx/appeal_5.mp3
appeal_6|/_cdn/sfx/appeal_6.mp3
duck_quack|/_cdn/sfx/duck_quack.mp3
stadium_horn_1|/_cdn/sfx/stadium_horn_1.mp3
stadium_horn_2|/_cdn/sfx/stadium_horn_2.mp3
stadium_drum_1|/_cdn/sfx/stadium_drum_1.mp3
stadium_drum_4|/_cdn/sfx/stadium_drum_4.mp3
run_steps_1|/_cdn/sfx/run_steps_1.mp3
run_steps_2|/_cdn/sfx/run_steps_2.mp3
EOF

echo
echo "== Unpacking the commentary clips =="
# Shipped with the repository, never downloaded: see the note at the top.
# Two voices, levelled differently below, so the filename suffix is what tells
# them apart: every clip ends in _excited or _calm.
COMMENTARY_ZIP="tools/commentary_clips.zip"
COMMENTARY_DIR="tools/.commentary_unpacked"
clip_paths=$(grep -o '/_cdn/commentary/[A-Za-z0-9_.-]*\.mp3' "$LIBRARY" | sort -u)
clip_count=$(printf '%s\n' "$clip_paths" | grep -c . )
rm -rf "$COMMENTARY_DIR"
mkdir -p "$COMMENTARY_DIR"

if [ -f "$COMMENTARY_ZIP" ]; then
  cp "$COMMENTARY_ZIP" "$COMMENTARY_DIR/.clips.zip"
  echo "Reading the clips from $COMMENTARY_ZIP"
elif ls tools/commentary_clips.b64.part* >/dev/null 2>&1; then
  echo "Decoding the clips from tools/commentary_clips.b64.part*"
  if ! cat tools/commentary_clips.b64.part* | base64 -d > "$COMMENTARY_DIR/.clips.zip"; then
    echo "FAILED: could not decode the base64 commentary archive. A part is missing or damaged." >&2
    rm -rf "$COMMENTARY_DIR"
    exit 1
  fi
else
  echo "FAILED: no commentary archive found. Expected $COMMENTARY_ZIP or tools/commentary_clips.b64.part*." >&2
  echo "These clips are not downloaded any more, on purpose: a download would put the old voice back." >&2
  rm -rf "$COMMENTARY_DIR"
  exit 1
fi

# A second archive carries clips added after the first one shipped, so adding a batch
# never means resending the archive that is already in the repository. It is decoded
# next to the first one and both are unpacked together below.
if ls tools/commentary_clips_extra.b64.part* >/dev/null 2>&1; then
  echo "Decoding the extra clips from tools/commentary_clips_extra.b64.part*"
  if ! cat tools/commentary_clips_extra.b64.part* | base64 -d > "$COMMENTARY_DIR/.extra.zip"; then
    echo "FAILED: could not decode the extra commentary archive. A part is missing or damaged." >&2
    rm -rf "$COMMENTARY_DIR"
    exit 1
  fi
fi

# Patch 457: the star players' titles (a lead line and the co-commentator's answer for 22 of the 23 players rated 90 or more), in a third archive so adding them
# never means resending the two that are already in the repository. Decoded next to them and unpacked by the same python below, then levelled by the same two globs
# further down, because every title ends in _excited or _calm like the rest.
if ls tools/commentary_clips_titles.b64.part* >/dev/null 2>&1; then
  echo "Decoding the star players' titles from tools/commentary_clips_titles.b64.part*"
  if ! cat tools/commentary_clips_titles.b64.part* | base64 -d > "$COMMENTARY_DIR/.titles.zip"; then
    echo "FAILED: could not decode the titles archive. A part is missing or damaged." >&2
    rm -rf "$COMMENTARY_DIR"
    exit 1
  fi
fi

# Patch 458: the crowd's title chants and the milestone roar, in a fourth archive for the same reason as the third: adding them never means resending the clips
# already in the repository. They are deliberately NOT levelled by the commentary globs further down, because their balance against the crowd bed was approved by ear
# and a levelling pass would throw it away; their names avoid the _excited and _calm suffixes for exactly that reason.
if ls tools/commentary_clips_chants.b64.part* >/dev/null 2>&1; then
  echo "Decoding the crowd chants from tools/commentary_clips_chants.b64.part*"
  if ! cat tools/commentary_clips_chants.b64.part* | base64 -d > "$COMMENTARY_DIR/.chants.zip"; then
    echo "FAILED: could not decode the chants archive. A part is missing or damaged." >&2
    rm -rf "$COMMENTARY_DIR"
    exit 1
  fi
fi

# Patch 459: the 96 new commentary lines (the extra variants of the six families that repeat most, and the first lines for nine situations that had
# none), in a fourth archive so adding them never means resending the three that are already in the repository. Unpacked by the same python below and
# levelled by the same two globs, because every one of them ends in _excited or _calm like the rest.
if ls tools/commentary_clips_new_lines.b64.part* >/dev/null 2>&1; then
  echo "Decoding the new commentary lines from tools/commentary_clips_new_lines.b64.part*"
  if ! cat tools/commentary_clips_new_lines.b64.part* | base64 -d > "$COMMENTARY_DIR/.newlines.zip"; then
    echo "FAILED: could not decode the new lines archive. A part is missing or damaged." >&2
    rm -rf "$COMMENTARY_DIR"
    exit 1
  fi
fi

# Patch 462: the two pieces of match music, in an archive of their own for the same reason as the others. They are deliberately NOT levelled by the commentary
# globs below: they are his own mixes, already blended into his crowd loop, and a levelling pass would throw that balance away. Their names avoid the _excited and
# _calm suffixes for exactly that reason.
if ls tools/music_clips.b64.part* >/dev/null 2>&1; then
  echo "Decoding the match music from tools/music_clips.b64.part*"
  if ! cat tools/music_clips.b64.part* | base64 -d > "$COMMENTARY_DIR/.music.zip"; then
    echo "FAILED: could not decode the match music archive. A part is missing or damaged." >&2
    rm -rf "$COMMENTARY_DIR"
    exit 1
  fi
fi

# os.listdir, not a glob: the archives are dot-files, and a "*.zip" glob skips those.
if ! python3 - "$COMMENTARY_DIR" <<'PYUNPACK'
import sys, zipfile, os
dest = sys.argv[1]
total = 0
for name in sorted(os.listdir(dest)):
    if not name.endswith(".zip"):
        continue
    with zipfile.ZipFile(os.path.join(dest, name)) as z:
        bad = z.testzip()
        if bad:
            sys.exit("corrupt member in " + name + ": " + bad)
        members = [n for n in z.namelist() if n.endswith(".mp3") and "/" not in n]
        z.extractall(dest, members=members)
        total += len(members)
        print("unpacked " + str(len(members)) + " clips from " + name)
print("unpacked " + str(total) + " commentary clips in total")
PYUNPACK
then
  echo "FAILED: the commentary archive is not a readable zip." >&2
  rm -rf "$COMMENTARY_DIR"
  exit 1
fi
rm -f "$COMMENTARY_DIR"/*.zip

# The archive is the source. The host is not consulted for commentary: see the note at
# the top of this file. The clips are unpacked above; what is missing is counted and
# named below, after any override has had its chance to supply it.

# Single-clip fixes: a base64 file in tools/commentary_overrides/ replaces the
# clip of the same name, so regenerating one line never means resending the
# whole archive. tools/commentary_overrides/wicket_bowled_2_excited.mp3.b64
# replaces wicket_bowled_2_excited.mp3. Applied before the check below, so an
# override can also supply a clip the archive is missing.
override_done=0
ovr_exc=0
ovr_calm=0
if [ -d tools/commentary_overrides ]; then
  for o in tools/commentary_overrides/*.b64; do
    [ -f "$o" ] || continue
    o_name="$(basename "$o" .b64)"
    if base64 -d "$o" > "$COMMENTARY_DIR/$o_name" && [ -s "$COMMENTARY_DIR/$o_name" ]; then
      override_done=$((override_done + 1))
      case "$o_name" in
        *_excited.mp3) ovr_exc=$((ovr_exc + 1)) ;;
        *_calm.mp3) ovr_calm=$((ovr_calm + 1)) ;;
      esac
      echo "Replaced $o_name from tools/commentary_overrides"
    else
      echo "FAILED: could not decode tools/commentary_overrides/$(basename "$o")" >&2
      rm -rf "$COMMENTARY_DIR"
      exit 1
    fi
  done
fi

missing_clips=0
for path in $clip_paths; do
  if [ ! -s "$COMMENTARY_DIR/$(basename "$path")" ]; then
    echo "missing commentary clip: $(basename "$path") is not in the shipped archive" >&2
    missing_clips=$((missing_clips + 1))
  fi
done
if [ "$missing_clips" -ne 0 ]; then
  echo "FAILED: $missing_clips of the $clip_count clips the code asks for are not in the shipped archive." >&2
  echo "The web app's host is no longer a source for commentary, so these lines cannot be filled from anywhere:" >&2
  echo "a pack missing them would ship silence on them. The run stops here rather than packing the rest." >&2
  rm -rf "$COMMENTARY_DIR"
  exit 1
fi

# Every clip this run produced is compared with the manifest of converted clips before
# anything is levelled or packed. This is the check whose absence let the old voice back
# in on 14 and 15 December: the run was green, the pack was wrong, and nothing compared
# what was packed with the voice that was chosen.
echo
echo "== Checking every commentary clip against the manifest of converted clips =="
if ! python3 tools/check_commentary_voice.py --dir "$COMMENTARY_DIR"; then
  echo "FAILED: refusing to pack commentary that is not the converted recording. The clips are named above." >&2
  rm -rf "$COMMENTARY_DIR"
  exit 1
fi

echo
echo "== Levelling the two commentary voices against each other =="
# The excited lead and the calm co-commentator are different voices and should
# not be the same loudness: the excited line has to sit clearly on top of the
# crowd, the calm line has to read underneath it. Levelling each set to its own
# target is what creates that gap.
#
# Two passes per clip. The first pass only measures; the second applies that
# measurement. A single pass is cheaper but lands short on clips this short: it
# measured 1.6 dB under target on the excited set, which quietly ate a third of
# the gap between the two voices. The second pass costs about 35 extra seconds
# for the whole set and hits the target.
#
# EXCITED_EXTRA is the speed switch. Empty means the excited clips are packed
# exactly as generated. Set it to the trim-and-atempo chain (one patch, one
# line) to shorten the excited set at build time, which keeps the shipped
# archive as generated and makes the change reversible by emptying this again.
# It is applied before the measurement too, so both passes hear the same audio.
CALM_LUFS=-18.5
EXCITED_LUFS=-14
EXCITED_EXTRA=""
calm_done=0
excited_done=0

# level_clip <file> <target LUFS> <filters to apply before levelling>
level_clip() {
  local f="$1" target="$2" extra="$3" m mI mTP mLRA mThresh mOffset
  m=$(ffmpeg -nostdin -hide_banner -i "$f" -vn \
      -af "${extra}loudnorm=I=${target}:TP=-1.5:LRA=11:print_format=json" \
      -f null - 2>&1 | sed -n '/^{/,/^}/p')
  mI=$(printf '%s\n' "$m" | sed -n 's/.*"input_i"[^:]*: *"\([^"]*\)".*/\1/p')
  mTP=$(printf '%s\n' "$m" | sed -n 's/.*"input_tp"[^:]*: *"\([^"]*\)".*/\1/p')
  mLRA=$(printf '%s\n' "$m" | sed -n 's/.*"input_lra"[^:]*: *"\([^"]*\)".*/\1/p')
  mThresh=$(printf '%s\n' "$m" | sed -n 's/.*"input_thresh"[^:]*: *"\([^"]*\)".*/\1/p')
  mOffset=$(printf '%s\n' "$m" | sed -n 's/.*"target_offset"[^:]*: *"\([^"]*\)".*/\1/p')
  if [ -z "$mI" ] || [ -z "$mTP" ] || [ -z "$mLRA" ] || [ -z "$mThresh" ] || [ -z "$mOffset" ]; then
    echo "could not measure $(basename "$f")" >&2
    return 1
  fi
  ffmpeg -nostdin -loglevel error -y -i "$f" -vn \
      -af "${extra}loudnorm=I=${target}:TP=-1.5:LRA=11:measured_I=${mI}:measured_TP=${mTP}:measured_LRA=${mLRA}:measured_thresh=${mThresh}:offset=${mOffset}:linear=true" \
      -ar 44100 -ac 1 -b:a 96k "$f.lvl.mp3" && [ -s "$f.lvl.mp3" ]
}

# Patch 460: how many clips the archive actually holds, which is the number that has to be levelled. The count of clips the CODE asks for is not that number and
# cannot be: the archive now ships clips for families that are recorded and not yet wired (the two held here, and any later batch), so the two counts legitimately
# differ and comparing them refused a perfectly good pack. Every clip that is unpacked is still levelled, and a clip that fails to level still stops the run.
unpacked_voiced=0
for f in "$COMMENTARY_DIR"/*_calm.mp3 "$COMMENTARY_DIR"/*_excited.mp3; do
  [ -f "$f" ] && unpacked_voiced=$((unpacked_voiced + 1))
done

if command -v ffmpeg >/dev/null 2>&1; then
  for f in "$COMMENTARY_DIR"/*_calm.mp3; do
    [ -f "$f" ] || continue
    if level_clip "$f" "$CALM_LUFS" ""; then
      mv "$f.lvl.mp3" "$f"
      calm_done=$((calm_done + 1))
    else
      rm -f "$f.lvl.mp3"
      echo "could not level $(basename "$f")" >&2
    fi
  done
  for f in "$COMMENTARY_DIR"/*_excited.mp3; do
    [ -f "$f" ] || continue
    if level_clip "$f" "$EXCITED_LUFS" "$EXCITED_EXTRA"; then
      mv "$f.lvl.mp3" "$f"
      excited_done=$((excited_done + 1))
    else
      rm -f "$f.lvl.mp3"
      echo "could not level $(basename "$f")" >&2
    fi
  done
  echo "Levelled $calm_done calm clips to ${CALM_LUFS} LUFS and $excited_done excited clips to ${EXCITED_LUFS} LUFS"
else
  echo "ffmpeg is not available here, so the commentary clips are packed unlevelled." >&2
  missing+=("commentary levelling (ffmpeg is not available)")
fi

if [ "$((calm_done + excited_done))" -ne "$unpacked_voiced" ]; then
  echo "FAILED: levelled $((calm_done + excited_done)) of the $unpacked_voiced commentary clips in the archive. Refusing to pack a half-levelled set." >&2
  rm -rf "$COMMENTARY_DIR"
  exit 1
fi
mv "$COMMENTARY_DIR"/*.mp3 "$SCRATCH_DIR"/
rm -rf "$COMMENTARY_DIR"

echo
echo "== Downloading the IPL auctioneer's calls =="
# The clip list comes from tools/auction_clip_ids.py (player names, prices, teams, phrases), worked out
# from the game's own source; each is a short ElevenLabs recording in the auctioneer's British voice on
# the web app, at /_cdn/auction/<id>.mp3, and is stored in the pack as <id>.mp3.
auction_count=0
if command -v python3 >/dev/null 2>&1 && [ -f tools/auction_clip_ids.py ]; then
  for id in $(python3 tools/auction_clip_ids.py); do
    auction_count=$((auction_count + 1))
    fetch "$BASE_URL/_cdn/auction/$id.mp3" "$SCRATCH_DIR/$id.mp3"
  done
  echo "Auctioneer clips listed: $auction_count"
else
  echo "python3 or tools/auction_clip_ids.py not found; skipping the auctioneer's calls."
fi

echo
echo "== Downloading the umpires' voices =="
# The two umpires (the on-field umpire and the third umpire) each have their own ElevenLabs voice. The list of lines
# comes from tools/umpire_clip_ids.py, which reads app/.../audio/UmpireLines.kt; each clip is on the web app at
# /_cdn/umpire/<id>.mp3 and is stored in the pack as <id>.mp3.
umpire_count=0
um_total=0
tu_total=0
dr_total=0
if command -v python3 >/dev/null 2>&1 && [ -f tools/umpire_clip_ids.py ]; then
  for id in $(python3 tools/umpire_clip_ids.py); do
    umpire_count=$((umpire_count + 1))
    case "$id" in
      um_*) um_total=$((um_total + 1)) ;;
      tu_*) tu_total=$((tu_total + 1)) ;;
      dr_*) dr_total=$((dr_total + 1)) ;;
    esac
    fetch "$BASE_URL/_cdn/umpire/$id.mp3" "$SCRATCH_DIR/$id.mp3"
  done
  echo "Umpire clips listed: $umpire_count (field $um_total, third $tu_total, director $dr_total)"
else
  echo "python3 or tools/umpire_clip_ids.py not found; skipping the umpires' voices."
fi

# The field umpire's nine calls, the third umpire's 44 and the director's 13 are shipped
# here, base64, and decoded over the downloads above, so the web app's ElevenLabs voices
# for them never reach the pack. Every clip in this folder is replaced the same way; the
# counts per family are printed in the report at the end of the run.
umpire_replaced=0
um_replaced=0
tu_replaced=0
dr_replaced=0
if [ -d tools/umpire_overrides ]; then
  for o in tools/umpire_overrides/*.mp3.b64; do
    [ -f "$o" ] || continue
    o_name="$(basename "$o" .b64)"
    if base64 -d "$o" > "$SCRATCH_DIR/$o_name" && [ -s "$SCRATCH_DIR/$o_name" ]; then
      umpire_replaced=$((umpire_replaced + 1))
      case "$o_name" in
        um_*) um_replaced=$((um_replaced + 1)) ;;
        tu_*) tu_replaced=$((tu_replaced + 1)) ;;
        dr_*) dr_replaced=$((dr_replaced + 1)) ;;
      esac
    else
      echo "FAILED: could not decode tools/umpire_overrides/$(basename "$o")" >&2
      rm -rf "$SCRATCH_DIR"
      exit 1
    fi
  done
fi
echo "Umpire clips replaced from tools/umpire_overrides: $umpire_replaced"

# A sound effect that ships with the repository is decoded over the download the same way the
# voices above are: a file in tools/sfx_overrides replaces the web app's copy of the same name in
# the pack. Patch 284 carries the DRS review-start tone (drs_third_umpire_check.mp3), which shipped
# at -37.9 LUFS and played at 0.8 x MASTER, about -46 LUFS: it could not be heard at all, and it is
# the only sound that tells a blind player that a review has begun.
sfx_replaced=0
if [ -d tools/sfx_overrides ]; then
  for o in tools/sfx_overrides/*.mp3.b64; do
    [ -f "$o" ] || continue
    o_name="$(basename "$o" .b64)"
    if base64 -d "$o" > "$SCRATCH_DIR/$o_name" && [ -s "$SCRATCH_DIR/$o_name" ]; then
      sfx_replaced=$((sfx_replaced + 1))
    else
      echo "FAILED: could not decode tools/sfx_overrides/$(basename "$o")" >&2
      rm -rf "$SCRATCH_DIR"
      exit 1
    fi
  done
fi
echo "Sound effects replaced from tools/sfx_overrides: $sfx_replaced"

echo
echo "== Downloading the press conference voices =="
# The four reporters (they take turns) and the player (one voice). The list comes from tools/press_clip_ids.py, which reads CareerPress.kt;
# each clip is on the web app at /_cdn/press/<id>.mp3 and is stored in the pack as <id>.mp3.
press_count=0
if command -v python3 >/dev/null 2>&1 && [ -f tools/press_clip_ids.py ]; then
  for id in $(python3 tools/press_clip_ids.py); do
    press_count=$((press_count + 1))
    fetch "$BASE_URL/_cdn/press/$id.mp3" "$SCRATCH_DIR/$id.mp3"
  done
  echo "Press conference clips listed: $press_count"
else
  echo "python3 or tools/press_clip_ids.py not found; skipping the press conference voices."
fi

# The press conference voices (patch 289): the four reporters and the player ship here, base64,
# decoded over the downloads above, so the web app's ElevenLabs voices for them never reach the
# pack. Every clip in this folder is replaced the same way; the count is printed in the report.
press_replaced=0
if [ -d tools/press_overrides ]; then
  for o in tools/press_overrides/*.mp3.b64; do
    [ -f "$o" ] || continue
    o_name="$(basename "$o" .b64)"
    if base64 -d "$o" > "$SCRATCH_DIR/$o_name" && [ -s "$SCRATCH_DIR/$o_name" ]; then
      press_replaced=$((press_replaced + 1))
    else
      echo "FAILED: could not decode tools/press_overrides/$(basename "$o")" >&2
      rm -rf "$SCRATCH_DIR"
      exit 1
    fi
  done
fi
echo "Press clips replaced from tools/press_overrides: $press_replaced"

# The press conference ships in four parts (289-1of4 to 289-4of4). A part that was never
# uploaded leaves that slice on the web app's ElevenLabs voices while the run above still
# reports success, so the count has to match the whole family, not just the files present.
if [ "$press_replaced" -gt 0 ] && [ "$press_replaced" -lt "$press_count" ]; then
  echo "FAILED: only $press_replaced of $press_count press conference clips are in tools/press_overrides. Upload every part of the press patch (289-1of4 to 289-4of4) before running Fetch audio, or the pack keeps the web app's voices for the rest." >&2
  exit 1
fi

echo
echo "== Downloading the toss presentation voices =="
# The toss presenter and the two captains (patch 132), 60 short clips. The list comes from tools/toss_clip_ids.py; each clip is on the web app at
# /_cdn/toss/<id>.mp3 and is stored in the pack as <id>.mp3.
toss_count=0
if command -v python3 >/dev/null 2>&1 && [ -f tools/toss_clip_ids.py ]; then
  for id in $(python3 tools/toss_clip_ids.py); do
    toss_count=$((toss_count + 1))
    fetch "$BASE_URL/_cdn/toss/$id.mp3" "$SCRATCH_DIR/$id.mp3"
  done
  echo "Toss presentation clips listed: $toss_count"
else
  echo "python3 or tools/toss_clip_ids.py not found; skipping the toss presentation voices."
fi

# The toss presenter (patch 287): Gemini's Fenrir voice ships here, base64, decoded over the
# downloads above, so the web app's ElevenLabs presenter never reaches the pack. Every clip in
# this folder is replaced the same way; the count is printed in the report at the end of the run.
toss_replaced=0
if [ -d tools/toss_overrides ]; then
  for o in tools/toss_overrides/*.mp3.b64; do
    [ -f "$o" ] || continue
    o_name="$(basename "$o" .b64)"
    if base64 -d "$o" > "$SCRATCH_DIR/$o_name" && [ -s "$SCRATCH_DIR/$o_name" ]; then
      toss_replaced=$((toss_replaced + 1))
    else
      echo "FAILED: could not decode tools/toss_overrides/$(basename "$o")" >&2
      rm -rf "$SCRATCH_DIR"
      exit 1
    fi
  done
fi
echo "Toss clips replaced from tools/toss_overrides: $toss_replaced"

echo
echo "== Downloading and trimming national anthems =="
# The recordings are public-domain files on Wikimedia Commons, listed in Anthems.kt. Each is cut to
# its first ten seconds (after any leading silence), levelled so no anthem is much louder than
# another, and faded out, then stored like every other clip as anthem_<code>.mp3.
ANTHEMS_FILE="app/src/main/java/com/cricketsim/logic/Anthems.kt"
ANTHEM_UA="CricketGameAudioBuild/1.0 (https://github.com/gurshansingh07955-stack/Accessible-Cricket-Simulator)"
anthem_count=0
# The GitHub runner does not always have ffmpeg, which the anthems need to trim and level them.
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "ffmpeg not found, installing it..."
  (sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg) >/dev/null 2>&1 || echo "Could not install ffmpeg." >&2
fi
if command -v ffmpeg >/dev/null 2>&1; then
  while IFS='|' read -r code url; do
    [ -z "$code" ] && continue
    anthem_count=$((anthem_count + 1))
    lower=$(echo "$code" | tr 'A-Z' 'a-z')
    src="$SCRATCH_DIR/anthem_src_$lower"
    if curl -fsSL --retry 3 --retry-delay 3 --max-time 180 -A "$ANTHEM_UA" -o "$src" "$url" && [ -s "$src" ]; then
      if ffmpeg -nostdin -loglevel error -y -i "$src" -vn \
          -af "silenceremove=start_periods=1:start_threshold=-50dB,atrim=0:10,loudnorm=I=-18:TP=-2:LRA=7,afade=t=out:st=8.6:d=1.4" \
          -ar 44100 -ac 2 -b:a 128k "$SCRATCH_DIR/anthem_$lower.mp3"; then
        got=$((got + 1))
      else
        missing+=("anthem_$lower.mp3 (could not convert)")
      fi
    else
      missing+=("anthem_$lower.mp3 (could not download)")
    fi
    rm -f "$src"
    sleep 1
  done < <(grep -o 'Anthem("[A-Z]*", "https://[^"]*"' "$ANTHEMS_FILE" | sed -E 's/Anthem\("([A-Z]*)", "([^"]*)"/\1|\2/')
else
  echo "ffmpeg is not available here, so the anthems were skipped." >&2
  missing+=("all national anthems (ffmpeg is not available)")
fi

echo
echo "== Downloading the auction gavel (public domain, CC0) =="
# "Gavel on wooden desk" by Aerny on Freesound (CC0 1.0): https://freesound.org/people/Aerny/sounds/618138
# Cut to the first strike after any leading silence, levelled, and faded; stored as auction_gavel.mp3.
GAVEL_URL="https://cdn.freesound.org/previews/618/618138_1071564-hq.mp3"
if command -v ffmpeg >/dev/null 2>&1; then
  if curl -fsSL --retry 3 --retry-delay 3 --max-time 60 -A "$ANTHEM_UA" -o "$SCRATCH_DIR/gavel_src" "$GAVEL_URL" && [ -s "$SCRATCH_DIR/gavel_src" ]; then
    if ffmpeg -nostdin -loglevel error -y -i "$SCRATCH_DIR/gavel_src" -vn \
        -af "silenceremove=start_periods=1:start_threshold=-45dB,atrim=0:1.0,loudnorm=I=-14:TP=-1.5:LRA=7,afade=t=out:st=0.8:d=0.2" \
        -ar 44100 -ac 1 -b:a 128k "$SCRATCH_DIR/auction_gavel.mp3"; then
      got=$((got + 1))
    else
      missing+=("auction_gavel.mp3 (could not convert)")
    fi
  else
    missing+=("auction_gavel.mp3 (could not download)")
  fi
  rm -f "$SCRATCH_DIR/gavel_src"
else
  missing+=("auction_gavel.mp3 (ffmpeg is not available)")
fi

echo
echo "== Downloading the running calls (Yes! and No!) =="
# One recorded "Yes!" and one "No!" in the player's voice (the press conference's player voice, generated by the web app's press_tts_generate
# endpoint), at /_cdn/press/run_yes.mp3 and run_no.mp3, stored in the pack as run_yes.mp3 and run_no.mp3. RunScreens.kt plays them when you decide a run.
# The silence ElevenLabs leaves before and after is cut, so the call is heard the moment you swipe.
run_count=0
for id in run_yes run_no; do
  run_count=$((run_count + 1))
  fetch "$BASE_URL/_cdn/press/$id.mp3" "$SCRATCH_DIR/$id.mp3"
  if [ -f "$SCRATCH_DIR/$id.mp3" ] && command -v ffmpeg >/dev/null 2>&1; then
    if ffmpeg -nostdin -loglevel error -y -i "$SCRATCH_DIR/$id.mp3" -vn \
        -af "silenceremove=start_periods=1:start_threshold=-42dB:start_silence=0.03,areverse,silenceremove=start_periods=1:start_threshold=-42dB:start_silence=0.03,areverse" \
        -ar 44100 -ac 1 -b:a 96k "$SCRATCH_DIR/$id.trim.mp3" && [ -s "$SCRATCH_DIR/$id.trim.mp3" ]; then
      mv "$SCRATCH_DIR/$id.trim.mp3" "$SCRATCH_DIR/$id.mp3"
    else
      rm -f "$SCRATCH_DIR/$id.trim.mp3"
    fi
  fi
done
echo "Running calls listed: $run_count"

echo
echo "== Trimming the silence off the auctioneer's clips =="
# ElevenLabs leaves a short silence before and after every clip. A call is a run of clips, so those
# silences add up to long gaps and the voice trails behind the price on screen. Cut them, keeping 30 ms
# so word ends are not clipped. A clip that cannot be trimmed is kept as it was.
trimmed=0
if command -v ffmpeg >/dev/null 2>&1; then
  for f in "$SCRATCH_DIR"/au_*.mp3; do
    [ -f "$f" ] || continue
    if ffmpeg -nostdin -loglevel error -y -i "$f" -vn \
        -af "silenceremove=start_periods=1:start_threshold=-42dB:start_silence=0.03,areverse,silenceremove=start_periods=1:start_threshold=-42dB:start_silence=0.03,areverse" \
        -ar 44100 -ac 1 -b:a 96k "$f.trim.mp3" && [ -s "$f.trim.mp3" ]; then
      mv "$f.trim.mp3" "$f"
      trimmed=$((trimmed + 1))
    else
      rm -f "$f.trim.mp3"
    fi
  done
fi
echo "Auctioneer clips trimmed: $trimmed"

echo
echo "== Packing your own sounds from tools/user_sounds =="
# Each file, in any format, becomes us_<name>.mp3 (the name lower-cased, spaces to underscores), so a name can
# never clash with one of the game's own clips. mp3 files are copied as they are; anything else is converted.
user_count=0
HIGHLIGHT_BOOST_DB=6
if [ -d tools/user_sounds ]; then
  for src in tools/user_sounds/*; do
    [ -f "$src" ] || continue
    user_file="$(basename "$src")"
    case "$user_file" in README*|.*) continue ;; esac
    user_name="$(echo "${user_file%.*}" | tr 'A-Z ' 'a-z_' | tr -cd 'a-z0-9_')"
    user_dest="$SCRATCH_DIR/us_${user_name}.mp3"
    case "${user_file##*.}" in
      mp3|MP3)
        if cp "$src" "$user_dest"; then user_count=$((user_count + 1)); fi
        ;;
      *)
        if command -v ffmpeg >/dev/null 2>&1 \
            && ffmpeg -nostdin -loglevel error -y -i "$src" -vn -ar 44100 -b:a 128k "$user_dest" \
            && [ -s "$user_dest" ]; then
          user_count=$((user_count + 1))
        else
          rm -f "$user_dest"
          missing+=("us_${user_name}.mp3 (could not convert $user_file)")
        fi
        ;;
    esac
    # The sounds that must stand out (1, 2 or 3 runs, a four, a six, a bowled batter) are made louder: a boost in
    # decibels, with a limiter so a loud recording cannot distort. Change HIGHLIGHT_BOOST_DB to taste (0 = no boost).
    case "$user_name" in
      runs_1_2_3|four_runs|six_runs|bowled)
        if [ "$HIGHLIGHT_BOOST_DB" != "0" ] && [ -s "$user_dest" ] && command -v ffmpeg >/dev/null 2>&1 \
            && ffmpeg -nostdin -loglevel error -y -i "$user_dest" -vn -af "volume=${HIGHLIGHT_BOOST_DB}dB,alimiter=limit=0.95" -ar 44100 -b:a 128k "$SCRATCH_DIR/boost_tmp.m4a.mp3" \
            && [ -s "$SCRATCH_DIR/boost_tmp.m4a.mp3" ]; then
          mv "$SCRATCH_DIR/boost_tmp.m4a.mp3" "$user_dest"
        else
          rm -f "$SCRATCH_DIR/boost_tmp.m4a.mp3"
        fi
        ;;
    esac
  done
fi
echo "Your own sounds packed: $user_count"

# Patch 505: the on-field chatter recordings, in an archive of their own for the same reason as the others. They go straight
# into the pack, NOT through the commentary levelling or the commentary voice manifest: they were levelled once, offline, to
# -14 LUFS, and a second pass would move them. Their names all begin ch_, so they cannot collide with a commentary clip.
if ls tools/chatter_clips.b64.part* >/dev/null 2>&1; then
  echo "Decoding the chatter clips from tools/chatter_clips.b64.part*"
  if ! cat tools/chatter_clips.b64.part* | base64 -d > "$SCRATCH_DIR/.chatter.zip"; then
    echo "FAILED: could not decode the chatter archive. A part is missing or damaged." >&2
    rm -rf "$SCRATCH_DIR"
    exit 1
  fi
  if ! python3 - "$SCRATCH_DIR" <<'PYCHAT'
import os, sys, zipfile
dest = sys.argv[1]
with zipfile.ZipFile(os.path.join(dest, ".chatter.zip")) as z:
    bad = z.testzip()
    if bad:
        sys.exit("corrupt member in the chatter archive: " + bad)
    members = [n for n in z.namelist() if n.endswith(".mp3") and "/" not in n]
    z.extractall(dest, members=members)
    print("unpacked " + str(len(members)) + " chatter clips")
PYCHAT
  then
    echo "FAILED: the chatter archive is not a readable zip." >&2
    rm -rf "$SCRATCH_DIR"
    exit 1
  fi
  rm -f "$SCRATCH_DIR/.chatter.zip"
  # Patch 512: the six ch_reaction_* recordings are dropped on the way into the pack. They were made as the commentary box reacting to a sledge,
  # but they are one voice in the wrong register and Gurshan rejected them on 19 December ("wrong voice and pitch"); the sledge page now plays the
  # three sledge_* commentary lines instead. Dropping them here keeps them out of the pack without resending a 15 MB chatter archive.
  rm -f "$SCRATCH_DIR"/ch_reaction_*.mp3
fi

fetched_files=$(find "$SCRATCH_DIR" -type f -name '*.mp3' | wc -l)
if [ "$fetched_files" -eq 0 ]; then
  echo "Nothing was fetched: is $BASE_URL reachable? Leaving existing files untouched." >&2
  rm -rf "$SCRATCH_DIR"
  exit 1
fi

echo
echo "== Packing $fetched_files files into $OUT_FILE =="
python3 - "$SCRATCH_DIR" "$OUT_FILE.plain" << 'PY'
import json, os, struct, sys
scratch, out_path = sys.argv[1], sys.argv[2]
names = sorted(os.listdir(scratch))
index = {}
payload = bytearray()
for name in names:
    with open(os.path.join(scratch, name), "rb") as f:
        data = f.read()
    index[name] = {"offset": len(payload), "length": len(data)}
    payload += data
index_bytes = json.dumps(index).encode("utf-8")
with open(out_path, "wb") as f:
    f.write(struct.pack(">I", len(index_bytes)))
    f.write(index_bytes)
    f.write(payload)
print(f"packed {len(names)} files, {len(payload)} bytes payload, {len(index_bytes)} bytes index")
PY

if [ ! -s "$OUT_FILE.plain" ]; then
  echo "Packing produced nothing; leaving existing files untouched." >&2
  rm -rf "$SCRATCH_DIR"
  exit 1
fi

openssl enc -aes-256-cbc -K "$KEY_HEX" -iv "$IV_HEX" -nosalt -in "$OUT_FILE.plain" -out "$OUT_FILE"
rm -f "$OUT_FILE.plain"
rm -rf "$SCRATCH_DIR"

# Superseded by the single pack above: removing these here is what makes
# the workflow's next commit actually delete them from the repository.
find app/src/main/res/raw -maxdepth 1 -name '*.mp3' -delete 2>/dev/null || true
# Superseded by the single pack above: emptied here (not removed outright)
# because the workflow's own commit step does `git add .../commentary`
# unconditionally -- a missing directory makes that pathspec fail under
# bash's default -e, aborting the whole step before it even gets to
# checking whether there's anything to commit. An existing, empty
# directory lets that git add succeed (adding nothing) either way.
mkdir -p "$OLD_CLIP_DIR"
find "$OLD_CLIP_DIR" -mindepth 1 -delete

um_downloaded=$((um_total - um_replaced)); [ "$um_downloaded" -lt 0 ] && um_downloaded=0
tu_downloaded=$((tu_total - tu_replaced)); [ "$tu_downloaded" -lt 0 ] && tu_downloaded=0
dr_downloaded=$((dr_total - dr_replaced)); [ "$dr_downloaded" -lt 0 ] && dr_downloaded=0
press_downloaded=$((press_count - press_replaced)); [ "$press_downloaded" -lt 0 ] && press_downloaded=0
toss_downloaded=$((toss_count - toss_replaced)); [ "$toss_downloaded" -lt 0 ] && toss_downloaded=0
exc_archive=$((excited_done - ovr_exc)); [ "$exc_archive" -lt 0 ] && exc_archive=0
calm_archive=$((calm_done - ovr_calm)); [ "$calm_archive" -lt 0 ] && calm_archive=0

{
  echo "Audio fetch report"
  echo "Source: $BASE_URL"
  echo "Sound recordings expected: 13"
  echo "Commentary clips referenced by CommentaryLibrary.kt: $clip_count"
  echo "Commentary clips unpacked from the shipped archive: $((calm_done + excited_done)) (calm $calm_done at ${CALM_LUFS} LUFS, excited $excited_done at ${EXCITED_LUFS} LUFS)"
  echo "Commentary clips replaced from tools/commentary_overrides: $override_done"
  echo "Umpire clips replaced from tools/umpire_overrides: $umpire_replaced"
  echo "Press clips replaced from tools/press_overrides: $press_replaced"
  echo "Toss clips replaced from tools/toss_overrides: $toss_replaced"
  echo "Sound effects replaced from tools/sfx_overrides: $sfx_replaced"
  echo "Voice families, clips from the override folder / from the shipped source:"
  echo "  commentary excited: $ovr_exc / $exc_archive"
  echo "  commentary calm: $ovr_calm / $calm_archive"
  echo "  field umpire: $um_replaced / $um_downloaded"
  echo "  third umpire: $tu_replaced / $tu_downloaded"
  echo "  director: $dr_replaced / $dr_downloaded"
  echo "  press conference: $press_replaced / $press_downloaded"
  echo "  toss presentation: $toss_replaced / $toss_downloaded"
  echo "National anthems listed in Anthems.kt: $anthem_count"
  echo "Files packed into $OUT_FILE this run: $fetched_files"
  echo "Packed file size: $(wc -c < "$OUT_FILE") bytes"
  echo "Pack built: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  # Patch 413: the pack's own fingerprint, so the report says which pack it is about and the app can refuse a date that
  # belongs to another one. Twelve characters, the same twelve app/build.gradle.kts stamps into the build.
  echo "Pack fingerprint: $(sha256sum "$OUT_FILE" | cut -c1-12)"
  echo "Commentary clips taken from the shipped archive: $clip_count (the host is not a source for commentary)"
  echo "Commentary clips checked against the manifest of converted clips: $clip_count, all the converted recording"
  echo "Not available on the web app (skipped): ${#missing[@]}"
  for name in "${missing[@]}"; do echo "  $name"; done
} > "$REPORT"

cat "$REPORT"

# A voice family that ships with the repository has to reach the pack. If the override
# folder holds files for a family and fewer than that many were decoded over the
# downloads, the web app's ElevenLabs voice is in the pack instead, and a green run
# would say nothing about it. So the run fails here rather than reporting success.
check_family() {
  family="$1"; files="$2"; reached="$3"
  if [ "$files" -gt 0 ] && [ "$reached" -ne "$files" ]; then
    echo "FAILED: $family has $files override files in the repository but $reached reached the pack." >&2
    return 1
  fi
  return 0
}

family_fail=0
check_family "the commentary voices" "$(find tools/commentary_overrides -maxdepth 1 -name '*.b64' 2>/dev/null | wc -l)" "$override_done" || family_fail=1
check_family "the field umpire" "$(find tools/umpire_overrides -maxdepth 1 -name 'um_*.mp3.b64' 2>/dev/null | wc -l)" "$um_replaced" || family_fail=1
check_family "the third umpire" "$(find tools/umpire_overrides -maxdepth 1 -name 'tu_*.mp3.b64' 2>/dev/null | wc -l)" "$tu_replaced" || family_fail=1
check_family "the director" "$(find tools/umpire_overrides -maxdepth 1 -name 'dr_*.mp3.b64' 2>/dev/null | wc -l)" "$dr_replaced" || family_fail=1
check_family "the press conference" "$(find tools/press_overrides -maxdepth 1 -name 'pq_*.mp3.b64' 2>/dev/null | wc -l)" "$press_replaced" || family_fail=1
check_family "the toss presentation" "$(find tools/toss_overrides -maxdepth 1 -name 'toss_*.mp3.b64' 2>/dev/null | wc -l)" "$toss_replaced" || family_fail=1

if [ "$family_fail" -ne 0 ]; then
  echo "FAILED: refusing to report a successful audio run. A voice family that ships with the repository did not reach the pack, so the web app's own voice would be used for it." >&2
  exit 1
fi

exit 0
