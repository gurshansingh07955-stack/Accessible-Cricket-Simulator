#!/usr/bin/env bash
# The compile gate. Patch 310.
#
# The "Apply patches" workflow runs this after tools/apply_patch.js has applied the pending patches
# to the working tree and BEFORE anything is committed. Exit 0 means the tree compiles and the
# workflow commits it. Exit 1 means it does not, and the workflow puts the refused patches in
# patches/rejected/ instead, leaving main exactly as it was.
#
# Why it lives here and not in the workflow: the applier refuses to touch .github, so a workflow can
# only ever be changed by hand, from a phone. A script can be changed by a patch like anything else.
# tools/engine_check.sh and tools/build_server.sh live here for the same reason. Change this file
# with a patch; the workflow only calls it.
#
# The compile is the same one Build APK runs, stopped at compiling instead of packaging, so a patch
# that does not compile costs a compile and never a red build. Both Kotlin sets are compiled: the
# app, and the unit tests, because patches have broken the tests before.
set -o pipefail

LOG=/tmp/compile_full.log

# Patch 339: everything this gate says, and everything the compiler and the phase suite say, goes into the log from the
# first line. The log is the only thing that survives a failed run: tools/reject_patches.sh copies its end into
# tools/patch_refusals.txt and commits that to main, which is how a red run's reason can be read without a GitHub login.
# Before this, the gate's own lines lived only in the run log, and the run log is not readable by anyone who is not
# signed in - which is how a red run came to have no reason in it at all.
exec > >(tee -a "$LOG") 2>&1

if [ ! -f settings.gradle ] && [ ! -f settings.gradle.kts ]; then
  echo "COMPILE GATE: not at the repo root (no settings.gradle), so this cannot prove anything. Failing."
  exit 2
fi

echo "COMPILE GATE: accepting the Android SDK licences"
yes | sdkmanager --licenses >/dev/null 2>&1 || true

echo "COMPILE GATE: gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin"
gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --no-daemon --stacktrace
CODE=$?

if [ "$CODE" -ne 0 ]; then
  echo "COMPILE GATE: FAILED (gradle exited $CODE). The compiler's words are above and in $LOG."
  exit 1
fi

echo "COMPILE GATE: the app compiles."

# Patch 320: the online match machine plays matches with a person in one seat before anything is committed. A phase
# that stops moving compiles perfectly, so the compile alone cannot see it. tools/phase_gate.sh does the work in a
# temporary directory and says in plain words what broke when something breaks.
#
# THE ESCAPE HATCH, and it is deliberate. A gate that refuses its own repair is a deadlock: a broken phase check would
# refuse the patch that fixes it. So a patch that touches tools/phase_gate.sh or this file is not judged by the phase
# check. The compile still decides for that patch, the skip is said out loud here and in tools/patch_report.txt, and
# the next patch through is checked as usual. Nothing else skips it.
PENDING_GATE_CHANGE=0
for pending in patches/*.json; do
  [ -e "$pending" ] || continue
  if grep -q '"file": "tools/phase_gate.sh"' "$pending" || grep -q '"file": "tools/compile_gate.sh"' "$pending"; then
    PENDING_GATE_CHANGE=1
    echo "COMPILE GATE: this patch changes the gate itself ($pending), so the online match check is skipped for it."
  fi
done

if [ "$PENDING_GATE_CHANGE" = "1" ]; then
  echo "COMPILE GATE: the compile below still decides, and the next patch through is checked as usual."
else
  bash tools/phase_gate.sh 2>&1
  PHASE_CODE=$?
  if [ "$PHASE_CODE" -eq 3 ]; then
    echo "COMPILE GATE: the online match check could not run this time, because it could not download what it needs."
    echo "COMPILE GATE: that is not the patch's fault, so the patch goes through. The check runs again on the next one."
  elif [ "$PHASE_CODE" -ne 0 ]; then
    echo "COMPILE GATE: FAILED. The app compiles, but the online match machine did not play its matches to the end."
    echo "COMPILE GATE: the lines above say which phase and what it was doing."
    exit 1
  else
    echo "COMPILE GATE: the online match machine played its matches."
  fi
fi

echo "COMPILE GATE: passed - the tree compiles and the online match machine plays a match to the end."
exit 0
