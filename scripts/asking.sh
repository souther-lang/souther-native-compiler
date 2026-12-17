# shellcheck shell=bash
# Sourced by a script that asks something outside itself, a Git remote, a registry or a command run
# for its status, and acts on the answer.
#
# An answer is what the party said: a ref the remote has or has not, a package the registry lists or
# answers it does not have. A party that could not be asked, because the network, the credentials or
# the party failed, has said nothing, and is never read as having said "not there": a script that
# took it so would publish what is published, or build over a runtime the registry does hold. So each
# of these tells the two apart, and where nothing was answered it ends the script and says why. What
# a party answers is its standard output, held to the form an answer has; what it says beside goes to
# this script's standard error, where it is read as a message and never as part of the answer.
#
# Each ends the script with `exit`, which ends a subshell only: call one where the script itself runs,
# as an assignment of its own (`standing="$(ref_at ...)"`, which set -e ends the script with), or as
# the condition of an `if`.

# Says <message> and ends the script, or the subshell it runs in, which whoever ran that reads by how
# it ended. Each step of these functions whose failure matters ends with `|| stop_because ...`, so
# that it is stopped where it fails whatever the function is run in: set -e stops nothing in a
# command substitution, a condition or a list, and everything run there
# (NoFunctionReliesOnSetETest).
stop_because() {
    echo "$*" >&2
    exit 1
}

# Prints the object each ref of <remote> matching <ref> stands at, one per line, and nothing where the
# remote has no such ref; without <ref>, every ref the remote has. git ls-remote --exit-code answers 2
# for a remote it reached that has no ref matching, and something else for one it could not ask.
ref_at() {
    local remote="$1"
    local ref="${2:-}"
    local said
    local status=0
    said="$(git ls-remote --exit-code "$remote" ${ref:+"$ref"})" || status=$?
    case "$status" in
        0)
            # Every line an object and a ref, and nothing else: an answer of another form is none.
            if ! printf '%s\n' "$said" | awk -F '\t' 'NF != 2 || $1 !~ /^[0-9a-f]+$/ || $2 == "" { bad = 1 } END { exit bad }'; then
                echo "$remote answered for ${ref:-its refs} what is not a list of refs:" >&2
                printf '%s\n' "$said" >&2
                exit 1
            fi
            printf '%s\n' "$said" | cut -f 1 || stop_because "could not print the refs $remote answered"
            ;;
        2) ;;
        *)
            echo "could not ask $remote for ${ref:-its refs}: git ls-remote ended with $status" >&2
            exit 1
            ;;
    esac
}

# Fetches what a registry says of a package at <url> into <file>, and answers whether it has the
# package: true where it answers 200, false where it answers that it has none (404, or 410, which the
# Go module proxy answers too). Any other answer, and no answer, ends the script.
registry_lists() {
    local url="$1"
    local into="$2"
    local said
    # -q, first: no .curlrc of whoever runs this says how the registry is asked.
    if ! said="$(curl -q --silent --show-error --location -o "$into" -w '%{http_code}' "$url")"; then
        echo "could not ask $url" >&2
        exit 1
    fi
    case "$said" in
        200) return 0 ;;
        404 | 410) return 1 ;;
        *)
            echo "$url answered $said:" >&2
            head -c 4000 "$into" >&2 || true
            echo >&2
            exit 1
            ;;
    esac
}

# Runs a command for its status and not for what it prints: nothing is printed when it succeeds, and
# everything it said, on either stream, when it fails, whose status it returns. For a command whose
# quiet flag would keep the reason for a failure from the log as well.
said_if_it_fails() {
    local said
    local status=0
    said="$("$@" 2>&1)" || status=$?
    if [ "$status" -ne 0 ]; then
        echo "$* ended with $status:" >&2
        printf '%s\n' "$said" >&2
    fi
    return "$status"
}
