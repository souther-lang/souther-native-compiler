#!/usr/bin/env bash
# Holds what scripts/publish-to-central.sh asks before it signs anything to what it has to answer, of
# the least publication it takes, made here, with no GitHub, no gpg and no Central; each case is the
# least that tells its answer apart.
#
# Through the functions of scripts/central-publication.sh:
#
#   - a publication that is, file for file, the one recorded is accepted, and so is one whose
#     checksums beside a file, repository metadata and signatures differ, which are not published as
#     they came;
#   - one with a file that is another, one that lacks a file the record has, one that has a file the
#     record lacks, and an empty record are refused, each saying what differs. Which file is another
#     is one case: the record is compared as one listing, the same way whatever the file;
#   - a directory and a link under a version directory are refused, not left out, and a file whose
#     SHA-256 cannot be read ends the record rather than being written into it without one;
#   - the record is fetched from the release, and where it cannot be, it is said whether there is no
#     release, the release has no record, or GitHub could not be asked.
#
# Then publish-to-central.sh itself, rehearsed, with a `gh` that answers in place of GitHub and a
# `gpg` that records what it is asked to sign: what it signs and what its bundle holds are the files
# the record holds, each once, and no signature that came with the download, and the checksums it
# writes beside them are theirs; and a publication it refuses has nothing signed, both where it
# refuses before staging (a directory under a version directory) and where it refuses after the
# record is compared (a file that a checksum the deploy wrote does not hold to).
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
. "$root/scripts/central-publication.sh"

scratch="$(mktemp -d "${TMPDIR:-/tmp}/souther-verify-central.XXXXXX")"
trap 'chmod -R u+rwX "$scratch"; rm -rf "$scratch"' EXIT

version=9.9.9
group="org/souther-lang"
compiler="$group/souther-native-compiler/$version/souther-native-compiler-$version"

# The least publication publish-to-central.sh takes: the parent pom every other inherits from, and
# one jar with its pom, its sources and its Javadoc, which Central requires beside it, and the
# checksum a deploy writes beside it; and the metadata a deploy writes above the version.
publication() {
    local repository="$1"
    rm -rf "$repository"
    mkdir -p "$repository/$group/souther-native-parent/$version" "$repository/$group/souther-native-compiler/$version"
    printf '<project>parent</project>\n' > "$repository/$group/souther-native-parent/$version/souther-native-parent-$version.pom"
    printf '<project>compiler</project>\n' > "$repository/$compiler.pom"
    printf 'jar\n' > "$repository/$compiler.jar"
    printf 'sources\n' > "$repository/$compiler-sources.jar"
    printf 'javadoc\n' > "$repository/$compiler-javadoc.jar"
    printf '<metadata/>\n' > "$repository/$group/souther-native-compiler/maven-metadata.xml"
    (cd "$repository" && shasum -a 1 "$compiler.jar") | cut -d ' ' -f 1 > "$repository/$compiler.jar.sha1"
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
recorded="$(sed 's/^[0-9a-f]*  //' "$record")"

if [ "$(wc -l < "$record" | tr -d ' ')" -ne 5 ]; then
    fail "the record holds the 2 poms and 3 jars, and it holds: $(cat "$record")"
fi

printf 'another sum\n' > "$repository/$compiler.jar.sha1"
printf '<metadata>changed</metadata>\n' > "$repository/$group/souther-native-compiler/maven-metadata.xml"
printf 'signature\n' > "$repository/$compiler.jar.asc"
accepted "the publication recorded, with what is said about its files changed" \
    require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
printf 'rebuilt\n' >> "$repository/$compiler.jar"
refused "a file that is another" "$compiler.jar" require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
rm "$repository/$compiler-javadoc.jar"
refused "a file the record has, missing" "> " require_accepted_publication "$repository" "$version" "$record"

publication "$repository"
printf 'extra\n' > "$repository/$compiler-extra.jar"
refused "a file the record lacks" "$compiler-extra.jar" require_accepted_publication "$repository" "$version" "$record"

: > "$scratch/empty"
refused "an empty record" "holds no file" require_accepted_publication "$repository" "$version" "$scratch/empty"

publication "$repository"
mkdir "$repository/$group/souther-native-compiler/$version/nested"
printf 'nested\n' > "$repository/$group/souther-native-compiler/$version/nested/nested.jar"
ln -s "souther-native-compiler-$version.jar" "$repository/$compiler-link.jar"
said="$(publication_files "$repository" "$version" 2>&1)" && fail "a directory and a link under a version directory: accepted"
for stray in "$group/souther-native-compiler/$version/nested" "$compiler-link.jar"; do
    if ! printf '%s' "$said" | grep -qF -- "$stray"; then
        fail "a directory and a link under a version directory: $stray not named: $said"
    fi
done

publication "$repository"
chmod 000 "$repository/$compiler.jar"
refused "a file that cannot be read" "could not be read" publication_digest "$repository" "$version"
chmod 644 "$repository/$compiler.jar"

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

publication "$repository"
printf 'stale signature\n' > "$repository/$compiler.jar.asc"
if ! said="$(rehearse "$repository" 2>&1)"; then
    fail "the publication recorded, rehearsed: refused: $said"
else
    if [ "$(sed "s#^.*/staging/##" "$scratch/signed" | LC_ALL=C sort)" != "$recorded" ]; then
        fail "what is signed is not what the record holds: $(cat "$scratch/signed")"
    fi
    bundled="$(unzip -Z1 "$scratch/out/souther-native-$version.zip" | grep -v '/$' \
        | grep -Ev '\.(md5|sha1|sha256|sha512|asc)$' | LC_ALL=C sort)"
    if [ "$bundled" != "$recorded" ]; then
        fail "what the bundle holds is not what the record holds: $bundled"
    fi
    if unzip -p "$scratch/out/souther-native-$version.zip" "$compiler.jar.asc" | grep -q stale; then
        fail "a signature that came with the download is in the bundle"
    fi
    written="$(unzip -p "$scratch/out/souther-native-$version.zip" "$compiler.pom.md5")"
    if [ "$written" != "$(openssl dgst -md5 -r "$repository/$compiler.pom" | cut -d ' ' -f 1)" ]; then
        fail "the MD5 written beside the pom is not its MD5: $written"
    fi
fi

publication "$repository"
printf '0000000000000000000000000000000000000000\n' > "$repository/$compiler.jar.sha1"
refused "a file its checksum does not hold to, rehearsed" "is not the file its sha1 says it is" \
    rehearse "$repository"
if [ -s "$scratch/signed" ]; then
    fail "a publication refused for a checksum had something signed: $(cat "$scratch/signed")"
fi

publication "$repository"
mkdir "$repository/$group/souther-native-compiler/$version/nested"
printf 'nested\n' > "$repository/$group/souther-native-compiler/$version/nested/nested.jar"
refused "a directory under a version directory, rehearsed" "$group/souther-native-compiler/$version/nested" \
    rehearse "$repository"
if [ -s "$scratch/signed" ]; then
    fail "a publication refused had something signed: $(cat "$scratch/signed")"
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures of what publish-to-central.sh asks did not answer as it has to" >&2
    exit 1
fi
echo "publish-to-central.sh publishes only the publication a release accepted"
