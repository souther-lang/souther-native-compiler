# Sourced by the scripts that hold how a runtime is published (scripts/verify-*-runtime-release.sh),
# after asking.sh and once they have made their directory, `work`, whose trap deletes it: Git as
# those scripts run it, and the commits they make of what they are to hold.

. "$(dirname "${BASH_SOURCE[0]}")/git-alone.sh"

# Runs Git, for the rest of the script, with no configuration but the clone's own: it is told not to
# guess who makes a commit, so what a script commits says who makes it, and it ignores no file but
# what the clone's .gitignore does, so a file a script leaves in the clone is seen wherever it runs.
# Neither passes on one machine and fails on another for what that machine's Git is set up with.
# Called before anything is read of the clone, so all of it is read the same way.
git_of_the_clone_alone() {
    printf '[user]\n\tuseConfigOnly = true\n[core]\n\texcludesFile = /dev/null\n' > "$work/gitconfig" \
        || stop_because "could not write $work/gitconfig"
    export GIT_CONFIG_GLOBAL="$work/gitconfig" GIT_CONFIG_NOSYSTEM=1
}

# The script's account of this clone, which publishing reads and never changes: whether it is
# shallow and where, its refs, and its working tree. A shallow fetch into it once marked the tag's
# commit shallow and cut the branch's history there, so that a push of the next commit was refused.
clone() {
    local common
    git rev-parse --is-shallow-repository || stop_because "could not ask whether this clone is shallow"
    common="$(git rev-parse --git-common-dir)" || stop_because "could not say where this clone's Git is"
    if [ -e "$common/shallow" ]; then
        cat "$common/shallow" || stop_because "could not read where this clone is shallow"
    fi
    git for-each-ref --format='%(refname) %(objectname)' refs/heads refs/tags || stop_because "could not read this clone's refs"
    git status --porcelain
}

# Ends the script, saying <why> and what changed, where `clone`, the script's own account of the
# clone, is not <before> any more.
clone_as_it_was() {
    local before="$1" why="$2" after
    after="$(clone)" || stop_because "could not read the clone again"
    [ "$after" != "$before" ] || return 0
    echo "$why:" >&2
    diff <(printf '%s\n' "$before") <(printf '%s\n' "$after") >&2 || true
    exit 1
}

# Runs the rest of the arguments in `work`, beside the repositories made there, with Git told where
# this clone is: so a publisher can be given one of them as whoever runs it would give it, by a path
# relative to where they are, which names it from there and from nowhere else.
in_work() {
    local git_dir
    git_dir="$(git rev-parse --absolute-git-dir)" || stop_because "could not say where this clone's Git is"
    (cd "$work" && GIT_DIR="$git_dir" GIT_WORK_TREE="$root" "$@")
}

# Runs the rest of the arguments beside the script, leaving what they said in `work`/<label>.said
# and how they ended in <label>.status, whichever way they end. They are a command of their own, the
# last of a function run under set -e in a subshell of its own: nothing reads how they end but the
# trap, so set -e is in force in them, a function among them, and stops it at the first step that
# fails. A `|| ...` after them would read how they end, and stop nothing in a function they are.
in_background() {
    local label="$1"
    shift
    (under_set_e "$label" "$@") > "$work/$label.said" 2>&1 &
}
under_set_e() {
    local label="$1"
    shift
    set -e
    trap 'printf "%s" "$?" > "$work/$label.status"' EXIT
    "$@"
}

# Prints a commit of the tree <tree> with the message <message>, made by a name of its own and
# reached by no ref. Every commit these scripts make is made here, so each says who makes it.
#
# The objects of a test are made in this clone, whose objects the publishers read, and are made
# alone (git_alone): a blob as the file holds it (--no-filters), whatever the clone's attributes or
# configuration would filter, and nothing of whoever runs the test in any of them.
commit_made_here() {
    git_alone GIT_AUTHOR_NAME=check GIT_AUTHOR_EMAIL=check@example.com GIT_COMMITTER_NAME=check \
        GIT_COMMITTER_EMAIL=check@example.com -- commit-tree "$1" -m "$2"
}

# Prints a commit of the files under <dir>, at their paths there, and no others, with <message>.
commit_of() {
    # The index a commit is made in is one of `work`'s, made again for each commit, so this clone's is
    # not touched; the commits are made one after another, never two at once.
    local with="$1" message="$2" index="$work/index" tree
    # What git reads is given it as a file: a pipe feeds only a reader known to read to its end, and
    # what git_alone runs is not one this can tell.
    rm -f "$index" "$index.paths" "$index.files" "$index.blobs" "$index.info" || stop_because "could not clear $index"
    (cd "$with" && find . -type f | sed 's#^\./##' | LC_ALL=C sort) > "$index.paths" \
        || stop_because "could not list the files of $with"
    sed "s#^#$with/#" "$index.paths" > "$index.files" || stop_because "could not list the files of $with"
    git_alone -- hash-object -w --no-filters --stdin-paths < "$index.files" > "$index.blobs" \
        || stop_because "could not make blobs of the files of $with"
    paste "$index.blobs" "$index.paths" | awk -F '\t' '{ print "100644 blob " $1 "\t" $2 }' > "$index.info" \
        || stop_because "could not list the index of $with"
    git_alone GIT_INDEX_FILE="$index" -- update-index --index-info < "$index.info" \
        || stop_because "could not index the files of $with"
    tree="$(git_alone GIT_INDEX_FILE="$index" -- write-tree)" || stop_because "could not make a tree of $with"
    commit_made_here "$tree" "$message"
}

# Prints a commit of <directory> as HEAD has it, and nothing else, with <message>, and with each
# <path> <file> of the rest of the arguments put in place of the file at <directory>/<path>.
runtime_commit() {
    local directory="$1" message="$2" index="$work/index" blob tree
    shift 2
    rm -f "$index" || stop_because "could not clear $index"
    git_alone GIT_INDEX_FILE="$index" -- read-tree --prefix="$directory/" "HEAD:$directory" \
        || stop_because "could not read $directory as HEAD has it"
    while [ "$#" -gt 0 ]; do
        blob="$(git_alone -- hash-object -w --no-filters "$2")" || stop_because "could not make a blob of $2"
        git_alone GIT_INDEX_FILE="$index" -- update-index --add --cacheinfo 100644 "$blob" "$directory/$1" \
            || stop_because "could not put $2 at $directory/$1"
        shift 2
    done
    tree="$(git_alone GIT_INDEX_FILE="$index" -- write-tree)" || stop_because "could not make a tree of $directory"
    commit_made_here "$tree" "$message"
}
