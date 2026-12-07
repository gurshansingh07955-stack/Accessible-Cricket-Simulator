#!/usr/bin/env bash
# Online mode: builds the game server. Run by .github/workflows/build-server.yml. Compiles the match engine files (the same ones the app uses; tools/engine_exclude.txt lists
# the few left out) together with the server's own files (tools/server/src/*.kt) into server.jar, packs server.jar and its libraries into server.zip, and the workflow
# publishes server.zip as the release "server-latest", which tools/server/Dockerfile downloads on Render. Report: tools/server_build_report.txt.
set -o pipefail
B=app/src/main/java/com/cricketsim
mkdir -p tools

curl -fsSL -o kotlinc.zip https://github.com/JetBrains/kotlin/releases/download/v1.9.24/kotlin-compiler-1.9.24.zip && unzip -q kotlinc.zip
curl -fsSL -o gson.jar https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
curl -fsSL -o postgresql.jar https://repo1.maven.org/maven2/org/postgresql/postgresql/42.7.4/postgresql-42.7.4.jar
KVER=$(./kotlinc/bin/kotlinc -version 2>&1)

find $B/logic -name '*.kt' | sort > all.txt
for f in ui/match/MatchSimulation.kt ui/match/AiSituation.kt audio/UmpireLines.kt; do
  if [ -f "$B/$f" ]; then echo "$B/$f" >> all.txt; fi
done
touch tools/engine_exclude.txt
grep -vE '^[[:space:]]*(#|$)' tools/engine_exclude.txt > exclude_patterns.txt || true
if [ -s exclude_patterns.txt ]; then grep -v -F -f exclude_patterns.txt all.txt > files.txt; else cp all.txt files.txt; fi
ls tools/server/src/*.kt >> files.txt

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

{
  echo "Server build, $(date -u +'%Y-%m-%dT%H:%M:%SZ')"
  echo "Commit: ${GITHUB_SHA:-unknown}"
  echo "Compiler: $KVER"
  echo "Compile exit code: $COMPILE_CODE"
  echo "Files compiled: $(wc -l < files.txt)"
  echo "Result: $PACK"
  echo "Error lines: $(grep -cE '(^|: )error:' /tmp/server_build.log || true)"
  echo
  echo "===== ERRORS (first 60 lines) ====="
  grep -E '(^|: )error:' /tmp/server_build.log | head -60
  echo
  echo "===== last 10 lines of the compiler output ====="
  tail -10 /tmp/server_build.log
} > tools/server_build_report.txt
