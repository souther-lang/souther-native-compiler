# shellcheck shell=bash
# Sourced by the scripts that publish the PHP runtime and hold how it is published: what is refused
# of a version and of what the runtime requires, read of strings and files, the commit a mirror is
# given, and what Packagist lists, so each is held without a mirror, Packagist, PHP or Composer
# (scripts/verify-php-runtime-release.sh).

. "$(dirname "${BASH_SOURCE[0]}")/git-alone.sh"

# Prints why <version> is not one the runtime can be published at, and nothing where it is: a
# version is a semantic version.
php_version_refusal() {
    if ! [[ "$1" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]; then
        echo "the version '$1' of the runtime is not a semantic version"
    fi
}

# Prints each requirement of the composer.json <file> that is a development version, which a host
# can install only by lowering its own minimum stability, as "<package> <constraint>", and nothing
# where every requirement is a release. A composer.json that is not JSON ends the script.
php_unreleased() {
    local said
    if ! said="$(jq -r '(.require // {}) | to_entries[]
        | select(.value | test("(^dev-|-dev$|@dev|@alpha|@beta|@RC)"; "i")) | "\(.key) \(.value)"' "$1")"; then
        echo "what $1 requires could not be read" >&2
        exit 1
    fi
    [ -z "$said" ] || printf '%s\n' "$said"
}

# Prints the commit the mirror is given for the commit <sha>, whose runtime is the tree <tree>, at
# <version>, on top of <parent> where the mirror holds one, made in <repository>, one of its own
# (repository_of_its_own). The commit is this script's to make, so everything it is made of is said
# here and nothing is left to whoever runs it: its author and committer, and when, are those of the
# commit it publishes, it is not signed, and Git makes it alone (git_alone), with no encoding or
# anything else of anybody's configuration; so the same commit on the same mirror makes the same one
# wherever it is published from.
php_mirror_commit() {
    local repository="$1" sha="$2" tree="$3" version="$4" parent="${5:-}"
    local said an ae ad cn ce cd
    said="$(git_alone -- -C "$repository" show -s --format='%an%x1f%ae%x1f%ad%x1f%cn%x1f%ce%x1f%cd' --date=raw "$sha")" \
        || stop_because "could not read who made $sha"
    IFS=$'\x1f' read -r an ae ad cn ce cd <<< "$said" || stop_because "could not read who made $sha out of '$said'"
    git_alone GIT_AUTHOR_NAME="$an" GIT_AUTHOR_EMAIL="$ae" GIT_AUTHOR_DATE="$ad" \
        GIT_COMMITTER_NAME="$cn" GIT_COMMITTER_EMAIL="$ce" GIT_COMMITTER_DATE="$cd" -- \
        -C "$repository" commit-tree --no-gpg-sign "$tree" ${parent:+-p "$parent"} \
        -m "souther-lang/php-runtime $version" \
        -m "bindings/php/runtime of souther-lang/souther-native-compiler at $sha"
}

# Sets `packagist_listed` to whether <file>, what <source> answered for the package <name>, lists
# <version>. It is read as an answer only where it is one: one JSON document, listing the package,
# with a version named in each entry, and the version once at most. Anything else has said nothing of
# the version, and ends the script. One jq reads it all and says which of the two it is, or why it is
# neither. It answers in `packagist_listed`, and is run as a command of its own, never as a
# condition, where set -e would end nothing.
# shellcheck disable=SC2034
packagist_listing() {
    local file="$1" name="$2" version="$3" source="$4" answer
    if ! answer="$(jq -r -s --arg n "$name" --arg v "$version" '
        if length != 1 then "\(length) JSON documents"
        else .[0].packages[$n]
            | if type == "array" and length > 0 and all(.[]; type == "object" and (.version | type) == "string")
              then [.[] | select(.version == $v)]
                  | if length == 0 then "unlisted" elif length == 1 then "listed" else "\($v) \(length) times" end
              else "no listing of \($n)" end
        end' "$file")"; then
        answer="what is not JSON"
    fi
    case "$answer" in
        listed) packagist_listed=true ;;
        unlisted) packagist_listed=false ;;
        *)
            echo "$source answered $answer, and that is not a listing of $name" >&2
            exit 1
            ;;
    esac
}
