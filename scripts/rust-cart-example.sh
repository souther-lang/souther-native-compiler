#!/usr/bin/env bash
# examples/rust-cart as its README says to run it: the model built by the command line, and Cargo
# building the application over the binding and running its tests, the HTTP contract and what rustc
# refuses. The rows of cart.sou run in the build, so a model that stopped holding them fails here too.
#
# The example takes the runtime from crates.io, as an application does. Where this clone's runtime
# is at a version crates.io does not have, which is the case from a change to the runtime until it
# is published, the binding this clone writes requires that version, and the example is built as a
# copy of itself with the runtime patched in from the clone: the lock, which names the release, is
# not held to it then.
#
# Needs what rust-from-the-command-line.sh needs, and a C compiler for the SQLite rusqlite builds.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
example="$root/examples/rust-cart"
runtime="$root/bindings/rust/runtime"
export SOUTHER="${SOUTHER:-$root/scripts/souther}"

. "$root/scripts/asking.sh"
. "$root/scripts/rust-runtime.sh"

# The version the runtime says it is, read by Cargo, as scripts/publish-rust-runtime.sh reads it.
version="$(cargo metadata --no-deps --format-version 1 --manifest-path "$runtime/Cargo.toml" \
    | jq -r --arg m "$runtime/Cargo.toml" '.packages[] | select(.manifest_path == $m) | .version')"
[ -n "$version" ] || { echo "cargo metadata names no package at $runtime/Cargo.toml" >&2; exit 1; }

# Whether crates.io lists the version, read as scripts/publish-rust-runtime.sh reads it (crate_listing).
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
published=0
crate_listing https://index.crates.io souther-binding-runtime "$version" "$work/listed"
if $crate_listed; then
    published=1
fi

if [ "$published" -gt 0 ]; then
    "$example/bin/build"
    cd "$example"
    cargo test --locked
    exit 0
fi

echo "souther-binding-runtime $version is not on crates.io: building examples/rust-cart over $runtime" >&2
mkdir "$work/examples"
cp -R "$root/examples/cart-model" "$work/examples/"
rsync -a --exclude /target --exclude /build "$example/" "$work/examples/rust-cart/"
# Built outside the clone, where its rust-toolchain.toml does not reach, so the copy carries it:
# the compile-fail tests hold rustc's own diagnostics, which another toolchain words otherwise.
cp "$root/rust-toolchain.toml" "$work/"
# Laid out as Cargo lays out the source of a crate from a registry, which is where trybuild looks to
# write a path into another crate as $CARGO/<crate>-$VERSION, as the expected output has it.
patched="$work/registry/src/clone-0000000000000000/souther-binding-runtime-$version"
mkdir -p "$(dirname "$patched")"
rsync -a --exclude /target "$runtime/" "$patched/"
cat >> "$work/examples/rust-cart/Cargo.toml" <<EOF

[patch.crates-io]
souther-binding-runtime = { path = "$patched" }
EOF

"$work/examples/rust-cart/bin/build"
cd "$work/examples/rust-cart"
CARGO_TARGET_DIR="$example/target" cargo test
