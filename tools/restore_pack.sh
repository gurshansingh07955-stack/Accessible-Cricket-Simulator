#!/bin/sh
# Patch 406: puts back the audio pack that was in the build before the rebuild of 14 December 2026.
#
# Why this is a script and not a patch: the pack is an 83.6 MB encrypted binary, and a patch is an issue body, which GitHub
# caps at 65,536 characters. Git already holds both versions of the file, so the way back is to take the old one out of
# history, and that needs a command to run inside the build. This is that command. tools/compile_gate.sh calls it once.
#
# The commit is the one before the rebuild: de67c52d, the parent of the commit that added the new pack. The size it must come
# back as, 83,609,344 bytes, is the size of the pack that was in the build before today.
#
# Nothing here can fail a build. Every path out is exit 0, and the line that calls it in the gate is followed by "|| true".
set -u

SHA=de67c52df5d00031f5de8240cb236ce3081e875e
WANT=83609344
FILE=app/src/main/res/raw/audio_pack.bin
MARK=tools/.pack_restored

if [ -f "$MARK" ]; then
  echo "pack restore: already done, nothing to do"
  exit 0
fi

if [ -f "$FILE" ] && [ "$(wc -c < "$FILE" | tr -d ' ')" = "$WANT" ]; then
  echo "pack restore: the old pack is already in place"
  : > "$MARK"
  exit 0
fi

echo "pack restore: fetching $SHA"
if ! git fetch --depth=1 origin "$SHA"; then
  echo "pack restore: could not fetch the old commit, leaving the pack as it is"
  exit 0
fi

if ! git checkout FETCH_HEAD -- "$FILE"; then
  echo "pack restore: could not check the old pack out, leaving it as it is"
  exit 0
fi

GOT=$(wc -c < "$FILE" | tr -d ' ')
if [ "$GOT" = "$WANT" ]; then
  echo "pack restore: restored the old pack, $GOT bytes"
  : > "$MARK"
else
  echo "pack restore: the file came back as $GOT bytes, not $WANT, so it is not the pack that was asked for"
fi
exit 0
