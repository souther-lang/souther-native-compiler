#!/usr/bin/env bash
# Holds what scripts/publish-to-central.sh asks before it signs anything to what it has to answer, of
# a publication made here of a few small files, with no GitHub, no gpg and no Central.
#
# Through the functions of scripts/central-publication.sh:
#
#   - a publication that is, file for file, the one recorded is accepted, and so is one whose
#     checksums beside a file, repository metadata or a signature differ, which are not published as
#     they came;
#   - one whose compiler jar, backend jar, API jar, testkit jar or pom is another, one that lacks a
#     file the record has, one that has a file the record lacks, and an empty record are refused,
#     each saying what differs;
#   - a directory or a link under a version directory is refused, not left out, and a file whose
#     SHA-256 cannot be read ends the record rather than being written into it without one;
#   - the record is fetched from the release, and where it cannot be, it is said whether there is no
#     release, the release has no record, or GitHub could not be asked.
#
# Then publish-to-central.sh itself, rehearsed, with a `gh` that answers in place of GitHub and a
# `gpg` that records what it is asked to sign: what it signs and what its bundle holds are the files
# the record holds, each once; and a publication with a file the record lacks, or one it cannot read,
# is refused before anything is signed.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
. "$root/scripts/central-publication.sh"

scratch="$(mktemp -d "${TMPDIR:-/tmp}/souther-verify-central.XXXXXX")"
trap 'chmod -R u+rwX "$scratch"; rm -rf "$scratch"' EXIT

version=9.9.9
group="org/souther-lang"

# A publication as a deploy of this repository writes one: the parent pom; the compiler with its
# backend jar, the API and the testkit, each jar with its pom, its sources, its Javadoc and a
# checksum beside it; and the metadata a deploy writes above each version.
publication() {
    local repository="$1" artifact
    rm -rf "$repository"
    for artifact in souther-native-parent souther-native-compiler souther-bindings-api souther-bindings-testkit; do
        mkdir -p "$repository/$group/$artifact/$version"
        printf '<project>%s</project>\n' "$artifact" > "$repository/$group/$artifact/$version/$artifact-$version.pom"
        printf '<metadata/>\n' > "$repository/$group/$artifact/maven-metadata.xml"
    done
    for artifact in souther-native-compiler souther-bindings-api souther-bindings-testkit; do
        printf 'jar of %s\n' "$artifact" > "$repository/$group/$artifact/$version/$artifact-$version.jar"
        printf 'sources of %s\n' "$artifact" > "$repository/$group/$artifact/$version/$artifact-$version-sources.jar"
        printf 'javadoc of %s\n' "$artifact" > "$repository/$group/$artifact/$version/$artifact-$version-javadoc.jar"
        shasum -a 1 "$repository/$group/$artifact/$version/$artifact-$version.jar" | cut -d ' ' -f 1 \
            > "$repository/$group/$artifact/$version/$artifact-$version.jar.sha1"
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
    elif [[ "$said" != *"$says"* ]]; then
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
recorded="$(sed 's/^[0-9a-f]*  //' "$record")"

if [ "$(wc -l < "$record" | tr -d ' ')" -ne 14 ]; then
    fail "the record holds the 4 poms and 10 jars, and it holds: $(cat "$record")"
fi
accepted "the publication recorded" require_accepted_publication "$repository" "$version" "$record"

printf 'another sum\n' > "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version.jar.sha1"
printf '<metadata>changed</metadata>\n' > "$repository/$group/souther-bindings-api/maven-metadata.xml"
printf 'signature\n' > "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version.jar.asc"
accepted "what is said about the files, changed" require_accepted_publication "$repository" "$version" "$record"

for changed in \
        souther-native-compiler/$version/souther-native-compiler-$version.jar \
        souther-native-compiler/$version/souther-native-compiler-$version-backend.jar \
        souther-bindings-api/$version/souther-bindings-api-$version.jar \
        souther-bindings-testkit/$version/souther-bindings-testkit-$version.jar \
        souther-native-parent/$version/souther-native-parent-$version.pom; do
    publication "$repository"
    printf 'rebuilt\n' >> "$repository/$group/$changed"
    refused "$changed, another" "$group/$changed" require_accepted_publication "$repository" "$version" "$record"
done

publication "$repository"
rm "$repository/$group/souther-bindings-testkit/$version/souther-bindings-testkit-$version.jar"
refused "a file the record has, missing" "> " require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
printf 'extra\n' > "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version-extra.jar"
refused "a file the record lacks" "souther-bindings-api-$version-extra.jar" require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
: > "$scratch/empty"
refused "an empty record" "holds no file" require_accepted_publication "$repository" "$version" "$scratch/empty"

publication "$repository"
mkdir "$repository/$group/souther-bindings-api/$version/nested"
printf 'nested\n' > "$repository/$group/souther-bindings-api/$version/nested/souther-bindings-api-$version.jar"
refused "a directory under a version directory" "$group/souther-bindings-api/$version/nested" \
    publication_files "$repository" "$version"

publication "$repository"
ln -s "souther-bindings-api-$version.jar" "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version-link.jar"
refused "a link under a version directory" "souther-bindings-api-$version-link.jar" \
    publication_files "$repository" "$version"

publication "$repository"
chmod 000 "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version.jar"
refused "a file that cannot be read" "could not be read" publication_digest "$repository" "$version"
chmod 644 "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version.jar"

# A gh that answers as GitHub does in each case, and a gpg that signs with no key and records what it
# signed.
mkdir "$scratch/bin"
stub() {
    local name="$1" body="$2"
    printf '#!/usr/bin/env bash\n%s\n' "$body" > "$name"
    chmod +x "$name"
}
stub "$scratch/gh-no-release" 'echo "release not found" >&2; exit 1'
stub "$scratch/gh-no-record" 'echo "no assets match the file pattern" >&2; exit 1'
stub "$scratch/gh-unreachable" 'echo "error connecting to api.github.com" >&2; exit 1'
stub "$scratch/gh-record" "dir=\"\$(printf '%s\n' \"\$@\" | sed -n '/^-D\$/{n;p;}')\"; cp '$record' \"\$dir/publication-checksums.sha256\""
stub "$scratch/bin/gpg" "if [ \"\$1\" = --verify ]; then exit 0; fi
while [ \"\$#\" -gt 1 ]; do
    if [ \"\$1\" = --output ]; then out=\"\$2\"; fi
    shift
done
printf 'signature\n' > \"\$out\"
printf '%s\n' \"\$1\" >> '$scratch/signed'"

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

# publish-to-central.sh --rehearse of <repository>, in a directory of its own, where it leaves its
# bundle; what gpg signed is in $scratch/signed.
rehearse() {
    rm -rf "$scratch/out" "$scratch/signed"
    mkdir "$scratch/out"
    : > "$scratch/signed"
    (cd "$scratch/out" && PATH="$scratch/bin:$PATH" GH="$scratch/gh-record" \
        "$root/scripts/publish-to-central.sh" --rehearse "$1")
}

# What a list of paths under a staging directory is, as the record's paths are: each once, sorted.
as_recorded() {
    sed "s#^.*/staging/##" | LC_ALL=C sort
}

publication "$repository"
printf 'stale signature\n' > "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version.jar.asc"
if ! said="$(rehearse "$repository" 2>&1)"; then
    fail "the publication recorded, rehearsed: refused: $said"
else
    if [ "$(as_recorded < "$scratch/signed")" != "$recorded" ]; then
        fail "what is signed is not what the record holds: $(cat "$scratch/signed")"
    fi
    bundled="$(unzip -Z1 "$scratch/out/souther-native-$version.zip" | grep -v '/$' \
        | grep -Ev '\.(md5|sha1|sha256|sha512|asc)$' | LC_ALL=C sort)"
    if [ "$bundled" != "$recorded" ]; then
        fail "what the bundle holds is not what the record holds: $bundled"
    fi
    signature="$(unzip -p "$scratch/out/souther-native-$version.zip" \
        "$group/souther-bindings-api/$version/souther-bindings-api-$version.jar.asc")"
    if [[ "$signature" == *stale* ]]; then
        fail "a signature that came with the download is in the bundle"
    fi
fi

publication "$repository"
printf 'extra\n' > "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version-extra.jar"
refused "a file the record lacks, rehearsed" "souther-bindings-api-$version-extra.jar" rehearse "$repository"
if [ -s "$scratch/signed" ]; then
    fail "a publication with a file the record lacks had something signed: $(cat "$scratch/signed")"
fi

publication "$repository"
mkdir "$repository/$group/souther-bindings-api/$version/nested"
printf 'nested\n' > "$repository/$group/souther-bindings-api/$version/nested/souther-bindings-api-$version.jar"
refused "a directory under a version directory, rehearsed" "$group/souther-bindings-api/$version/nested" \
    rehearse "$repository"
if [ -s "$scratch/signed" ]; then
    fail "a publication with a directory under a version directory had something signed: $(cat "$scratch/signed")"
fi

publication "$repository"
chmod 000 "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version-sources.jar"
refused "a file that cannot be read, rehearsed" "souther-bindings-api-$version-sources.jar" rehearse "$repository"
chmod 644 "$repository/$group/souther-bindings-api/$version/souther-bindings-api-$version-sources.jar"
if [ -s "$scratch/signed" ]; then
    fail "a publication with a file that cannot be read had something signed: $(cat "$scratch/signed")"
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures of what publish-to-central.sh asks did not answer as it has to" >&2
    exit 1
fi
echo "publish-to-central.sh publishes only the publication a release accepted"
