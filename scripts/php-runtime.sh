# Sourced by the scripts that publish the PHP runtime and hold how it is published: what is refused
# of a version and of what the runtime requires, read of strings and files, and the commit a mirror
# is given, so each is held without a mirror, PHP or Composer (scripts/verify-php-runtime-release.sh).

# Prints why <version> is not one the runtime can be published at, and nothing where it is: a
# version is a semantic version.
php_version_refusal() {
    if ! printf '%s' "$1" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$'; then
        echo "the version '$1' of the runtime is not a semantic version"
    fi
}

# Prints each requirement of the composer.json <file> that is a development version, which a host
# can install only by lowering its own minimum stability, as "<package> <constraint>", and nothing
# where every requirement is a release. A composer.json that is not JSON ends the script.
php_unreleased() {
    local said
    if ! said="$(jq -r '(.require // {}) | to_entries[]
        | select(.value | test("(^dev-|-dev$|@dev|@alpha|@beta|@RC)"; "i")) | "\(.key) \(.value)"' "$1" 2>&1)"; then
        echo "what $1 requires could not be read: $said" >&2
        exit 1
    fi
    [ -z "$said" ] || printf '%s\n' "$said"
}

# Prints the commit the mirror is given for the commit <sha>, whose runtime is the tree <tree>, at
# <version>, on top of <parent> where the mirror holds one. The commit is this script's to make, so
# everything it is made of is said here and nothing is left to whoever runs it: its author and
# committer, and when, are those of the commit it publishes, and it is not signed; so the same commit
# on the same mirror makes the same one wherever it is published from, whatever Git is configured to
# say of who makes it.
php_mirror_commit() {
    local sha="$1"
    local tree="$2"
    local version="$3"
    local parent="${4:-}"
    local an ae ad cn ce cd
    IFS=$'\x1f' read -r an ae ad cn ce cd \
        < <(git show -s --format='%an%x1f%ae%x1f%ad%x1f%cn%x1f%ce%x1f%cd' --date=raw "$sha")
    GIT_AUTHOR_NAME="$an" GIT_AUTHOR_EMAIL="$ae" GIT_AUTHOR_DATE="$ad" \
        GIT_COMMITTER_NAME="$cn" GIT_COMMITTER_EMAIL="$ce" GIT_COMMITTER_DATE="$cd" \
        git commit-tree --no-gpg-sign "$tree" ${parent:+-p "$parent"} \
        -m "souther-lang/php-runtime $version" \
        -m "bindings/php/runtime of souther-lang/souther-native-compiler at $sha"
}
