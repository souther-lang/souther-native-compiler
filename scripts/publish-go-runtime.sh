#!/usr/bin/env bash
# Publishes the Go runtime module at the version it says it is, if that is not published, and asks
# before it does whether it could be.
#
# The runtime is a module of its own in bindings/go/runtime, and its version is its own, in the file
# bindings/go/runtime/VERSION beside its go.mod: not the compiler's, which has no reason to move when
# the runtime does not, and cannot be a module's from version 2 on, where the path of the module says
# its major version. A module that lives in a directory of a repository is versioned by a tag that
# begins with that directory: version 1.2.3 of this one is the tag bindings/go/runtime/v1.2.3, and
# the repository's own v1.2.3 is the version of no module in it. The packages the Go generator writes
# require this module at the version the generator was built with, so a release without it published
# is a release whose packages do not build.
#
# A published tag is not taken back: the Go module proxy keeps what it has fetched. So nothing is
# pushed that has not been shown to work, and each of these is asked first, and refuses:
#
#   - the version is a semantic version, and the module's path says its major version from 2 on and
#     not before, which Go refuses after the fact and cannot be put right;
#   - where the tag stands already, it stands at the runtime as it is now: a runtime that has changed
#     since it was published at this version needs another version, which is what the file says;
#   - the module can be fetched by its path and its version, from nothing local, out of a repository
#     that has this commit tagged: a rehearsal, in a directory that stands where GitHub does.
#
# Only then is the tag pushed, if it is not standing, and the module fetched from where it went.
#
# What it is run for is said, and not read from whether it pushes: a check pushes nothing; a
# rehearsal pushes to a repository that is a directory here, to try how a version is published; and a
# publication pushes to where hosts fetch from, and is held to what a release is held to as well: the
# runtime requires releases only, never a pseudo-version, which is a commit of somebody's repository
# that a host would build against as if it were a release. A check and a rehearsal run while the
# runtime may still require one, and a rehearsal never reaches anything but a directory.
#
# usage: scripts/publish-go-runtime.sh [--check | --rehearse] [<remote> [<commit>]]
#   --check     asks all of it and pushes nothing
#   --rehearse  pushes, to a remote that is a local directory, and asks nothing of a release
#   remote      where the tag is (default origin)
#   commit      the runtime as of which commit (default HEAD)
set -euo pipefail

# Every directory this makes is made in one, deleted however this ends.
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

. "$(dirname "$0")/require-go.sh"
. "$(dirname "$0")/asking.sh"
. "$(dirname "$0")/go-runtime.sh"
. "$(dirname "$0")/git-alone.sh"

mode=publish
case "${1:-}" in
    --check) mode=check; shift ;;
    --rehearse) mode=rehearse; shift ;;
esac
if [ "$#" -gt 2 ]; then
    echo "usage: $0 [--check | --rehearse] [<remote> [<commit>]]" >&2
    exit 2
fi
remote="${1:-origin}"
commit="${2:-HEAD}"
if [ "$mode" = rehearse ] && [ ! -d "$remote" ]; then
    echo "a rehearsal pushes to a repository that is a directory here, and $remote is not one" >&2
    exit 2
fi
# Where the remote is, named in full before anything is run elsewhere: its tag is fetched into a
# repository of its own, where a path relative to here names nothing. A remote's name stands for its
# URL, and a path for itself; either that is a directory here is named from here.
remote_url="$(git remote get-url "$remote" 2>/dev/null)" || remote_url="$remote"
if [ -d "$remote_url" ]; then
    remote_url="$(cd "$remote_url" && pwd -P)" || stop_because "could not name $remote_url in full"
fi

directory="bindings/go/runtime"
repository="https://github.com/souther-lang/souther-native-compiler"
sha="$(git rev-parse "$commit^{commit}")"
version="$(git show "$sha:$directory/VERSION" | tr -d '[:space:]')"
module="$(git show "$sha:$directory/go.mod" | sed -nE 's#^module[[:space:]]+([^[:space:]]+)[[:space:]]*$#\1#p')"
tag="$directory/v$version"
now="$(git rev-parse "$sha:$directory")"

refuse() {
    echo "$*" >&2
    exit 1
}

# What the version and the path say of one another.
refusal="$(go_version_refusal "$version" "$module")"
[ -z "$refusal" ] || refuse "$refusal"

# Where the tag stands already, it stands at this runtime. A remote that could not be asked ends this
# (ref_at), and is not taken for one that has no such tag.
standing="$(ref_at "$remote" "refs/tags/$tag")"
published=false
if [ -n "$standing" ]; then
    # Read in a repository of its own and never in this one: a shallow fetch here would mark the
    # tag's commit shallow in this clone, and cut its history there for everything that runs after.
    looked="$(mktemp -d "$scratch/looked.XXXXXX")"
    git_alone -- init --quiet --bare "$looked"
    git_in "$looked" fetch --quiet --depth=1 "$remote_url" \
        "refs/tags/$tag"
    published_tree="$(git_in "$looked" rev-parse "FETCH_HEAD:$directory")"
    if [ "$published_tree" != "$now" ]; then
        refuse "the runtime is not what it was when $tag was published, and a published tag is not moved: give it another version in $directory/VERSION"
    fi
    published=true
fi

# What a publication is held to: the runtime requires releases only.
if [ "$mode" = publish ] && ! $published; then
    unreleased="$(git show "$sha:$directory/go.mod" | go_unreleased)"
    if [ -n "$unreleased" ]; then
        refuse "the runtime requires what is not released, and is published requiring releases only:
$unreleased"
    fi
fi

# Whether the module can be fetched by its path and version: from nothing local.
fetches() {
    local asked
    asked="$(mktemp -d "$scratch/asked.XXXXXX")" || stop_because "could not make a module to ask Go from"
    printf 'module asked\n\ngo %s\n' "$go_version" > "$asked/go.mod" || stop_because "could not write $asked/go.mod"
    # What Go answers is its standard output, a JSON object with an Error where it could not fetch the
    # module, and how it ends; what it says beside goes to this script's standard error, and is not
    # read as the answer.
    local fetched
    if ! fetched="$(cd "$asked" && GOMODCACHE="$asked/mod" GOFLAGS=-modcacherw GOPROXY=direct GOSUMDB=off \
        go mod download -json "$module@v$version")"; then
        echo "$module@v$version cannot be fetched:" >&2
        printf '%s\n' "$fetched" >&2
        return 1
    fi
    case "$fetched" in
        *'"Error"'*)
            echo "$module@v$version cannot be fetched:" >&2
            printf '%s\n' "$fetched" >&2
            return 1
            ;;
    esac
}

# A rehearsal, in a repository that is only a directory, which Git is told stands where GitHub does.
if ! $published; then
    rehearsal="$(mktemp -d "$scratch/rehearsal.XXXXXX")"
    git_alone -- init --quiet --bare "$rehearsal/remote.git"
    # A clone that is shallow has no history to send, and sends what it has.
    git_in "$rehearsal/remote.git" config receive.shallowUpdate true
    git push --quiet "$rehearsal/remote.git" "$sha:refs/tags/$tag"
    if ! GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0="url.file://$rehearsal/remote.git.insteadOf" \
        GIT_CONFIG_VALUE_0="$repository" GIT_TERMINAL_PROMPT=0 fetches; then
        refuse "$tag would not be a version of $module: nothing was published"
    fi
    echo "$module@v$version can be fetched from a tag of this commit"
fi

if [ "$mode" = check ]; then
    if $published; then
        echo "$tag is published, and is this runtime"
    else
        echo "$tag is not published"
    fi
    exit 0
fi

if ! $published; then
    git push "$remote" "$sha:refs/tags/$tag"
fi
GIT_TERMINAL_PROMPT=0 fetches || refuse "$tag is published and $module@v$version cannot be fetched from it"
echo "$module@v$version can be fetched"
