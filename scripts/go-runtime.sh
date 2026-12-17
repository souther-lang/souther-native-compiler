# shellcheck shell=bash
# Sourced by the scripts that publish the Go runtime and hold how it is published: what is refused
# of a version and of what the runtime requires, read of strings and files, so it is held without a
# remote, a tag or Go (scripts/verify-go-runtime-release.sh).

# Prints why <version> is not one the module <module> can be published at, and nothing where it is:
# a version is a semantic version, and the path of a module says its major version from 2 on and not
# before, which Go refuses after the fact and cannot be put right.
go_version_refusal() {
    local version="$1"
    local module="$2"
    if ! [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]; then
        echo "the version '$version' of the runtime is not a semantic version"
        return
    fi
    local major="${version%%.*}"
    if [ "$major" -ge 2 ]; then
        case "$module" in
            */v"$major") ;;
            *) echo "the runtime is at version $version, so its path has to end in /v$major, and is $module" ;;
        esac
    else
        case "$module" in
            */v[0-9]*) echo "the runtime is at version $version, so its path has no major version, and is $module" ;;
        esac
    fi
}

# Prints each requirement of the go.mod read from standard input that is a pseudo-version, a commit of
# somebody's repository a host would build against as if it were a release, and nothing where every
# requirement is a release.
go_unreleased() {
    grep -E '[[:space:]]v[0-9]+\.[0-9]+\.[0-9]+-([0-9A-Za-z.-]*\.)?[0-9]{14}-[0-9a-f]{12}([[:space:]]|$)' || true
}
