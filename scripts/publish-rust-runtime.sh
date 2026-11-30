#!/usr/bin/env bash
# Publishes the Rust runtime to crates.io at the version its Cargo.toml says, if that is not
# published, and asks before it does whether the runtime is what that version is where it is.
#
# A version on crates.io is never published twice, and a yanked one is not taken back either: a
# host that locked it still downloads it. So a runtime at a version crates.io has is held to the
# crate crates.io has under it, and one that is not needs another version. What is compared is the
# crate Cargo packages of the runtime as the commit has it, against the .crate crates.io serves, file
# by file, each by its path, whether it is executable and what it holds (scripts/crates.py), every
# file Cargo puts in it but .cargo_vcs_info.json, which names the commit packaged and not anything of
# the runtime. A version with build metadata is refused: a registry takes it for the version without
# it. Cargo writes the rest the same from the same runtime: the crate it
# packages of the commit 0.2.0 was published from is, but for that file, byte for byte the one
# crates.io serves. A toolchain whose Cargo writes the manifest or the lock otherwise is found here
# as that, and is not told apart from a change to the runtime.
#
# Everything Cargo is asked is asked of one checkout of the commit, a repository of its own
# (checkout_commit): what the runtime is called and which version it says it is, the crate it
# packages, and, where it publishes, the crate it publishes. So what is held to crates.io is what is
# published, and neither is read from the working tree of this clone, nor from a tree Cargo would
# select the files of by other rules than a repository's.
#
# A registry that could not be asked, an index line that is not a version as a sparse index writes
# one, a .crate that could not be fetched, is not the one the index lists or holds anything but the
# crate, has said nothing about the runtime, and ends this without a word about versions.
#
# What it is run for is said, as scripts/publish-go-runtime.sh has it said: a check publishes nothing
# and may ask any registry; a publication asks crates.io all of it and publishes to crates.io, named
# to Cargo, whatever registry Cargo is configured to take by default.
# scripts/verify-rust-runtime-release.sh holds both.
#
# usage: scripts/publish-rust-runtime.sh [--check] [<index> [<commit>]]
#   --check  asks all of it and publishes nothing
#   index    the registry's sparse index (default https://index.crates.io)
#   commit   the runtime as of which commit (default HEAD)
set -euo pipefail

scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

. "$(dirname "$0")/asking.sh"
. "$(dirname "$0")/rust-runtime.sh"

mode=publish
case "${1:-}" in
    --check) mode=check; shift ;;
esac
if [ "$#" -gt 2 ]; then
    echo "usage: $0 [--check] [<index> [<commit>]]" >&2
    exit 2
fi
crates_io=https://index.crates.io
index="${1:-$crates_io}"
index="${index%/}"
commit="${2:-HEAD}"

refuse() {
    echo "$*" >&2
    exit 1
}

directory="bindings/rust/runtime"
sha="$(git rev-parse "$commit^{commit}")"
if [ "$mode" = publish ] && [ "$index" != "$crates_io" ]; then
    refuse "a publication goes to crates.io, and is asked of $crates_io and not of $index"
fi

checkout="$scratch/checkout"
checkout_commit "$sha" "$checkout"
manifest="$checkout/$directory/Cargo.toml"
identity="$(cd "$checkout" && cargo metadata --no-deps --format-version 1 --manifest-path "$manifest")" \
    || refuse "cargo could not read $directory/Cargo.toml as $commit has it"
name="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .name')"
version="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .version')"
[ -n "$name" ] && [ -n "$version" ] || refuse "cargo metadata names no package at $directory/Cargo.toml"
refusal="$(crate_version_refusal "$version")"
[ -z "$refusal" ] || refuse "$refusal"

crate_listing "$index" "$name" "$version" "$scratch/listed"
if ! $crate_listed; then
    if [ "$mode" = check ]; then
        echo "$name $version is not published on $index"
        exit 0
    fi
    (cd "$checkout" && cargo publish --locked --registry crates-io --manifest-path "$manifest")
    echo "$name $version of $sha is published on crates.io"
    exit 0
fi

fetch_listed_crate "$index" "$scratch/listed" "$scratch/published.crate"

# The crate Cargo packages of the checkout. --locked: a lock that no longer fits the manifest is not
# resolved again here, against whatever the registry has today.
(cd "$checkout" && said_if_it_fails cargo package --locked --no-verify --registry crates-io \
    --manifest-path "$manifest" --target-dir "$scratch/target") \
    || refuse "cargo could not package $directory as $commit has it"

differences="$(crate_differences "$scratch/published.crate" "$scratch/target/package/$name-$version.crate" \
    "$name-$version")"
if [ -n "$differences" ]; then
    {
        echo "$name $version is published on $index, and $directory as $commit has it is not what was published at that version."
        printf '%s\n' "$differences"
        echo "A published version is not published again: give the runtime another version in $directory/Cargo.toml."
    } >&2
    exit 1
fi

echo "$name $version is published on $index, and is this runtime"
