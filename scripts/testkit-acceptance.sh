#!/usr/bin/env bash
# The testkit held to what it promises an author outside this repository: a project that depends on
# the API and the testkit of a release, and on nothing else of this project, builds a library and runs
# its generator's test. Run against a publication before it is published, the way it would be used
# once it is: the project resolves the release from <maven repository>, and the testkit fetches its
# driver from <bundles>, laid out as the release's assets are and held to the checksum the compiler in
# that publication carries. Nothing of this clone's build is on its path: no reactor module, no
# compiler test-jar, no driver named.
#
# usage: scripts/testkit-acceptance.sh <maven repository> <version> <bundles> <platform>
#   bundles:  a directory holding souther-native-<version>-<platform>.zip
#   platform: the platform this machine is, whose bundle is the one run
#
# Only that platform's bundle is put where the compiler fetches from, so a compiler that asked for
# another platform's finds none and fails: what passes here is the bundle of <platform>, run by the
# compiler on the machine it is for, and not whichever bundle the compiler happened to ask for.
set -euo pipefail

if [ "$#" -ne 4 ]; then
    echo "usage: $0 <maven repository> <version> <bundles> <platform>" >&2
    exit 2
fi
repository="$(cd "$1" && pwd)"
version="$2"
bundles="$(cd "$3" && pwd)"
platform="$4"
root="$(cd "$(dirname "$0")/.." && pwd)"
asset="souther-native-$version-$platform.zip"

if [ ! -f "$bundles/$asset" ]; then
    echo "no $bundles/$asset: the bundle of $platform is what is accepted here" >&2
    exit 1
fi

scratch="$(mktemp -d "${TMPDIR:-/tmp}/souther-testkit-acceptance.XXXXXX")"
trap 'rm -rf "$scratch"' EXIT

# The release's assets as NativeBundle reads them: <root>/v<version>/<asset>. A file: address reads
# this layout as an https: one reads the release's, so the same lookup and the same check run.
mkdir -p "$scratch/releases/v$version"
cp "$bundles/$asset" "$scratch/releases/v$version/"

# A local repository of its own, so that nothing a build of this clone installed is resolved, and a
# cache of its own, so that the driver is fetched and checked here and not found kept.
SOUTHER_HOME="$scratch/home" mvn --batch-mode \
    -f "$root/bindings/testkit/acceptance/pom.xml" \
    -Dmaven.repo.local="$scratch/m2" \
    -Dsouther.version="$version" \
    -Dsouther.publication="file://$repository" \
    -Dsouther.releases="file://$scratch/releases" \
    test

# The driver it built with is the release's bundle of this platform, fetched into the cache and not
# taken from anywhere else.
if [ ! -f "$scratch/home/native/$version/$asset" ]; then
    echo "the testkit built without fetching $asset" >&2
    exit 1
fi
echo "the testkit of $version builds a library outside this repository with the bundle of $platform"
