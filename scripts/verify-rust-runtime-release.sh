#!/usr/bin/env bash
# Holds what scripts/publish-rust-runtime.sh asks to what it has to answer. A check is asked of a
# registry of its own, a sparse index and its crates served over HTTP from a directory here, so it
# turns on nothing crates.io holds:
#
#   - a version the index does not list is not published, and passes;
#   - a version the index lists, whose crate is HEAD's runtime as Cargo packages it, passes, though
#     the crate names another commit in .cargo_vcs_info.json and was packed again at another time;
#   - a version the index lists, yanked, whose crate is not HEAD's runtime, fails, and says which
#     files changed, which HEAD added and which it does not have, a lock among them;
#   - a commit that adds a file whose name begins with a dot fails against HEAD's crate: the runtime
#     is packaged out of a checkout of the commit, as `cargo publish` packages it, and not out of
#     this clone's working tree, nor out of a tree Cargo selects files of by other rules;
#   - an index that cannot be asked, that answers nothing, what is not JSON, JSON that is not a line
#     of the crate's versions, or the version twice, a config that says nowhere crates are, a crate
#     that is not there or is not the one the index lists: each fails, and none of them is taken
#     for a version to give the runtime.
#
# A publication goes to crates.io and is asked of crates.io and nothing else, so it is held with a
# `cargo` that records what `cargo publish` is asked and publishes nothing, against what crates.io
# never takes back and never has: a commit at 0.2.0 that is not what 0.2.0 is, which is refused
# before Cargo is asked to publish; and a commit at a version nobody publishes, which is published
# out of a checkout of that commit, to crates.io named to Cargo, though Cargo is configured to take
# another registry by default.
#
# The commits are made of HEAD and are reached by no ref: what is not committed is in none of them.
# Needs Cargo, jq and Python 3, which serves the registry, and reaches crates.io's index for the
# runtime's dependencies, as `cargo package` does, and for the publication.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

. "$root/scripts/asking.sh"
. "$root/scripts/rust-runtime.sh"

# What this clone is, which a check and a publication read and do not change.
clone() {
    git for-each-ref --format='%(refname) %(objectname)' refs/heads refs/tags
    git status --porcelain
}
before="$(clone)"

# The registry's server is stopped and waited for wherever this ends, so the shell has nothing to say
# of it, and the script ends as it was ending.
server=""
finish() {
    local status=$?
    if [ -n "$server" ]; then
        kill "$server" 2>/dev/null || true
        wait "$server" 2>/dev/null || true
    fi
    rm -rf "$1"
    exit "$status"
}

work="$(mktemp -d)"
trap 'finish "$work"' EXIT

fail() {
    echo "$*" >&2
    exit 1
}

directory="bindings/rust/runtime"
publish="$root/scripts/publish-rust-runtime.sh"

# HEAD's runtime as Cargo packages it, which the registries below hold as published, or altered.
checkout_commit HEAD "$work/head"
manifest="$work/head/$directory/Cargo.toml"
identity="$(cd "$work/head" && cargo metadata --no-deps --format-version 1 --manifest-path "$manifest")"
name="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .name')"
version="$(printf '%s' "$identity" | jq -r --arg m "$manifest" '.packages[] | select(.manifest_path == $m) | .version')"
(cd "$work/head" && cargo package --quiet --locked --no-verify --registry crates-io \
    --manifest-path "$manifest" --target-dir "$work/target")
mkdir "$work/crate"
tar -xzf "$work/target/package/$name-$version.crate" -C "$work/crate"
packaged="$work/crate/$name-$version"

# A commit of HEAD with the files under <dir>, at the paths they have there, put in its tree, and
# with no ref: the index it is made in is one of its own, so this clone's index is not touched.
made=0
commit_of() {
    local with="$1"
    local message="$2"
    made=$((made + 1))
    local index="$work/index.$made"
    GIT_INDEX_FILE="$index" git read-tree HEAD
    local path blob
    while IFS= read -r path; do
        blob="$(git hash-object -w "$with/$path")"
        GIT_INDEX_FILE="$index" git update-index --add --cacheinfo 100644 "$blob" "$path"
    done < <(cd "$with" && find . -type f | sed 's#^\./##')
    git commit-tree "$(GIT_INDEX_FILE="$index" git write-tree)" -p HEAD -m "$message"
}

# The runtime's manifest and lock as HEAD has them, at another version, under <dir>.
at_version() {
    local into="$1"
    local other="$2"
    mkdir -p "$into/$directory"
    git show "HEAD:$directory/Cargo.toml" | awk -v v="$other" '
        !done && /^version = / { print "version = \"" v "\""; done = 1; next } { print }' \
        > "$into/$directory/Cargo.toml"
    git show "HEAD:$directory/Cargo.lock" | awk -v n="$name" -v v="$other" '
        $0 == "name = \"" n "\"" { print; named = 1; next }
        named && /^version = / { print "version = \"" v "\""; named = 0; next } { named = 0; print }' \
        > "$into/$directory/Cargo.lock"
}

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

# A registry at <case>: its config, the index's lines for the crate (at), and the crate served for
# the version (served).
registry="$work/registry"
lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
at() {
    printf '%s/%s/%s/%s' "$registry" "$1" "$(index_prefix "$lower")" "$lower"
}
registry_of() {
    local case="$1"
    mkdir -p "$(dirname "$(at "$case")")"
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

# Runs a check of <commit> (HEAD) against the registry <case>, and leaves what it said and how it
# ended.
said=""
status=0
check() {
    status=0
    said="$("$publish" --check "$1" "${2:-HEAD}" 2>&1)" || status=$?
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
    ! -path ./.cargo_vcs_info.json | sed 's#^\./##' | LC_ALL=C sort | head -1)"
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

# A file Git tracks whose name begins with a dot is in the crate Cargo publishes, and so in the one
# compared.
mkdir -p "$work/dotted/$directory"
printf 'tracked\n' > "$work/dotted/$directory/.tracked-data"
dotted="$(commit_of "$work/dotted" "HEAD with a file whose name begins with a dot")"
check "$base/same" "$dotted"
[ "$status" -ne 0 ] || fail "a commit that adds $directory/.tracked-data passed against HEAD's crate"
case "$said" in *"Added:
  .tracked-data
A published version"*) ;; *) fail "a commit that adds $directory/.tracked-data said:
$said" ;; esac

# Nothing answered, or not an answer.
refuses "http://127.0.0.1:1" "an index that cannot be reached" "could not ask"
# What an index answers is read by crate_listing, which scripts/rust-cart-example.sh reads crates.io
# with too, so each answer that is not a listing is held there, without a checkout for each: it ends
# what runs it, and says why, and is answered neither as listed nor as not.
answered() {
    local case="$1"
    registry_of "$case"
    printf '%s' "$2" > "$(at "$case")"
    local read
    read="$( (if crate_listing "$base/$case" "$name" "$version" "$work/listed.$case"; then echo listed; else echo unlisted; fi) 2>&1)" || true
    case "$read" in
        *listed) fail "an index answering $3 was read as a listing that says the version is $read:
$read" ;;
        *"$4"*) ;;
        *) fail "an index answering $3 ended the read, and did not say '$4':
$read" ;;
    esac
}
answered empty '' "nothing" "answered no line"
answered blank $'  \n' "blanks" "answered no line"
answered garbled $'not json\n' "what is not JSON" "is not JSON"
answered object $'{}\n' "an empty object" "is not a version of $name"
answered null $'null\n' "null" "is not a version of $name"
answered stranger "$(listed "$(served same)" false | jq -c '.name = "another-crate"')" "another crate's version" \
    "is not a version of $name"
answered twice "$(listed "$(served same)" false; listed "$(served same)" true)" "the version twice" "$version 2 times"
# The crate a line lists is fetched by fetch_listed_crate, held there the same way: the crate of a
# registry that serves it is fetched, and one that is not there, not the one listed, or not a crate,
# and a config naming no place for crates, end what runs it.
fetches() {
    local case="$1"
    local read
    read="$( (fetch_listed_crate "$base/$case" "$(at "$case")" "$work/fetched.$case" && echo fetched) 2>&1)" || true
    case "$read" in
        *fetched) [ -z "${3:-}" ] || fail "the crate of an index $2 was fetched:
$read" ;;
        *"${3:-}"*) [ -n "${3:-}" ] || fail "the crate of an index $2 was not fetched:
$read" ;;
        *) fail "the crate of an index $2 was not fetched, and it did not say '$3':
$read" ;;
    esac
}
fetches same "listing HEAD's crate"
registry_of nowhere
pack "$packaged" "$(served nowhere)"
listed "$(served nowhere)" false > "$(at nowhere)"
printf '{"dl":1}\n' > "$registry/nowhere/config.json"
fetches nowhere "whose config names no place for crates" "says nowhere crates are"
registry_of missing
listed "$(served same)" false > "$(at missing)"
fetches missing "listing a crate it does not serve" "has no such crate"
registry_of other
pack "$packaged" "$(served other)"
jq -c '.cksum = "0000000000000000000000000000000000000000000000000000000000000000"' "$(at same)" > "$(at other)"
fetches other "listing another crate's checksum" "is not the crate"
registry_of plain
mkdir -p "$(dirname "$(served plain)")"
printf 'not a crate\n' > "$(served plain)"
listed "$(served plain)" false > "$(at plain)"
fetches plain "serving what is not a crate" "is not a crate"

# A publication is of crates.io's, and is refused before anything is packaged against another.
status=0
said="$("$publish" "$base/same" HEAD 2>&1)" || status=$?
[ "$status" -ne 0 ] || fail "a publication asked of $base/same was run"
case "$said" in *"a publication goes to crates.io"*) ;; *) fail "a publication asked of $base/same said:
$said" ;; esac

# A publication, with a cargo that records where `cargo publish` is run and what it is asked, and is
# Cargo for everything else.
real_cargo="$(command -v cargo)"
mkdir "$work/bin"
printf '#!/usr/bin/env bash\nif [ "${1:-}" = publish ]; then\n    printf "%%s\\n" "$(git rev-parse HEAD)" "$*" >> %q\n    exit 0\nfi\nexec %q "$@"\n' \
    "$work/published" "$real_cargo" > "$work/bin/cargo"
chmod +x "$work/bin/cargo"
publishes() {
    status=0
    said="$(PATH="$work/bin:$PATH" CARGO_REGISTRY_DEFAULT=elsewhere "$publish" https://index.crates.io "$1" 2>&1)" \
        || status=$?
}

at_version "$work/republished" 0.2.0
republished="$(commit_of "$work/republished" "HEAD at 0.2.0, which it is not")"
publishes "$republished"
[ "$status" -ne 0 ] || fail "a publication of a commit at 0.2.0 that is not what 0.2.0 is passed:
$said"
case "$said" in *"is not what was published at that version"*) ;; *) fail "a publication of a commit at 0.2.0 said:
$said" ;; esac
[ ! -e "$work/published" ] || fail "a publication of a commit at 0.2.0 that is not what 0.2.0 is asked Cargo to publish"

unpublished=0.0.0-never-published
at_version "$work/unpublished" "$unpublished"
fresh="$(commit_of "$work/unpublished" "HEAD at a version nobody publishes")"
publishes "$fresh"
[ "$status" -eq 0 ] || fail "a publication of a commit at $unpublished failed:
$said"
expected="$fresh
publish --locked --registry crates-io --manifest-path"
case "$(cat "$work/published" 2>/dev/null)" in
    "$expected "*"/$directory/Cargo.toml") ;;
    *) fail "a publication of $fresh asked Cargo:
$(cat "$work/published" 2>/dev/null)
and should have asked it, out of a checkout of $fresh:
$expected .../$directory/Cargo.toml" ;;
esac

[ "$(clone)" = "$before" ] || fail "checking and publishing the runtime changed this clone"
echo "a check holds $name $version to what a registry lists of it, and a publication publishes the commit it checked"
