#!/usr/bin/env bash
# Publishes the Rust runtime to crates.io at the version its Cargo.toml says, if that is not
# published, and asks before it does whether the runtime is what that version is where it is.
#
# A version on crates.io is never published twice, and a yanked one is not taken back either: a
# host that locked it still downloads it. So a runtime at a version crates.io has is held to the
# crate crates.io has under it, and one that is not needs another version. What is compared is the
# crate Cargo packages of the runtime as the commit has it, against the .crate crates.io serves, file
# by file, every file Cargo puts in it but .cargo_vcs_info.json, which names the commit packaged and
# not anything of the runtime. Cargo writes the rest the same from the same runtime: the crate it
# packages of the commit 0.2.0 was published from is, but for that file, byte for byte the one
# crates.io serves. A toolchain whose Cargo writes the manifest or the lock otherwise is found here
# as that, and is not told apart from a change to the runtime.
#
# The runtime is packaged from the commit's tree, out of `git archive`, so what is compared is what
# the commit holds, and not what the working tree happens to have beside it.
#
# A registry that could not be asked, a .crate that could not be fetched or is not the one the index
# lists, has said nothing about the runtime, and ends this without a word about versions (asking.sh).
#
# What it is run for is said, as scripts/publish-go-runtime.sh has it said: a check publishes nothing
# and may ask any registry, and a publication asks crates.io all of it and then runs `cargo publish`
# in this clone, which refuses a runtime the working tree has changed. A publication is from a clean
# clone, at HEAD. scripts/verify-rust-runtime-release.sh holds the check to a registry of its own.
#
# usage: scripts/publish-rust-runtime.sh [--check] [<index> [<commit>]]
#   --check  asks all of it and publishes nothing
#   index    the registry's sparse index (default https://index.crates.io)
#   commit   the runtime as of which commit (default HEAD)
set -euo pipefail

scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

. "$(dirname "$0")/asking.sh"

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
if [ "$mode" = publish ]; then
    [ "$index" = "$crates_io" ] || refuse "a publication goes to crates.io, and is asked of $crates_io and not of $index"
    [ "$sha" = "$(git rev-parse HEAD)" ] || refuse "a publication is of HEAD, which cargo publish packages, and $commit is not HEAD"
fi

# The commit's tree, where Cargo reads the runtime and whatever its path dependencies are.
tree="$scratch/tree"
mkdir "$tree"
git archive "$sha" | tar -x -C "$tree"
manifest="$tree/$directory/Cargo.toml"
identity="$(cd "$tree" && cargo metadata --no-deps --format-version 1 --manifest-path "$manifest")" \
    || refuse "cargo could not read $directory/Cargo.toml as $commit has it"
name="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .name')"
version="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .version')"
[ -n "$name" ] && [ -n "$version" ] || refuse "cargo metadata names no package at $directory/Cargo.toml"

# Where the sparse index keeps a crate: by the length of its name, and its first four letters.
lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
case "${#lower}" in
    1) prefix=1 ;;
    2) prefix=2 ;;
    3) prefix="3/${lower:0:1}" ;;
    *) prefix="${lower:0:2}/${lower:2:2}" ;;
esac

# What the index says of the crate. It answers 404 for a crate it has never had, and otherwise a line
# for each version, yanked or not; a line that is not JSON, or no line at all, is not an answer.
published=false
if registry_lists "$index/$prefix/$lower" "$scratch/index"; then
    [ -s "$scratch/index" ] || refuse "$index lists $name with no version at all"
    entries="$(jq -c --arg v "$version" 'select(.vers == $v)' "$scratch/index")" \
        || refuse "what $index says of $name is not a line of JSON for each version"
    count="$(printf '%s' "$entries" | jq -s length)"
    case "$count" in
        0) ;;
        1) published=true ;;
        *) refuse "$index lists $name $version $count times" ;;
    esac
fi

if ! $published; then
    if [ "$mode" = check ]; then
        echo "$name $version is not published on $index"
        exit 0
    fi
    (cd "$(git rev-parse --show-toplevel)" && cargo publish --locked --manifest-path "$directory/Cargo.toml")
    echo "$name $version is published on crates.io"
    exit 0
fi

# The crate the index lists, fetched from where its config says crates are, and held to the checksum
# the index lists for it.
cksum="$(printf '%s' "$entries" | jq -r '.cksum')"
[[ "$cksum" =~ ^[0-9a-f]{64}$ ]] || refuse "$index lists $name $version with the checksum '$cksum'"
registry_lists "$index/config.json" "$scratch/config.json" || refuse "$index has no config.json"
dl="$(jq -r '.dl // empty' "$scratch/config.json")" || refuse "$index/config.json is not JSON"
[ -n "$dl" ] || refuse "$index/config.json says nowhere crates are downloaded from"
case "$dl" in
    *'{crate}'* | *'{version}'* | *'{prefix}'* | *'{lowerprefix}'* | *'{sha256-checksum}'*)
        url="${dl//\{crate\}/$name}"
        url="${url//\{version\}/$version}"
        url="${url//\{prefix\}/$prefix}"
        url="${url//\{lowerprefix\}/$prefix}"
        url="${url//\{sha256-checksum\}/$cksum}"
        ;;
    *) url="${dl%/}/$name/$version/download" ;;
esac
registry_lists "$url" "$scratch/published.crate" \
    || refuse "$index lists $name $version, and $url has no such crate"
fetched="$(shasum -a 256 "$scratch/published.crate" | cut -d ' ' -f 1)"
[ "$fetched" = "$cksum" ] \
    || refuse "$url is not the crate $index lists for $name $version: its checksum is $fetched, and $cksum is listed"

# The crate Cargo packages of the runtime as the commit has it. --locked: a lock that no longer fits
# the manifest is not resolved again here, against whatever the registry has today.
(cd "$tree" && said_if_it_fails cargo package --locked --no-verify --allow-dirty \
    --manifest-path "$manifest" --target-dir "$scratch/target") \
    || refuse "cargo could not package $directory as $commit has it"

mkdir "$scratch/published" "$scratch/now"
tar -xzf "$scratch/published.crate" -C "$scratch/published"
tar -xzf "$scratch/target/package/$name-$version.crate" -C "$scratch/now"
published_root="$scratch/published/$name-$version"
now_root="$scratch/now/$name-$version"
[ -d "$published_root" ] || refuse "$url does not hold $name-$version/, as a crate does"

files() {
    (cd "$1" && find . -type f ! -path ./.cargo_vcs_info.json | sed 's#^\./##' | LC_ALL=C sort)
}
files "$published_root" > "$scratch/published.files"
files "$now_root" > "$scratch/now.files"
added="$(LC_ALL=C comm -13 "$scratch/published.files" "$scratch/now.files")"
removed="$(LC_ALL=C comm -23 "$scratch/published.files" "$scratch/now.files")"
changed=""
while IFS= read -r file; do
    cmp -s "$published_root/$file" "$now_root/$file" || changed+="$file"$'\n'
done < <(LC_ALL=C comm -12 "$scratch/published.files" "$scratch/now.files")

if [ -n "$added$removed$changed" ]; then
    {
        echo "$name $version is published on $index, and $directory as $commit has it is not what was published at that version."
        [ -z "$changed" ] || printf 'Changed:\n%s' "$(printf '%s' "$changed" | sed 's/^/  /')"$'\n'
        [ -z "$added" ] || printf 'Added:\n%s\n' "$(printf '%s\n' "$added" | sed 's/^/  /')"
        [ -z "$removed" ] || printf 'Removed:\n%s\n' "$(printf '%s\n' "$removed" | sed 's/^/  /')"
        echo "A published version is not published again: give the runtime another version in $directory/Cargo.toml."
    } >&2
    exit 1
fi

echo "$name $version is published on $index, and is this runtime"
