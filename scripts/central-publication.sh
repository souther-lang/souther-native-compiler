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

# The files of the publication of <version> in <maven repository>, each with its SHA-256, one per
# line as `<sha256>  <path>`, the path from the repository's root, sorted: what is signed and given
# to Central. Not the repository's metadata (maven-metadata*.xml, above the version directories),
# not the checksums beside a file (.md5, .sha1, .sha256, .sha512), and not a signature (.asc): those
# are said about what is published, and the publisher writes them.
#
# usage: publication_digest <maven repository> <version>
publication_digest() {
    local repository="$1" version="$2" files
    files="$(cd "$repository" && find org/souther-lang -mindepth 3 -maxdepth 3 -type f \
        -path "org/souther-lang/*/$version/*" \
        ! -name 'maven-metadata*' ! -name '*.md5' ! -name '*.sha1' ! -name '*.sha256' \
        ! -name '*.sha512' ! -name '*.asc' | LC_ALL=C sort)"
    if [ -z "$files" ]; then
        echo "$repository holds no file of a publication of $version" >&2
        return 1
    fi
    (
        cd "$repository"
        while IFS= read -r file; do
            printf '%s  %s\n' "$(shasum -a 256 "$file" | cut -d ' ' -f 1)" "$file"
        done <<< "$files"
    )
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
        err="$(cat "$directory/gh-said")"
        case "$err" in
            *"release not found"*)
                echo "there is no release v$version: it is created only once every bundle is accepted, so this publication is not one to publish" >&2 ;;
            *"no assets match"*)
                echo "the release v$version has no publication-checksums.sha256: a release the workflow made before every bundle was accepted, or not by the workflow, says nothing of what to publish" >&2 ;;
            *)
                echo "the release v$version could not be read, so whether this publication was accepted is not known:" >&2
                printf '%s\n' "$err" >&2 ;;
        esac
        return 1
    fi
}

# Whether the publication of <version> in <maven repository> is, file for file, the one <record>
# says was accepted: the same files, none more and none fewer, each with the same SHA-256. Says what
# differs where it is not.
#
# usage: require_accepted_publication <maven repository> <version> <record>
require_accepted_publication() {
    local repository="$1" version="$2" record="$3" difference
    if [ ! -s "$record" ]; then
        echo "$record holds no file of the publication" >&2
        return 1
    fi
    local held
    held="$(publication_digest "$repository" "$version")" || return 1
    if ! difference="$(printf '%s\n' "$held" | diff - "$record")"; then
        echo "$repository is not the publication of $version that the release accepted (< what it holds, > what the release records):" >&2
        printf '%s\n' "$difference" >&2
        return 1
    fi
}
