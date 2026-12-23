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
# Patch 326: an append-only record of every refusal. tools/patch_report.txt is overwritten by every patch
# run, so the compiler's words for a refusal only survived until the next patch was pushed - the errors
# behind the seed-seam refusals were gone before anyone could read them. This file is only ever appended
# to, and it carries the content hash of each refused patch, so the same bytes cannot be re-sent unnoticed.
REFUSALS=tools/patch_refusals.txt

echo "REJECT: restoring the working tree"
git checkout -- .
git clean -fdq patches/applied 2>/dev/null || true
mkdir -p patches/rejected

shopt -s nullglob
moved=0
: > /tmp/refused_list.txt
: > /tmp/refused_writes.txt
for f in patches/*.json; do
  # Patch 326: remember what the file was before it moves, so the record can say exactly what was refused.
  refused_hash=$(git hash-object "$f")
  refused_name=$(sed -n 's/^[[:space:]]*"name"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$f" | head -n 1)
  echo "$(basename "$f") $refused_hash ${refused_name:-unknown}" >> /tmp/refused_list.txt
  # Patch 622: a refused patch that writes a new file leaves that file in the tree. `git checkout -- .` puts back what
  # git tracks and cleans patches/applied, and neither of those removes a file that was never committed. Those files
  # then went into this very commit and main stopped compiling - one refusal shipped a Terms.kt with no imports on it.
  # So each patch's own write operations are read here, before the file moves, and the paths are kept for the cleanup
  # below. Read out of the patch, never guessed, and never a broad clean.
  if [ -f "$f" ]; then
    node -e 'try{const p=JSON.parse(require("fs").readFileSync(process.argv[1],"utf8"));for(const o of (p.ops||[])){if(o&&o.op==="write"&&typeof o.file==="string"&&o.file.trim()!=="")console.log(o.file);}}catch(e){}' "$f" >> /tmp/refused_writes.txt 2>/dev/null || true
  fi
  dest="patches/rejected/$(basename "$f")"
  if [ -e "$dest" ]; then dest="${dest%.json}-$(date -u +%Y%m%dT%H%M%SZ).json"; fi
  git mv "$f" "$dest"
  echo "REJECT: $f -> $dest"
  moved=$((moved + 1))
done
shopt -u nullglob

# Patch 622: remove exactly the files the refused patches wrote, and only the ones git does not track - a tracked file
# has already been put back by `git checkout -- .`. No broad `git clean`: that would also delete a runner's own scratch
# files, and a clean that deletes the wrong thing is a worse bug than the one being fixed here.
if [ -s /tmp/refused_writes.txt ]; then
  while IFS= read -r written; do
    [ -z "$written" ] && continue
    case "$written" in
      /*|*..*) echo "REJECT: not touching $written - a path outside the repository"; continue ;;
    esac
    if git ls-files --error-unmatch -- "$written" >/dev/null 2>&1; then
      continue
    fi
    if [ -e "$written" ]; then
      rm -f "$written" && echo "REJECT: removed $written, which the refused patch wrote and git does not track"
    fi
  done < /tmp/refused_writes.txt
fi

{
  echo
  echo "Timestamp (UTC): $(date -u +'%Y-%m-%dT%H:%M:%SZ')"
  echo "Result: REFUSED BY THE COMPILE GATE - the patch applied but the result did not pass the checks."
  echo "One of two things happened, and the lines below say which: it did not compile, or the online match"
  echo "machine did not play a match to the end."
  echo "Nothing that runs has changed. The patch file(s) are in patches/rejected/."
  echo "The same words are appended, and never overwritten, in tools/patch_refusals.txt."
  echo "The errors, pulled out of the log:"
  echo "-----"
  if [ -s "$LOG" ]; then
    grep -aE '(^|[[:space:]])e: |(^|[[:space:]])error: |AssertionError|FAILED|Exception' "$LOG" | head -n 100 || true
    if ! grep -qaE '(^|[[:space:]])e: |(^|[[:space:]])error: ' "$LOG"; then
      echo "(the log has no e: or error: lines - the raw end below is all there is)"
    fi
  else
    echo "(the compiler left no log)"
  fi
  echo "-----"
  echo "The raw end of the log, as it came out:"
  echo "-----"
  if [ -s "$LOG" ]; then tail -n 120 "$LOG"; else echo "(the compiler left no log)"; fi
  echo "-----"
} >> "$REPORT"

# Patch 326: the same record, appended and never rewritten. This is the copy that is still readable after
# the next patch run has replaced tools/patch_report.txt.
{
  echo
  echo "==== REFUSAL $(date -u +%Y-%m-%dT%H:%M:%SZ) run ${GITHUB_RUN_ID:-local} ===="
  echo "Nothing that runs was committed. These patch files moved to patches/rejected/:"
  if [ -s /tmp/refused_list.txt ]; then
    while read -r refused_file refused_hash refused_name; do
      echo "  $refused_file  name=\"$refused_name\"  content-hash=$refused_hash"
    done < /tmp/refused_list.txt
  else
    echo "  (no patch files were waiting)"
  fi
  echo "The errors, pulled out of the log:"
  echo "-----"
  if [ -s "$LOG" ]; then
    grep -aE '(^|[[:space:]])e: |(^|[[:space:]])error: |AssertionError|FAILED|Exception' "$LOG" | head -n 100 || true
    if ! grep -qaE '(^|[[:space:]])e: |(^|[[:space:]])error: ' "$LOG"; then
      echo "(the log has no e: or error: lines - the raw end below is all there is)"
    fi
  else
    echo "(the compiler left no log)"
  fi
  echo "-----"
  echo "The raw end of the log, as it came out:"
  echo "-----"
  if [ -s "$LOG" ]; then tail -n 200 "$LOG"; else echo "(the compiler left no log)"; fi
  echo "-----"
  echo "Before sending any patch again, run tools/check_rejected.sh on it."
} >> "$REFUSALS"

# Patch 622: stage only what this script is allowed to change. `git add -A` staged whatever else was lying in the tree,
# which is how the refused patches' new files ended up in a refusal commit.
git add -A patches tools
if git diff --cached --quiet; then
  echo "REJECT: nothing to record ($moved patch file(s) moved, no report change)."
  exit 0
fi

git -c user.name="github-actions[bot]" -c user.email="github-actions[bot]@users.noreply.github.com" \
  commit -m "Compile gate: the patch did not compile, so it was refused [skip ci]"

for i in 1 2 3 4 5; do
  if git push; then
    echo "REJECT: recorded on main, in tools/patch_refusals.txt and tools/patch_report.txt"
    exit 0
  fi
  git fetch -q origin main
  git rebase origin/main || true
  sleep $((i * 3))
done

# Patch 339: if it cannot be committed, it must still be readable. Printing it puts it in this run's own log, which is
# the one place a failure always survives.
echo "REJECT: could not push the refusal after 5 attempts. Printing it here so it is in this run's log."
echo "----- the refusal that could not be committed -----"
tail -n 120 "$REFUSALS"
echo "----- end of the refusal that could not be committed -----"
exit 1
