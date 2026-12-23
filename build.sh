#!/usr/bin/env bash
set -euo pipefail
mkdir -p out/classes
cp=out/classes
sources=(Limiter.java Dense.java Exact.java Replay.java Workload.java Footprint.java Tests.java Worker.java Study.java)
if [[ ${1:-} == full ]]; then
  sources+=(Conformance.java Comparison.java Contention.java)
  sha256sum -c dependencies.sha256 >&2
  cp+=:out/lib/bucket.jar:out/lib/caffeine-3.2.2.jar:out/lib/snakeyaml-2.2.jar
  sources+=(BucketCache.java Ratebraid.java)
  find "${RB_ROOT:-inputs/ratebraid}/core/src/main/java" -name '*.java' > out/rb.sources
  sources+=(@out/rb.sources)
fi
java -m jdk.compiler/com.sun.tools.javac.Main -cp "$cp" -d out/classes "${sources[@]}"
echo 'Premain-Class: bench.Footprint' > out/manifest
java -m jdk.jartool/sun.tools.jar.Main cfm out/agent.jar out/manifest -C out/classes bench/Footprint.class
