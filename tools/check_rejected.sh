#!/usr/bin/env bash
# Has this patch been refused before? Patch 326.
#
# The queue is shared: a patch that has already been refused once will be refused again, and it drags
# every other patch waiting behind it into the same refusal. So before a patch file goes into patches/,
# ask this script about it. It compares the bytes against everything in patches/rejected/ and against
# every content hash recorded in tools/patch_refusals.txt.
#
#   bash tools/check_rejected.sh /path/to/patch.json
#
# Exit 0: not refused before, safe to send. Exit 1: refused before, do not send it.
set -e

patch="$1"
if [ -z "$patch" ] || [ ! -f "$patch" ]; then
  echo "usage: bash tools/check_rejected.sh <patch.json>"
  exit 2
fi

hash=$(git hash-object "$patch")
name=$(sed -n 's/^[[:space:]]*"name"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$patch" | head -n 1)
found=0

shopt -s nullglob
for f in patches/rejected/*.json; do
  if [ "$(git hash-object "$f")" = "$hash" ]; then
    echo "REFUSED BEFORE, byte for byte: $f"
    found=1
  fi
done
shopt -u nullglob

if [ -f tools/patch_refusals.txt ] && grep -q "content-hash=$hash" tools/patch_refusals.txt; then
  echo "Also named in tools/patch_refusals.txt as refused: $hash"
  found=1
fi

if [ "$found" = "0" ]; then
  echo "Not refused before: ${name:-unknown} (hash $hash). Safe to send."
  exit 0
fi

echo "Do not send this patch. Fix the cause, then send the fixed patch."
exit 1
