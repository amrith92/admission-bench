#!/usr/bin/env bash
set -euo pipefail
dest=${1:-out/study}
mkdir -p "$dest"
java -Xms1g -Xmx1g -cp 'out/classes:out/lib/*' bench.Contention ratebraid-direct ratebraid-shared ratebraid-sized ratebraid-sliced ratebraid-shared-sliced > "$dest/contention.csv"
for r in 1 2 3 4 5; do
  configs=ratebraid-direct,ratebraid-shared
  if (( r % 2 == 0 )); then configs=ratebraid-shared,ratebraid-direct; fi
  bash run.sh paced churn,flash,hot-route,returning,stock "$configs" > "$dest/paced-$r.csv"
done
