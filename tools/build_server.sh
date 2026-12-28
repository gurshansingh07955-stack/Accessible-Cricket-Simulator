#!/usr/bin/env bash
# Online mode: builds the game server. Run by .github/workflows/build-server.yml. Compiles the match engine files (the same ones the app uses; tools/engine_exclude.txt lists
# the few left out) together with the server's own files (tools/server/src/*.kt) into server.jar, packs server.jar and its libraries into server.zip, and the workflow
# publishes server.zip as the release "server-latest", which tools/server/Dockerfile downloads on Render. Report: tools/server_build_report.txt.
set -o pipefail
B=app/src/main/java/com/cricketsim
mkdir -p tools

# Patch 337: the list of files this suite compiles, worked out in one place. tools/compile_gate.sh asks for it with
# --list, so the gate and the suite cannot disagree about what "the engine or the server changed" means.
list_files() {
  local tmp
  tmp=$(mktemp -d)
  find $B/logic -name '*.kt' | sort > "$tmp/all.txt"
  for f in ui/match/MatchSimulation.kt ui/match/AiSituation.kt audio/UmpireLines.kt; do
    if [ -f "$B/$f" ]; then echo "$B/$f" >> "$tmp/all.txt"; fi
  done
  touch tools/engine_exclude.txt
  grep -vE '^[[:space:]]*(#|$)' tools/engine_exclude.txt > "$tmp/exclude_patterns.txt" || true
  if [ -s "$tmp/exclude_patterns.txt" ]; then
    grep -v -F -f "$tmp/exclude_patterns.txt" "$tmp/all.txt" > "$tmp/files.txt" || true
  else
    cp "$tmp/all.txt" "$tmp/files.txt"
  fi
  ls tools/server/src/*.kt >> "$tmp/files.txt"
  cat "$tmp/files.txt"
  rm -rf "$tmp"
}

if [ "${1:-}" = "--list" ]; then
  list_files
  exit 0
fi

curl -fsSL -o kotlinc.zip https://github.com/JetBrains/kotlin/releases/download/v1.9.24/kotlin-compiler-1.9.24.zip && unzip -q kotlinc.zip
curl -fsSL -o gson.jar https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
curl -fsSL -o postgresql.jar https://repo1.maven.org/maven2/org/postgresql/postgresql/42.7.4/postgresql-42.7.4.jar
# Patch 300: the phase machine's tests need JUnit and nothing else. Two small jars beside kotlinc, so no gradle and no new
# dependency in the build.
curl -fsSL -o junit.jar https://repo1.maven.org/maven2/junit/junit/4.13.2/junit-4.13.2.jar
curl -fsSL -o hamcrest.jar https://repo1.maven.org/maven2/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar
KVER=$(./kotlinc/bin/kotlinc -version 2>&1)

list_files > files.txt

export JAVA_OPTS="-Xmx5g -Xss16m"
./kotlinc/bin/kotlinc -cp gson.jar -d server.jar $(cat files.txt) 2>&1 | tee /tmp/server_build.log
COMPILE_CODE=${PIPESTATUS[0]}

PACK="not built"
if [ -f server.jar ]; then
  rm -rf pack && mkdir -p pack/lib
  cp server.jar gson.jar postgresql.jar kotlinc/lib/kotlin-stdlib.jar pack/lib/
  echo "Built $(date -u +'%Y-%m-%dT%H:%M:%SZ') from commit ${GITHUB_SHA:-unknown}" > pack/build_info.txt
  (cd pack && zip -qr ../server.zip .)
  PACK="server.zip $(du -h server.zip | cut -f1), $(unzip -l server.jar | grep -c '\.class') class files"
fi

# Patch 300: the phase machine's own tests, compiled against the jar that was just built and run on the JVM. No phone, no emulator, no
# HTTP: they drive OnlineMatch directly and assert the invariants every stuck match of the last few days broke. A phase that stops moving
# fails the run instead of printing a line nobody reads.
TESTS="not run (the server did not build, or there are no test sources)"
TEST_FAILED=0
if [ -f server.jar ] && ls tools/server_test/*.kt > /dev/null 2>&1; then
  ./kotlinc/bin/kotlinc -cp server.jar:gson.jar:postgresql.jar:junit.jar -d server_test.jar tools/server_test/*.kt 2>&1 | tee /tmp/server_test_compile.log
  if [ -f server_test.jar ]; then
    timeout 600 java -Xmx2g -cp server_test.jar:server.jar:gson.jar:postgresql.jar:junit.jar:hamcrest.jar:kotlinc/lib/kotlin-stdlib.jar \
      org.junit.runner.JUnitCore com.cricketsim.server.OnlinePhaseTest com.cricketsim.server.CallMixTest > /tmp/server_test_run.log 2>&1
    TEST_CODE=$?
    if [ $TEST_CODE -eq 0 ]; then
      TESTS="passed ($(grep -m1 '^OK' /tmp/server_test_run.log || echo 'no summary line'))"
    else
      TESTS="FAILED, exit $TEST_CODE"
      TEST_FAILED=1
    fi
  else
    TESTS="the test sources did not compile"
    TEST_FAILED=1
  fi
fi

# Does the level a match is played at reach the engine? tools/check_online_difficulty.js reads the
# request parse, the match object and every engine call, and names the line where the chain breaks.
DIFFICULTY_CHECK="ok"
node tools/check_online_difficulty.js > /tmp/difficulty_check.log 2>&1 || DIFFICULTY_CHECK="FAILED"

{
  echo "Server build, $(date -u +'%Y-%m-%dT%H:%M:%SZ')"
  echo "Commit: ${GITHUB_SHA:-unknown}"
  echo "Compiler: $KVER"
  echo "Compile exit code: $COMPILE_CODE"
  echo "Files compiled: $(wc -l < files.txt)"
  echo "Result: $PACK"
  echo "Error lines: $(grep -cE '(^|: )error:' /tmp/server_build.log || true)"
  echo "Phase machine tests: $TESTS"
  echo
  echo "===== ERRORS (first 60 lines) ====="
  grep -E '(^|: )error:' /tmp/server_build.log | head -60
  echo
  echo "===== last 10 lines of the compiler output ====="
  tail -10 /tmp/server_build.log
  echo
  echo "===== DOES THE DIFFICULTY REACH THE ENGINE ====="
  cat /tmp/difficulty_check.log 2>/dev/null || echo "(the check did not run)"
  echo
  echo "===== PHASE MACHINE TESTS ====="
  echo "Result: $TESTS"
  tail -40 /tmp/server_test_run.log 2>/dev/null || true
  tail -20 /tmp/server_test_compile.log 2>/dev/null || true
} > tools/server_build_report.txt

# A setting that is read, stored and then not used passes every other check there is, because a
# value nobody reads looks exactly like a value that is honoured. So this fails the run instead of
# printing a line nobody reads.
if [ "$DIFFICULTY_CHECK" != "ok" ]; then
  echo "FAILED: the difficulty a match is played at does not reach the engine. The report above says where the chain breaks."
  exit 1
fi

# Patch 300: a phase machine that stops moving is the bug that costs a player his match, so the tests fail the build rather than warn.
if [ "$TEST_FAILED" != "0" ]; then
  echo "FAILED: the online phase machine's tests did not pass. The report above says which phase, and the full output is in /tmp/server_test_run.log."
  exit 1
fi
