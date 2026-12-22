#!/usr/bin/env bash
# Patch 535: builds the Hindi commentary pack from a directory of clips.
#
#   bash tools/hindi_pack_build.sh <clip directory> <version> [output directory]
#
# WHAT IT READS. A directory of files named <id>.opus, one per clip, with the ids the game asks for
# (dot_1_excited.opus, title_king_calm.opus, ...). It does not care where they came from or how they were encoded, which is
# the point: a new set of lines is a rebuild of the pack and not a code change. tools/expected-ids.tsv, when present, is
# used as a checklist and a clip that the game asks for and the directory does not hold is named and fails the run.
#
# WHAT IT WRITES. One encrypted file, hindi_<version>.bin, in exactly the container AudioPack already uses:
#
#   bytes 0-3   the index length, big-endian
#   then        the index, UTF-8 JSON: { "<id>.opus": { "offset": N, "length": M }, ... } plus "pack", "version", "built"
#   then        the payload, with every offset counted from the end of the index
#
# and the whole file encrypted with AES-256-CBC, no salt, using the pair in app/build.gradle.kts (HINDI_PACK_KEY_HEX and
# HINDI_PACK_IV_HEX). Those two are read out of the Gradle file rather than repeated here, so the builder and the app can
# never disagree about the key. They are a speed bump and not secrecy: both are checked into a public repository.
#
# It also prints the manifest for docs/hindi-pack.json: the version, the byte count, the sha256 and the URL to put the file
# behind. The sha256 is of the encrypted file as written, which is what the app hashes while downloading.

set -u

# Paths are worked out from where this script lives, so it runs from anywhere.
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CLIP_DIR="${1:-}"
VERSION="${2:-}"
OUT_DIR="${3:-$REPO_ROOT/tools/hindi_pack_out}"

if [ -z "$CLIP_DIR" ] || [ -z "$VERSION" ]; then
  echo "usage: bash tools/hindi_pack_build.sh <clip directory> <version> [output directory]" >&2
  exit 2
fi
if ! [[ "$VERSION" =~ ^[0-9]+$ ]] || [ "$VERSION" -le 0 ]; then
  echo "FAILED: the version must be a positive whole number, and it is what the app compares before replacing a pack." >&2
  exit 2
fi
if [ ! -d "$CLIP_DIR" ]; then
  echo "FAILED: $CLIP_DIR is not a directory." >&2
  exit 2
fi

GRADLE="$REPO_ROOT/app/build.gradle.kts"
KEY_HEX=$(grep -A2 'HINDI_PACK_KEY_HEX' "$GRADLE" | grep -o '"[0-9a-f]\{64\}"' | head -1 | tr -d '"')
IV_HEX=$(grep -A2 'HINDI_PACK_IV_HEX' "$GRADLE" | grep -o '"[0-9a-f]\{32\}"' | head -1 | tr -d '"')
if [ -z "$KEY_HEX" ] || [ -z "$IV_HEX" ]; then
  echo "FAILED: could not read the pack key and IV out of $GRADLE." >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
PLAIN="$OUT_DIR/hindi_$VERSION.plain"
OUT="$OUT_DIR/hindi_$VERSION.bin"
rm -f "$PLAIN" "$OUT" "$OUT.part"

if ! python3 - "$CLIP_DIR" "$VERSION" "$PLAIN" <<'PY'
import json, os, sys, time
clip_dir, version, plain = sys.argv[1], int(sys.argv[2]), sys.argv[3]
names = sorted(n for n in os.listdir(clip_dir) if n.endswith(".opus") and os.path.isfile(os.path.join(clip_dir, n)))
if not names:
    raise SystemExit("FAILED: no .opus clips in " + clip_dir)
sizes = {n: os.path.getsize(os.path.join(clip_dir, n)) for n in names}
small = [n for n, s in sizes.items() if s == 0]
if small:
    raise SystemExit("FAILED: these clips are empty: " + ", ".join(small))
index = {"pack": "hindi", "version": version, "built": time.strftime("%Y-%m-%d")}
offset = 0
for n in names:
    index[n] = {"offset": offset, "length": sizes[n]}
    offset += sizes[n]
blob = json.dumps(index, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
with open(plain, "wb") as out:
    out.write(len(blob).to_bytes(4, "big"))
    out.write(blob)
    for n in names:
        with open(os.path.join(clip_dir, n), "rb") as f:
            while True:
                chunk = f.read(1 << 20)
                if not chunk:
                    break
                out.write(chunk)
print("clips: %d, payload: %d bytes, index: %d bytes" % (len(names), offset, len(blob)))

# The checklist, when the repository carries one: every id the game asks for must be in the pack.
checklist = os.path.join(os.path.dirname(plain), "..", "expected-ids.tsv")
checklist = os.path.normpath(checklist)
if not os.path.isfile(checklist):
    checklist = "expected-ids.tsv"
if os.path.isfile(checklist):
    want = [l.split("\t")[0] + ".opus" for l in open(checklist, encoding="utf-8").read().split("\n") if l.strip()]
    missing = [w for w in want if w not in sizes]
    if missing:
        raise SystemExit("FAILED: the game asks for %d clips this directory does not hold, e.g. %s"
                         % (len(missing), ", ".join(missing[:8])))
    print("checklist: all %d ids the game asks for are present" % len(want))
else:
    print("checklist: expected-ids.tsv not found, so the id set was not checked")
PY
then
  echo "FAILED: the pack was not built; the reason is above." >&2
  rm -f "$PLAIN"
  exit 1
fi

if [ ! -s "$PLAIN" ]; then
  echo "FAILED: the plain pack was not written." >&2
  exit 1
fi

openssl enc -aes-256-cbc -K "$KEY_HEX" -iv "$IV_HEX" -nosalt -in "$PLAIN" -out "$OUT.part" || {
  echo "FAILED: openssl could not encrypt the pack." >&2
  exit 1
}
mv "$OUT.part" "$OUT"
rm -f "$PLAIN"

BYTES=$(wc -c < "$OUT" | tr -d ' ')
SHA=$(sha256sum "$OUT" | cut -d' ' -f1)
echo "wrote $OUT ($BYTES bytes)"
echo "sha256 $SHA"
echo
echo "manifest for docs/hindi-pack.json (replace the url with wherever the file is published):"
cat <<JSON
{ "version": $VERSION, "bytes": $BYTES, "sha256": "$SHA",
  "url": "https://github.com/gurshansingh07955-stack/Accessible-Cricket-Simulator/releases/download/hindi-pack-$VERSION/hindi_$VERSION.bin" }
JSON
