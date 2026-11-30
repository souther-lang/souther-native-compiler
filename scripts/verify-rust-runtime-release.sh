#!/usr/bin/env bash
# Holds what scripts/publish-rust-runtime.sh asks of a registry to what it has to answer, against a
# registry of its own: a sparse index and its crates served over HTTP from a directory here, so
# nothing turns on what crates.io holds today.
#
#   - a version the index does not list is not published, and passes;
#   - a version the index lists, whose crate is HEAD's runtime as Cargo packages it, passes, though
#     the crate names another commit in .cargo_vcs_info.json and was packed again at another time;
#   - a version the index lists, yanked, whose crate is not HEAD's runtime, fails, and says which
#     files changed, which HEAD added and which it does not have, a lock among them;
#   - an index that cannot be asked, that lists no version, that lists the version twice or answers
#     with what is not JSON, a crate that is not there or is not the one the index lists: each fails,
#     and none of them is taken for a version to give the runtime;
#   - a publication is asked of crates.io and of nothing else, so none is run here.
#
# What is packaged is HEAD, so what is not committed is not in it. Needs Cargo, jq and Python 3, which
# serves the registry, and reaches crates.io's index for the runtime's dependencies, as `cargo package`
# does.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

# What this clone is, which a check reads and does not change.
clone() {
    git for-each-ref --format='%(refname) %(objectname)' refs/heads refs/tags
    git status --porcelain
}
before="$(clone)"

work="$(mktemp -d)"
server=""
# The server is waited for once it is stopped, so the shell has nothing to say of it at the end.
finish() {
    local status=$?
    if [ -n "$server" ]; then
        kill "$server" 2>/dev/null || true
        wait "$server" 2>/dev/null || true
    fi
    rm -rf "$work"
    exit "$status"
}
trap finish EXIT

fail() {
    echo "$*" >&2
    exit 1
}

directory="bindings/rust/runtime"
publish="$root/scripts/publish-rust-runtime.sh"

# HEAD's runtime as Cargo packages it, which the registries below hold as published, or altered.
git archive HEAD | (mkdir "$work/tree" && tar -x -C "$work/tree")
manifest="$work/tree/$directory/Cargo.toml"
identity="$(cd "$work/tree" && cargo metadata --no-deps --format-version 1 --manifest-path "$manifest")"
name="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .name')"
version="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .version')"
(cd "$work/tree" && cargo package --quiet --locked --no-verify --allow-dirty \
    --manifest-path "$manifest" --target-dir "$work/target")
mkdir "$work/crate"
tar -xzf "$work/target/package/$name-$version.crate" -C "$work/crate"
packaged="$work/crate/$name-$version"

# A crate as a registry serves it: what is in <dir>, packed with the commit it names and the time it
# was packed as a registry's own.
pack() {
    local from="$1"
    local into="$2"
    local copy
    copy="$(mktemp -d "$work/pack.XXXXXX")"
    mkdir -p "$(dirname "$into")"
    cp -R "$from" "$copy/$name-$version"
    printf '{\n  "git": {\n    "sha1": "%s"\n  },\n  "path_in_vcs": "%s"\n}\n' \
        0000000000000000000000000000000000000000 "$directory" > "$copy/$name-$version/.cargo_vcs_info.json"
    find "$copy" -exec touch -t 202001010000 {} +
    tar -czf "$into" -C "$copy" "$name-$version"
}

# A registry at <case>: its config, the index's lines for the crate (<index>, a file's content, or
# none where it is not given), and the crate at <crate> served for the version.
registry="$work/registry"
lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
at() {
    printf '%s/%s/%s' "$registry" "$1" "${lower:0:2}/${lower:2:2}/$lower"
}
registry_of() {
    local case="$1"
    mkdir -p "$registry/$case/${lower:0:2}/${lower:2:2}"
    printf '{"dl":"%s/%s/crates","api":"http://127.0.0.1"}\n' "$base" "$case" > "$registry/$case/config.json"
}
listed() {
    local crate="$1"
    local yanked="$2"
    jq -cn --arg n "$name" --arg v "$version" --arg c "$(shasum -a 256 "$crate" | cut -d ' ' -f 1)" \
        --argjson y "$yanked" '{name: $n, vers: $v, deps: [], cksum: $c, features: {}, yanked: $y}'
}
served() {
    printf '%s/%s/crates/%s/%s/download' "$registry" "$1" "$name" "$version"
}

mkdir "$registry"
python3 -u -m http.server 0 --bind 127.0.0.1 --directory "$registry" > "$work/server.log" 2>&1 &
server=$!
port=""
for _ in $(seq 100); do
    port="$(sed -nE 's/.* port ([0-9]+) .*/\1/p' "$work/server.log" | head -1)"
    [ -n "$port" ] && break
    sleep 0.1
done
[ -n "$port" ] || fail "the registry did not start: $(cat "$work/server.log")"
base="http://127.0.0.1:$port"

# Runs a check of HEAD against the registry <case>, and leaves what it said and how it ended.
said=""
status=0
check() {
    status=0
    said="$("$publish" --check "$1" HEAD 2>&1)" || status=$?
}
passes() {
    check "$1"
    [ "$status" -eq 0 ] || fail "a check against $2 failed, and should pass:
$said"
    case "$said" in *"$3"*) ;; *) fail "a check against $2 passed, and did not say '$3':
$said" ;; esac
}
refuses() {
    check "$1"
    [ "$status" -ne 0 ] || fail "a check against $2 passed, and should fail:
$said"
    case "$said" in *"$3"*) ;; *) fail "a check against $2 failed, and did not say '$3':
$said" ;; esac
    case "$said" in *"another version"*) fail "a check against $2 failed for what is not the runtime's, and asked for another version:
$said" ;; esac
}

# Not listed.
registry_of unlisted
passes "$base/unlisted" "an index that has no such crate" "$name $version is not published"

# Listed, and HEAD's runtime.
registry_of same
pack "$packaged" "$(served same)"
listed "$(served same)" false > "$(at same)"
passes "$base/same" "an index listing HEAD's runtime" "$name $version is published on $base/same, and is this runtime"

# Listed, yanked, and not HEAD's runtime: what HEAD changed, added and does not have, in that order.
registry_of changed
cp -R "$packaged" "$work/other"
printf '\n// published otherwise\n' >> "$work/other/src/lib.rs"
printf '[[package]]\nname = "published-otherwise"\nversion = "1.0.0"\n' >> "$work/other/Cargo.lock"
printf '//! only published\n' > "$work/other/src/published.rs"
added="$(cd "$packaged" && find . -type f ! -name Cargo.toml ! -name Cargo.toml.orig ! -name Cargo.lock ! -path ./src/lib.rs \
    | sed 's#^\./##' | LC_ALL=C sort | head -1)"
rm "$work/other/$added"
pack "$work/other" "$(served changed)"
listed "$(served changed)" true > "$(at changed)"
check "$base/changed"
[ "$status" -ne 0 ] || fail "a check against a yanked version that is not HEAD's runtime passed"
expected="$name $version is published on $base/changed, and $directory as HEAD has it is not what was published at that version.
Changed:
  Cargo.lock
  src/lib.rs
Added:
  $added
Removed:
  src/published.rs
A published version is not published again: give the runtime another version in $directory/Cargo.toml."
[ "$said" = "$expected" ] || fail "a check against a version that is not HEAD's runtime said:
$said
and should have said:
$expected"

# Nothing answered, or not an answer.
refuses "http://127.0.0.1:1" "an index that cannot be reached" "could not ask"
registry_of empty
: > "$(at empty)"
refuses "$base/empty" "an index listing no version" "with no version at all"
registry_of garbled
printf 'not json\n' > "$(at garbled)"
refuses "$base/garbled" "an index answering what is not JSON" "is not a line of JSON"
registry_of twice
pack "$packaged" "$(served twice)"
{ listed "$(served twice)" false; listed "$(served twice)" true; } > "$(at twice)"
refuses "$base/twice" "an index listing the version twice" "$version 2 times"
registry_of missing
listed "$(served same)" false > "$(at missing)"
refuses "$base/missing" "an index listing a crate it does not serve" "has no such crate"
registry_of other
pack "$packaged" "$(served other)"
jq -c '.cksum = "0000000000000000000000000000000000000000000000000000000000000000"' "$(at same)" > "$(at other)"
refuses "$base/other" "an index listing another crate's checksum" "is not the crate"

# A publication is of crates.io's, and is refused before anything is packaged against another.
status=0
said="$("$publish" "$base/same" HEAD 2>&1)" || status=$?
[ "$status" -ne 0 ] || fail "a publication asked of $base/same was run"
case "$said" in *"a publication goes to crates.io"*) ;; *) fail "a publication asked of $base/same said:
$said" ;; esac

[ "$(clone)" = "$before" ] || fail "checking the runtime changed this clone"
echo "a check holds $name $version to what a registry lists of it"
