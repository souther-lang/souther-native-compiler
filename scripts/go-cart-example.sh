#!/usr/bin/env bash
# examples/go-cart as its README says to run it: the model built by the command line, and Go
# building the application over the binding and running its tests, the HTTP contract and what the
# runtime refuses a host of the model. The rows of cart.sou run in the build, so a model that
# stopped holding them fails here too. The application and the binding are what gofmt writes,
# go.mod and go.sum are what go mod tidy leaves, go.mod names the Go the runtime module does, and
# no type switch over a union or a sum's cases leaves one out.
#
# The example requires the runtime from the Go module proxy, as an application does. Where this
# clone's runtime is at a version the proxy does not have, which is the case from a change to the
# runtime until its tag is published, the binding this clone writes requires that version, and the
# example is built as a copy of itself with the runtime replaced by the clone's: go.mod and go.sum,
# which name the release, are not held to what go mod tidy leaves then.
#
# Needs what go-from-the-command-line.sh needs. SQLite is modernc.org/sqlite, which is Go.
set -euo pipefail

. "$(dirname "$0")/require-go.sh"
. "$(dirname "$0")/asking.sh"

root="$(cd "$(dirname "$0")/.." && pwd)"
example="$root/examples/go-cart"
runtime="$root/bindings/go/runtime"
export SOUTHER="${SOUTHER:-$root/scripts/souther}"
# A CLI named by a path is named in full, since what runs it runs elsewhere; one named by its name
# is the one on the PATH.
case "$SOUTHER" in
    */*) SOUTHER="$(cd "$(dirname "$SOUTHER")" && pwd)/$(basename "$SOUTHER")" || { echo "no $SOUTHER" >&2; exit 1; } ;;
esac

# A go.mod has to say a Go, and the example's is the runtime module's, where the version is stated.
said="$(sed -nE 's/^go[[:space:]]+([0-9][0-9.]*)[[:space:]]*$/\1/p' "$example/go.mod")"
if [ "$said" != "$go_version" ]; then
    echo "examples/go-cart/go.mod says Go $said, and the runtime module Go $go_version" >&2
    exit 1
fi

module="$(sed -nE 's#^module[[:space:]]+([^[:space:]]+)[[:space:]]*$#\1#p' "$runtime/go.mod")"
version="$(tr -d '[:space:]' < "$runtime/VERSION")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# The module proxy answers 404 or 410 for a version it does not have, and the version's .info for one
# it has. Asked of the proxy the Go here fetches from, the first GOPROXY names.
proxy="$(go env GOPROXY)"
proxy="${proxy%%[,|]*}"
case "$proxy" in
    http://* | https://*) ;;
    *)
        echo "GOPROXY begins with '$proxy', which is no module proxy to ask whether it has $module v$version" >&2
        exit 1
        ;;
esac
# A class and not a range: a range is taken in the order the locale sorts letters, and in one that
# sorts a beside A it holds the small letters too.
case "$module" in
    *[[:upper:]]*)
        echo "$module has capitals, which a module proxy's path escapes and this does not" >&2
        exit 1
        ;;
esac
if registry_lists "$proxy/$module/@v/v$version.info" "$work/info"; then
    "$example/bin/build"
    cd "$example"
    go mod tidy -diff
else
    echo "$module v$version is not on the module proxy: building examples/go-cart over $runtime" >&2
    mkdir "$work/examples"
    cp -R "$root/examples/cart-model" "$work/examples/"
    rsync -a --exclude /build "$example/" "$work/examples/go-cart/"
    "$work/examples/go-cart/bin/build"
    cd "$work/examples/go-cart"
    go mod edit -replace "$module=$runtime"
    go mod tidy
fi

unformatted="$(gofmt -l .)"
if [ -n "$unformatted" ]; then
    echo "gofmt would change these:" >&2
    echo "$unformatted" >&2
    exit 1
fi
go vet ./...
# Every type switch over a union or a sum's cases names every case, a default notwithstanding: Go
# does not check that, and the binding declares each such interface a sum type for this check.
# Run at a fixed version rather than as a tool of the module, whose go line it would raise past the
# runtime's. v0.4.0 does not see a sum type declared in another module, which the binding is.
go run github.com/alecthomas/go-check-sumtype/cmd/go-check-sumtype@v0.5.0 \
    -default-signifies-exhaustive=false ./...
go test ./...
