#!/usr/bin/env bash
# Holds what scripts/publish-rust-runtime.sh asks to what it has to answer, each at the least that
# shows it.
#
# What is read out of a registry's answers, and what one crate has that another has not, is read by
# the functions of scripts/rust-runtime.sh, of files; so each is held of a few lines and a crate of a
# few files made here, without a registry, Cargo, or this runtime:
#
#   - an index line lists a version, yanked or not, and an index without the version does not list
#     it; nothing, blanks, what is not JSON, `{}`, `null`, a line of another crate and the version
#     twice end what reads them, and are taken neither for a listing nor for one without it; and an
#     index that cannot be reached ends it too;
#   - a config says where a crate is, as a directory or as a template, and one that names no place
#     ends what reads it;
#   - a crate is held to the checksum listed and to being a crate;
#   - two crates holding the same files, packed at other times, with another commit named in
#     .cargo_vcs_info.json, hold the same; and what one changed, added and has not is said, in that
#     order;
#   - a commit no ref reaches is checked out into a repository of its own, clean, with a file whose
#     name begins with a dot tracked, as Cargo packages it.
#
# Then a publication, once on each of its paths, of a runtime of four files, with a `cargo` that
# records what `cargo publish` is asked and publishes nothing, and Cargo configured to take another
# registry by default. These ask crates.io's index, for what it never takes back and never has: a
# commit at 0.2.0 that is not what 0.2.0 is is refused before Cargo is asked to publish, naming among
# what it added the file whose name begins with a dot, so the crate compared is Cargo's of a
# checkout; and one at a
# version nobody publishes is published out of a checkout of that commit, to crates.io named to
# Cargo. A publication asked of another index is refused before anything.
#
# The commits are made here, of what they are said to hold, and are reached by no ref. Needs Cargo,
# jq, and crates.io.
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

work="$(mktemp -d)"
trap 'kill $(jobs -p) 2>/dev/null || true; rm -rf "$work"' EXIT

fail() {
    echo "$*" >&2
    exit 1
}

# Runs a function of rust-runtime.sh where it may end what runs it, and prints what it said and how
# it came out: "true" or "false" for what it answered, or nothing after what it said where it ended.
outcome() {
    ( if "$@"; then echo true; else echo false; fi ) 2>&1 || true
}
# Holds <said>, what outcome printed, to having ended and said <words>.
ended() {
    case "$1" in
        *true | *false) fail "$2 was answered, and should have ended what read it:
$1" ;;
        *"$3"*) ;;
        *) fail "$2 ended what read it, and did not say '$3':
$1" ;;
    esac
}

name=a-crate
line() {
    printf '{"name":"%s","vers":"%s","deps":[],"cksum":"%s","features":{},"yanked":%s}\n' \
        "$1" "$2" "${4:-$(printf '%064d' 0)}" "${3:-false}"
}

# A commit of the files of <dir>, at their paths there, and no others, reached by no ref: its index
# is its own, so this clone's is not touched.
commit_of() {
    local with="$1" message="$2"
    local index
    index="$work/index.$(basename "$with")"
    (cd "$with" && find . -type f | sed 's#^\./##' | LC_ALL=C sort) > "$index.paths"
    sed "s#^#$with/#" "$index.paths" | git hash-object -w --stdin-paths > "$index.blobs"
    paste "$index.blobs" "$index.paths" | awk -F '\t' '{ print "100644 blob " $1 "\t" $2 }' \
        | GIT_INDEX_FILE="$index" git update-index --index-info
    git commit-tree "$(GIT_INDEX_FILE="$index" git write-tree)" -m "$message"
}

# A publication, against crates.io, of a runtime of four files at <version>, one of them a file Git
# tracks whose name begins with a dot,, run beside what is
# held below, since what it waits for is crates.io: what it said, how it ended, and what Cargo was
# asked to publish are left in <work>/<label>.said, .status and .cargo.
publish="$root/scripts/publish-rust-runtime.sh"
directory="bindings/rust/runtime"
runtime() {
    local into="$work/runtime.$1"
    mkdir -p "$into/$directory/src"
    git show HEAD:rust-toolchain.toml > "$into/rust-toolchain.toml"
    printf '[package]\nname = "souther-binding-runtime"\nversion = "%s"\nedition = "2024"\n' "$1" \
        > "$into/$directory/Cargo.toml"
    printf 'version = 4\n\n[[package]]\nname = "souther-binding-runtime"\nversion = "%s"\n' "$1" \
        > "$into/$directory/Cargo.lock"
    : > "$into/$directory/src/lib.rs"
    # Tracked, and so in the crate Cargo packages out of a checkout, and in no crate published.
    printf 'tracked\n' > "$into/$directory/.tracked-data"
    commit_of "$into" "a runtime of four files at $1"
}
real_cargo="$(command -v cargo)"
mkdir "$work/bin"
printf '#!/usr/bin/env bash\nif [ "${1:-}" = publish ]; then\n    printf "%%s\\n" "$(git rev-parse HEAD)" "$*" >> "$PUBLISHED_INTO"\n    exit 0\nfi\nexec %q "$@"\n' \
    "$real_cargo" > "$work/bin/cargo"
chmod +x "$work/bin/cargo"
publication() {
    local label="$1"
    shift
    (
        status=0
        PATH="$work/bin:$PATH" CARGO_REGISTRY_DEFAULT=elsewhere PUBLISHED_INTO="$work/$label.cargo" \
            "$publish" "$@" > "$work/$label.said" 2>&1 || status=$?
        echo "$status" > "$work/$label.status"
    ) &
}
republished="$(runtime 0.2.0)"
fresh="$(runtime 0.0.0-never-published)"
publication elsewhere http://127.0.0.1:1 HEAD
publication republished https://index.crates.io "$republished"
publication fresh https://index.crates.io "$fresh"

# What an index lists.
{ line "$name" 1.0.0 true; line "$name" 0.9.0; } > "$work/index"
said="$(outcome listing_of "$work/index" "$name" 1.0.0 "$work/listed" index)"
[ "$said" = true ] || fail "an index listing $name 1.0.0, yanked, did not list it:
$said"
[ "$(jq -r .vers "$work/listed")" = 1.0.0 ] || fail "the line listing $name 1.0.0 is $(cat "$work/listed")"
said="$(outcome listing_of "$work/index" "$name" 2.0.0 "$work/listed" index)"
[ "$said" = false ] || fail "an index without $name 2.0.0 listed it:
$said"
answered() {
    printf '%s' "$1" > "$work/answer"
    ended "$(outcome listing_of "$work/answer" "$name" 1.0.0 "$work/listed" index)" "an index answering $2" "$3"
}
answered $'  \n' "blanks" "answered no line"
answered $'not json\n' "what is not JSON" "answered what is not JSON"
answered $'{}\n' "an empty object" "a line that is not a version of $name"
answered $'null\n' "null" "a line that is not a version of $name"
answered "$(line another-crate 1.0.0)" "another crate's line" "a line that is not a version of $name"
answered "$(line "$name" 1.0.0; line "$name" 1.0.0 true)" "the version twice" "1.0.0 2 times"
ended "$(outcome crate_listing http://127.0.0.1:1 "$name" 1.0.0 "$work/listed")" "an index that cannot be reached" \
    "could not ask"

# Where a config says crates are.
line Ab-Crate 1.0.0 false "$(printf '%064d' 1)" > "$work/listed"
printf '{"dl":"https://crates.example/files/"}' > "$work/config"
[ "$(download_url "$work/config" index "$work/listed")" = https://crates.example/files/Ab-Crate/1.0.0/download ] \
    || fail "a config naming a directory said $(download_url "$work/config" index "$work/listed")"
printf '{"dl":"https://crates.example/{prefix}/{lowerprefix}/{crate}-{version}-{sha256-checksum}"}' > "$work/config"
[ "$(download_url "$work/config" index "$work/listed")" \
    = "https://crates.example/Ab/-C/ab/-c/Ab-Crate-1.0.0-$(printf '%064d' 1)" ] \
    || fail "a config naming a template said $(download_url "$work/config" index "$work/listed")"
printf '{"dl":1}' > "$work/config"
ended "$(outcome download_url "$work/config" index "$work/listed")" "a config naming no place" \
    "says nowhere crates are downloaded from"

# A crate as a registry serves it: the files of <dir> under <root>/, packed when <time> says, in the
# order find walks them.
pack() {
    local from="$1" into="$2" top="$3" time="$4" copy
    copy="$(mktemp -d "$work/pack.XXXXXX")"
    cp -R "$from" "$copy/$top"
    find "$copy" -exec touch -t "$time" {} +
    tar -czf "$into" -C "$copy" "$top"
}
mkdir -p "$work/a/src"
printf '[package]\n' > "$work/a/Cargo.toml"
printf 'pub fn a() {}\n' > "$work/a/src/lib.rs"
printf 'README\n' > "$work/a/README.md"
printf '{"git":{"sha1":"%040d"}}\n' 1 > "$work/a/.cargo_vcs_info.json"
pack "$work/a" "$work/a.crate" "$name-1.0.0" 202001010000

# A crate held to its line.
held() {
    line "$name" 1.0.0 false "$(shasum -a 256 "$1" | cut -d ' ' -f 1)" > "$work/listed"
    outcome held_crate "$1" "$work/listed" served
}
said="$(held "$work/a.crate")"
[ "$said" = true ] || fail "a crate held to its own line was refused:
$said"
line "$name" 1.0.0 false "$(printf '%064d' 0)" > "$work/listed"
ended "$(outcome held_crate "$work/a.crate" "$work/listed" served)" "a crate not the one listed" "is not the crate listed"
printf 'not a crate\n' > "$work/plain"
ended "$(held "$work/plain")" "what is not a gzipped tar" "is not a crate"
pack "$work/a" "$work/elsewhere.crate" "other-1.0.0" 202001010000
ended "$(held "$work/elsewhere.crate")" "a crate of another name" "holds no $name-1.0.0/Cargo.toml"
mkdir -p "$work/two/$name-1.0.0" "$work/two/beside"
printf '[package]\n' > "$work/two/$name-1.0.0/Cargo.toml"
printf 'beside\n' > "$work/two/beside/file"
tar -czf "$work/two.crate" -C "$work/two" "$name-1.0.0" beside
ended "$(held "$work/two.crate")" "a crate holding files beside it" "holds what is not under $name-1.0.0/"

# What two crates hold.
differences() {
    mkdir "$work/compared.$3"
    crate_differences "$1" "$2" "$name-1.0.0" "$work/compared.$3"
}
cp -R "$work/a" "$work/again"
printf '{"git":{"sha1":"%040d"}}\n' 2 > "$work/again/.cargo_vcs_info.json"
pack "$work/again" "$work/again.crate" "$name-1.0.0" 202501010000
said="$(differences "$work/a.crate" "$work/again.crate" again)"
[ -z "$said" ] || fail "a crate packed again, at another time and of another commit, differs:
$said"
cp -R "$work/a" "$work/other"
printf 'pub fn b() {}\n' > "$work/other/src/lib.rs"
printf 'new\n' > "$work/other/src/new.rs"
rm "$work/other/README.md"
pack "$work/other" "$work/other.crate" "$name-1.0.0" 202001010000
said="$(differences "$work/a.crate" "$work/other.crate" other)"
[ "$said" = "Changed:
  src/lib.rs
Added:
  src/new.rs
Removed:
  README.md" ] || fail "what a crate changed, added and has not was said as:
$said"

# A checkout of a commit no ref reaches.
mkdir -p "$work/dotted/d"
printf 'tracked\n' > "$work/dotted/d/.tracked"
printf 'file\n' > "$work/dotted/d/file"
dotted="$(commit_of "$work/dotted" "a file whose name begins with a dot")"
checkout_commit "$dotted" "$work/checkout"
[ "$(git -C "$work/checkout" rev-parse HEAD)" = "$dotted" ] || fail "the checkout of $dotted is at another commit"
[ "$(git -C "$work/checkout" ls-files)" = "d/.tracked
d/file" ] || fail "the checkout of $dotted tracks $(git -C "$work/checkout" ls-files)"
[ -z "$(git -C "$work/checkout" status --porcelain)" ] || fail "the checkout of $dotted is not clean"

# The publications.
wait
# Holds the publication <label> to having failed and said <words>.
refused() {
    local said
    said="$(cat "$work/$1.said")"
    if [ "$(cat "$work/$1.status")" -eq 0 ]; then
        fail "a publication $2 passed:
$said"
    fi
    case "$said" in
        *"$3"*) ;;
        *) fail "a publication $2 failed, and did not say '$3':
$said" ;;
    esac
}
refused elsewhere "asked of another index" "a publication goes to crates.io"
refused republished "of a runtime at 0.2.0 that is not what 0.2.0 is" "is not what was published at that version"
refused republished "of a runtime at 0.2.0 with a file whose name begins with a dot" "Added:
  .tracked-data"
[ ! -e "$work/republished.cargo" ] || fail "a publication of a runtime at 0.2.0 that is not what 0.2.0 is asked Cargo to publish"
[ "$(cat "$work/fresh.status")" -eq 0 ] || fail "a publication at a version nobody publishes failed:
$(cat "$work/fresh.said")"
case "$(cat "$work/fresh.cargo")" in
    "$fresh
publish --locked --registry crates-io --manifest-path "*"/$directory/Cargo.toml") ;;
    *) fail "a publication of $fresh asked Cargo:
$(cat "$work/fresh.cargo")
and should have asked it out of a checkout of $fresh: publish --locked --registry crates-io --manifest-path .../$directory/Cargo.toml" ;;
esac

[ "$(clone)" = "$before" ] || fail "checking and publishing the runtime changed this clone"
echo "what a registry answers, what a crate holds, and what a publication is asked are held"
