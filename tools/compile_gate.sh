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

if [ ! -f settings.gradle ] && [ ! -f settings.gradle.kts ]; then
  echo "COMPILE GATE: not at the repo root (no settings.gradle), so this cannot prove anything. Failing."
  exit 2
fi

echo "COMPILE GATE: accepting the Android SDK licences"
yes | sdkmanager --licenses >/dev/null 2>&1 || true

echo "COMPILE GATE: gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin"
gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --no-daemon --stacktrace 2>&1 | tee "$LOG"
CODE=${PIPESTATUS[0]}

if [ "$CODE" -ne 0 ]; then
  echo "COMPILE GATE: FAILED (gradle exited $CODE). The compiler's words are above and in $LOG."
  exit 1
fi

echo "COMPILE GATE: passed - the tree compiles."
exit 0
