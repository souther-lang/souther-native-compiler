# Sourced by the scripts that hold how a runtime is published (scripts/verify-*-runtime-release.sh),
# after asking.sh and once they have made their directory, `work`, whose trap deletes it: Git as
# those scripts run it, and the commits they make of what they are to hold.

# Runs Git, for the rest of the script, with no configuration but the clone's own, and tells it not
# to guess who makes a commit: what a script commits says who makes it, and does not pass on one
# machine and fail on another for what that machine's Git is set up with.
git_of_the_clone_alone() {
    printf '[user]\n\tuseConfigOnly = true\n' > "$work/gitconfig"
    export GIT_CONFIG_GLOBAL="$work/gitconfig" GIT_CONFIG_NOSYSTEM=1
}

# Prints a commit of the tree <tree> with the message <message>, made by a name of its own and
# reached by no ref. Every commit these scripts make is made here, so each says who makes it.
commit_made_here() {
    GIT_AUTHOR_NAME=check GIT_AUTHOR_EMAIL=check@example.com GIT_COMMITTER_NAME=check \
        GIT_COMMITTER_EMAIL=check@example.com git commit-tree "$1" -m "$2"
}

# The index a commit is made in: one of `work`'s, made again for each commit, so this clone's is not
# touched. The commits are made one after another, never two at once.
index_made_here() {
    printf '%s/index' "$work"
}

# Prints a commit of the files under <dir>, at their paths there, and no others, with <message>.
commit_of() {
    local with="$1" message="$2" index
    index="$(index_made_here)"
    rm -f "$index" "$index.paths" "$index.blobs"
    (cd "$with" && find . -type f | sed 's#^\./##' | LC_ALL=C sort) > "$index.paths"
    sed "s#^#$with/#" "$index.paths" | git hash-object -w --stdin-paths > "$index.blobs"
    paste "$index.blobs" "$index.paths" | awk -F '\t' '{ print "100644 blob " $1 "\t" $2 }' \
        | GIT_INDEX_FILE="$index" git update-index --index-info
    commit_made_here "$(GIT_INDEX_FILE="$index" git write-tree)" "$message"
}

# Prints a commit of <directory> as HEAD has it, and nothing else, with <message>, and with each
# <path> <file> of the rest of the arguments put in place of the file at <directory>/<path>.
runtime_commit() {
    local directory="$1" message="$2" index blob
    shift 2
    index="$(index_made_here)"
    rm -f "$index"
    GIT_INDEX_FILE="$index" git read-tree --prefix="$directory/" "HEAD:$directory"
    while [ "$#" -gt 0 ]; do
        blob="$(git hash-object -w "$2")"
        GIT_INDEX_FILE="$index" git update-index --add --cacheinfo 100644 "$blob" "$directory/$1"
        shift 2
    done
    commit_made_here "$(GIT_INDEX_FILE="$index" git write-tree)" "$message"
}
