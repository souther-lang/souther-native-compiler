#!/usr/bin/env bash
# examples/php-cart as its README says to run it: the model built by the command line, the
# runtime and raoh-php installed by Composer, and the HTTP layer driven by PHPUnit over SQLite.
# The rows of cart.sou run in the build, so a model that stopped holding them fails here too.
#
# The example requires the runtime from Packagist, as an application does. Where this clone's
# runtime is at a version Packagist does not have, which is the case from a change to the runtime
# until it is published, the binding this clone writes calls that runtime, and the example is built
# as a copy of itself with the runtime taken from the clone as a path repository at that version:
# the lock, which names the release, is not installed from then.
#
# Needs what php-from-the-command-line.sh needs, and PHP's pdo_sqlite.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
example="$root/examples/php-cart"
runtime="$root/bindings/php/runtime"
export SOUTHER="${SOUTHER:-$root/scripts/souther}"

. "$root/scripts/asking.sh"

version="$(tr -d '[:space:]' < "$runtime/VERSION")"

# Packagist answers 404 for a package it does not have, and lists each version of one it has. What it
# answers is read as a listing only where it is one: the package, with a version named in each entry.
# Anything else has said nothing of the version, and is not taken for a Packagist without it.
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
published=0
packagist=https://repo.packagist.org/p2/souther-lang/php-runtime.json
if registry_lists "$packagist" "$work/packagist.json"; then
    if ! published="$(jq -e --arg n souther-lang/php-runtime --arg v "v$version" '
        .packages[$n]
        | if type == "array" and length > 0 and all(.[]; type == "object" and (.version | type) == "string")
          then [.[] | select(.version == $v)] | length
          else error("not a listing of \($n)") end' "$work/packagist.json" 2>&1)"; then
        echo "$packagist answered what is not a listing of souther-lang/php-runtime: $published" >&2
        exit 1
    fi
fi

if [ "$published" -gt 0 ]; then
    "$example/bin/build"
    said_if_it_fails composer install --working-dir="$example" --no-interaction --no-progress
    cd "$example"
    vendor/bin/phpunit
    exit 0
fi

echo "souther-lang/php-runtime $version is not on Packagist: building examples/php-cart over $runtime" >&2
mkdir "$work/examples"
cp -R "$root/examples/cart-model" "$work/examples/"
rsync -a --exclude /vendor --exclude /build "$example/" "$work/examples/php-cart/"
copy="$work/examples/php-cart"
"$copy/bin/build"
composer config --working-dir="$copy" repositories.runtime \
    "{\"type\": \"path\", \"url\": \"$runtime\", \"options\": {\"symlink\": false, \"versions\": {\"souther-lang/php-runtime\": \"$version\"}}}"
# Required at the clone's version and not at the example's constraint, which names the published
# releases: a runtime that moved past them, to 0.2.0 from ^0.1, is not one the constraint admits.
said_if_it_fails composer require --working-dir="$copy" --no-interaction --no-progress \
    "souther-lang/php-runtime:$version"
cd "$copy"
vendor/bin/phpunit
