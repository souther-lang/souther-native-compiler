# Sourced by the scripts that ask what the Rust runtime is, of a commit and of a registry, after
# asking.sh: what the runtime is packaged out of, what a sparse index says of a crate, and the crate
# it lists.
#
# Each ends the script with `exit` where it could not do what it says, as asking.sh's do: call one
# where the script itself runs, as the condition of an `if` or a command of its own.

# Checks <commit> out into <dir>, a repository of its own that reads this one's objects and has none
# of its refs, its configuration or its working tree. Cargo packages a crate out of a repository by
# what Git tracks, and out of a plain directory by rules of its own, which leave out a file whose name
# begins with a dot; so what is packaged is out of a checkout, as `cargo publish` packages it, and
# never out of `git archive`. The checkout is clean, so Cargo is not told to take a dirty one. It
# reads the objects where they are, so a commit no ref reaches is checked out too, and so is one of a
# shallow clone.
checkout_commit() {
    local commit="$1"
    local into="$2"
    local objects sha
    # A name is this clone's, and means nothing in a repository that has no refs.
    sha="$(git rev-parse --verify --quiet "$commit^{commit}")" || {
        echo "$commit is not a commit of this clone" >&2
        exit 1
    }
    objects="$(cd "$(git rev-parse --git-common-dir)" && pwd)/objects"
    git init --quiet "$into"
    printf '%s\n' "$objects" > "$into/.git/objects/info/alternates"
    if ! said_if_it_fails git -C "$into" -c advice.detachedHead=false checkout --quiet --detach "$sha"; then
        echo "could not check out $commit" >&2
        exit 1
    fi
}

# Prints the directories a sparse index keeps <name> under, by the length of the name and its first
# four letters; the index's own path is of the name in lower case, and a download template's
# {prefix} is of the name as it is.
index_prefix() {
    local name="$1"
    case "${#name}" in
        1) printf 1 ;;
        2) printf 2 ;;
        3) printf '3/%s' "${name:0:1}" ;;
        *) printf '%s/%s' "${name:0:2}" "${name:2:2}" ;;
    esac
}

# Answers whether the sparse index at <index> lists <name> at <version>, and writes the line it lists
# it with to <into>: true where it does, false where it answers that it has no such crate (404) or
# lists the crate without that version. What it lists is read as an answer only where every line is
# a version of <name> as the index writes one, with a name, a version, a checksum and whether it is
# yanked; anything else, an empty answer among them, has said nothing of the version, and ends the
# script, and so does the version listed twice. A yanked version is listed: it is still published.
crate_listing() {
    local index="${1%/}"
    local name="$2"
    local version="$3"
    local into="$4"
    local lower answer url
    lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
    url="$index/$(index_prefix "$lower")/$lower"
    registry_lists "$url" "$into" || return 1
    if ! answer="$(jq -c -s --arg n "$name" --arg v "$version" '
        if length == 0 then "no line"
        elif all(.[]; type == "object" and .name == $n
                and (.vers | type) == "string" and (.vers | length) > 0
                and (.cksum | type) == "string" and (.cksum | test("^[0-9a-f]{64}$"))
                and (.yanked | type) == "boolean")
            then [.[] | select(.vers == $v)]
        else "a line that is not a version of \($n)" end' "$into" 2>&1)"; then
        echo "$url answered what is not JSON:" >&2
        printf '%s\n' "$answer" >&2
        exit 1
    fi
    case "$answer" in
        '"'*)
            echo "$url answered $(printf '%s' "$answer" | jq -r .), and that is not what a sparse index says of $name" >&2
            exit 1
            ;;
        '[]') return 1 ;;
    esac
    if [ "$(printf '%s' "$answer" | jq length)" -ne 1 ]; then
        echo "$url lists $name $version $(printf '%s' "$answer" | jq length) times" >&2
        exit 1
    fi
    printf '%s' "$answer" | jq -c '.[0]' > "$into"
}

# Fetches the crate a line of the index at <index> lists (crate_listing's <into>) to <into>, from
# where the index's config says crates are, and holds it to the checksum the line lists and to what a
# crate is: its files under <name>-<version>/, its Cargo.toml among them. A config that names no
# place, a crate that is not there, is not the one listed or is not a crate end the script.
fetch_listed_crate() {
    local index="${1%/}"
    local listed="$2"
    local into="$3"
    local name version cksum dl url lower fetched outside
    name="$(jq -r .name "$listed")"
    version="$(jq -r .vers "$listed")"
    cksum="$(jq -r .cksum "$listed")"
    registry_lists "$index/config.json" "$into" || {
        echo "$index has no config.json" >&2
        exit 1
    }
    if ! dl="$(jq -r '.dl | strings' "$into" 2>&1)"; then
        echo "$index/config.json is not JSON: $dl" >&2
        exit 1
    fi
    if [ -z "$dl" ]; then
        echo "$index/config.json says nowhere crates are downloaded from" >&2
        exit 1
    fi
    case "$dl" in
        *'{crate}'* | *'{version}'* | *'{prefix}'* | *'{lowerprefix}'* | *'{sha256-checksum}'*)
            lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
            url="${dl//\{crate\}/$name}"
            url="${url//\{version\}/$version}"
            url="${url//\{prefix\}/$(index_prefix "$name")}"
            url="${url//\{lowerprefix\}/$(index_prefix "$lower")}"
            url="${url//\{sha256-checksum\}/$cksum}"
            ;;
        *) url="${dl%/}/$name/$version/download" ;;
    esac
    registry_lists "$url" "$into" || {
        echo "$index lists $name $version, and $url has no such crate" >&2
        exit 1
    }
    fetched="$(shasum -a 256 "$into" | cut -d ' ' -f 1)"
    if [ "$fetched" != "$cksum" ]; then
        echo "$url is not the crate $index lists for $name $version: its checksum is $fetched, and $cksum is listed" >&2
        exit 1
    fi
    if ! outside="$(tar -tzf "$into" 2>&1)"; then
        echo "$url is not a crate, which is a gzipped tar: $outside" >&2
        exit 1
    fi
    if ! printf '%s\n' "$outside" | grep -qx "$name-$version/Cargo.toml"; then
        echo "$url holds no $name-$version/Cargo.toml, as a crate does" >&2
        exit 1
    fi
    outside="$(printf '%s\n' "$outside" | grep -v "^$name-$version/" || true)"
    if [ -n "$outside" ]; then
        echo "$url holds what is not under $name-$version/, as a crate's files are:" >&2
        printf '%s\n' "$outside" >&2
        exit 1
    fi
}
