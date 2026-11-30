#!/usr/bin/env bash
# Holds what a release does for the Go runtime to what a host needs of it, without a release, each
# at the least that shows it.
#
# What is refused of a version and of what the runtime requires is read by the functions of
# scripts/go-runtime.sh, of strings: a version that is not one, a module at version 2 whose path
# does not say so, one before 2 whose path does, and a pseudo-version among releases.
#
# The tests that build a Go host put the runtime in place with a `replace`, which is what a clone
# has to do and is not what anybody else does. So whether the module can be resolved by its path
# and its version, with the tag the release process makes, is asked here, of a repository that is
# only a directory standing where https://github.com/souther-lang/souther-native-compiler does, once
# on each path of scripts/publish-go-runtime.sh:
#
#   - the runtime as HEAD has it is published as a release publishes it, rehearsed (--rehearse),
#     and a host that has no `replace` requires the module at its version, by its path, and is built
#     and run;
#   - publishing it again is publishing nothing, and the same runtime is not a reason to refuse;
#   - a runtime that changed and kept its version is refused, and so is a version that is not one,
#     each before anything is pushed, since a tag that is pushed is not taken back;
#   - a publication, which a rehearsal is not, refuses a runtime requiring a pseudo-version, before
#     anything is pushed, and publishes one requiring releases only; and a rehearsal pushes to
#     nothing but a directory.
#
# Each runtime published is a commit of its own holding the runtime's directory and nothing else,
# made here and reached by no ref, so a push sends the runtime and not the clone's history. The
# runtime as HEAD has it is rehearsed and not published, so this holds whatever it requires between
# releases, a commit of Raoh too, which a publication would refuse; what a publication refuses is
# held with a runtime of its own.
#
# Needs Go and a C compiler. The module is fetched from the tag and nothing else; what it requires is
# fetched from Go's module cache where it is there, and from the module proxy where it is not.
#
# Each way scripts/publish-go-runtime.sh ends, and where it is held. A test added or taken out is
# held to this, so that no way it ends is left without one:
#
#   version or path refused, before anything ....................... go_version_refusal, and
#                                                                   "a version that is not one"
#   tag standing at this runtime, checked: passes .................. "publishing it again"
#   tag standing at this runtime, published: fetched, not pushed ... "a publication of what is
#                                                                   published"
#   tag standing at another runtime: refused ....................... "a runtime that changed"
#   no tag, checked: rehearsed, passes ............................. build.yml's own --check, and
#                                                                   the rehearsal below
#   no tag, rehearsed: pushed to a directory, fetched .............. "published as a release"
#   no tag, published, requiring a pseudo-version: refused ......... go_unreleased, and "a
#                                                                   publication ... pseudo-version"
#   no tag, published, requiring releases: pushed, fetched ......... "requiring releases only"
#   rehearsed to what is not a directory: refused .................. "a rehearsal reaches nothing"
set -euo pipefail

. "$(dirname "$0")/require-go.sh"
. "$(dirname "$0")/asking.sh"
. "$(dirname "$0")/go-runtime.sh"
. "$(dirname "$0")/verifying.sh"

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

# What this clone is, which publishing reads and never changes: what it fetches goes to a
# repository of its own. A shallow fetch into this one once marked the tag's commit shallow here and
# cut the branch's history at it, so that a push of the next commit was refused.
clone() {
    git rev-parse --is-shallow-repository
    cat "$(git rev-parse --git-common-dir)/shallow" 2>/dev/null || true
    git for-each-ref --format='%(refname) %(objectname)' refs/heads refs/tags
    git status --porcelain
}

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
git_of_the_clone_alone
before="$(clone)"

directory="bindings/go/runtime"
repository="https://github.com/souther-lang/souther-native-compiler"
publish="$root/scripts/publish-go-runtime.sh"
module="$(sed -nE 's#^module[[:space:]]+([^[:space:]]+)[[:space:]]*$#\1#p' "$directory/go.mod")"
version="$(tr -d '[:space:]' < "$directory/VERSION")"

fail() {
    echo "$*" >&2
    exit 1
}

# What a version and a path are refused for.
refusal_of() {
    local said
    said="$(go_version_refusal "$1" "$2")"
    if [ -z "$3" ]; then
        [ -z "$said" ] || fail "$1 at $2 was refused: $said"
        return
    fi
    case "$said" in
        *"$3"*) ;;
        *) fail "$1 at $2 was not refused for '$3': ${said:-nothing}" ;;
    esac
}
refusal_of 1.0 example.com/m "is not a semantic version"
refusal_of 2.0.0 example.com/m "has to end in /v2"
refusal_of 1.0.0 example.com/m/v2 "has no major version"
refusal_of 2.0.0 example.com/m/v2 ""
refusal_of 1.2.3-rc.1 example.com/m ""
pseudo="require example.com/unreleased v0.0.0-20260101000000-0123456789ab"
[ "$(printf 'module m\n\n%s\nrequire example.com/released v1.2.3\n' "$pseudo" | go_unreleased)" = "$pseudo" ] \
    || fail "a pseudo-version among releases was not said, alone"

headed="$(runtime_commit "$directory" "the runtime as HEAD has it")"

# Git is told that the repository stands where GitHub does, for everything below.
git_alone -- init --quiet --bare "$work/remote.git"
export GIT_CONFIG_COUNT=1
export GIT_CONFIG_KEY_0="url.file://$work/remote.git.insteadOf"
export GIT_CONFIG_VALUE_0="$repository"
export GIT_TERMINAL_PROMPT=0

# Published as a release publishes it, rehearsed.
"$publish" --rehearse "$work/remote.git" "$headed"
standing="$(ref_at "$work/remote.git" "refs/tags/$directory/v$version")"
[ -n "$standing" ] || fail "the tag $directory/v$version was not published"

# Publishing what is published is publishing nothing.
said="$("$publish" --check "$work/remote.git" "$headed")"
case "$said" in
    *"is published, and is this runtime"*) ;;
    *) fail "asked again, it said: $said" ;;
esac

# And a publication of what is published pushes nothing, and holds that it can be fetched from where
# it is.
tags="$(git -C "$work/remote.git" for-each-ref --format='%(refname) %(objectname)')"
said="$("$publish" "$work/remote.git" "$headed" 2>&1)" || fail "a publication of what is published failed: $said"
case "$said" in
    *"v$version can be fetched"*) ;;
    *) fail "a publication of what is published said: $said" ;;
esac
[ "$(git -C "$work/remote.git" for-each-ref --format='%(refname) %(objectname)')" = "$tags" ] \
    || fail "a publication of what is published pushed"

# What a host has: the module by its path and its version, from the tag and nothing else, and what
# it requires as the runtime requires it. The version is asked of Go, which reads go.mod however it
# is laid out.
raoh="$(cd "$directory" && go list -m -f '{{.Path}} {{.Version}}' github.com/raoh-project/raoh-go)"
protocol="$(sed -nE 's#^const Protocol = ([0-9]+)$#\1#p' "$directory/protocol.go")"
mkdir -p "$work/host"
printf 'module host\n\ngo %s\n\nrequire %s v%s\nrequire %s\n' "$go_version" "$module" "$version" "$raoh" \
    > "$work/host/go.mod"
printf '%s\n' 'package main' '' 'import (' '	"fmt"' '' \
    '	souther "github.com/souther-lang/souther-native-compiler/bindings/go/runtime"' ')' '' \
    'func main() { fmt.Println(souther.Protocol) }' > "$work/host/main.go"
cache="$(go env GOMODCACHE)"
said="$(cd "$work/host" && GOMODCACHE="$work/mod" GOFLAGS="-modcacherw -mod=mod" GOSUMDB=off \
    GOPROXY="file://$cache/cache/download,https://proxy.golang.org" GONOPROXY="$module" go run .)"
[ "$said" = "$protocol" ] || fail "the host printed '$said', not the protocol '$protocol' of the runtime it required"
echo "a host that requires $module v$version by its path is built, with no replace"

# What is refused, before anything is pushed.
git_alone -- init --quiet --bare "$work/none.git"
# Every ref of every repository made here, which a refusal leaves as it was: whatever it was asked
# of, nothing was pushed anywhere.
pushed() {
    local repository
    for repository in "$work"/*.git; do
        printf '%s\n' "$repository"
        git -C "$repository" for-each-ref --format='%(refname) %(objectname)'
    done
}
refused() {
    local why="$1"
    local wanted="$2"
    shift 2
    local said before
    before="$(pushed)"
    if said="$("$publish" "$@" 2>&1)"; then
        fail "$why was not refused: $said"
    fi
    case "$said" in
        *"$wanted"*) ;;
        *) fail "$why was refused for another reason than '$wanted': $said" ;;
    esac
    [ "$(pushed)" = "$before" ] || fail "$why was refused after something was pushed"
    echo "refused: $why"
}
printf '1.0\n' > "$work/VERSION"
unversioned="$(runtime_commit "$directory" "no version" VERSION "$work/VERSION")"
refused "a version that is not one" "is not a semantic version" --check "$work/none.git" "$unversioned"
cp "$directory/run.go" "$work/run.go"
printf '\n// changed\n' >> "$work/run.go"
changed="$(runtime_commit "$directory" "changed, and not given another version" run.go "$work/run.go")"
refused "a runtime that changed and kept its version" "give it another version" --check "$work/remote.git" "$changed"
cp "$directory/go.mod" "$work/pseudo.go.mod"
printf '\n%s\n' "$pseudo" >> "$work/pseudo.go.mod"
pseudo_required="$(runtime_commit "$directory" "requires a pseudo-version" go.mod "$work/pseudo.go.mod")"
refused "a publication of a runtime requiring a pseudo-version" "requires what is not released" \
    "$work/none.git" "$pseudo_required"

# And one requiring releases only is published. Its requirements are dropped, which fetching the
# module by its path and version does not read.
sed -E '/^require|^\)|^[[:space:]]/d' "$directory/go.mod" > "$work/released.go.mod"
: > "$work/go.sum"
released="$(runtime_commit "$directory" "requires releases only" go.mod "$work/released.go.mod" go.sum "$work/go.sum")"
git_alone -- init --quiet --bare "$work/third.git"
said="$(GIT_CONFIG_KEY_0="url.file://$work/third.git.insteadOf" "$publish" "$work/third.git" "$released" 2>&1)" \
    || fail "a publication requiring releases only was refused: $said"
tagged="$(ref_at "$work/third.git" "refs/tags/$directory/v$version")"
[ -n "$tagged" ] || fail "a publication requiring releases only pushed no tag: $said"
echo "a publication requiring releases only is published"

# A rehearsal reaches nothing but a directory.
if said="$("$publish" --rehearse "$repository" HEAD 2>&1)"; then
    fail "a rehearsal to $repository was not refused: $said"
fi
echo "refused: a rehearsal to a remote that is not a directory"

clone_as_it_was "$before" "publishing changed this clone: its shallow commits, its refs or its working tree"
