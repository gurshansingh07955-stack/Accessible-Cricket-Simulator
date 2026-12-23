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

# Patch 406 put the audio pack back to the one from before the rebuild of 14 December 2026 by taking it
# out of git history (tools/restore_pack.sh). That was a stopgap while we worked out which set of voices
# was the right one, and the answer is in: the shipped archive is, and the pack is now rebuilt from it by
# tools/fetch_audio.sh, which checks every clip against tools/commentary_voice_manifest.txt. The stopgap,
# its marker and this call are gone. A rollback left lying in the gate is how the same bug comes back a
# third time: it silently replaced whatever the fetch had just built with a three-day-old file.

# Patch 337: pay only for what the run actually changed. A patch that writes a patch file or a document has nothing to
# compile and nothing to test; a patch that touches only the app's own screens cannot change anything the phase suite
# runs. So the gate asks git what changed, and asks tools/build_server.sh which files the suite compiles - one list,
# used by the suite and by this gate, so the two cannot drift apart.
report_line() {
  echo "$1"
  echo "$1" >> tools/patch_report.txt
}
CHANGED=$( { git diff --name-only HEAD; git status --porcelain | awk '{print $NF}'; } 2>/dev/null | sort -u )
NEEDS_COMPILE=0
NEEDS_PHASE=0
CHANGED_SCRIPT=0
CHANGED_SMOKE=0
PHASE_SET=$(bash tools/build_server.sh --list 2>/dev/null || true)
if [ -z "$PHASE_SET" ]; then
  report_line "COMPILE GATE: could not get the list of files the phase suite compiles, so the suite will run rather than be skipped."
  NEEDS_PHASE=1
fi
for changed in $CHANGED; do
  case "$changed" in
    app/*|build.gradle.kts|settings.gradle.kts|gradle.properties) NEEDS_COMPILE=1 ;;
  esac
  case "$changed" in
    tools/*.sh) CHANGED_SCRIPT=1 ;;
  esac
  case "$changed" in
    tools/build_server.sh|tools/phase_gate.sh|tools/compile_gate.sh|tools/engine_exclude.txt|tools/server/*|tools/server_test/*) NEEDS_PHASE=1 ;;
  esac
  # Patch 607: a patch that touches the smoke program is a patch about the engine, so the phase suite runs for it too.
  case "$changed" in
    tools/engine_smoke/*) NEEDS_PHASE=1; CHANGED_SMOKE=1 ;;
  esac
  if printf '%s\n' "$PHASE_SET" | grep -qxF "$changed"; then NEEDS_PHASE=1; fi
done
# A patch may demand the phase suite whatever it touches.
for applied in $(git status --porcelain patches/applied 2>/dev/null | awk '{print $NF}'); do
  if grep -q '"runPhaseCheck"[[:space:]]*:[[:space:]]*true' "$applied" 2>/dev/null; then NEEDS_PHASE=1; fi
done
report_line "COMPILE GATE: this run changed $(printf '%s' "$CHANGED" | wc -w) file(s); compile=$NEEDS_COMPILE, phase suite=$NEEDS_PHASE."
# A shell script the gate depends on must at least parse before it is committed.
if [ "$CHANGED_SCRIPT" = "1" ]; then
  for script in tools/*.sh; do
    if ! bash -n "$script"; then
      echo "COMPILE GATE: FAILED. $script does not parse as a shell script."
      exit 1
    fi
  done
  echo "COMPILE GATE: every tools script parses."
fi

if [ ! -f settings.gradle ] && [ ! -f settings.gradle.kts ]; then
  echo "COMPILE GATE: not at the repo root (no settings.gradle), so this cannot prove anything. Failing."
  exit 2
fi

if [ "$NEEDS_COMPILE" = "1" ]; then
  echo "COMPILE GATE: accepting the Android SDK licences"
  yes | sdkmanager --licenses >/dev/null 2>&1 || true

  echo "COMPILE GATE: gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:testDebugUnitTest"
  gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:testDebugUnitTest --no-daemon --stacktrace
  CODE=$?

  if [ "$CODE" -ne 0 ]; then
    echo "COMPILE GATE: FAILED (gradle exited $CODE). The compiler's or the tests' words are above and in $LOG."
    # Patch 624: a unit test that fails must say which test it was and what it said, not only that gradle was unhappy.
    TESTS_FAILED=0
    for test_report in app/build/test-results/testDebugUnitTest/*.xml; do
      [ -e "$test_report" ] || continue
      if grep -q -e '<failure' -e '<error' "$test_report" 2>/dev/null; then
        TESTS_FAILED=1
        echo "COMPILE GATE: the tests that failed in $(basename "$test_report"):"
        python3 -c 'import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for case in root.iter("testcase"):
    for bad in list(case.findall("failure")) + list(case.findall("error")):
        print("  FAILED " + str(case.get("classname")) + "." + str(case.get("name")))
        for line in ((bad.get("message") or "").strip().splitlines())[:8]:
            print("    " + line)' "$test_report"
      fi
    done
    if [ "$TESTS_FAILED" = "1" ]; then
      report_line "TESTS: FAILED - the app's unit tests do not pass on this tree. The failing tests and what they said are above."
    else
      report_line "COMPILE: FAILED - gradle exited $CODE and no unit-test report names a failing test."
    fi
    exit 1
  fi

  echo "COMPILE GATE: the app compiles and its unit tests pass."
  report_line "COMPILE: run - the app's own sources or its gradle files changed in this run."
  report_line "TESTS: run - the app's unit tests all passed."
else
  report_line "COMPILE: skipped - nothing the app compiles was touched in this run."
fi

# Patch 607: the smoke program is the only thing that proves an engine change, and nothing in this gate ever built it.
# A patch could therefore break it while every gate stayed green, and one did: 602 shipped a missing import and
# tools/engine_smoke stopped compiling, unnoticed, until it was found by hand. A patch that touches the smoke now builds
# the engine and the smoke here, with the same files and the same command tools/engine_check.sh uses, and fails this gate
# with the compiler's own words if either one does not compile. Every other patch is untouched by this block.
if [ "$CHANGED_SMOKE" = "1" ]; then
  echo "SMOKE GATE: a patch touched tools/engine_smoke, so the engine and the smoke program are built here."
  curl -fsSL -o kotlinc.zip https://github.com/JetBrains/kotlin/releases/download/v1.9.24/kotlin-compiler-1.9.24.zip && unzip -q kotlinc.zip
  curl -fsSL -o gson.jar https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
  B=app/src/main/java/com/cricketsim
  find $B/logic -name '*.kt' | sort > all.txt
  for f in ui/match/MatchSimulation.kt ui/match/AiSituation.kt audio/UmpireLines.kt; do
    if [ -f "$B/$f" ]; then echo "$B/$f" >> all.txt; fi
  done
  touch tools/engine_exclude.txt
  grep -vE '^[[:space:]]*(#|$)' tools/engine_exclude.txt > exclude_patterns.txt || true
  if [ -s exclude_patterns.txt ]; then grep -v -F -f exclude_patterns.txt all.txt > files.txt; else cp all.txt files.txt; fi
  export JAVA_OPTS="-Xmx5g -Xss16m"
  ./kotlinc/bin/kotlinc -cp gson.jar -d engine.jar $(cat files.txt) 2>&1 | tee /tmp/smoke_engine.log
  ENGINE_CODE=${PIPESTATUS[0]}
  if [ "$ENGINE_CODE" -ne 0 ] || [ ! -f engine.jar ]; then
    echo "SMOKE GATE: FAILED. The engine did not compile on a plain Java machine, so the smoke could not be built."
    grep -E 'error:' /tmp/smoke_engine.log | head -20 | while IFS= read -r line; do report_line "  $line"; done
    report_line "SMOKE GATE: FAILED - the engine did not compile for the smoke."
    exit 1
  fi
  ./kotlinc/bin/kotlinc -cp engine.jar:gson.jar -d smoke.jar tools/engine_smoke/*.kt 2>&1 | tee /tmp/smoke_compile.log
  SMOKE_CODE=${PIPESTATUS[0]}
  if [ "$SMOKE_CODE" -ne 0 ] || [ ! -f smoke.jar ]; then
    echo "SMOKE GATE: FAILED. The smoke program does not compile. The compiler's words are above and in $LOG."
    grep -E 'error:' /tmp/smoke_compile.log | head -20 | while IFS= read -r line; do report_line "  $line"; done
    report_line "SMOKE GATE: FAILED - tools/engine_smoke does not compile."
    exit 1
  fi
  report_line "SMOKE GATE: run - the engine built and tools/engine_smoke compiles."
  # Nothing this step downloaded or built is part of the tree that gets committed.
  rm -rf kotlinc kotlinc.zip gson.jar engine.jar smoke.jar all.txt files.txt exclude_patterns.txt
else
  report_line "SMOKE GATE: skipped - nothing under tools/engine_smoke was touched in this run."
fi

# Patch 320: the online match machine plays matches with a person in one seat before anything is committed. A phase
# that stops moving compiles perfectly, so the compile alone cannot see it. tools/phase_gate.sh does the work in a
# temporary directory and says in plain words what broke when something breaks.
#
# THE ESCAPE HATCH, and it is deliberate. A gate that refuses its own repair is a deadlock: a broken phase check would
# refuse the patch that fixes it. So a patch that touches tools/phase_gate.sh or this file is not judged by the phase
# check. The compile still decides for that patch, the skip is said out loud here and in tools/patch_report.txt, and
# the next patch through is checked as usual. Nothing else skips it.
# The applier moves a patch out of patches/ and into patches/applied/ before this gate runs, so a loop over patches/*.json
# alone never sees the patch it is judging: the hatch was looking for a file that was no longer there, and never fired.
# Both places are searched now. patches/applied/ holds every patch ever applied, and one of them is this hatch itself, so
# only the ones this run added are looked at - the same list the phase decision above already reads from git. The match
# allows for either spacing, because a patch is whatever JSON whoever wrote it sent.
PENDING_GATE_CHANGE=0
THIS_RUNS_PATCHES=$( { for pending in patches/*.json; do [ -e "$pending" ] && printf '%s\n' "$pending"; done; git status --porcelain patches/applied 2>/dev/null | awk '{print $NF}'; } || true )
for pending in $THIS_RUNS_PATCHES; do
  if grep -qE '"file"[[:space:]]*:[[:space:]]*"tools/(phase_gate|compile_gate)\.sh"' "$pending"; then
    PENDING_GATE_CHANGE=1
    echo "COMPILE GATE: this patch changes the gate itself ($pending), so the online match check is skipped for it."
  fi
done

if [ "$NEEDS_PHASE" = "0" ]; then
  report_line "PHASE SUITE: skipped - nothing it compiles was touched in this run."
elif [ "$PENDING_GATE_CHANGE" = "1" ]; then
  report_line "PHASE SUITE: skipped - this run changes the gate itself, and a gate cannot judge its own repair."
  echo "COMPILE GATE: the compile still decides, and the next patch through is checked as usual."
else
  report_line "PHASE SUITE: run - the engine, the server or the suite itself changed in this run."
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

# Patch 348: the online guards. tools/check_online_guards.js reads the server's own source and fails if a line the
# online match depends on has gone missing - today, the line that makes the match wait for a batter who still owes a
# run decision. It runs on every patch, whatever the patch touched, because what it protects is a line somebody may
# tidy away later rather than a behaviour any match the suite can play would notice.
if [ -f tools/check_online_guards.js ]; then
  if node tools/check_online_guards.js 2>&1; then
    report_line "ONLINE GUARDS: present - the run page is still a wait like any other."
  else
    report_line "ONLINE GUARDS: MISSING - a guard the online match depends on is no longer in the server."
    echo "COMPILE GATE: FAILED. A guard the online match depends on has gone missing, so this tree is not committed."
    exit 1
  fi
else
  report_line "ONLINE GUARDS: skipped - tools/check_online_guards.js is not in the repo."
fi

# Patch 4xx: the commentary voice guard. tools/check_commentary_voice.py is what stops a clip that is not
# the converted recording from reaching the pack, and this proves it still catches one rather than only
# proving the happy path still passes: it hands the check a clip swapped for another recording of the same
# line and fails unless the check refuses it and names it. It runs on every patch, whatever the patch
# touched, because the manifest and the audio script are exactly what a later tidy-up leaves behind: on
# 15 December a rebuild put the old ElevenLabs voice back on 422 of the 528 commentary lines and Fetch
# audio reported success, and nothing in the gate noticed.
if [ -f tools/check_commentary_voice.py ]; then
  if python3 tools/check_commentary_voice.py --selftest 2>&1; then
    report_line "COMMENTARY VOICE GUARD: it catches a clip that is not the converted recording."
  else
    report_line "COMMENTARY VOICE GUARD: FAILED - it no longer catches a clip that is not the converted recording."
    echo "COMPILE GATE: FAILED. The commentary voice guard does not catch a wrong clip, so this tree is not committed."
    exit 1
  fi
else
  report_line "COMMENTARY VOICE GUARD: skipped - tools/check_commentary_voice.py is not in the repo."
fi

echo "COMPILE GATE: passed - everything this run had to prove, it proved. What it ran is written in tools/patch_report.txt."
exit 0
