#!/usr/bin/env bash
# What happens when a patch applies cleanly but the result does not compile. Patch 310.
#
# A runner's working tree is thrown away when the run ends, so a refused patch left in patches/
# would be re-applied and refused again on every future push, wedging the queue behind it. So the
# refusal is recorded on main instead: the tree is restored to what is committed, the refused patch
# files move to patches/rejected/, and the compiler's last words go into tools/patch_report.txt.
# The commit is marked [skip ci] and does not start Build APK, because nothing that runs changed.
set -e

LOG=/tmp/compile_full.log
REPORT=tools/patch_report.txt

echo "REJECT: restoring the working tree"
git checkout -- .
git clean -fdq patches/applied 2>/dev/null || true
mkdir -p patches/rejected

shopt -s nullglob
moved=0
for f in patches/*.json; do
  dest="patches/rejected/$(basename "$f")"
  if [ -e "$dest" ]; then dest="${dest%.json}-$(date -u +%Y%m%dT%H%M%SZ).json"; fi
  git mv "$f" "$dest"
  echo "REJECT: $f -> $dest"
  moved=$((moved + 1))
done
shopt -u nullglob

{
  echo
  echo "Timestamp (UTC): $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "Result: REFUSED BY THE COMPILE GATE - the patch applied but the result did not pass the checks."
  echo "One of two things happened, and the lines below say which: it did not compile, or the online match"
  echo "machine did not play a match to the end."
  echo "Nothing that runs has changed. The patch file(s) are in patches/rejected/."
  echo "The compiler's last words:"
  echo "-----"
  if [ -s "$LOG" ]; then tail -n 120 "$LOG"; else echo "(the compiler left no log)"; fi
  echo "-----"
} >> "$REPORT"

git add -A
if git diff --cached --quiet; then
  echo "REJECT: nothing to record ($moved patch file(s) moved, no report change)."
  exit 0
fi

git -c user.name="github-actions[bot]" -c user.email="github-actions[bot]@users.noreply.github.com" \
  commit -m "Compile gate: the patch did not compile, so it was refused [skip ci]"

for i in 1 2 3 4 5; do
  if git push; then echo "REJECT: recorded on main"; exit 0; fi
  git fetch -q origin main
  git rebase origin/main || true
  sleep $((i * 3))
done

echo "REJECT: could not push the refusal after 5 attempts."
exit 1
