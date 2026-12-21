# shellcheck shell=bash
# What a publication for Maven Central is, and whether one is the publication a release accepted.
# Sourced by scripts/publish-to-central.sh, and by scripts/verify-central-publication.sh, which holds
# each function to what it answers.
#
# Two records, of two things. release-checksums.properties is what the compiler fetches: the bundles
# and the generators, which the compiler carries and checks. The publication record is what Central
# is given: every file of the publication and its SHA-256. The release workflow writes the second
# from the publication it built, and attaches it to the GitHub release only once every bundle has
# been run by that publication's compiler, so a release that has it is one whose publication was
# accepted, and a publication that matches it, file for file, is that one.
#
# Each function says where a step fails and returns, whatever it is run in: a command substitution or
# a condition, where set -e stops nothing.

# The files of the publication of <version> in <maven repository>, one per line, the path from the
# repository's root, sorted: what is recorded, copied, signed and given to Central, and nothing else
# is. A publication is every regular file directly in a version directory,
# org/souther-lang/<artifact>/<version>/, but the checksums beside a file (.md5, .sha1, .sha256,
# .sha512) and a signature (.asc), which are said about what is published and which the publisher
# writes. What is above a version directory, such as the repository's maven-metadata.xml, is not of
# the publication. Anything else under a version directory, a directory or a file that is not a
# regular one, is not what a deploy writes, and is refused rather than left out.
#
# usage: publication_files <maven repository> <version>
publication_files() {
    local repository="$1" version="$2" entries entry rest
    local files="" strays=""
    if [ ! -d "$repository/org/souther-lang" ]; then
        echo "$repository holds no org/souther-lang" >&2
        return 1
    fi
    entries="$(cd "$repository" && find org/souther-lang -mindepth 3 -path "org/souther-lang/*/$version/*")" || {
        echo "the files of $repository could not be listed" >&2
        return 1
    }
    while IFS= read -r entry; do
        [ -n "$entry" ] || continue
        rest="${entry#org/souther-lang/*/}"
        if [ "${rest#"$version"/}" = "$rest" ] || [ "${rest#"$version"/*/}" != "$rest" ] \
                || [ -L "$repository/$entry" ] || [ ! -f "$repository/$entry" ]; then
            strays="$strays  $entry"$'\n'
            continue
        fi
        case "$entry" in
            *.md5 | *.sha1 | *.sha256 | *.sha512 | *.asc) ;;
            *) files="$files$entry"$'\n' ;;
        esac
    done <<< "$entries"
    if [ -n "$strays" ]; then
        echo "$repository holds under a version directory what is not a file of a publication:" >&2
        printf '%s' "$strays" >&2
        return 1
    fi
    if [ -z "$files" ]; then
        echo "$repository holds no file of a publication of $version" >&2
        return 1
    fi
    printf '%s' "$files" | LC_ALL=C sort
}

# The files of the publication of <version> in <maven repository>, as publication_files lists them,
# each with its SHA-256, one per line as `<sha256>  <path>`: the record of the publication. One
# shasum is asked of them all, which prints them so, and fails where it cannot read one of them.
#
# usage: publication_digest <maven repository> <version>
publication_digest() {
    local repository="$1" version="$2" files file
    files="$(publication_files "$repository" "$version")" || return 1
    set --
    while IFS= read -r file; do
        set -- "$@" "$file"
    done <<< "$files"
    (cd "$repository" && shasum -a 256 -- "$@") || {
        echo "the SHA-256 of a file of the publication in $repository could not be read" >&2
        return 1
    }
}

# Fetches the publication record of the release v<version>, as the release workflow attached it, to
# <directory>/publication-checksums.sha256, a directory of the caller's that holds no such file. `gh`
# is $GH where that is set. Says which of three it is when it cannot: there is no such release, the
# release has no record (it was made before records were, or not by the workflow), or GitHub could
# not be asked; in each, nothing is to be published. What gh says beside is kept apart from the
# record, in <directory>/gh-said, and read only to tell those apart.
#
# usage: released_publication_record <version> <directory>
released_publication_record() {
    local version="$1" directory="$2" err
    if ! "${GH:-gh}" release download "v$version" --repo souther-lang/souther-native-compiler \
            -p publication-checksums.sha256 -D "$directory" 2> "$directory/gh-said"; then
        err="$(cat "$directory/gh-said")" || err=""
        if [[ "$err" == *"release not found"* ]]; then
            echo "there is no release v$version: it is created only once every bundle is accepted, so this publication is not one to publish" >&2
        elif [[ "$err" == *"no assets match"* ]]; then
            echo "the release v$version has no publication-checksums.sha256: a release the workflow made before every bundle was accepted, or not by the workflow, says nothing of what to publish" >&2
        else
            echo "the release v$version could not be read, so whether this publication was accepted is not known:" >&2
            printf '%s\n' "$err" >&2
        fi
        return 1
    fi
    if [ ! -f "$directory/publication-checksums.sha256" ]; then
        echo "gh said it fetched the record of v$version, and $directory holds none" >&2
        return 1
    fi
}

# Whether the publication of <version> in <maven repository> is, file for file, the one <record>
# says was accepted: the same files, none more and none fewer, each with the same SHA-256. Says what
# differs where it is not, and that nothing was compared where the comparison itself failed.
#
# usage: require_accepted_publication <maven repository> <version> <record>
require_accepted_publication() {
    local repository="$1" version="$2" record="$3" held difference
    local status=0
    if [ ! -s "$record" ]; then
        echo "$record holds no file of the publication" >&2
        return 1
    fi
    held="$(publication_digest "$repository" "$version")" || return 1
    difference="$(diff - "$record" <<< "$held")" || status=$?
    case "$status" in
        0) ;;
        1)
            echo "$repository is not the publication of $version that the release accepted (< what it holds, > what the release records):" >&2
            printf '%s\n' "$difference" >&2
            return 1
            ;;
        *)
            echo "$repository could not be compared with $record (diff ended with $status)" >&2
            return 1
            ;;
    esac
}
