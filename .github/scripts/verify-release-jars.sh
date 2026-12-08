#!/usr/bin/env bash
# 검증 소비자가 받은 JAR과 Portal에 게시할 파일이 같은지 확인한다.
set -euo pipefail

mode="${1:?expected record or check}"
version="${2:?expected release version}"
manifest="${3:?expected checksum manifest path}"
[[ $# -eq 3 ]] || { echo "usage: verify-release-jars.sh <record|check> <version> <manifest>" >&2; exit 2; }
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "invalid release version: $version" >&2; exit 2; }
[[ "$mode" == record || "$mode" == check ]] || { echo "invalid mode: $mode" >&2; exit 2; }

root="$(cd "$(dirname "$0")/../.." && pwd)"
modules=(strand-core strand-api strand-nio strand-netty)
artifacts=()

for module in "${modules[@]}"; do
  for suffix in "" -sources -javadoc; do
    filename="$module-$version$suffix.jar"
    verified_artifact="build/publication-verification/repository/io/github/ppzxc/$module/$version/$filename"
    upload_artifact="$module/build/libs/$filename"
    for artifact in "$verified_artifact" "$upload_artifact"; do
      [[ -f "$root/$artifact" ]] || { echo "release JAR is missing: $artifact" >&2; exit 1; }
    done
    if [[ "$mode" == record ]] && ! cmp -s "$root/$verified_artifact" "$root/$upload_artifact"; then
      echo "consumer-verified and upload JAR differ: $upload_artifact" >&2
      exit 1
    fi
    artifacts+=("$verified_artifact" "$upload_artifact")
  done
done

mkdir -p "$(dirname "$manifest")"
temporary_manifest="$(mktemp "${manifest}.tmp.XXXXXX")"
trap 'rm -f "$temporary_manifest"' EXIT
(cd "$root" && sha256sum "${artifacts[@]}") > "$temporary_manifest"

if [[ "$mode" == record ]]; then
  mv "$temporary_manifest" "$manifest"
  trap - EXIT
  echo "Recorded checksums for consumer-verified JARs and upload inputs."
elif [[ ! -f "$manifest" ]]; then
  echo "release JAR checksum manifest is missing: $manifest" >&2
  exit 1
elif ! cmp -s "$manifest" "$temporary_manifest"; then
  echo "release JAR checksum mismatch; refusing Portal upload" >&2
  diff -u "$manifest" "$temporary_manifest" >&2 || true
  exit 1
fi
