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
echo "== Downloading commentary clips =="
clip_paths=$(grep -o '/_cdn/commentary/[A-Za-z0-9_.-]*\.mp3' "$LIBRARY" | sort -u)
clip_count=0
for path in $clip_paths; do
  clip_count=$((clip_count + 1))
  fetch "$BASE_URL$path" "$SCRATCH_DIR/$(basename "$path")"
done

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
if command -v python3 >/dev/null 2>&1 && [ -f tools/umpire_clip_ids.py ]; then
  for id in $(python3 tools/umpire_clip_ids.py); do
    umpire_count=$((umpire_count + 1))
    fetch "$BASE_URL/_cdn/umpire/$id.mp3" "$SCRATCH_DIR/$id.mp3"
  done
  echo "Umpire clips listed: $umpire_count"
else
  echo "python3 or tools/umpire_clip_ids.py not found; skipping the umpires' voices."
fi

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

{
  echo "Audio fetch report"
  echo "Source: $BASE_URL"
  echo "Sound recordings expected: 13"
  echo "Commentary clips referenced by CommentaryLibrary.kt: $clip_count"
  echo "National anthems listed in Anthems.kt: $anthem_count"
  echo "Files packed into $OUT_FILE this run: $fetched_files"
  echo "Packed file size: $(wc -c < "$OUT_FILE") bytes"
  echo "Not available on the web app (skipped): ${#missing[@]}"
  for name in "${missing[@]}"; do echo "  $name"; done
} > "$REPORT"

cat "$REPORT"
exit 0
