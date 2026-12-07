#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
version="${1:?expected publication version}"
netty_version="$(sed -n 's/^nettyVersion=//p' "$root/gradle.properties")"
if [[ -z "$netty_version" ]]; then
  echo "nettyVersion is missing from gradle.properties" >&2
  exit 1
fi

repository="$root/build/publication-verification/repository"
mkdir -p "$root/build/publication-verification"
workspace="$(mktemp -d "$root/build/publication-verification/run.XXXXXXXX")"
for transport in nio netty; do
  for metadata in module pom; do
    consumer="$workspace/$transport-$metadata"
    mkdir -p "$consumer"
    cp -R "$root/verification/publication/." "$consumer/"
    lockfile="$root/verification/publication/locks/$transport-$metadata/gradle.lockfile"
    cp "$lockfile" "$consumer/gradle.lockfile"
    mkdir -p "$consumer/gradle"
    cp "$root/gradle/verification-metadata.xml" "$consumer/gradle/verification-metadata.xml"
    "$root/gradlew" -p "$consumer" --no-configuration-cache --refresh-dependencies \
      -I "$root/.github/scripts/osv-locks.init.gradle" \
      "-PstrandVersion=$version" "-PnettyVersion=$netty_version" \
      "-PpublicationTransport=$transport" "-PpublicationMetadata=$metadata" \
      "-PpublicationRepository=$repository" \
      run runModular resolveAllForOsv --console=plain
    lock_dir="$root/build/publication-verification/consumers/$transport-$metadata"
    mkdir -p "$lock_dir"
    cp "$consumer/gradle.lockfile" "$lock_dir/gradle.lockfile"
  done
done
