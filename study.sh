#!/usr/bin/env bash
set -euo pipefail
exec java -Xmx2g -javaagent:out/agent.jar \
  --add-opens=java.base/java.util=ALL-UNNAMED \
  --add-opens=java.base/java.lang=ALL-UNNAMED \
  --add-opens=java.base/java.util.concurrent=ALL-UNNAMED \
  --add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED \
  --add-opens=java.base/java.util.concurrent.locks=ALL-UNNAMED \
  --add-opens=java.base/java.time=ALL-UNNAMED \
  -cp "out/classes:out/lib/*:${CLASSPATH:-.}" "${BENCH_MAIN:-bench.Study}" "$@"
