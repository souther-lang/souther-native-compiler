# Developing the compiler

For whoever changes this compiler: how it is put together, how it is built and released, where it
runs, and how what it writes is known to be right. What a host is handed is in
[host-abi.md](host-abi.md), and what of the language compiles in
[language-coverage.md](language-coverage.md).

## What it reads

`CheckedProgram` and what is reachable from it, and nothing else of the Souther compiler. Anything
this needs that the program API does not carry is a question for Souther rather than something to
reach around, so it is raised there. This project is the second reader of that boundary, and what
it finds the boundary does not answer is the most useful thing it produces.

Where the code works around something Souther does not answer yet, it names the Souther issue that
asks for it. [`scripts/upstream-premises.sh`](../scripts/upstream-premises.sh), run in CI, fails
once the Souther this build pins has the fix, so a workaround does not outlive what it worked
around. The pin is the `souther.version` of the top-level `pom.xml`, and the commit it is held at
is the one the souther-compiler jar of that version says it was built from
(`Implementation-Revision`).

## The two halves

The Java half reads a checked program and writes it out. It decides nothing: the projection over
`Core` is exhaustive, so a node added to the language stops this compiling rather than travelling
as something else.

The Rust half reads that and lowers it to Cranelift IR, and Cranelift writes the object. The two
speak over a process boundary: the Java half hands the driver the program on its standard input,
once per build, and is handed back an object file, or with `--library` the names of the five files
the driver wrote into a directory for a host. There is nothing here for an in-process call to make
faster, and a panic on the Rust side does not take a JVM with it.

## What is not shared with the wasm backend

The lowering is not, and neither is the representation. A value's layout, what a pointer is, and
how a call is made are what a target decides, and the two targets decide them differently. What the
two backends share is above them — the checked program — and, where the same computation turns out
to be written twice, below them in the Rust runtime. Nothing in the middle is shared, and no
abstraction over the two is written to make it look as though something is.

## Building

    mvn verify

Cargo is what builds the Rust half; Maven runs it, and formats, lints and tests it as well. The
toolchain is pinned in [`rust-toolchain.toml`](../rust-toolchain.toml), so a clone needs rustup and
nothing else installed by hand for it. A C and a C++ compiler are needed too, by the tests that link
what came out and run it, and PHP 8.3 or later with the `ffi` and `intl` extensions, by the tests
that read what a host is handed the way an FFI with no preprocessor does and run a generated PHP
binding. A binding runs on PHP 8.2; the tests ask for 8.3 because they have one PHP lint many files,
which 8.3 is the first to do. CI runs what a host does once more on the lowest PHP the runtime's
`composer.json` takes, read from that file: the command line, the runtime rehearsed as published,
and the cart example. Maven also runs Composer, which has to be installed, for what the PHP
runtime in `bindings/php/runtime` depends on, as its `composer.lock` fixes it.

The Rust runtime in `bindings/rust/runtime` is a crate of its own, which Maven formats, lints and
tests from the Rust generator's module, and the tests of a generated Rust binding build a host of it
with Cargo, fetching what the runtime depends on the first time. Go is needed too, the version the
runtime module's `go.mod` names (the one place it is said; the workflows and the scripts read it
from there), with a C compiler, since a Go binding is built with cgo: Maven formats, vets and tests
the Go runtime in `bindings/go/runtime` under the race detector, and the tests of a generated Go
binding build a host of it with the Go toolchain, fetching what the runtime depends on the first
time.

A run that names its tests runs those and checks nothing else: no Cargo, Go or gofmt that formats,
lints or tests, and no module fails for holding none of them. Neither does a run with
`-DskipTests`. Every check runs where nothing is named, as in CI.

    mvn -o test -Dtest=WhatTheCrateLooksUpIsWhatItsCodeCallsTest

The tests are told where the driver is by Maven, through the property `souther.native.driver`,
which the top-level `pom.xml` sets to the driver Cargo built. A test run from an IDE names it the
same way (`-Dsouther.native.driver=<clone>/native/target/debug/souther-native-driver`).

## Releasing

A release is a `v<version>` tag, and
[`.github/workflows/release.yml`](../.github/workflows/release.yml) does what the tag names. A tag
can be put on any commit, and a release is not replaced once it is out, so the first thing it does
is run the build (`build.yml`, called from it) on the commit that is tagged, and nothing after it
starts unless that passes; a test holds every job of the release to waiting for it. It then builds
the driver on each of the four platforms (Linux and macOS, on x86_64 and aarch64) and packs it with
the runtime archive and the file of what linking that needs, by
[`scripts/package-native-bundle.sh`](../scripts/package-native-bundle.sh). It builds the
generators' jars, and writes the SHA-256 of every bundle and every jar into
`release-checksums.properties`
([`scripts/record-release-checksums.sh`](../scripts/record-release-checksums.sh)), which is built
into the compiler's jar. It then builds the publication, as a Maven repository, and keeps it as the
workflow's artifact `maven-repository`, with the compiler in it carrying those checksums, before it
creates the GitHub release with the bundles and the checksums file.

What `souther compile --target native` runs is the backend jar, which the compiler's module attaches
beside its own jar with the classifier `backend`: the compiler's classes and the binding API's, and
nothing else, carrying the compiler's manifest, and so its version, which is the release it fetches
at. The CLI loads the jar beside its own compiler and calls the one
`souther.compiler.command.TargetCommand` the jar provides
(`META-INF/services/souther.compiler.command.TargetCommand`, which names `souther.nativecode.Main`)
in its own JVM, so Souther's compiler and the libraries it runs with, Jackson, Raoh and
notation-199x among them, are the CLI's and are not in the jar; their versions are the ones the
Souther named by `souther.version` manages, and none is written in this build. Its descriptor,
`META-INF/souther/backend.properties`, holds the target `native` and the `souther.version` of the
top-level `pom.xml`, written in when it is packaged (`compiler/src/backend`). The CLI runs a backend
only where that version is exactly its own, so each Souther release needs a release of this backend
built against it, and a release of this backend leaves the Souther it names alone. A test in the
launcher's module holds the descriptor to the Souther compiler the build compiles against, holds the
jar to the classes of this repository alone, and loads and runs it as the CLI does, under a loader
that has Souther's compiler and nothing of this build; `verify-release-build.sh` holds the published
jar to the checksums, as it holds the compiler's.

The CLI that runs an installed backend is not published for the Souther snapshot a clone builds
against, so in a clone the examples' `bin/build` is run with `$SOUTHER` naming
[`scripts/souther`](../scripts/souther), which takes `souther compile --target native` and runs
`scripts/souther-native` with the rest. Given a CLI that does run installed backends,
[`scripts/with-the-souther-cli`](../scripts/with-the-souther-cli) puts this clone's backend jar where
that CLI looks and runs a command with `$SOUTHER` naming it, so
`scripts/with-the-souther-cli <souther> scripts/rust-cart-example.sh` is the example as a user runs it.

The examples require each runtime as an application does, at a release from its registry:
`souther-binding-runtime` from crates.io, the Go runtime module from the module proxy, and
`souther-lang/php-runtime` from Packagist; their locks name that release. A binding built from a
clone requires the runtime at the version the clone's runtime is, and between a change to a runtime
and its publication that version is in no registry. So `scripts/<language>-cart-example.sh` asks the
registry for the clone's version first. Where it is there, the example is built and tested as it is
committed, its lock held to it; where it is not, the script builds a copy of the example with the
runtime taken from the clone (a `[patch]`, a `replace`, a path repository) and leaves the committed
example as it is. The release build is one of the latter for any runtime it changed, since a
runtime is published after the release.

The Go runtime is a module of its own in a directory of this repository, and its version is its own:
the file `bindings/go/runtime/VERSION`, beside its `go.mod`, which the Go generator is built with
and requires. It is not the compiler's, which has no reason to move when the runtime does not, and
cannot be a module's from version 2 on, where the path of the module says its major version. A
module in a directory is versioned by a tag that begins with the directory,
`bindings/go/runtime/v<version>`, and the repository's own `v<version>` is the version of no module
in it. That tag is pushed by hand
([`scripts/publish-go-runtime.sh`](../scripts/publish-go-runtime.sh)), when it is not published
already, since the Go module proxy keeps what it has fetched of a tag and does not take it back. So
nothing is pushed that has not been asked for first, and each of these refuses: a version that is
not a semantic version; a path that does not say the major version from 2 on, or says one before it;
a runtime that is not what it was when the tag was published, which needs another version; a module
that cannot be fetched by its path and its version out of a repository that has this commit tagged
(a rehearsal, in a directory that stands where GitHub does); and, when it publishes, a runtime that
requires a pseudo-version rather than a release. What it is run for is said rather than read from
whether it pushes: `--check` pushes nothing, `--rehearse` pushes to a repository that is a directory
here and asks nothing of a release, and without either it publishes and asks all of it, so a check
and a rehearsal hold between releases too, while the runtime may require a commit of Raoh, which only
a publication refuses. Every build asks the same with `--check`, which pushes nothing, so a change to
the runtime that leaves its version alone is found in the pull request, and
[`scripts/verify-go-runtime-release.sh`](../scripts/verify-go-runtime-release.sh) holds the whole of
it, without a release: what a version and a requirement are refused for is held at the functions of
[`scripts/go-runtime.sh`](../scripts/go-runtime.sh) that read them, and the script runs once on each
of its paths, of a commit holding the runtime alone: a host with no `replace` requires the module at
a tag rehearsed that way and is built, and each way it refuses is run, a publication's of a
pseudo-version with a runtime of its own. The tests that build a host do use a `replace`, since they run
in a clone, so that is what holds the resolution.

Nothing is published from CI. The release workflow keeps the publication and creates the GitHub
release, and what goes to a registry is published by hand, once the Souther the backend names is on
Maven Central.

A release is numbered after the Souther it is built against: `v0.4.1` is built against Souther
0.4.1. The CLI runs a backend only under exactly that Souther, so each Souther release has one of
these, and a number of the backend's own would say nothing the Souther's does not. A fix here
between two Souther releases is tagged `v<souther>-<n>`, `v0.4.1-1` after `v0.4.1`, which the CLI
takes as the newer of the two built against Souther 0.4.1. The runtimes and the bindings' modules
keep numbers of their own, since they move only when they change.

The version a release has is the tag's. The workflow sets every module to it
(`versions:set`) before it builds anything, so the poms of the tagged commit keep their snapshot
version, and nothing is committed for the release but what it is built against: `souther.version` in
the top-level `pom.xml`, which has to name a Souther release that is already on Maven Central, since
the backend runs only under the CLI of exactly that version and a published pom that names a snapshot
names something Central does not hold. A snapshot would also be resolved twice, once by the build the
release calls and once by the job that builds the publication, and could be two builds of Souther;
`verify-release-build.sh` refuses a publication whose poms name any snapshot. The publication's jars each have their sources and their
Javadoc beside them, which Central requires: the publication step builds with the `publication`
profile, which attaches them, and `verify-release-build.sh` refuses a jar without them.

The publication reaches Maven Central from the workflow's `maven-repository` artifact, and from
nowhere else, because it is the only copy of a compiler carrying the checksums. The owner downloads
it and runs [`scripts/publish-to-central.sh`](../scripts/publish-to-central.sh) on it:

    git tag v0.4.1 <commit> && git push origin v0.4.1
    gh run list --workflow release.yml --limit 1
    gh run watch <run> --exit-status
    gh run download <run> -n maven-repository -D <directory>
    scripts/publish-to-central.sh <directory>

The workflow keeps `maven-repository` as soon as it is built, and runs every bundle before it
creates the GitHub release: the `acceptance` job runs, on each platform's runner, the testkit of the
publication against that platform's bundle alone, as an author outside this repository would, with
the driver the publication's compiler fetches and holds to its checksum
([`scripts/testkit-acceptance.sh`](../scripts/testkit-acceptance.sh)). Two records go on the release,
of two things. `release-checksums.properties` is what the compiler fetches, the bundles and the
generators, and the compiler carries it and checks each fetch against it.
`publication-checksums.sha256` is what Central is given: every file of the publication and its
SHA-256, as [`scripts/central-publication.sh`](../scripts/central-publication.sh) defines them,
written by `publication` and attached by `release` once every bundle has been accepted. That one
definition is also what the script copies, compares, signs and bundles: it stages those files alone,
compares what it staged with the record, and signs and bundles nothing else. A directory or a link
under a version directory is refused, not left out. The script publishes only a publication that
is, file for file, the one that record holds: it refuses one when
the release does not exist, when the release has no record (every release before this record was
kept), when GitHub cannot be asked, and when a file is another, missing or extra, and says which.
`--rehearse` asks the same, so it too needs the release of its version.
[`scripts/verify-central-publication.sh`](../scripts/verify-central-publication.sh) holds each of
those answers on every build, of a publication of a few files, with a `gh` that answers in place of
GitHub. The script refuses as well a directory that does not hold one version of this repository's
artifacts, a snapshot, and a jar without its sources and Javadoc. It holds each checksum the deploy wrote to its
file, writes the MD5, SHA-1, SHA-256 and SHA-512 that are missing, signs every file with
`gpg --armor --detach-sign` (gpg asks for the passphrase; `SOUTHER_GPG_KEY` chooses a key other than
gpg's default), zips the repository's layout into a bundle, and uploads it to the Central Portal's
Publisher API with `publishingType=AUTOMATIC`, as the user token of the server `central` in
`~/.m2/settings.xml`, the one Souther's own release publishes with. It prints the deployment's id and
then its state until Central says it is published or has failed; interrupting it leaves the
deployment going. It works on a copy of the directory, so a failed upload is run again on the same
download. `--rehearse` does everything but the upload and leaves the bundle in the current directory.

The rest is published from a clean clone at the tag: the Rust runtime with
[`scripts/publish-rust-runtime.sh`](../scripts/publish-rust-runtime.sh); the Go runtime's tag with
`scripts/publish-go-runtime.sh`; and the PHP runtime with
[`scripts/publish-php-runtime.sh`](../scripts/publish-php-runtime.sh). Packagist reads
a package from the root of a repository, so the PHP runtime is published to a mirror,
`souther-lang/php-runtime`, which holds the runtime and nothing else: each version is one commit whose
tree is `bindings/php/runtime` at the commit published, tagged `v<version>`, the version being the
runtime's own, in `bindings/php/runtime/VERSION`. The script has the Go one's three modes and refuses as it
does: a version that is not a semantic version, a tag already standing at another runtime, a package
Composer does not validate, and, when it publishes, a runtime requiring a development version.
[`scripts/verify-php-runtime-release.sh`](../scripts/verify-php-runtime-release.sh) rehearses it in
every build: what a version and a requirement are refused for, and the commit a mirror is given, are
held at the functions of [`scripts/php-runtime.sh`](../scripts/php-runtime.sh), and the script runs
once on each of its paths: a host requires the package by its name and version from a mirror that is
a directory, and each way it refuses is run; and every build asks it with `--check`, as it asks the Go one. Each
runtime requires only released versions of Raoh when it is published; Cargo refuses a git dependency
on its own, and the two scripts refuse the rest.

The Rust runtime's version is the one its `Cargo.toml` says, and crates.io publishes a version
once: a yanked one is still downloaded by a host that locked it. So
`scripts/publish-rust-runtime.sh` holds a runtime at a version crates.io lists to the crate crates.io
has under it, which is what Cargo packages of the runtime as the commit has it. A crate is taken as
its files, each by its path, whether it is executable and what it holds, read out of the archive by
[`scripts/crates.py`](../scripts/crates.py), which needs Python 3; Cargo packs a file as 0755 or
0644 by whether its owner may run it, and nothing of when or by whom, as Git's tree of the Go and
PHP runtimes says the same of theirs. Every file is compared but `.cargo_vcs_info.json`, which names
the commit packaged. Cargo writes the rest of a crate the same from the same runtime, under the
toolchain `rust-toolchain.toml` pins; one whose Cargo writes the manifest or the lock otherwise is
found as that change, and is not told apart from a change to the runtime. A runtime that is not what
was published needs another version, and the script says which files differ.

A registry does not tell apart two versions that differ in their build metadata alone, and
publishes one of them; so an index line is taken for the version whatever build metadata either
has, and the runtime's own version is refused where it has any, as the Go and PHP runtimes' are,
whose versions are refused where they are not plain semantic versions.

Everything Cargo is asked is asked of one checkout of the commit, a repository of its own that reads
this clone's objects (`checkout_commit` in [`scripts/rust-runtime.sh`](../scripts/rust-runtime.sh)):
the runtime's name and version, the crate compared, and the crate published. Cargo selects the files
of a crate by what Git tracks in a repository and by rules of its own elsewhere, which leave out a
file whose name begins with a dot, so the runtime is never packaged out of `git archive`; and the
clone's working tree is in none of it, so a publication is of the commit it is given, a tag's
included, whatever the clone has checked out. Git makes and fills the checkout alone
([`scripts/git-alone.sh`](../scripts/git-alone.sh)): with no `GIT_*` variable of whoever runs it,
none of their configuration, the system's or the clone's, no attributes and no templates, so
nothing of theirs makes the files checked out other than the commit's. What a publisher makes of
objects, the PHP mirror's commit and the archive Composer reads among it, is made the same way, in
a repository of its own that reads the clone's objects as the clone reads them, its shallow file
among what it is given, since a shallow clone, as CI checks one out, holds commits whose parents it
does not have; and the clone is not written to; what
asks a remote, a push, a fetch, a listing of refs, runs as whoever runs the script, with their
credentials, and where it runs on one of the publisher's own repositories it runs there (`git_in`),
with none of the variables Git itself leaves out when it runs in another repository: run from a
hook, which exports `GIT_DIR`, `git -C` would fetch into this clone instead, shallow, and cut its
history. A place a publisher is given, a mirror or a remote that is a directory, is named in full
where it is read, before anything runs in another directory. `EveryCommandThatMakesOfObjectsRunsGitAloneTest`
holds every command that makes something of objects to `git_alone`, and
`EveryCommandOnARepositoryOfItsOwnRunsThereTest` every command on one of the publisher's own
repositories to `git_in`. A publication names crates.io to Cargo
(`--registry crates-io`), whatever registry Cargo is configured to take by default.

What a registry answers is read as an answer only where it is one, and is what the command that
asked it printed to its standard output: what it says beside, a warning or rustup installing a
toolchain, goes to the script's standard error and is never read with it
(`EveryAnswerAScriptReadsIsItsStandardOutputTest`). An index line is a version of
the crate with a name, a version, a checksum and whether it is yanked, and every line has to be one
before the version is looked for; an index that could not be asked, that answers nothing, what is
not JSON, a line that is not a version of the crate, or the version twice, says nothing of the
version, and ends the script without a word about versions. So does a config that names no place
for crates, and a crate that is not there, does not have the checksum the index lists, or is not a
crate. What a crate may hold is said of what it is: regular files, and directories a file is under,
named, as UTF-8, by its root and then parts that are none of empty, `.` or `..` and hold no control
character, each file once and none where another is under it. Whether the index lists the version is answered in a variable, and not by how the
function that reads it ends, which a condition would take for "not listed" whatever failed; and a
function that ends the script is substituted only as the whole of an assignment, where its ending
is read (`EveryFunctionThatEndsAScriptIsCalledWhereItCanTest`). Bash keeps `set -e` in force only
where nothing reads how a command ends, and these functions are run in command substitutions and
conditions, where it stops nothing; so no step of a function of what publishes relies on it, each
step whose failure matters stopping where it fails (`stop_because` in
[`scripts/asking.sh`](../scripts/asking.sh), `NoFunctionReliesOnSetETest`). `scripts/rust-cart-example.sh` reads crates.io the same way (`crate_listing`), and
`scripts/php-cart-example.sh` reads Packagist with `packagist_listing` in
[`scripts/php-runtime.sh`](../scripts/php-runtime.sh): one JSON document listing the package, or
the script ends. `--check` publishes nothing and takes another index; without it the script asks crates.io
and runs `cargo publish --locked` where the version is not listed. Every build asks crates.io with
`--check`, and [`scripts/verify-rust-runtime-release.sh`](../scripts/verify-rust-runtime-release.sh)
holds each of those answers at the function that reads it, of a few lines and a crate of a few files
made for it, what a crate is in one Python of archives it writes, and a publication, once on each of
its paths, of a runtime of four files with a `cargo` that records what it is asked. The three
runtimes' verifications run Git with no configuration but the clone's own, told not to guess who
makes a commit, and make every commit through
[`scripts/verifying.sh`](../scripts/verifying.sh), which says who makes it; and
`EveryCommitAScriptMakesSaysWhoMakesItTest` holds every `git commit` and `git commit-tree` in a
script to naming its author and its committer itself. Their Git ignores no file but what the clone's
`.gitignore` does, and each reads the clone before and after under that Git and says what changed.
`EveryToolAScriptRunsIsToldWhatItWouldReadOfTheMachineTest` holds every `python3` a script runs to
`-I -B`, reading nothing of the environment and writing no bytecode into the clone, and every `curl`
to `-q`, reading no `.curlrc`: an Apple Python writes no bytecode where the runners' does, and a
script that left it to Python passed here and failed in CI. Each verification's header lists each
way its publisher ends and where it is held.

The checksums are a fact about builds that follow the commit, so the file is not committed, and a
build of a release version that does not have every one of them fails
([`ReleaseChecksums`](../compiler/src/main/java/souther/nativecode/ReleaseChecksums.java), checked
when the compiler is packaged). The check has a skip of its own, `souther.skipReleaseCheck`, so
`-Dexec.skip`, which leaves Cargo out, does not leave it out; the release sets that skip only where
it builds the generators, whose compiler is thrown away. A clone cannot rebuild a release into a
compiler that fetches nothing it can check. The generators' jars are built twice, before their
checksums are written and after, and have to be the same bytes (`project.build.outputTimestamp` is
fixed for it), which [`scripts/verify-release-build.sh`](../scripts/verify-release-build.sh) checks
of what is about to be published, together with that the publication holds the artifacts the modules
publish and no others. Tests hold the places that name the platforms, and the path of the file, to
one answer.

## Where it runs

Unix hosts: what the object is written as is decided by the host's format, and Mach-O and ELF are
the two anything here has been run on. Writing an object is not refused anywhere else — it is
untried, and the test that links and runs would have to say what a COFF object and its linker want
before it meant anything there. Linking a shared library for a host is refused on anything but
macOS and Linux, since what it asks of the linker is said only for those two, and a release builds
the driver only for those two, on x86_64 and aarch64.

## How it is known to be right

By the program's own `example` rows, and by what a row's arrival says about it. A row the compile
ran arrives as one an output can put to its own emission; a row whose answer did not keep it
refuses the program. So for such a row the JVM answered and the answer kept the row, and putting
the native run to the same row holds both carriers to one statement without this project writing
down what either of them should say. Whether an answer keeps a row is asked of the row, so there is
no second reading of what a row means either.

A row the compile did not run arrives saying so and carrying why. Those are not skipped: skipping
them is how a check goes on being green over fewer and fewer rows. A row whose answer is owed, one
that states no answer, is run as any other and holds nothing, and the test that puts rows to the
native run refuses one as having nothing to hold the run to.

The object carries an entry for every row whose values the compile read, which is every row but one
the compile did not run, and that entry is what runs it. The entry calls the behavior with what
computes each of the row's inputs: the definition the checked program names for it, which the
module holds as one of its helpers, whose body is the operand as the row writes it, elaborated by
the checker at the parameter it is handed to. So running a row is the object doing something with
the row and not the behavior being reached with values from outside — which is what lets a row of a
name the module keeps be run at all — and how a value stands where it is handed over, a case where
its sum is taken or a value given to an optional field, is the checker's to say and not this
backend's. A row whose operand this backend has no expression for refuses the build, as any body
does, rather than being left out of the object: an object missing an entry would link and answer
every row it did carry.

This is not the two carriers compared against each other. Holding both to one statement is not
running both and comparing what came back, and running a program on every carrier and comparing the
answers is still ahead. Two places do ask the JVM directly: the calendar, which
`ATemporalAnswersWhatTheJvmAnswersTest` holds to what `java.time` answers over the ends of every
range and a seeded run of the rest, and a clause a decoder reports as broken, which
`ABrokenClauseIsReportedAsTheJvmReportsItTest` holds to what the JVM's generated decoder reports for
the same module.
