#!/usr/bin/env bash
# Writes the SHA-256 of everything a released compiler fetches into the file the compiler is released
# with: `native.<platform>=<sha256>` for each bundle, and `generator.<id>=<sha256>` for each
# generator's jar. What the compiler fetches from a GitHub release or a Maven repository is held to
# these, since neither can be trusted to say what it is: an asset can be replaced and a repository can
# be a mirror. The compiler on Maven Central cannot be changed, so what it carries is what was built.
#
# Which platforms and which generators there are is the compiler's own, and the build that packs this
# file refuses a release that lacks one or holds another (ReleaseChecksums); this writes what it is
# given.
#
# usage: scripts/record-release-checksums.sh <properties file> <directory of bundles> <id>=<jar>...
set -euo pipefail

if [ "$#" -lt 3 ]; then
    echo "usage: $0 <properties file> <directory of bundles> <id>=<jar>..." >&2
    exit 2
fi
into="$1"
bundles="$2"
shift 2

mkdir -p "$(dirname "$into")"
: > "$into"

# What is recorded is the digest of the bundle, computed here from the file the release attaches. The
# .sha256 beside it was written by the job that packed it and came here through an artifact store, so
# it is a claim about the bundle and not the bundle: where it is there, it is held to the digest, and a
# bundle that is not what its job said it packed is refused.
for bundle in "$bundles"/souther-native-*.zip; do
    [ -e "$bundle" ] || continue
    name="$(basename "$bundle" .zip)"
    platform="$(printf '%s' "$name" | sed -nE 's/^souther-native-.+-((linux|macos)-(x86_64|aarch64))$/\1/p')"
    if [ -z "$platform" ]; then
        echo "not a bundle's name: $name" >&2
        exit 2
    fi
    digest="$(shasum -a 256 "$bundle" | cut -d ' ' -f 1)"
    if [ -f "$bundle.sha256" ]; then
        said="$(tr -d '[:space:]' < "$bundle.sha256")"
        if [ "$said" != "$digest" ]; then
            echo "$bundle is $digest, and $bundle.sha256 says $said: it is not the bundle its job packed" >&2
            exit 1
        fi
    fi
    echo "native.$platform=$digest" >> "$into"
done

for generator in "$@"; do
    id="${generator%%=*}"
    jar="${generator#*=}"
    if [ "$id" = "$generator" ] || [ ! -f "$jar" ]; then
        echo "not an <id>=<jar> that is there: $generator" >&2
        exit 2
    fi
    echo "generator.$id=$(shasum -a 256 "$jar" | cut -d ' ' -f 1)" >> "$into"
done
