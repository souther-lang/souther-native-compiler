#!/usr/bin/env bash
# Holds what publishing the PHP runtime does to what a host needs of it, without publishing it, each
# at the least that shows it.
#
# What is refused of a version and of what the runtime requires is read by the functions of
# scripts/php-runtime.sh, of strings and files: a version that is not one, and a development
# version among releases.
#
# The tests and the example reach the runtime as a Composer path repository, which only a clone has.
# What anybody else has is the package Packagist reads from the mirror, so whether a host can require
# it by its name and version from a mirror the script made is asked here, of a mirror that is only a
# directory, once on each path of scripts/publish-php-runtime.sh:
#
#   - the runtime as HEAD has it is published to it as a publication would be, rehearsed
#     (--rehearse), as the commit php_mirror_commit makes of it, which is the same under another
#     Git configuration, and a host that has only the mirror as a repository requires the package
#     at its version and loads its classes;
#   - publishing it again is publishing nothing, and the same runtime is not a reason to refuse;
#   - a runtime that changed and kept its version is refused, and so is a version that is not one,
#     each before anything is pushed;
#   - a publication, which a rehearsal is not, refuses a runtime requiring a development version,
#     before anything is pushed, and publishes one requiring releases only; and a rehearsal pushes to
#     nothing but a directory.
#
# Each runtime published is a commit of its own holding the runtime's directory and nothing else,
# made here and reached by no ref. The runtime as HEAD has it is rehearsed and not published, so this
# holds whatever it requires between releases, a development version of raoh-php too, which a
# publication would refuse; what a publication refuses is held with a runtime of its own. Needs PHP,
# Composer and jq, and reaches raoh-php on Packagist.
#
# Each way scripts/publish-php-runtime.sh ends, and where it is held. A test added or taken out is
# held to this, so that no way it ends is left without one:
#
#   version refused, before anything ............................... php_version_refusal, and
#                                                                   "a version that is not one"
#   package Composer does not take: refused ........................ "a runtime Composer does not
#                                                                   take"
#   tag standing at this runtime: passes, pushes nothing ........... "publishing it again"
#   tag standing at another runtime: refused ....................... "a runtime that changed"
#   no tag, checked: passes ........................................ build.yml's own --check
#   no tag, rehearsed: pushed to a directory, as php_mirror_commit . "published as a publication"
#   no tag, published, requiring a development version: refused ... php_unreleased, and "a
#                                                                   publication ... development"
#   no tag, published, requiring releases: pushed .................. "requiring releases only"
#   rehearsed to what is not a directory: refused .................. "a rehearsal reaches nothing"
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

. "$root/scripts/asking.sh"
. "$root/scripts/php-runtime.sh"
. "$root/scripts/verifying.sh"

# What this clone is, which publishing reads and does not change.
clone() {
    git rev-parse --is-shallow-repository
    git for-each-ref --format='%(refname) %(objectname)' refs/heads refs/tags
    git status --porcelain
}

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
git_of_the_clone_alone
before="$(clone)"

directory="bindings/php/runtime"
version="$(tr -d '[:space:]' < "$directory/VERSION")"
protocol="$(sed -nE 's#^    public const PROTOCOL = ([0-9]+);$#\1#p' "$directory/src/Binding.php")"

fail() {
    echo "$*" >&2
    exit 1
}

# The publisher runs with no Git configuration but the clone's own, and with Git told not to guess an
# identity from the system (user.useConfigOnly), which it does on one system and not on another: no
# identity and no signing, as a clean environment has it. What the commits it makes are made of is
# its own to say, and is not to be found here in a configuration it happened to run under.
publish() {
    HOME="$work/home" XDG_CONFIG_HOME="$work/home" GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null \
        GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=user.useConfigOnly GIT_CONFIG_VALUE_0=true \
        "$root/scripts/publish-php-runtime.sh" "$@"
}
mkdir "$work/home"
publish="publish"

# What a version and a requirement are refused for.
[ -n "$(php_version_refusal 1.0)" ] || fail "1.0 was taken for a semantic version"
[ -z "$(php_version_refusal 1.2.3-rc.1)" ] || fail "1.2.3-rc.1 was not taken for a semantic version"
printf '{"require":{"example/unreleased":"^1.0@dev","example/released":"^1.2"}}' > "$work/requires.json"
unreleased="$(php_unreleased "$work/requires.json")"
[ "$unreleased" = "example/unreleased ^1.0@dev" ] || fail "a development version among releases was said as: $unreleased"
printf 'not json' > "$work/garbled.json"
if garbled="$(php_unreleased "$work/garbled.json" 2>&1)"; then
    fail "a composer.json that is not JSON was read, as: $garbled"
fi

# What Packagist lists: read of one document, and anything else ends what reads it.
listing_said() {
    printf '%s' "$1" > "$work/packagist.json"
    ( packagist_listed=""; packagist_listing "$work/packagist.json" example/runtime v1.0.0 packagist || exit
      printf '%s' "$packagist_listed" ) 2>&1
}
listing='{"packages":{"example/runtime":[{"version":"v1.0.0"},{"version":"v0.9.0"}]}}'
said="$(listing_said "$listing")" || fail "a listing of v1.0.0 ended what read it: $said"
[ "$said" = true ] || fail "a listing of v1.0.0 did not list it: $said"
said="$(listing_said '{"packages":{"example/runtime":[{"version":"v0.9.0"}]}}')" \
    || fail "a listing of other versions ended what read it: $said"
[ "$said" = false ] || fail "a listing of other versions listed v1.0.0: $said"
for answer in "$listing$listing" $'  \n' 'not json' '{}' '{"packages":{"example/runtime":[]}}' \
    '{"packages":{"example/runtime":[{"version":"v1.0.0"},{"version":"v1.0.0"}]}}'; do
    if said="$(listing_said "$answer")"; then
        fail "Packagist answering '$answer' was read as a listing: $said"
    fi
    case "$said" in *"that is not a listing of example/runtime"*) ;; *) fail "Packagist answering '$answer' said: $said" ;; esac
done

headed="$(runtime_commit "$directory" "the runtime as HEAD has it")"

# Published as a publication publishes it, rehearsed.
git_alone -- init --quiet --bare "$work/mirror.git"
"$publish" --rehearse "$work/mirror.git" "$headed"
[ "$(git -C "$work/mirror.git" rev-parse "refs/tags/v$version^{tree}")" = "$(git rev-parse "HEAD:$directory")" ] \
    || fail "the mirror's v$version is not $directory as HEAD has it"

# The commit is made of the commit it publishes, and of nothing of where it was published from: the
# mirror's is php_mirror_commit's, which is authored and committed as the commit is, and is the same
# commit under a Git told by its environment to say another name and to write another encoding, and
# in another time zone: two commits made in one second differ by the time zone where a commit is left
# to be made when it is made, and not when the commit it publishes was.
repository_of_its_own "$work/own" --bare
headed_tree="$(git rev-parse "$headed:$directory")"
mirrored="$(php_mirror_commit "$work/own" "$headed" "$headed_tree" "$version")"
published_tag="$(git -C "$work/mirror.git" rev-parse "v$version")"
[ "$published_tag" = "$mirrored" ] || fail "the mirror's v$version is not the commit php_mirror_commit makes of $headed"
mirrored_by="$(git -C "$work/own" show -s --format='%an <%ae> %ad %cn <%ce> %cd' --date=raw "$mirrored")"
headed_by="$(git show -s --format='%an <%ae> %ad %cn <%ce> %cd' --date=raw "$headed")"
[ "$mirrored_by" = "$headed_by" ] || fail "the mirror's commit is not authored and committed as $headed is"
printf '[user]\n\tname = elsewhere\n\temail = elsewhere@example.com\n' > "$work/elsewhere.gitconfig"
elsewhere="$(GIT_CONFIG_GLOBAL="$work/elsewhere.gitconfig" GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=i18n.commitEncoding \
    GIT_CONFIG_VALUE_0=ISO-8859-1 TZ=Pacific/Kiritimati \
    php_mirror_commit "$work/own" "$headed" "$headed_tree" "$version")"
[ "$elsewhere" = "$mirrored" ] || fail "$headed made another commit under another Git configuration"

# Publishing what is published is publishing nothing.
main="$(git -C "$work/mirror.git" rev-parse refs/heads/main)"
said="$("$publish" --rehearse "$work/mirror.git" "$headed")"
case "$said" in
    *"is published on"*"and is this runtime"*) ;;
    *) fail "published again, it said: $said" ;;
esac
[ "$(git -C "$work/mirror.git" rev-parse refs/heads/main)" = "$main" ] || fail "publishing again pushed"

# What a host has: the package by its name and version, from the mirror and Packagist and nothing
# local. Between releases the runtime may require a development version of raoh-php, which a host
# takes only where it lowers its stability: so does this one, since a rehearsal asks nothing of a
# release, and a publication refuses that requirement, below.
mkdir "$work/host"
cat > "$work/host/composer.json" <<JSON
{
    "repositories": [{ "type": "vcs", "url": "$work/mirror.git" }],
    "require": { "souther-lang/php-runtime": "$version" },
    "minimum-stability": "dev",
    "prefer-stable": true
}
JSON
(cd "$work/host" && COMPOSER_HOME="$work/composer" said_if_it_fails composer install --no-interaction)
said="$(cd "$work/host" && php -d display_errors=stderr -r 'require "vendor/autoload.php"; echo \Souther\Runtime\Binding::PROTOCOL;')"
[ "$said" = "$protocol" ] || fail "the host printed '$said', not the protocol '$protocol' of the runtime it required"
echo "a host that requires souther-lang/php-runtime $version from the mirror loads it"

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
printf '{\n' > "$work/broken.json"
unpackaged="$(runtime_commit "$directory" "not a package" composer.json "$work/broken.json")"
refused "a runtime Composer does not take for a package" "Composer does not take" --check "$work/none.git" "$unpackaged"
cp "$directory/src/Binding.php" "$work/Binding.php"
printf '\n// changed\n' >> "$work/Binding.php"
changed="$(runtime_commit "$directory" "changed, and not given another version" src/Binding.php "$work/Binding.php")"
refused "a runtime that changed and kept its version" "give it another version" --check "$work/mirror.git" "$changed"
jq '.require["example/unreleased"] = "^1.0@dev"' "$directory/composer.json" > "$work/unreleased.json"
dev_required="$(runtime_commit "$directory" "requires a development version" composer.json "$work/unreleased.json")"
refused "a publication of a runtime requiring a development version" "requires what is not released" \
    "$work/none.git" "$dev_required"

# And one requiring releases only is published: any development version it requires taken out, and
# nothing to take out where it requires none.
jq '.require |= with_entries(select(.value | test("(^dev-|-dev$|@dev)"; "i") | not))' "$directory/composer.json" \
    > "$work/released.json"
released="$(runtime_commit "$directory" "requires releases only" composer.json "$work/released.json")"
git_alone -- init --quiet --bare "$work/third.git"
said="$("$publish" "$work/third.git" "$released" 2>&1)" \
    || fail "a publication requiring releases only was refused: $said"
tagged="$(ref_at "$work/third.git" "refs/tags/v$version")"
[ -n "$tagged" ] || fail "a publication requiring releases only pushed no tag: $said"
echo "a publication requiring releases only is published"

# A rehearsal reaches nothing but a directory.
if said="$("$publish" --rehearse https://github.com/souther-lang/php-runtime.git HEAD 2>&1)"; then
    fail "a rehearsal to the mirror on GitHub was not refused: $said"
fi
echo "refused: a rehearsal to a mirror that is not a directory"

clone_as_it_was "$before" "publishing changed this clone's refs or its working tree"
