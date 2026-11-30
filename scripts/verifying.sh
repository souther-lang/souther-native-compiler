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
    printf '[user]\n\tuseConfigOnly = true\n[core]\n\texcludesFile = /dev/null\n' > "$work/gitconfig"
    export GIT_CONFIG_GLOBAL="$work/gitconfig" GIT_CONFIG_NOSYSTEM=1
}

# Ends the script, saying <why> and what changed, where `clone`, the script's own account of the
# clone, is not <before> any more.
clone_as_it_was() {
    local before="$1" why="$2" after
    after="$(clone)"
    [ "$after" != "$before" ] || return 0
    echo "$why:" >&2
    diff <(printf '%s\n' "$before") <(printf '%s\n' "$after") >&2 || true
    exit 1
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

# The index a commit is made in: one of `work`'s, made again for each commit, so this clone's is not
# touched. The commits are made one after another, never two at once.
index_made_here() {
    printf '%s/index' "$work"
}

# Prints a commit of the files under <dir>, at their paths there, and no others, with <message>.
commit_of() {
    local with="$1" message="$2" index tree
    index="$(index_made_here)"
    rm -f "$index" "$index.paths" "$index.blobs"
    (cd "$with" && find . -type f | sed 's#^\./##' | LC_ALL=C sort) > "$index.paths"
    sed "s#^#$with/#" "$index.paths" | git_alone -- hash-object -w --no-filters --stdin-paths > "$index.blobs"
    paste "$index.blobs" "$index.paths" | awk -F '\t' '{ print "100644 blob " $1 "\t" $2 }' \
        | git_alone GIT_INDEX_FILE="$index" -- update-index --index-info
    tree="$(git_alone GIT_INDEX_FILE="$index" -- write-tree)"
    commit_made_here "$tree" "$message"
}

# Prints a commit of <directory> as HEAD has it, and nothing else, with <message>, and with each
# <path> <file> of the rest of the arguments put in place of the file at <directory>/<path>.
runtime_commit() {
    local directory="$1" message="$2" index blob tree
    shift 2
    index="$(index_made_here)"
    rm -f "$index"
    git_alone GIT_INDEX_FILE="$index" -- read-tree --prefix="$directory/" "HEAD:$directory"
    while [ "$#" -gt 0 ]; do
        blob="$(git_alone -- hash-object -w --no-filters "$2")"
        git_alone GIT_INDEX_FILE="$index" -- update-index --add --cacheinfo 100644 "$blob" "$directory/$1"
        shift 2
    done
    tree="$(git_alone GIT_INDEX_FILE="$index" -- write-tree)"
    commit_made_here "$tree" "$message"
}
