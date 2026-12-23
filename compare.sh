#!/usr/bin/env bash
# Run at the repository root. The 0.2 repro scripts keep their own dependency pin.
set -euo pipefail
case ${1:-all} in all|check) ;; *) echo 'usage: bash compare.sh [all|check]' >&2; exit 2;; esac
bash fetch.sh
rev=bc12b58da576c91ef2521a0aa9d876c16c742d92
archive=out/compare.tar.gz
if [[ ! -f "$archive" ]]; then
  curl --retry 3 -fsSL "https://codeload.github.com/amrith92/ratebraid/tar.gz/$rev" -o "$archive.part"
  mv "$archive.part" "$archive"
fi
echo "5d8d254b88f40e064949acd47ba061e4b9ac1472467086d0e31ea894f32526db  $archive" | sha256sum -c -
dest=out/study
mkdir -p "$dest"
src=$(mktemp -d out/compare.XXXXXX)
trap 'rm -rf "$src"' EXIT
tar -xzf "$archive" --strip-components=1 -C "$src"
RB_ROOT="$src" bash build.sh full
adapters=(ratebraid-direct ratebraid-shared ratebraid-sized ratebraid-sliced ratebraid-shared-sliced)
java -cp 'out/classes:out/lib/*' bench.Tests "${adapters[@]}"
java -Xmx900m -cp 'out/classes:out/lib/*' bench.Conformance "${adapters[@]}" > "$dest/histories.csv"
python3 -c 'import audit,sys; audit.histories("out/study/histories.csv",sys.argv[1:])' "${adapters[@]}"
[[ ${1:-all} != check ]] || exit 0
for v in "${adapters[@]}"; do
  BENCH_MAIN=bench.Comparison _JAVA_OPTIONS='-Xmx1000m -XX:ActiveProcessorCount=2' \
    bash study.sh 5 "$v" > "$dest/${v#ratebraid-}.csv"
done
bash timings.sh "$dest"
python3 check_comparison.py "$dest" --combine
