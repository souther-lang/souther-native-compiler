#!/usr/bin/env bash
# Holds what scripts/publish-to-central.sh asks before it signs anything to what it has to answer,
# through the functions of scripts/central-publication.sh, of a publication made here of a few small
# files, with no GitHub, no gpg and no Central:
#
#   - a publication that is, file for file, the one recorded is accepted, and so is one whose
#     checksums beside a file, repository metadata or a signature differ, which are not published as
#     they came;
#   - one whose compiler jar, backend jar, API jar, testkit jar or pom is another, one that lacks a
#     file the record has, one that has a file the record lacks, and an empty record are refused,
#     each saying what differs;
#   - the record is fetched from the release, and where it cannot be, it is said whether there is no
#     release, the release has no record, or GitHub could not be asked: a `gh` that answers each of
#     those is put in its place.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
. "$root/scripts/central-publication.sh"

scratch="$(mktemp -d "${TMPDIR:-/tmp}/souther-verify-central.XXXXXX")"
trap 'rm -rf "$scratch"' EXIT

version=9.9.9
group="org/souther-lang"

# A publication: the parent pom, the compiler with its backend jar, the API, the testkit; each jar
# with a pom and a checksum beside it, and the metadata a deploy writes above each version.
publication() {
    local repository="$1" artifact
    rm -rf "$repository"
    for artifact in souther-native-parent souther-native-compiler souther-binding-api souther-binding-testkit; do
        mkdir -p "$repository/$group/$artifact/$version"
        printf '<project>%s</project>\n' "$artifact" > "$repository/$group/$artifact/$version/$artifact-$version.pom"
        printf '<metadata/>\n' > "$repository/$group/$artifact/maven-metadata.xml"
    done
    for artifact in souther-native-compiler souther-binding-api souther-binding-testkit; do
        printf 'jar of %s\n' "$artifact" > "$repository/$group/$artifact/$version/$artifact-$version.jar"
        printf 'not a sum\n' > "$repository/$group/$artifact/$version/$artifact-$version.jar.sha1"
    done
    printf 'backend\n' > "$repository/$group/souther-native-compiler/$version/souther-native-compiler-$version-backend.jar"
}

failures=0
fail() {
    echo "FAIL: $*" >&2
    failures=$((failures + 1))
}

# <name> <what the refusal says> <command...>: the command fails, saying that.
refused() {
    local name="$1" says="$2" said
    shift 2
    if said="$("$@" 2>&1)"; then
        fail "$name: accepted"
    elif ! printf '%s' "$said" | grep -qF -- "$says"; then
        fail "$name: refused without saying \`$says\`: $said"
    fi
}

accepted() {
    local name="$1" said
    shift
    if ! said="$("$@" 2>&1)"; then
        fail "$name: refused: $said"
    fi
}

repository="$scratch/repo"
record="$scratch/record"
publication "$repository"
publication_digest "$repository" "$version" > "$record"

if [ "$(wc -l < "$record" | tr -d ' ')" -ne 8 ]; then
    fail "the record holds the 4 poms and 4 jars, and it holds: $(cat "$record")"
fi
accepted "the publication recorded" require_accepted_publication "$repository" "$version" "$record"

printf 'another sum\n' > "$repository/$group/souther-binding-api/$version/souther-binding-api-$version.jar.sha1"
printf '<metadata>changed</metadata>\n' > "$repository/$group/souther-binding-api/maven-metadata.xml"
printf 'signature\n' > "$repository/$group/souther-binding-api/$version/souther-binding-api-$version.jar.asc"
accepted "what is said about the files, changed" require_accepted_publication "$repository" "$version" "$record"

for changed in \
        souther-native-compiler/$version/souther-native-compiler-$version.jar \
        souther-native-compiler/$version/souther-native-compiler-$version-backend.jar \
        souther-binding-api/$version/souther-binding-api-$version.jar \
        souther-binding-testkit/$version/souther-binding-testkit-$version.jar \
        souther-native-parent/$version/souther-native-parent-$version.pom; do
    publication "$repository"
    printf 'rebuilt\n' >> "$repository/$group/$changed"
    refused "$changed, another" "$group/$changed" require_accepted_publication "$repository" "$version" "$record"
done

publication "$repository"
rm "$repository/$group/souther-binding-testkit/$version/souther-binding-testkit-$version.jar"
refused "a file the record has, missing" "> " require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
printf 'extra\n' > "$repository/$group/souther-binding-api/$version/souther-binding-api-$version-extra.jar"
refused "a file the record lacks" "souther-binding-api-$version-extra.jar" require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
: > "$scratch/empty"
refused "an empty record" "holds no file" require_accepted_publication "$repository" "$version" "$scratch/empty"

# A gh that answers as GitHub does in each case.
stub() {
    local name="$1" body="$2"
    printf '#!/usr/bin/env bash\n%s\n' "$body" > "$scratch/$name"
    chmod +x "$scratch/$name"
}
stub gh-no-release 'echo "release not found" >&2; exit 1'
stub gh-no-record 'echo "no assets match the file pattern" >&2; exit 1'
stub gh-unreachable 'echo "error connecting to api.github.com" >&2; exit 1'
stub gh-record "dir=\"\$(printf '%s\n' \"\$@\" | sed -n '/^-D\$/{n;p;}')\"; cp '$record' \"\$dir/publication-checksums.sha256\""

for case in no-release no-record unreachable record; do
    mkdir "$scratch/fetched-$case"
done
GH="$scratch/gh-no-release" refused "no release" "there is no release v$version" \
    released_publication_record "$version" "$scratch/fetched-no-release"
GH="$scratch/gh-no-record" refused "a release with no record" "has no publication-checksums.sha256" \
    released_publication_record "$version" "$scratch/fetched-no-record"
GH="$scratch/gh-unreachable" refused "GitHub not reached" "could not be read" \
    released_publication_record "$version" "$scratch/fetched-unreachable"
GH="$scratch/gh-record" accepted "the release's record" \
    released_publication_record "$version" "$scratch/fetched-record"
if ! cmp -s "$record" "$scratch/fetched-record/publication-checksums.sha256"; then
    fail "the record fetched is not the release's"
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures of what publish-to-central.sh asks did not answer as it has to" >&2
    exit 1
fi
echo "publish-to-central.sh publishes only the publication a release accepted"
