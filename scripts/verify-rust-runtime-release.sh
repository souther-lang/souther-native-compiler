#!/usr/bin/env bash
# Holds what scripts/publish-rust-runtime.sh asks to what it has to answer, each at the least that
# shows it.
#
# What is read out of a registry's answers, and what one crate has that another has not, is read by
# the functions of scripts/rust-runtime.sh and by scripts/crates.py, of files; so each is held of a
# few lines and a crate of a few files made here, without a registry, Cargo, or this runtime:
#
#   - an index line lists a version, yanked or not, and with build metadata or without, which a
#     registry does not tell apart; an index of other versions does not list it; nothing, blanks,
#     what is not JSON, `{}`, `null`, a line of another crate and the version twice end what reads
#     them, and are taken neither for a listing nor for one without it, and so does a listing that
#     cannot be kept, and an index that cannot be reached; and the runtime's own version is refused
#     where it has build metadata;
#   - a config says where a crate is, as a directory or as a template, and one that names no place
#     ends what reads it;
#   - a crate is held to the checksum listed and to being a crate: a gzipped tar of regular files
#     under its root, each once, and no link and no path climbing out of it;
#   - two crates holding the same files, packed at other times, with another commit named in
#     .cargo_vcs_info.json, hold the same; and what one changed, added and has not is said, in that
#     order, a file that only came to be executable among what changed;
#   - a commit no ref reaches is checked out into a repository of its own, clean, with a file whose
#     name begins with a dot tracked, as Cargo packages it.
#
# Then a publication, once on each of its paths, of a runtime of four files, with a `cargo` that
# records what `cargo publish` is asked and publishes nothing, and Cargo configured to take another
# registry by default. A runtime at 0.2.0 that is not what 0.2.0 is is refused before Cargo is asked
# to publish, naming among what it added the file whose name begins with a dot, so the crate
# compared is Cargo's of a checkout: this asks crates.io, which does not take a version back. A
# runtime whose name is longer than crates.io takes, so that crates.io has no such crate, is
# published out of a checkout of its commit, to crates.io named to Cargo. A runtime whose version
# has build metadata, and a publication asked of another index, are refused before any index is
# asked. And a runtime that a registry served here lists, as the crate packaged of a checkout of its
# commit, passes a check.
#
# Git runs with no configuration but the clone's own, and every commit made here says who makes it
# (scripts/verifying.sh). Needs Cargo, jq, Python 3, and crates.io.
#
# Each way scripts/publish-rust-runtime.sh ends, and where it is held. A test added or taken out is
# held to this, so that no way it ends is left without one:
#
#   version with build metadata, refused before any index ........ the run "metadata"
#   publication asked of another index, refused ................... the run "elsewhere"
#   index not asked, or not a listing, ending it .................. listing_of, crate_listing
#   not listed, checked: passes ................................... listing_of, and build.yml's
#                                                                   own --check of crates.io
#   not listed, published: cargo publish of the checkout ........... the run "fresh"
#   listed, crate not there, not the one listed, not a crate ....... download_url, held_crate,
#                                                                   and the Python of crates.py
#   listed, and what Cargo packages: passes ........................ the run "listed"
#   listed, and not: refused, and Cargo not asked to publish ....... the run "republished"
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

. "$root/scripts/asking.sh"
. "$root/scripts/rust-runtime.sh"
. "$root/scripts/verifying.sh"


work="$(mktemp -d)"
trap 'kill $(jobs -p) 2>/dev/null || true; rm -rf "$work"' EXIT
git_of_the_clone_alone
before="$(clone)"

fail() {
    echo "$*" >&2
    exit 1
}

# Runs a function of rust-runtime.sh in a shell of its own, which the function may end, and prints
# what it said and, where it answered rather than ended, what it set `crate_listed` to. How it ends
# says which: whether it answered is never read out of what it printed.
outcome() {
    ( crate_listed=""; "$@" || exit; printf '%s' "$crate_listed" ) 2>&1
}
# Holds the function run by the rest of the arguments to answering <answer>, as <why>.
answers() {
    local answer="$1" why="$2" said
    shift 2
    said="$(outcome "$@")" || fail "$why ended what read it:
$said"
    [ "$said" = "$answer" ] || fail "$why answered '$said', and should have answered '$answer'"
}
# Holds the function run by the rest of the arguments to ending what runs it and saying <words>, as
# <why>.
ended() {
    local why="$1" words="$2" said
    shift 2
    if said="$(outcome "$@")"; then
        fail "$why was answered, and should have ended what read it:
$said"
    fi
    case "$said" in
        *"$words"*) ;;
        *) fail "$why ended what read it, and did not say '$words':
$said" ;;
    esac
}

name=a-crate
line() {
    printf '{"name":"%s","vers":"%s","deps":[],"cksum":"%s","features":{},"yanked":%s}\n' \
        "$1" "$2" "${4:-$(printf '%064d' 0)}" "${3:-false}"
}


# A publication of a runtime of four files named <name> at <version>, one of them a file Git tracks
# whose name begins with a dot, run beside what is held below, since what it waits for is an index:
# what it said, how it ended, and what Cargo was asked to publish are left in <work>/<label>.said,
# .status and .cargo.
publish="$root/scripts/publish-rust-runtime.sh"
directory="bindings/rust/runtime"
runtime() {
    local into="$work/runtime.$2"
    mkdir -p "$into/$directory/src"
    cp "$work/rust-toolchain.toml" "$into/rust-toolchain.toml"
    printf '[package]\nname = "%s"\nversion = "%s"\nedition = "2024"\n' "$1" "$2" \
        > "$into/$directory/Cargo.toml"
    printf 'version = 4\n\n[[package]]\nname = "%s"\nversion = "%s"\n' "$1" "$2" \
        > "$into/$directory/Cargo.lock"
    : > "$into/$directory/src/lib.rs"
    # Tracked, and so in the crate Cargo packages out of a checkout, and in no crate published.
    printf 'tracked\n' > "$into/$directory/.tracked-data"
    commit_of "$into" "a runtime of four files at $2"
}
real_cargo="$(command -v cargo)"
mkdir "$work/bin"
printf '#!/usr/bin/env bash\nif [ "${1:-}" = publish ]; then\n    printf "%%s\\n" "$(git rev-parse HEAD)" "$*" >> "$PUBLISHED_INTO"\n    exit 0\nfi\nexec %q "$@"\n' \
    "$real_cargo" > "$work/bin/cargo"
chmod +x "$work/bin/cargo"
publication() {
    local label="$1"
    shift
    in_background "$label" env PATH="$work/bin:$PATH" CARGO_REGISTRY_DEFAULT=elsewhere \
        PUBLISHED_INTO="$work/$label.cargo" "$publish" "$@"
}
git show HEAD:rust-toolchain.toml > "$work/rust-toolchain.toml"
# crates.io takes names of 64 characters at most, so it has no crate of this one.
unheard="$(printf 'unheard-of-%054d' 0)"
republished="$(runtime souther-binding-runtime 0.2.0)"
fresh="$(runtime "$unheard" 0.1.0)"
metadata="$(runtime souther-binding-runtime 0.2.0+modified)"
publication elsewhere http://127.0.0.1:1 HEAD
publication metadata --check http://127.0.0.1:1 "$metadata"
publication republished https://index.crates.io "$republished"
publication fresh https://index.crates.io "$fresh"

# And a check of a runtime a registry lists as Cargo packages it, which passes: a registry served here
# for the length of it, from a directory, listing the crate packaged of a checkout of its commit.
listed="$(runtime listed-runtime 1.0.0)"
# The registry's process is the subshell's, not the function's: the trap that stops it runs as the
# subshell ends, after the function has.
server=""
listed_runtime_checked() {
    local served port
    checkout_commit "$listed" "$work/listed.checkout"
    (cd "$work/listed.checkout" && cargo package --quiet --locked --no-verify --registry crates-io \
        --manifest-path "$directory/Cargo.toml" --target-dir "$work/listed.target")
    served="$work/registry/crates/listed-runtime/1.0.0"
    mkdir -p "$served" "$work/registry/$(index_prefix listed-runtime)"
    cp "$work/listed.target/package/listed-runtime-1.0.0.crate" "$served/download"
    line listed-runtime 1.0.0 false "$(shasum -a 256 "$served/download" | cut -d ' ' -f 1)" \
        > "$work/registry/$(index_prefix listed-runtime)/listed-runtime"
    python3 -I -B -u -m http.server 0 --bind 127.0.0.1 --directory "$work/registry" > "$work/server.log" 2>&1 &
    server=$!
    # This trap takes the place of in_background's, and does what it did: says how this ended, after
    # stopping the registry, which is not left serving however this ends. `ended` is assigned in the
    # trap's own text, which shellcheck does not read as an assignment.
    # shellcheck disable=SC2154
    trap 'ended=$?; [ -z "${server:-}" ] || kill "$server" 2>/dev/null || true; printf "%s" "$ended" > "$work/listed.status"' EXIT
    # As long as the registry takes to start, which a runner's first Python can take seconds to, and
    # no longer than it is running: what ends it is a registry that stopped, never a count of tries.
    port=""
    while [ -z "$port" ] && kill -0 "$server" 2>/dev/null; do
        sleep 0.02
        port="$(sed -nE 's/.* port ([0-9]+) .*/\1/p' "$work/server.log")"
        port="${port%%$'\n'*}"
    done
    [ -n "$port" ] || stop_because "the registry did not start: $(cat "$work/server.log")"
    printf '{"dl":"http://127.0.0.1:%s/crates"}' "$port" > "$work/registry/config.json"
    "$publish" --check "http://127.0.0.1:$port" "$listed"
}
in_background listed listed_runtime_checked

# And in_background itself: a function given it that fails on a step is stopped there, and is said
# to have failed, though a step after it would pass.
stopped_midway() {
    false
    echo "went on"
}
in_background midway stopped_midway

# What an index lists.
{ line "$name" 1.0.0 true; line "$name" 0.9.0; } > "$work/index"
answers true "an index listing $name 1.0.0, yanked," listing_of "$work/index" "$name" 1.0.0 "$work/listed" index
[ "$(jq -r .vers "$work/listed")" = 1.0.0 ] || fail "the line listing $name 1.0.0 is $(cat "$work/listed")"
answers true "an index listing $name 1.0.0, asked for 1.0.0+other, which a registry takes for it," \
    listing_of "$work/index" "$name" 1.0.0+other "$work/listed" index
answers false "an index of other versions than $name 2.0.0" listing_of "$work/index" "$name" 2.0.0 "$work/listed" index
ended "a listing that cannot be kept" "could not keep what index lists" \
    listing_of "$work/index" "$name" 1.0.0 "$work" index
[ -n "$(crate_version_refusal 0.2.0+modified)" ] || fail "a runtime's version with build metadata was not refused"
[ -z "$(crate_version_refusal 0.2.0-rc.1)" ] || fail "a runtime's prerelease version was refused"
answered() {
    printf '%s' "$1" > "$work/answer"
    ended "an index answering $2" "$3" listing_of "$work/answer" "$name" 1.0.0 "$work/listed" index
}
answered $'  \n' "blanks" "answered no line"
answered $'not json\n' "what is not JSON" "answered what is not JSON"
answered $'{}\n' "an empty object" "a line that is not a version of $name"
answered $'null\n' "null" "a line that is not a version of $name"
answered "$(line another-crate 1.0.0)" "another crate's line" "a line that is not a version of $name"
answered "$(line "$name" 1.0.0; line "$name" 1.0.0 true)" "the version twice" "1.0.0 2 times"
ended "an index that cannot be reached" "could not ask" crate_listing http://127.0.0.1:1 "$name" 1.0.0 "$work/listed"

# Where a config says crates are.
line Ab-Crate 1.0.0 false "$(printf '%064d' 1)" > "$work/listed"
printf '{"dl":"https://crates.example/files/"}' > "$work/config"
answers https://crates.example/files/Ab-Crate/1.0.0/download "a config naming a directory" \
    download_url "$work/config" index "$work/listed"
printf '{"dl":"https://crates.example/{prefix}/{lowerprefix}/{crate}-{version}-{sha256-checksum}"}' > "$work/config"
answers "https://crates.example/Ab/-C/ab/-c/Ab-Crate-1.0.0-$(printf '%064d' 1)" "a config naming a template" \
    download_url "$work/config" index "$work/listed"
printf '{"dl":1}' > "$work/config"
ended "a config naming no place" "says nowhere crates are downloaded from" \
    download_url "$work/config" index "$work/listed"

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
line "$name" 1.0.0 false "$(shasum -a 256 "$work/a.crate" | cut -d ' ' -f 1)" > "$work/listed"
answers "" "a crate held to its own line" held_crate "$work/a.crate" "$work/listed" served
line "$name" 1.0.0 false "$(printf '%064d' 0)" > "$work/listed"
ended "a crate not the one listed" "is not the crate listed" held_crate "$work/a.crate" "$work/listed" served

# What two crates hold.
differences() {
    crate_differences "$1" "$2" "$name-1.0.0"
}
cp -R "$work/a" "$work/other"
printf 'pub fn b() {}\n' > "$work/other/src/lib.rs"
printf 'new\n' > "$work/other/src/new.rs"
rm "$work/other/README.md"
pack "$work/other" "$work/other.crate" "$name-1.0.0" 202001010000
said="$(differences "$work/a.crate" "$work/other.crate")"
[ "$said" = "Changed:
  src/lib.rs
Added:
  src/new.rs
Removed:
  README.md" ] || fail "what a crate changed, added and has not was said as:
$said"

# What scripts/crates.py takes a crate to be, held in one Python, of archives it writes itself: what
# tar would not write, and what Cargo writes, a file packed as 0755 or 0644 by whether its owner may
# run it.
python3 -I -B - "$root/scripts/crates.py" "$work" <<'PYTHON'
import importlib.util, io, sys, tarfile

spec = importlib.util.spec_from_file_location("crates", sys.argv[1])
crates = importlib.util.module_from_spec(spec)
spec.loader.exec_module(crates)
work, root = sys.argv[2], "a-crate-1.0.0"
base = [("Cargo.toml", b"[package]\n"), ("src/lib.rs", b"pub fn a() {}\n"), ("README.md", b"R\n"),
        (".cargo_vcs_info.json", b'{"git":{"sha1":"1"}}')]
made = 0


def archive(members, top=root):
    """A crate of (path, data[, mode[, type, link]]) under <top>/, written to a file of its own."""
    global made
    made += 1
    path = f"{work}/model.{made}.crate"
    with tarfile.open(path, "w:gz") as out:
        for member in members:
            name, data, mode, kind, link = tuple(member) + (0o644, tarfile.REGTYPE, "")[len(member) - 2:]
            info = tarfile.TarInfo(name if name.startswith("/") or top is None else f"{top}/{name}")
            info.mode, info.type, info.linkname, info.mtime = mode, kind, link, 1_600_000_000 + made
            info.size = len(data) if kind == tarfile.REGTYPE else 0
            out.addfile(info, io.BytesIO(data) if kind == tarfile.REGTYPE else None)
    return path


failures = []


def refused(why, members, words, top=root):
    try:
        crates.entries(archive(members, top), root)
        failures.append(f"{why} was taken for a crate")
    except crates.NotACrate as refusal:
        if words not in str(refusal):
            failures.append(f"{why} was refused, and did not say {words!r}: {refusal}")


def differ(why, members, expected):
    said = crates.differences(crates.entries(archive(base), root), crates.entries(archive(members), root))
    if said != expected:
        failures.append(f"{why} was said as {said}, and should have been {expected}")


differ("the same files packed again, later, in another order and of another commit",
       [base[2], base[1], base[0], (".cargo_vcs_info.json", b'{"git":{"sha1":"2"}}')], [])
differ("a file that came to be executable", [base[0], ("src/lib.rs", base[1][1], 0o755)] + base[2:],
       ["Changed:", "  src/lib.rs (executable)"])
refused("a link", base + [("LINK.md", b"", 0o777, tarfile.SYMTYPE, "README.md")], "is not a regular file")
refused("a path climbing out", base + [("../climbed", b"x")], "is not a name under")
refused("a path through .", base + [("./Cargo.toml", b"x")], "is not a name under")
refused("an absolute path", base + [("/etc/climbed", b"x")], "is not a name under")
refused("a file twice", base + [base[0]], "twice")
refused("a crate under another root", base, "is not a name under", top="other-1.0.0")
refused("a file beside the root", [(f"{root}/{n}", d) for n, d in base] + [("beside/file", b"x")],
        "is not a name under", top=None)
refused("a crate without its manifest", base[1:], "holds no")
refused("a name with a control character", base + [("bad\nname", b"x")], "is not a name under")
refused("a file a file is under", base + [("src", b"x")], "as a file and as a directory")
refused("a directory no file is under", base + [("empty", b"", 0o755, tarfile.DIRTYPE)], "no file is under")
differ("the same files, with the directories they are in",
       [("src", b"", 0o755, tarfile.DIRTYPE)] + base, [])
with open(f"{work}/model.plain", "wb") as plain:
    plain.write(b"not a crate\n")
try:
    crates.entries(f"{work}/model.plain", root)
    failures.append("what is not a gzipped tar was taken for a crate")
except crates.NotACrate as refusal:
    if "is not a crate" not in str(refusal):
        failures.append(f"what is not a gzipped tar was refused, and did not say so: {refusal}")
if failures:
    print("\n".join(failures), file=sys.stderr)
    sys.exit(1)
PYTHON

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
# And what is checked out is the commit's, byte for byte, whatever the environment tells Git: a line
# ending set by a variable, and attributes in the file Git reads of whoever runs it.
mkdir -p "$work/xdg/git"
printf '* text eol=crlf\n' > "$work/xdg/git/attributes"
GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.autocrlf GIT_CONFIG_VALUE_0=true XDG_CONFIG_HOME="$work/xdg" \
    checkout_commit "$dotted" "$work/told"
committed="$(git cat-file blob "$dotted:d/file" | od -An -tx1)"
checked_out="$(od -An -tx1 < "$work/told/d/file")"
[ "$checked_out" = "$committed" ] || fail "a checkout told by its environment to end lines otherwise holds $checked_out, not $committed"

# The publications.
wait
# How the run <label> ended: 0, another number, or nothing where it left no account of it, which
# ends this.
ended_with() {
    local status
    status="$(cat "$work/$1.status" 2>/dev/null)" || fail "$1 left no account of how it ended:
$(cat "$work/$1.said" 2>/dev/null)"
    case "$status" in
        '' | *[!0-9]*) fail "$1 ended as '$status':
$(cat "$work/$1.said")" ;;
    esac
    printf '%s' "$status"
}
# Holds the run <label> to having passed, as <why>, and said each of the rest of the arguments.
passed() {
    local label="$1" why="$2" said words status
    shift 2
    said="$(cat "$work/$label.said")"
    status="$(ended_with "$label")"
    [ "$status" = 0 ] || fail "$why failed:
$said"
    for words in "$@"; do
        case "$said" in
            *"$words"*) ;;
            *) fail "$why passed, and did not say '$words':
$said" ;;
        esac
    done
}
# Holds the publication <label> to having failed and said <words>.
refused() {
    local said status
    said="$(cat "$work/$1.said")"
    status="$(ended_with "$1")"
    [ "$status" != 0 ] || fail "a publication $2 passed:
$said"
    case "$said" in
        *"$3"*) ;;
        *) fail "a publication $2 failed, and did not say '$3':
$said" ;;
    esac
}
passed listed "a check of a runtime a registry lists as Cargo packages it" \
    "listed-runtime 1.0.0 is published on" ", and is this runtime"
midway_ended="$(ended_with midway)"
[ "$midway_ended" != 0 ] || fail "a function run in the background that failed on a step was said to pass"
case "$(cat "$work/midway.said")" in
    *"went on"*) fail "a function run in the background went on past a step that failed" ;;
esac
refused elsewhere "asked of another index" "a publication goes to crates.io"
refused metadata "checked, of a runtime whose version has build metadata" "has build metadata"
refused republished "of a runtime at 0.2.0 that is not what 0.2.0 is" "is not what was published at that version"
refused republished "of a runtime at 0.2.0 with a file whose name begins with a dot" "Added:
  .tracked-data"
[ ! -e "$work/republished.cargo" ] || fail "a publication of a runtime at 0.2.0 that is not what 0.2.0 is asked Cargo to publish"
passed fresh "a publication of a crate crates.io has not"
case "$(cat "$work/fresh.cargo")" in
    "$fresh
publish --locked --registry crates-io --manifest-path "*"/$directory/Cargo.toml") ;;
    *) fail "a publication of $fresh asked Cargo:
$(cat "$work/fresh.cargo")
and should have asked it out of a checkout of $fresh: publish --locked --registry crates-io --manifest-path .../$directory/Cargo.toml" ;;
esac

clone_as_it_was "$before" "checking and publishing the runtime changed this clone"
echo "what a registry answers, what a crate holds, and what a publication is asked are held"
