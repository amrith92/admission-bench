#!/usr/bin/env bash
# Results from this machine go in out/, leaving published runs intact.
set -euo pipefail
bash fetch.sh
bash build.sh full
java -cp 'out/classes:out/lib/*' bench.Tests exact dense bucket ratebraid
adapters=exact,dense,bucket,ratebraid
twitter=cluster001,cluster002,cluster003,cluster006
bash run.sh logical "$twitter,churn,flash,hot-route,returning,stock" "$adapters" > out/logical.csv
JAVA_TOOL_OPTIONS='-Dservice=500 -Dtenant=1 -DtenantBurst=1' \
  bash run.sh logical "$twitter" "$adapters" > out/tight.csv
bash run.sh paced flash,returning "$adapters" > out/paced.csv
python3 verify.py out/logical.csv out/tight.csv out/paced.csv
