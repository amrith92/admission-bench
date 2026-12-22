#!/usr/bin/env bash
set -euo pipefail
# Run at the repository root. Downloads stay local.
mkdir -p out/lib inputs/twitter/samples/2020Mar
download() {
  if [[ ! -f $2 ]]; then
    curl --retry 3 --fail --location --silent --show-error "$1" -o "$2.part"
    mv "$2.part" "$2"
  fi
}
tw=1c503676d6972d4394a360e09162149a6c00f516
for id in 001 002 003 006; do
  path=samples/2020Mar/cluster$id
  download "https://raw.githubusercontent.com/twitter/cache-trace/$tw/$path" "inputs/twitter/$path"
done
sha256sum -c twitter.sha256
if [[ ${1:-} == twitter ]]; then exit 0; fi
m=https://repo.maven.apache.org/maven2
download "$m/com/bucket4j/bucket4j_jdk17-core/8.14.0/bucket4j_jdk17-core-8.14.0.jar" out/lib/bucket.jar
download "$m/com/github/ben-manes/caffeine/caffeine/3.2.2/caffeine-3.2.2.jar" out/lib/caffeine-3.2.2.jar
download "$m/org/yaml/snakeyaml/2.2/snakeyaml-2.2.jar" out/lib/snakeyaml-2.2.jar
sha256sum -c dependencies.sha256
rb=87deb153ea7ca627953b8d3b2385a31d994243aa
download "https://codeload.github.com/amrith92/ratebraid/tar.gz/$rb" out/rb.tar.gz
echo 'c9b5761141b45cd7edfb7f493f3d48aa69bd8aea9d563ae2898ef46ae070ca0d  out/rb.tar.gz' | sha256sum -c -
if [[ ! -d inputs/ratebraid ]]; then
  localdir=$(mktemp -d inputs/rb.XXXXXX)
  tar -xzf out/rb.tar.gz --strip-components=1 -C "$localdir"
  mv "$localdir" inputs/ratebraid
fi
