#!/usr/bin/env bash
set -euo pipefail
export GOWORK=off
mkdir -p out
archive=out/go-rate-limit.tar.gz
if [[ ! -f "$archive" ]]; then
  curl --retry 3 -fsSL https://codeload.github.com/faustbrian/go-rate-limit/tar.gz/ced122918f4902c2300551d7c898ccc8c5cc24ea -o "$archive.part"
  mv "$archive.part" "$archive"
fi
echo "0917e07854e2c53725c108d4dc6522e8024e324a81154b554da5ead6a9f209d3  $archive" | sha256sum -c -
work=$(mktemp -d out/adapter.XXXXXXXX)
trap 'rm -rf "$work"' EXIT
tar -xzf "$archive" --strip-components=1 -C "$work"
mkdir "$work/postgres/benchadapter"
cp adapter.go "$work/postgres/benchadapter/"
cp transition.go "$work/postgres/bench_transition.go"
(cd "$work/postgres" && go build -buildvcs=false -mod=readonly -o ../../../out/adapter ./benchadapter)
