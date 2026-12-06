#!/usr/bin/env bash
# Online mode, step 1: compile the match engine with no Android, then PLAY matches with it. Run by .github/workflows/engine-check.yml. The report goes to
# tools/engine_check_report.txt. This script lives in the repo so it can be changed by a patch (the workflow file cannot).
# Left-out files: tools/engine_exclude.txt. Smoke program: tools/engine_smoke/*.kt.
set -o pipefail
B=app/src/main/java/com/cricketsim
mkdir -p tools

curl -fsSL -o kotlinc.zip https://github.com/JetBrains/kotlin/releases/download/v1.9.24/kotlin-compiler-1.9.24.zip && unzip -q kotlinc.zip
curl -fsSL -o gson.jar https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
KVER=$(./kotlinc/bin/kotlinc -version 2>&1)
STDLIB=kotlinc/lib/kotlin-stdlib.jar

find $B/logic -name '*.kt' | sort > all.txt
for f in ui/match/MatchSimulation.kt ui/match/AiSituation.kt audio/UmpireLines.kt; do
  if [ -f "$B/$f" ]; then echo "$B/$f" >> all.txt; fi
done
touch tools/engine_exclude.txt
grep -vE '^[[:space:]]*(#|$)' tools/engine_exclude.txt > exclude_patterns.txt || true
if [ -s exclude_patterns.txt ]; then grep -v -F -f exclude_patterns.txt all.txt > files.txt; else cp all.txt files.txt; fi

export JAVA_OPTS="-Xmx5g -Xss16m"
./kotlinc/bin/kotlinc -cp gson.jar -d engine.jar $(cat files.txt) 2>&1 | tee /tmp/engine.log
COMPILE_CODE=${PIPESTATUS[0]}

SMOKE="not run (the engine did not compile, or there is no smoke program)"
if [ -f engine.jar ] && ls tools/engine_smoke/*.kt > /dev/null 2>&1; then
  ./kotlinc/bin/kotlinc -cp engine.jar:gson.jar -d smoke.jar tools/engine_smoke/*.kt 2>&1 | tee /tmp/smoke_compile.log
  if [ -f smoke.jar ]; then
    timeout 300 java -Xmx2g -cp smoke.jar:engine.jar:gson.jar:$STDLIB SmokeKt 2>&1 | tee /tmp/smoke_run.log
    SMOKE="ran (see the last line of the smoke output)"
  else
    SMOKE="the smoke program did not compile"
  fi
fi

JAR="missing"
if [ -f engine.jar ]; then JAR="present, $(unzip -l engine.jar | grep -c '\.class') class files"; fi
{
  echo "Engine check v5 (script), $(date -u +'%Y-%m-%dT%H:%M:%SZ')"
  echo "Compiler: $KVER"
  echo "Engine compile exit code: $COMPILE_CODE"
  echo "Files compiled: $(wc -l < files.txt)"
  echo "Result file engine.jar: $JAR"
  echo "Error lines: $(grep -cE '(^|: )error:' /tmp/engine.log || true)"
  echo "Smoke program: $SMOKE"
  echo
  echo "===== SMOKE OUTPUT (last 80 lines) ====="
  if [ -f /tmp/smoke_run.log ]; then tail -80 /tmp/smoke_run.log; else echo "(none)"; fi
  echo
  echo "===== SMOKE COMPILE (first 40 lines) ====="
  if [ -f /tmp/smoke_compile.log ]; then head -40 /tmp/smoke_compile.log; else echo "(none)"; fi
  echo
  echo "===== ENGINE ERRORS (first 60 lines) ====="
  grep -E '(^|: )error:' /tmp/engine.log | head -60
} > tools/engine_check_report.txt
