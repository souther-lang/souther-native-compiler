# Sourced by the scripts that ask what the Rust runtime is, of a commit and of a registry, after
# asking.sh: what the runtime is packaged out of, what a sparse index says of a crate, the crate it
# lists, and what one crate has that another has not.
#
# What is read out of an answer is read by a function of its own, of a file, and the function that
# asks only fetches the file and hands it over, so what is held of an answer is held without asking
# anybody (scripts/verify-rust-runtime-release.sh).
#
# Each ends the script with `exit` where it could not do what it says, as asking.sh's do: call one
# where the script itself runs, as the condition of an `if`, a command of its own, or an assignment of
# its own (`url="$(download_url ...)"`, which set -e ends the script with).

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
# lists the crate without that version (listing_of).
crate_listing() {
    local index="${1%/}"
    local name="$2"
    local version="$3"
    local into="$4"
    local lower url
    lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
    url="$index/$(index_prefix "$lower")/$lower"
    registry_lists "$url" "$into" || return 1
    listing_of "$into" "$name" "$version" "$into" "$url"
}

# Answers whether <file>, what <source> answered for <name>, lists <version>, and writes the line
# that lists it to <into>. It is read as an answer only where every line is a version of <name> as a
# sparse index writes one, with a name, a version, a checksum and whether it is yanked; anything
# else, an empty answer among them, has said nothing of the version, and ends the script, and so does
# the version listed twice. A yanked version is listed: it is still published.
listing_of() {
    local file="$1"
    local name="$2"
    local version="$3"
    local into="$4"
    local source="$5"
    local answer
    if ! answer="$(jq -c -s --arg n "$name" --arg v "$version" '
        if length == 0 then "no line"
        elif all(.[]; type == "object" and .name == $n
                and (.vers | type) == "string" and (.vers | length) > 0
                and (.cksum | type) == "string" and (.cksum | test("^[0-9a-f]{64}$"))
                and (.yanked | type) == "boolean")
            then [.[] | select(.vers == $v)] | if length > 1 then "\($v) \(length) times" else . end
        else "a line that is not a version of \($n)" end' "$file" 2>&1)"; then
        echo "$source answered what is not JSON:" >&2
        printf '%s\n' "$answer" >&2
        exit 1
    fi
    case "$answer" in
        '"'*)
            echo "$source answered $(printf '%s' "$answer" | jq -r .), and that is not a sparse index's listing of $name" >&2
            exit 1
            ;;
        '[]') return 1 ;;
    esac
    printf '%s\n' "${answer:1:${#answer}-2}" > "$into"
}

# Prints where the registry whose config is <config>, at <index>, serves the crate the index line
# <listed> lists: the config's `dl`, a template or the directory under which a crate is
# <name>/<version>/download. A config that is not JSON or names no such place ends the script.
download_url() {
    local config="$1"
    local index="$2"
    local listed="$3"
    local name version cksum dl url lower
    IFS=$'\t' read -r name version cksum < <(jq -r '[.name, .vers, .cksum] | @tsv' "$listed")
    if ! dl="$(jq -r '.dl | strings' "$config" 2>&1)"; then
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
    printf '%s\n' "$url"
}

# Holds <file>, what <url> served for the index line <listed>, to the checksum the line lists and to
# what a crate is: a gzipped tar of files under <name>-<version>/, its Cargo.toml among them. Anything
# else ends the script.
held_crate() {
    local file="$1"
    local listed="$2"
    local url="$3"
    local name version cksum fetched entries outside
    IFS=$'\t' read -r name version cksum < <(jq -r '[.name, .vers, .cksum] | @tsv' "$listed")
    fetched="$(shasum -a 256 "$file" | cut -d ' ' -f 1)"
    if [ "$fetched" != "$cksum" ]; then
        echo "$url is not the crate listed for $name $version: its checksum is $fetched, and $cksum is listed" >&2
        exit 1
    fi
    if ! entries="$(tar -tzf "$file" 2>&1)"; then
        echo "$url is not a crate, which is a gzipped tar: $entries" >&2
        exit 1
    fi
    if ! printf '%s\n' "$entries" | grep -qx "$name-$version/Cargo.toml"; then
        echo "$url holds no $name-$version/Cargo.toml, as a crate does" >&2
        exit 1
    fi
    outside="$(printf '%s\n' "$entries" | grep -v "^$name-$version/" || true)"
    if [ -n "$outside" ]; then
        echo "$url holds what is not under $name-$version/, as a crate's files are:" >&2
        printf '%s\n' "$outside" >&2
        exit 1
    fi
}

# Fetches the crate the index line <listed> of the index at <index> lists, to <into>, from where the
# index's config says crates are (download_url), and holds it to the line (held_crate).
fetch_listed_crate() {
    local index="${1%/}"
    local listed="$2"
    local into="$3"
    local url
    registry_lists "$index/config.json" "$into" || {
        echo "$index has no config.json" >&2
        exit 1
    }
    url="$(download_url "$into" "$index" "$listed")"
    registry_lists "$url" "$into" || {
        echo "$index lists $(jq -r '"\(.name) \(.vers)"' "$listed"), and $url has no such crate" >&2
        exit 1
    }
    held_crate "$into" "$listed" "$url"
}

# Prints what the crate <now> has changed, added and does not have of the crate <published>, both
# holding their files under <root>/, under a heading for each, in that order and each by path; and
# nothing where they hold the same. Every file is compared but .cargo_vcs_info.json, which names the
# commit packaged and not anything packaged; the two are unpacked under <work>, and when or in which
# order a file was packed is not compared. One shasum is run for each crate, and not a process for
# each file.
crate_differences() {
    local published="$1"
    local now="$2"
    local root="$3"
    local work="$4"
    mkdir "$work/published" "$work/now"
    tar -xzf "$published" -C "$work/published"
    tar -xzf "$now" -C "$work/now"
    hashes() {
        (cd "$1" && find . -type f ! -path ./.cargo_vcs_info.json -print0 | xargs -0 shasum -a 256 \
            | sed -E 's#^([0-9a-f]{64})  \./#\1 #')
    }
    hashes "$work/published/$root" > "$work/published.hashes"
    hashes "$work/now/$root" > "$work/now.hashes"
    awk '
        { hash = substr($0, 1, 64); path = substr($0, 66) }
        FNR == NR { published[path] = hash; next }
        { now[path] = hash }
        END {
            for (path in now) {
                if (!(path in published)) print "2 " path
                else if (published[path] != now[path]) print "1 " path
            }
            for (path in published) if (!(path in now)) print "3 " path
        }' "$work/published.hashes" "$work/now.hashes" | LC_ALL=C sort | awk '
        $1 != section { section = $1; print (section == 1 ? "Changed:" : section == 2 ? "Added:" : "Removed:") }
        { print "  " substr($0, 3) }'
}
