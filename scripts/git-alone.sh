# shellcheck shell=bash
# Sourced after asking.sh by the scripts that make, of Git objects, what is published or what a verification holds it
# to: a crate packaged of a checkout, a mirror's commit, an archive Composer reads, a commit a test
# makes. What such a command makes is the commit's, and nothing of whoever runs the script: no
# variable of theirs (GIT_DIR, GIT_INDEX_FILE, GIT_CONFIG_COUNT, GIT_ATTR_SOURCE, whatever else Git
# reads of its environment), no configuration of their system, their own or their clone, no
# attributes and no templates. So it is said of what is kept, not of what is taken out: every GIT_*
# variable goes, and Git is given only what is named.
#
# What is not made of objects, a push, a fetch, a listing of a remote's refs, runs as whoever runs
# the script does, with their credentials and their proxies: what it does is said by the remote. But
# where it runs on one of the script's own repositories it runs there (git_in), and not where the
# environment of whoever runs the script would send it. EveryCommandThatMakesOfObjectsRunsGitAloneTest
# holds each command that makes something of objects to git_alone, and
# EveryCommandOnARepositoryOfItsOwnRunsThereTest each command on one of them to git_in.

# Runs git with the arguments after `--`, each NAME=value before it set for git and nothing else of
# the environment of this script that is Git's. Run it where the repository is its own (one made by
# repository_of_its_own), so the repository's configuration is none either.
git_alone() {
    (
        local variable
        for variable in $(compgen -e); do
            case "$variable" in
                GIT_*) unset "$variable" ;;
            esac
        done
        export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null GIT_ATTR_NOSYSTEM=1
        while [ "$#" -gt 0 ] && [ "$1" != -- ]; do
            export "${1?}"
            shift
        done
        if [ "$#" -eq 0 ]; then
            echo "git_alone was given no -- before what git is to run" >&2
            exit 2
        fi
        shift
        exec git -c core.attributesFile=/dev/null -c init.templateDir= "$@"
    )
}

# Runs git with the rest of the arguments on <repository>, one of the script's own, as whoever runs
# the script, with their configuration, credentials and proxies, but with none of the variables that
# say which repository Git is in: those `git rev-parse --local-env-vars` names, GIT_DIR, GIT_WORK_TREE,
# GIT_INDEX_FILE, GIT_SHALLOW_FILE and the rest, which Git itself leaves out when it runs in another
# repository. Run from a hook, or by anything else that exports GIT_DIR, git -C <repository> works
# on the repository GIT_DIR names, and a shallow fetch into one of the script's own would cut this
# clone's history.
git_in() {
    local repository="$1"
    shift
    (
        local variable
        for variable in $(git rev-parse --local-env-vars); do
            unset "$variable"
        done
        exec git -C "$repository" "$@"
    )
}

# Makes <dir> a repository of its own that reads this clone's objects as this clone reads them, and
# has none of its refs, its configuration, its hooks or its working tree; bare with --bare. What is
# written in it is its own, and this clone is not written to.
#
# Objects are not all a clone knows of them: a shallow clone, as CI checks one out, holds commits
# whose parents it does not have, and says so in its shallow file. A repository given the objects
# and not that walks into parents nobody has, and a fetch or a push from it fails; so it is given
# both.
repository_of_its_own() {
    local into="$1" common git_dir
    common="$(git rev-parse --git-common-dir)" || stop_because "could not find this clone's Git"
    common="$(cd "$common" && pwd -P)" || stop_because "could not name this clone's Git in full"
    git_alone -- init --quiet ${2:+"$2"} "$into" || stop_because "could not make a repository at $into"
    if [ "${2:-}" = --bare ]; then
        git_dir="$into"
    else
        git_dir="$into/.git"
    fi
    printf '%s\n' "$common/objects" > "$git_dir/objects/info/alternates" \
        || stop_because "could not give $into this clone's objects"
    if [ -f "$common/shallow" ]; then
        cp "$common/shallow" "$git_dir/shallow" || stop_because "could not give $into where this clone is shallow"
    fi
}
