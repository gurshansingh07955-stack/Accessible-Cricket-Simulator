#!/usr/bin/env bash
# The phase gate. Patch 314.
#
# The compile gate proves the tree compiles. It does not prove the online match machine still plays a
# match: a phase that stops moving compiles perfectly. So this runs the phase machine's own tests, with a
# person in one seat, before anything is committed.
#
# Why a separate script: the apply workflow can only be changed by hand, and .github cannot be patched.
# A script can be patched like anything else, and tools/compile_gate.sh calls this one.
#
# Everything it downloads and builds goes into a temporary directory, never into the repo: the apply
# workflow commits the working tree with "git add -A", so a stray jar here would end up on main.
#
# Exit 0 the machine plays a match to the end. Exit 1 it does not, and the patch is refused. Exit 3 the
# check could not run at all (no compiler, no test jars), which is not the patch's fault.
set -o pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$(mktemp -d)"
B="$REPO/app/src/main/java/com/cricketsim"
KOTLIN_URL="${PHASE_GATE_KOTLIN_URL:-https://github.com/JetBrains/kotlin/releases/download/v1.9.24/kotlin-compiler-1.9.24.zip}"
MAVEN=https://repo1.maven.org/maven2
JUNIT=junit-4.13.2.jar
HAMCREST=hamcrest-core-1.3.jar
trap 'rm -rf "$WORK"' EXIT
cd "$WORK" || exit 3

say() { echo "$@"; }

say "PHASE GATE: getting the compiler (about 90 MB, once per run)"
if ! curl -fsSL -o kotlinc.zip "$KOTLIN_URL"; then
  say "PHASE GATE: could not download the Kotlin compiler, so this could not be checked."
  say "PHASE GATE: that is not a fault in the patch. Run it again."
  exit 3
fi
unzip -q kotlinc.zip
K=./kotlinc/bin/kotlinc
for j in "$MAVEN/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar:gson.jar" \
         "$MAVEN/junit/junit/4.13.2/$JUNIT:$JUNIT" \
         "$MAVEN/org/hamcrest/hamcrest-core/1.3/$HAMCREST:$HAMCREST"; do
  url="${j%:*}"; out="${j##*:}"
  curl -fsSL -o "$out" "$url" || { say "PHASE GATE: could not download $out, so this could not be checked."; exit 3; }
done

# The same file set tools/build_server.sh compiles: the engine, the three phone files the engine needs,
# the server's own sources, and whatever tools/engine_exclude.txt leaves out.
find "$B/logic" -name '*.kt' | sort > all.txt
for f in ui/match/MatchSimulation.kt ui/match/AiSituation.kt audio/UmpireLines.kt; do
  if [ -f "$B/$f" ]; then echo "$B/$f" >> all.txt; fi
done
: > exclude_patterns.txt
if [ -f "$REPO/tools/engine_exclude.txt" ]; then
  grep -vE '^[[:space:]]*(#|$)' "$REPO/tools/engine_exclude.txt" > exclude_patterns.txt || true
fi
if [ -s exclude_patterns.txt ]; then grep -v -F -f exclude_patterns.txt all.txt > files.txt; else cp all.txt files.txt; fi
ls "$REPO"/tools/server/src/*.kt >> files.txt

say "PHASE GATE: compiling the engine and the server ($(wc -l < files.txt) files)"
export JAVA_OPTS="-Xmx2g -Xss16m"
if ! $K -cp gson.jar -d server.jar $(cat files.txt) > engine.log 2>&1; then
  say "PHASE GATE: FAILED. The engine and the server did not compile."
  say "What broke:"
  grep -E '(^|: )error:' engine.log | head -5 | sed 's/^/  /'
  say "This patch was refused and nothing was committed."
  exit 1
fi

if ! $K -cp "server.jar:gson.jar:$JUNIT" -d server_test.jar "$REPO"/tools/server_test/*.kt > test_compile.log 2>&1; then
  say "PHASE GATE: FAILED. The phase machine's own tests did not compile."
  say "What broke:"
  grep -E '(^|: )error:' test_compile.log | head -5 | sed 's/^/  /'
  say "This patch was refused and nothing was committed."
  exit 1
fi

say "PHASE GATE: playing a match with a person in one seat"
java -Xmx1500m -cp "server_test.jar:server.jar:gson.jar:$JUNIT:$HAMCREST:kotlinc/lib/kotlin-stdlib.jar" \
  org.junit.runner.JUnitCore com.cricketsim.server.OnlinePhaseTest > run.log 2>&1
CODE=$?
if [ "$CODE" -ne 0 ]; then
  say "PHASE GATE: FAILED. The online match machine did not play a match to the end."
  say "Which test, and what it saw:"
  grep -E '^[0-9]+\) |^java\.lang\.AssertionError|^org\.junit\.ComparisonFailure' run.log | head -6 | sed 's/^/  /'
  say "In plain words: a phase stopped moving, the same ball was asked for twice, or a person was asked for something their phone cannot draw."
  say "Nothing was committed and main has not changed. The whole output is in this log."
  exit 1
fi

say "PHASE GATE: passed - $(grep -m1 '^OK' run.log)"
exit 0
