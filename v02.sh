#!/usr/bin/env bash
# From the repository root. Prerequisites and run scope are in SPEC.md.
set -euo pipefail
if [[ ${1:-} == --inside ]]; then
  : "${AB_DIR:?start via services.sh}"
  java -Xmx1g -cp 'out/classes:out/lib/*' bench.Conformance \
    exact dense bucket ratebraid go-transition redis go-pg > out/histories.csv
  python3 -c "import audit; audit.histories('out/histories.csv')"
  [[ ${2:-} != check ]] || exit 0
  bash study.sh exact dense bucket ratebraid > out/java.csv
  bash study.sh repeat006 > out/repeat006.csv
  JAVA_TOOL_OPTIONS="-DpgRows=${PG_ROWS:-1024}" \
    bash study.sh redis go-transition go-pg > out/external.csv
  { cat out/java.csv; tail -n +2 out/external.csv; } > out/twitter-v02.csv
  python3 audit.py out
  exit 0
fi
case ${1:-all} in all|check) ;; *) echo 'usage: bash v02.sh [all|check]' >&2; exit 2;; esac
case ${PG_ROWS:-1024} in 1024|1000000) ;; *) echo 'PG_ROWS must be 1024 or 1000000' >&2; exit 2;; esac
bash fetch.sh
bash build.sh full
bash build-go.sh
java -cp 'out/classes:out/lib/*' bench.Tests exact dense bucket ratebraid
if [[ ${1:-all} == all ]]; then
  python3 reference.py > out/golden.csv
  cmp golden.csv out/golden.csv
fi
bash services.sh bash v02.sh --inside "${1:-all}"
