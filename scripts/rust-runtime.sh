# shellcheck shell=bash
# Sourced by the scripts that ask what the Rust runtime is, of a commit and of a registry, after
# asking.sh: what the runtime is packaged out of, what a sparse index says of a crate, the crate it
# lists, and what one crate has that another has not, which scripts/crates.py reads out of the
# archives.
#
# What is read out of an answer is read by a function of its own, of a file, and the function that
# asks only fetches the file and hands it over, so what is held of an answer is held without asking
# anybody (scripts/verify-rust-runtime-release.sh).
#
. "$(dirname "${BASH_SOURCE[0]}")/git-alone.sh"

# Where scripts/crates.py is, said once and in full when this is sourced: a function run after a cd
# does not read a path relative to wherever the script was started from.
crates_py="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/crates.py"

# Each ends the script with `exit` where it could not do what it says, as asking.sh's do: call one
# where the script itself runs, as a command of its own or an assignment of its own
# (`url="$(download_url ...)"`, which set -e ends the script with). None answers by how it ends.

# Checks <commit> out into <dir>, a repository of its own that reads this one's objects and has none
# of its refs, its configuration or its working tree. Cargo packages a crate out of a repository by
# what Git tracks, and out of a plain directory by rules of its own, which leave out a file whose name
# begins with a dot; so what is packaged is out of a checkout, as `cargo publish` packages it, and
# never out of `git archive`. The checkout is clean, so Cargo is not told to take a dirty one. It
# reads the objects where they are, so a commit no ref reaches is checked out too, and so is one of a
# shallow clone. Git makes and fills it alone (git_alone, repository_of_its_own): a variable, a
# configuration, an attribute, a hook or a template of whoever runs this would make the files checked
# out other than the commit's, and the crate packaged of them other than the one published.
checkout_commit() {
    local commit="$1"
    local into="$2"
    local sha
    # A name is this clone's, and means nothing in a repository that has no refs.
    sha="$(git rev-parse --verify --quiet "$commit^{commit}")" || {
        echo "$commit is not a commit of this clone" >&2
        exit 1
    }
    repository_of_its_own "$into" || stop_because "could not make a repository to check $commit out into"
    if ! said_if_it_fails git_alone -- -C "$into" -c advice.detachedHead=false checkout --quiet --detach "$sha"; then
        echo "could not check out $commit" >&2
        exit 1
    fi
}

# Sets `runtime_name` and `runtime_version` to what Cargo reads of the manifest <manifest>, run where
# <dir> is: the package at that manifest, which there is exactly one of. Anything else Cargo says
# ends the script.
# shellcheck disable=SC2034
runtime_identity() {
    local dir="$1"
    local manifest="$2"
    local said
    # What Cargo answers is its standard output; what it says beside, a warning or rustup installing a
    # toolchain, goes to this script's standard error, and is never read as part of the answer.
    if ! said="$(cd "$dir" && cargo metadata --no-deps --format-version 1 --manifest-path "$manifest")"; then
        echo "cargo could not read $manifest" >&2
        exit 1
    fi
    if ! said="$(printf '%s' "$said" | jq -r --arg m "$manifest" '
        [.packages[] | select(.manifest_path == $m)]
        | if length == 1 and (.[0].name | type) == "string" and (.[0].version | type) == "string"
          then "\(.[0].name)\t\(.[0].version)" else error("\(length) packages at \($m)") end')"; then
        echo "cargo metadata does not name one package at $manifest" >&2
        exit 1
    fi
    runtime_name="${said%%$'\t'*}"
    runtime_version="${said#*$'\t'}"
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

# Sets `crate_listed` to whether the sparse index at <index> lists <name> at <version>, and writes the line
# it lists it with to <into>: true where it does, false where it answers that it has no such crate
# (404) or lists the crate without that version (listing_of). It answers in `crate_listed` and not by how
# it ends, and is run as a command of its own, never as a condition: in a condition set -e ends
# nothing, and whatever failed on the way would be read as an index without the version, which is the
# answer that lets a publication through.
# shellcheck disable=SC2034
crate_listing() {
    local index="${1%/}"
    local name="$2"
    local version="$3"
    local into="$4"
    local lower prefix url
    lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')" || stop_because "could not write $name in lower case"
    prefix="$(index_prefix "$lower")" || stop_because "could not say where an index keeps $name"
    url="$index/$prefix/$lower"
    if registry_lists "$url" "$into"; then
        listing_of "$into" "$name" "$version" "$into" "$url" || stop_because "could not read what $url lists"
    else
        crate_listed=false
    fi
}

# Sets `crate_listed` to whether <file>, what <source> answered for <name>, lists <version>, and writes the
# line that lists it to <into>. It is read as an answer only where every line is a version of <name>
# as a sparse index writes one, with a name, a version, a checksum and whether it is yanked; anything
# else, an empty answer among them, has said nothing of the version, and ends the script, and so does
# the version listed twice. A yanked version is listed: it is still published. Two versions that
# differ in their build metadata alone are one to a registry, which publishes only one of them, so
# they are one here. One jq reads it all, and says which of the three it is on its first line.
# crate_listed is what this answers to whoever runs it.
# shellcheck disable=SC2034
listing_of() {
    local file="$1"
    local name="$2"
    local version="$3"
    local into="$4"
    local source="$5"
    local answer
    if ! answer="$(jq -r -s --arg n "$name" --arg v "$version" '
        def release: split("+")[0];
        if length == 0 then "refused\nno line"
        elif all(.[]; type == "object" and .name == $n
                and (.vers | type) == "string" and (.vers | length) > 0
                and (.cksum | type) == "string" and (.cksum | test("^[0-9a-f]{64}$"))
                and (.yanked | type) == "boolean")
            then [.[] | select((.vers | release) == ($v | release))]
                | if length == 0 then "unlisted"
                  elif length == 1 then "listed\n\(.[0] | tojson)"
                  else "refused\n\($v) \(length) times" end
        else "refused\na line that is not a version of \($n)" end' "$file")"; then
        echo "$source answered what is not JSON" >&2
        exit 1
    fi
    case "$answer" in
        unlisted) crate_listed=false ;;
        listed$'\n'*)
            if ! printf '%s\n' "${answer#listed$'\n'}" > "$into"; then
                echo "could not keep what $source lists of $name $version in $into" >&2
                exit 1
            fi
            crate_listed=true
            ;;
        refused$'\n'*)
            echo "$source answered ${answer#refused$'\n'}, and that is not a sparse index's listing of $name" >&2
            exit 1
            ;;
        *)
            echo "what $source answered was read as '$answer', which is none of what a listing is read as" >&2
            exit 1
            ;;
    esac
}

# Prints why <version> is not one the runtime is published at, and nothing where it is: a version
# with build metadata is one a registry takes for the version without it, so it would be held to
# what is published under that one and say otherwise, and the runtime's says nothing of the kind.
crate_version_refusal() {
    case "$1" in
        *+*) echo "the runtime's version $1 has build metadata, which a registry does not tell apart from ${1%%+*}: give it a version without it" ;;
    esac
}

# Prints where the registry whose config is <config>, at <index>, serves the crate the index line
# <listed> lists: the config's `dl`, a template or the directory under which a crate is
# <name>/<version>/download. A config that is not JSON or names no such place ends the script.
download_url() {
    local config="$1"
    local index="$2"
    local listed="$3"
    local name version cksum dl url lower line prefix
    line="$(jq -r '[.name, .vers, .cksum] | @tsv' "$listed")" || stop_because "could not read the line $listed"
    IFS=$'\t' read -r name version cksum <<< "$line" || stop_because "could not read the line '$line'"
    if ! dl="$(jq -r '.dl | strings' "$config")"; then
        echo "$index/config.json is not JSON" >&2
        exit 1
    fi
    if [ -z "$dl" ]; then
        echo "$index/config.json says nowhere crates are downloaded from" >&2
        exit 1
    fi
    case "$dl" in
        *'{crate}'* | *'{version}'* | *'{prefix}'* | *'{lowerprefix}'* | *'{sha256-checksum}'*)
            lower="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')" || stop_because "could not write $name in lower case"
            url="${dl//\{crate\}/$name}"
            url="${url//\{version\}/$version}"
            prefix="$(index_prefix "$name")" || stop_because "could not say where an index keeps $name"
            url="${url//\{prefix\}/$prefix}"
            prefix="$(index_prefix "$lower")" || stop_because "could not say where an index keeps $lower"
            url="${url//\{lowerprefix\}/$prefix}"
            url="${url//\{sha256-checksum\}/$cksum}"
            ;;
        *) url="${dl%/}/$name/$version/download" ;;
    esac
    printf '%s\n' "$url"
}

# Holds <file>, what <url> served for the index line <listed>, to the checksum the line lists and to
# what a crate is (scripts/crates.py): a gzipped tar of regular files under <name>-<version>/, its
# Cargo.toml among them. Anything else ends the script.
held_crate() {
    local file="$1"
    local listed="$2"
    local url="$3"
    local name version cksum fetched line
    line="$(jq -r '[.name, .vers, .cksum] | @tsv' "$listed")" || stop_because "could not read the line $listed"
    IFS=$'\t' read -r name version cksum <<< "$line" || stop_because "could not read the line '$line'"
    fetched="$(shasum -a 256 "$file" | cut -d ' ' -f 1)" || stop_because "could not take the checksum of $file"
    if [ "$fetched" != "$cksum" ]; then
        echo "$url is not the crate listed for $name $version: its checksum is $fetched, and $cksum is listed" >&2
        exit 1
    fi
    if ! said_if_it_fails python3 -I -B "$crates_py" check "$file" "$name-$version"; then
        echo "$url is not $name $version as a crate holds it" >&2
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
    url="$(download_url "$into" "$index" "$listed")" || stop_because "could not say where $index serves what $listed lists"
    registry_lists "$url" "$into" || {
        echo "$index lists $(jq -r '"\(.name) \(.vers)"' "$listed"), and $url has no such crate" >&2
        exit 1
    }
    held_crate "$into" "$listed" "$url"
}

# Prints what the crate <now> has changed, added and does not have of the crate <published>, both
# holding their files under <root>/, under a heading for each, in that order and each by path; and
# nothing where they hold the same. A file is its path, whether it is executable and what it holds,
# read out of each archive by scripts/crates.py, and every file is compared but
# .cargo_vcs_info.json, which names the commit packaged and not anything packaged; when or in which
# order a file was packed is not. Either that is not a crate ends the script.
crate_differences() {
    local said
    if ! said="$(python3 -I -B "$crates_py" compare "$1" "$2" "$3")"; then
        echo "$1 and $2 could not be compared as crates under $3/" >&2
        exit 1
    fi
    [ -z "$said" ] || printf '%s\n' "$said"
}
