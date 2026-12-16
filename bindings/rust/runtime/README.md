# souther-binding-runtime

What every Rust binding of a Souther library built by souther-native-compiler runs on: a run's arena,
the handles a value is held as, and calls into the library and back. An application does not
depend on this crate by itself. It depends on the crate `souther compile --target native --binding rust` wrote for its
model, which depends on this one and re-exports what a host names (`Construction`, `Reading`,
`Failure`, `Decimal`, the temporal types, `Row` and `RowOutcome` with what they are made of, and
`raoh`).

## Building a library and its Rust binding

The command writes the library and the Rust binding of it in one build, the binding from the
manifest the library was written with:

    souther compile --target native --library build/native \
        --binding rust build/rust --binding-option crate=acme model

The option `crate` names the crate the binding is, and the directory after `--binding rust` is where
it is written. That
directory is the binding of one manifest and nothing else: the command writes a binding beside it
and puts it in place whole, so a type the model no longer declares is not left from the build
before. It replaces only a directory a Rust binding was written to, which the file
`.souther-binding` in it says, and refuses one holding anything else rather than deleting it.

A Rust host depends on the crate `--binding rust` wrote by path, and that crate requires this one from
crates.io, so the host names nothing else:

    [dependencies]
    acme = { path = "build/rust" }

Work on this crate itself is tried against a host by patching it in from a clone of
souther-native-compiler (`[patch.crates-io]`, naming `<clone>/bindings/rust/runtime`), which the
repository's own tests of a generated binding do.

The generated crate asks for Rust 1.88 or newer, as this one does, since Raoh, which both depend
on, asks for that. The library is loaded by path when the host runs, not linked.
[`scripts/rust-from-the-command-line.sh`](../../../scripts/rust-from-the-command-line.sh) is the
whole of it as an application outside the repository's tests does it: a two-file model built into a
library and its binding by the command line, and a Rust program calling the library through it. How
a binding is generated from the manifest, for Rust and for the other hosts, is in
[`docs/writing-a-binding.md`](../../../docs/writing-a-binding.md).

## What the binding writes

A module of the model is a Rust module (`cart.lines` is `cart::lines`), and every name is the
model's, a keyword written raw (`r#type`); the crate allows the lints that would ask for Rust's own
case. What the binding generates for a module is in places of its own inside it, which
[Where a binding puts what](#where-a-binding-puts-what) says. Nothing is linked and no `build.rs` is written: `Library::load(path)` loads the library by
path and looks each function up through that handle, into a table of typed function pointers
written from the manifest. Every Souther library exports the same runtime functions, so a link could
not say which of two a call reaches, and each is reached through its own handle instead. Loading is
`unsafe`, since loading a library runs what it runs when it is loaded and a file not built by
souther-native-compiler may say anything of itself, and it is the one `unsafe` a host writes.

Before it looks up anything else, `Library::load` asks the library which ABI generation it was built
as (`souther_abi_generation`), and refuses one of another generation, or one with no such function,
as `LoadError::Generation`, before a function of it is called as what it is not. It then asks which
manifest and declarations the library was linked beside (`souther_surface_fingerprint`), and refuses
one whose digest is not the one the binding was generated with as `LoadError::Surface`: a library of
the same generation built from another form of the model, a sum's cases in another order or a type
with another field, exports the same names and is refused there. A library with no
function the binding calls is refused as `LoadError::Missing`, and one the loader cannot open as
`LoadError::Open`. The functions of this crate's own that it calls, for text, a `Decimal`, a temporal
and what a reading came to, are one table held by this crate's tests to what the generation records
of each, so the ABI it calls is the one it says it calls. What the library exports, function by
function, is in [`docs/host-abi.md`](../../../docs/host-abi.md).

    use acme::cart::lines::behavior::total;
    use acme::cart::lines::data::declared::Line;
    use acme::cart::money::data::declared::Money;
    use acme::{Construction, Library};

    // SAFETY: the library the binding was generated from.
    let library = unsafe { Library::load(&path) }.expect("the library loads");
    let said = library
        .run(|run| {
            let price = Money::new(run, 3).unwrap().into_result().unwrap();
            let line = Line::new(run, price, 4).unwrap().into_result().unwrap();
            let none = match Line::new(run, price, 0).unwrap() {
                Construction::Value(_) => "built".to_owned(),
                Construction::Rejected(issue) => issue.code().to_owned(),
            };
            format!("total {}, none {none}", total::call(run, line).unwrap())
        })
        .unwrap();

## Where a binding puts what

The model's names and the names the binding makes up are never in one scope, so a model calls its
types, behaviors and fields what it likes, and what a host is offered for one declaration does not
change with what else is declared. For module `shop` of the crate `acme`:

| Place | Holds |
|---|---|
| `shop` | each declared type, by the model's name: `shop::Order<'run>`, whose methods are the readers of its fields |
| `shop::behavior::<behavior>` | what is written for one behavior: `call`, `bind` and `Bound`, `Result`; for one a host implements, `Behavior`, `Implementation`, `implement`, `examples` |
| `shop::data::declared::<Type>` | what is written for one declared type: `Type`, `new`, `decode`, `decoder`, `encode`; for a sum, `Case`, `which` |
| `shop::data::shape` | the types no declaration names, each spelled from its structure |
| `shop::data::values` | the values the module publishes, by the model's names |

`behavior` and `data` are words of the language, which no module or type is called, so neither
stands where a child module or a type of the model's would. A place is named as the model names
what it is of (`shop::data::declared::Order`, `shop::behavior::lineOf`), and `shop::Order` is
`shop::data::declared::Order::Type` under the model's name. Every module, the model's and the
places in it, is written in `src/lib.rs` where its parent is, and none is a file or a directory. So
no name of a model's is one a file system or Cargo reads: modules apart in case alone (`shop` and
`Shop`) are two modules on any file system, and one called `lib`, `mod`, `bin` or `main` is a module
like any other.

A field is read by a method of its own name taking `&self`. Rust finds a method that takes the value
itself before one that takes a reference to it, so a field called `into` or `try_into` is not what
`order.into()` calls, every value having those two: it is read as `shop::Order::into(&order)`.

The root of the crate declares `Library`, `Run` and what else a host names of the runtime, beside
the model's top modules. A top module called what the root declares is written after a `_`, which
begins no name of a model's: the module `Run` is `acme::_Run`. A module of that name
under another is written as it is called (`acme::shop::Run`).

All the code the binding generates is in those places and in modules of the crate's own, and none
is in a scope that holds a name of the model's. So a model may call a type `Result`, or
a module `std`, and nothing generated reads it where Rust's own was meant. A parameter is called as
the model calls it, except where the function's own code uses the word (`run`, `library`), where
it has a `_` after it (`run_`).

## What the types check of a run

What the PHP runtime checks while a host runs, the Rust types check when it is built.
`library.run(|run| ...)` opens a root run whose lifetime is its closure's own, so no value made in it
is answered out of it. A value is a handle of that lifetime (`Line<'run>`), neither `Send` nor
`Sync`, and everything that makes something in the arena takes the run mutably: a constructor,
`decode`, a behavior, a published value, calling a function value. A field's reader, `which` and
`encode` take only the value, since what they answer the value already held. `run.scope(|inner| ...)`
opens a run inside it and borrows it until that one ends, so nothing is made through the outer run
meanwhile. The `Scope` a closure is handed says the run outside outlives it, so a value made outside
is handed to a computation inside, and one made inside cannot be kept outside. This crate's tests
hold each of these to what rustc accepts and refuses, with `trybuild`, and not to what the types'
definitions say they mean.

A run is a scope of the library's arena, opened with `souther_scope_open` and closed with
`souther_scope_close` when its closure has answered or panicked, which drops everything made in it.
The library closes a scope only where it is the innermost one open on the calling thread, and the
borrows above are what keep every run this crate closes the innermost; where the library refuses one
anyway, that is this crate and the library disagreeing, and it panics rather than going on.

A call the library had no room to work out, a `Rational` that needs more working width than the run
keeps one in, comes to `Failure::RunNoRoom`, read by the name the manifest gives the status
(`RUN_NO_ROOM`) as every status a host tells apart is. It is the run's own limit and not a reason
the language gives, so it is not a `Failure::Abort`. Only that call is over: the run it was made in
stays open, what was made in it before stays good, and the next call is made as any other.

A map handed to the library, or answered to it by a host implementation, under two keys the
model's equality holds one comes to `Failure::DuplicateKey` (`HOST_ADMISSION_DUPLICATE_KEY`).
Nothing was run over the value, and only that call is over, as for `RUN_NO_ROOM`. An implementation
that fails with a `Failure::DuplicateKey` of a call it made itself comes back as `Failure::Host`
holding it, so `Failure::DuplicateKey` is always the refusal of the call it came out of. Two keys a
Rust map had already made one before it was handed over are not seen.

Every other status a call answers below the range the ABI reserves is a `Failure::Abort` with the
name the manifest gives it, which `Abort::name` answers. The manifest names every status the library
can answer, and the library was linked beside the manifest the binding was generated from, so a
status it does not name, or a reserved one this crate does not know, is the library breaking that
manifest and not a reason the computation ended: the call panics.

What the types cannot see is which library a value is of: a lifetime says for how long a value is
good and not which arena it stands in, and a root run of one library opened inside a root run of
another relates the two by lifetimes as a run and a run inside it are related. So every handle holds
the library that made it, its address is reached only through what checks that the run a
computation is started in is of the same runtime, and one another library made is refused before
the call as `Failure::Foreign`; so is a behavior bound, at any depth, to what another library made. A
library is told apart by the address of its `souther_scope_open`, which whatever works on one arena
shares, so two `Library` values over one file are one runtime, and a second root run of it on a
thread with one open is refused where it is opened: `library.run` answers `Err(AlreadyRunning)`, and
a run inside it is opened from it with `scope`.

## How a value is held

A product, a newtype and a unit are each a `Copy` handle, whose native value is not public either,
with a reader for each field (`line.price()`). The rest is the functions of the type's place,
`shop::data::declared::Line`, which take the value where they are about one. `new` takes the run and the fields and answers a `Construction` (the
value, or the Raoh issue where what is handed over does not hold what the type states, the one
`decode` answers for the same value: `invalid_format` with its `pattern` for a clause that is a
pattern, `invariant_violation` naming the `module`, the `type` and the `clause` for one no
constraint states), and `decode` takes the run and the JSON text and answers a `Reading` (the value,
or Raoh's issues, or `invalid_format` where the text is not JSON); each answers a `Failure` outside
that where the call ended for another reason. `encode` writes the value in its external form
(`declared::Line::encode(&line)`), and
`decoder` is the type's reading as a raoh decoder of any value of raoh's input model, a
`serde_json::Value` among them, which a host composes with its own the way a JVM host composes a
type's `decoder()`: the value reaches the library as raoh views it, a member that is not there as
one and a number as its lexeme. It reads in the run a `Decoding` lends the
decoders of one decode (`Decoding::read`), which also makes a constructor into a decoder
(`decoding.of`), and what the library finds wrong is an issue at the path it is reached at. A raoh
decoder answers issues or a value and nothing else, so a step that ends the run for a reason of its
own answers no issue, and the failure is what `Decoding::read` comes to.

A sum is a handle too, with `decode`, `decoder`, `encode` and `which` in its place.
`declared::Outcome::which(&outcome)` answers a `declared::Outcome::Case`, an enum of its cases, each
variant called what the case's type is called. A case the model does not publish is `_Kept`, which
no type is called, holding the value as the sum. The handle is `From` each of its cases and each
narrower sum. Every case of a sum is a type the model declares.

An `Int`, a `Bool` and a `String` are Rust's own. A `String` is handed over as its UTF-8 bytes,
which is all the library asks of it, and the library puts it in NFC; one whose canonical form is
longer than a `String` holds is refused, and the call comes to `Failure::Abort` named
`REQUIRED_FORM_HAS_NO_PLACE`. A `Decimal` is this crate's integer and scale, made by `Decimal::new`
of the integer's digits or `Decimal::of` of an `i128`, and equal, ordered and hashed by amount as
Souther compares two (`1.5 == 1.50`) while it keeps the scale it was written with. A `Date`, a
`Time`, a `DateTime` and an `Instant` are this crate's types, held as their numbers: a date's year,
month and day, a time's hour, minute and second, and an instant's second from the epoch and the
nanosecond within it. They cross to the library as those numbers, not as text, and the library says
whether the numbers it is handed name a value. Each is still checked where a Rust program makes one
(`Date::new`, `Time::new` and `Instant::new` answer `NotATemporal`, and `Decimal::new` answers
`NotADecimal`), so a value a program holds is always one, and the library refusing one it is handed
is this crate and the library disagreeing, which comes back as `Failure::ProtocolViolation`. The text
`java.time` writes for each (`iso()`, and `Display`) is for a program to show, and never crosses.

An optional is an `Option` at every depth, a tuple a Rust tuple, a list a slice handed over and a
`Vec` handed back. A list is built by the library of the slice's elements, and where the library
answers that it could not build it, the call comes to `Failure::ProtocolViolation` rather than
handing over a list that is not one. A set is the list of its members and a map the list of its
entries, each a tuple of the key and the value: a `Map<String, Int>` is handed over as
`&[(String, i64)]` and handed back as `Vec<(String, i64)>`, not as a `HashMap`. The library makes a
set of what it is handed, two members that are one being one, and refuses a map with two entries
under keys that are one with `Failure::DuplicateKey`. What it hands back is in the order it holds them, which the language says
nothing of; written in the external form (`encode`), a set's members and a map's keys are in
ascending order, as [the coverage document](../../../docs/language-coverage.md) says. A union no
declaration names is an enum with a variant for each member, handed over by reference and handed
back where the library says its case, as a behavior's answer. It is written in `data::shape` under
a name spelled from its structure: `OneOf` and how many members it has, then each member, a
declared type of the module as the length of its name and the name, a primitive as it is spelled,
and a type of another module with `In`, how many parts the module's name has, and each part
(`Int | Free` is `OneOf2_4Free_Int`). A behavior answering one also calls it `Result` in its own
place (`shop::behavior::quantityOf::Result`), which is the name a host is meant to write. A union,
like a function type, belongs to the module that says it: two modules that say one alike each have
their own type, among their own shapes. No type of the model's is in `data::shape`, so a declared
type called what one of these is called is written beside it. Two members of one union that would
be one variant refuse the binding, since which member a value is has no other way to a host.

A function value is a type of its own in `data::shape`, spelled the same way from how many values
it takes, what they are and what it answers (`(Int) -> Int` is `Fn1_Int_Int`, and a list, an
optional, a tuple, a set and a map inside one are `List_Int`, `Option_Int`, `Tuple2_Int_Int`,
`Set_Int` and `Map_String_Int`). It is made by the library or by `Fn1_Int_Int::host`
of a `'static` Rust closure, which is handed the run and what the function takes and answers a
`Result` of what it answers or a `HostError`; the library calls it through an entry the crate
writes. What the library made is held where only the crate reaches it: the address says nothing of
which function it is, and one put under another function type would run the code of the one with
the words of the other, so what a caller sees is a type it cannot take apart and put together
otherwise. Both are called with `call`, and both are handed over; a host's function is kept, with
the room it is made into, by the run it is handed over in until that run ends, and one handed over
again in that run is the value it was made into before.

## Behaviors and what a host implements

What is written for a behavior is in a module of its name, `shop::behavior::quote`. A behavior that
requires nothing is the function `call` of that module (`shop::behavior::settle::call(run, ..)`).
One that requires others has `bind`, which takes the library and a reference to what stands for
each behavior it requires, in order, so a missing one does not compile, and answers a `Bound`, whose
`call` calls it in the caller's run. A behavior that requires nothing and that another requires has
`bind(&library)` too, since a `Bound` is what stands for it. A behavior a host implements is the
trait `Behavior` of its module, with an `apply` typed as the model says, and
`shop::behavior::discountFor::implement(&library, implementation)` makes one into an
`Implementation`, which stands for it. The library calls `apply` in the run of the call
that reached it, lent that run rather than opening one, so what it answers is made where the
caller's run holds it. A failure it answers comes back out of that call as `Failure::Host`, and a
panic is caught before it reaches the library and raised again where the call returns. Where what
`apply` answered cannot be handed back to the library, a `String` with no place as one, say, the
call comes to that failure itself, as a direct call handing the same value over would, and not to a
`Failure::Host` of it. What Rust has no way to hold is not written: a behavior the manifest says a
host cannot call, a field with no reader, a type this binding has no representation for.

## Holding an implementation to the rows of its behavior

The rows of a behavior a host implements (`example priced | ...`) are what an implementation of it
is held to, and the binding lists them and runs them one at a time, as the JVM's `BoundExamples`
does. `held::behavior::priced::examples()` is every row of `priced`, in the order they are written, as
`&'static [Row]`: where the row stands among them (`at`), what it names itself (`identity()`, a
`RowIdentity::Named` with the name it was written with or a `RowIdentity::Unnamed` saying which row
it is, from one, and `shown()` for a report), and what a host does with it (`kind()`). A row is
`RowKind::Asserted` where it states an answer, `RowKind::Owed` where its answer is owed (`<?>`),
`RowKind::NotComparable` where it states an answer the library has no way to compare one with, and
`RowKind::Unreproducible` where the compile could not read it, with why.

`implementation.evaluate(run, row)` runs one row against that implementation in the caller's run
and answers a `RowOutcome`. The row's function is the library's, handed the implementation's own
capability, and it says whether the answer keeps the row by the language's equality: an answer of
`1.5` keeps a row stating `1.50m`, and a set in another order keeps a row stating the set. The answer
comes back in its external form beside that, for a report, and the binding never compares it.
`Kept` and `NotKept` carry the answer, `Owed` carries the answer and no verdict, since the row
states nothing it could keep, `Ended` carries the `Failure` the row ended with where it ended without
an answer, as a call of the behavior would have (the implementation's own failure is `Failure::Host`,
a clause the answer breaks is `Failure::Abort`, and no room to work the answer out is
`Failure::RunNoRoom`), and `NotRun` says why a row with nothing to run was
not run, which held the implementation to nothing and is not a row it kept. A panic in the implementation is raised again out of `evaluate`, as out of any call. A row
of another behavior is refused with a panic.

There is no call that runs every row. What an implementation answers from is what the test
arranges around it, the rows of a table or what a clock says, and the test that changes that
between rows owns the loop:

    #[test]
    fn every_price_the_rows_state_is_kept() {
        // SAFETY: the library the binding was generated from.
        let library = unsafe { Library::load(&path) }.unwrap();
        let prices = priced::implement(&library, Shelf::over(&database));
        library
            .run(|run| {
                for row in priced::examples() {
                    if row.kind() == RowKind::Asserted {
                        prices.evaluate(run, row).assert_kept(row);
                    }
                }
            })
            .unwrap();
    }

`assert_kept` panics unless the answer kept the row, saying which row and what it came to
(`held.priced a price: not kept, answering {"amount":1.51}`). Which of the other outcomes a suite
fails is the suite's to say.

## A whole application

[`examples/rust-cart`](../../../examples/rust-cart) is the cart example as a Rust application: the
model every host's cart example runs, served by axum, its HTTP boundary decoded by raoh, and its
injected behaviors implemented over SQLite and bound, for each request, to the transaction the
request runs in. Besides the HTTP contract, its tests hold what rustc refuses a host of the model.
Its README says how to build and run it.
