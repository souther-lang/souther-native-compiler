# The Go binding of a Souther library

This module, `github.com/souther-lang/souther-native-compiler/bindings/go/runtime`, is what every Go
binding of a Souther library runs on. A binding is written by
`souther compile --target native --binding go`, from the manifest the library was built with, as Go packages that call the library through this module. A
host imports the binding's packages and never calls this module itself, except for the types the
binding hands it (`souther.Option`, the tuples, the temporals) and the errors it answers. How a
binding is generated is in [Writing a binding](../../../docs/writing-a-binding.md), and the C ABI
the library exports is in [The host ABI](../../../docs/host-abi.md).

## Writing a binding and requiring it

The command writes the library and its Go binding in one run, with the option `package` naming the
import path of the binding:

    souther compile --target native --library build/native --binding go build/go \
        --binding-option package=example.com/acme model

A module of the model is a package of its own under that path (`cart.lines` is
`example.com/acme/cart/lines`), holding the model's types by the model's names. What the binding
generates for the module is in packages under it, each of the one thing it is generated for, as
[Where a binding puts what](#where-a-binding-puts-what) says. The directory is one Go module, with a
`go.mod` requiring this runtime and Raoh, and what is written is what `gofmt` writes. The import
path is refused where Go would refuse it as the path of a module another module requires (its
first part has a `.` and no capital, and a major version is said only from `/v2` on), and the
package is named by its last part before the major version (`example.com/acme/v2` is `acme`).

A host requires the binding by path, with a `replace` to where it was written, and runs `go mod
tidy` once, since the binding carries no `go.sum`:

    require example.com/acme v0.0.0
    replace example.com/acme => ./build/go

The binding requires this module at the version the runtime says it is, in
[`VERSION`](VERSION). That is the runtime's own version and not the compiler's: a compiler release
that leaves the runtime as it was requires the version already published. It is published as the
tag `bindings/go/runtime/v<version>`, since a module in a directory of a repository is versioned by
a tag that begins with that directory, so a host needs nothing more for it. A version that is not
published yet is one only a clone of this repository has, and a host reaches it by a `replace`:

    replace github.com/souther-lang/souther-native-compiler/bindings/go/runtime v<version> => <clone>/bindings/go/runtime

The library is loaded by path when the host runs, and never linked. cgo builds the binding's
packages, so a C compiler is needed. A host that builds `cart.lines` above and calls it looks like
this, and [`scripts/go-from-the-command-line.sh`](../../../scripts/go-from-the-command-line.sh)
does all of it in CI:

```go
library, err := acme.Load("build/native/libsouther.so")
if err != nil {
	return err
}
err = library.Run(func(r *acme.Run) error {
	price, err := Money.New(r, 3) // example.com/acme/cart/money/data/declared/Money
	if err != nil {
		return err
	}
	line, err := Line.New(r, price, 4) // example.com/acme/cart/lines/data/declared/Line
	if err != nil {
		return err
	}
	sum, err := total.Call(r, line) // example.com/acme/cart/lines/behavior/total
	if err != nil {
		return err
	}
	fmt.Println(sum)
	return nil
})
```

## Loading a library

`Load(path)`, in the binding's root package, opens the library with `dlopen` and looks each function
up through that handle. Every Souther library exports the same runtime functions, so a link could
not say which of two a call reaches; each file is opened `RTLD_LOCAL`, and two libraries in one
program each keep their own arena.

`Load` first asks the file which ABI generation it answers to, by `uint32_t
souther_abi_generation(void)`, which stands outside the generations and is the same in every one
from 9 on, and refuses a library of
another generation than the one this runtime calls (`souther.ABIGeneration`) with a
`*souther.UnsupportedGeneration`. A library of generation 8 or earlier has no such function, and is
refused the same way, with `Found` nought. `Load` then asks the file which manifest and
declarations it was linked beside, by `souther_surface_fingerprint`, and refuses one that answers
another digest than the binding was generated with (`souther.Spec.Surface`) with a
`*souther.SurfaceMismatch`: a library of the same generation built from another form of the model,
a sum's cases in another order or a type with another field, has the same functions under the same
names and is refused here. `Load` then looks up every function it will call: the runtime functions
this module calls, which it lists and looks up itself, and every function the binding calls, which
the binding lists. One that is missing is a `*souther.MissingSymbols`. A library that loaded stays loaded for as long as the program runs,
since nothing says when the last value or function pointer taken from it is gone; one that failed
to load is unloaded.

A call goes through a small C function that takes the function's address, since cgo cannot call
one. Each is written as the type the manifest's words make of the function, and the C compiler
asserts (`_Static_assert` over `__builtin_types_compatible_p` and `__typeof__`) that it is the type
`souther.ffi.h`, copied beside the binding, declares. A number of another width or an address of
another type is a build that fails, and not a call that converts one into the other. The same holds
for each function Go exports for the library to call back. The calls this module makes into a
library's runtime are held by a test to what the generation's record in
[`native/crates/abi/generations`](../../../native/crates/abi/generations) says.

What Go exports is one name in the whole program, so it is an injective encoding of the binding's
import path, the module and the behavior, and never a spelling of them with what Go does not take
in a name replaced: two bindings in one program, and two modules whose names end alike, link
together.

Go says none of the C ABI itself. What a host lays out room for (a capability, what a host's
implementation is read out of, a function value of the host's, an array of the capabilities a
behavior requires) is the C compiler's `sizeof` of what `souther.ffi.h` declares, handed to this
module as a `souther.Layout`. The header declares each of these as opaque slots of `uint64_t`
(`souther_capability`, `souther_hosted`, `souther_hosted_function`), which gives the size and the
alignment and no field a host could read or write. The room is taken from C memory, since the
library keeps it for as long as it may be called and cgo does not let C keep a Go pointer, and it is
freed when the run it was made in ends.

## Runs and scopes

A library keeps what a computation makes in an arena of its own, one for each OS thread, and a run
is a scope of that arena. `library.Run(func(r *Run) error { ... })` opens a scope with
`souther_scope_open`, hands the run to the function, and closes the scope with `souther_scope_close`
when the function returns or panics, dropping everything made in it. A value made in a run is an
address into the arena, good until the run ends.

Go moves a goroutine between threads, so a run holds its goroutine on one OS thread
(`runtime.LockOSThread`) from the scope's opening to its closing, and a callback from the library
comes back on that thread, since cgo runs it where it was called from. `r.Scope(func(inner *Run)
error { ... })` opens a run inside a run. The library closes a scope only where it is the innermost
one open on the calling thread, and runs on one locked thread nest, so this module always closes
the innermost; the library refusing it is this module and the library disagreeing, and panics.

What Rust holds in types, Go checks when a value is used. A run and its values are of the binding's
own tag type, so a run of another generated binding is another type and does not compile.

- A value used after the run it was made in ended, a run or a value from another goroutine, and
  something made through a run that has a run inside it are what Rust refuses to compile. They
  panic with a `*souther.Misuse` (`ErrExpired`, `ErrRunOnAnotherGoroutine`,
  `ErrNotTheInnermostRun`), as does the zero value of a handle, which holds no value
  (`ErrNoValue`), and a zero `Date`, or a `DateTime` on one, handed to the library: neither is a
  day. A zero `Time` is midnight and a zero `Instant` the epoch, and both are handed over as the
  values they are. Being on the run's thread is being in its goroutine, since no other goroutine
  runs on a locked thread.
- A value another runtime made, or a behavior bound to one at any depth, and a second root run of
  one runtime on one thread, are what Rust also reports at run time. They are errors
  (`ErrForeignHandle`, `ErrAlreadyRunning`). A library is told apart by the address of its
  `souther_scope_open`, so two `Library` values over one file are one runtime.
- Every function of the binding that takes a run asks it first (`souther.Making(r)`), whatever it
  goes on to do: calling a function of the host's own that touches no run is asked the same as
  calling the library's.
- Reading a value and copying what a call answered leave no arena-owned value with the caller, and
  need only the first two. Whatever makes a value needs the run to be the innermost, so a value made
  outside is read and handed to a computation inside `r.Scope`, and one made inside cannot be used
  once it has ended.

## Where a binding puts what

The model's names and the names the binding makes up are never in one package, so a model calls
its types, behaviors and fields what it likes, and what a host is offered for one declaration does
not change with what else is declared. For module `shop` under `example.com/acme`:

| Package | Holds |
|---|---|
| `shop` | each declared type, by the model's name: `shop.Order` |
| `shop/behavior/<behavior>` | what is written for one behavior: `Call`, `Bind` and `Bound`, `Result`; for one a host implements, `Behavior`, `Implementation`, `Implement`, `Examples` |
| `shop/data/declared/<Type>` | what is written for one declared type: `New`, `Decode`, `Decoder`, `Encode`; for a sum, `Case`, `Which`, `Case<Variant>`, `From<Other>` |
| `shop/data/shape` | the types no declaration names, each spelled from its structure |
| `shop/data/values` | the values the module publishes, by the model's names |

`behavior` and `data` are words of the language, which no module, type or behavior is called. A
package is named as the model names what it is of (`shop/data/declared/Order` is package `Order`,
`shop/behavior/lineOf` is package `lineOf`), so a host that has a variable of a behavior's name
imports the behavior's package by another. Where Go takes the name for no package's, or reads a
directory of that name as more than a package (a word of Go, `main`, `init`, `internal`, `vendor`,
`testdata`), or takes in no import path (a device's name to Windows in any case, as `CON`, `nul`,
`com1`, which Go refuses wherever it runs), the directory is the name and a hyphen and the package the name and an underscore
(`behavior/select-`, package `select_`), and a part of a module's name is written the same way
(`example.com/acme/internal-` for the module `internal`). Two names under one directory that differ only in case
are refused, wherever the binding is generated, since some file systems would write them as one.

Every type a host names is an alias of a type defined in a package under `internal/`, which a host
cannot import, and which is also where cgo is: no package a host imports uses it. So a value has
one type whichever package names it, and what reflection says a type is called (`%T`,
`reflect.Type.Name`, `PkgPath`) is the defining package's name for it, which is no part of what a
binding promises.

## How the model's types are held

A product, a newtype and a unit are each a struct holding the value and the run it was made in, with
a method for each field and no other, so a field called anything is read by its own name. `New`
of the type's package answers the value, or the Raoh issue as an error
(`*raoh.Issues`) where what is handed over does not hold what the type states: the one
`Decode` answers for the same value, `invalid_format` with its `pattern` for a clause that is
a pattern and `invariant_violation` naming the `module`, the `type` and the `clause` for one no
constraint states. `Decode` answers the value read out of its external form, or Raoh's issues
(`*raoh.Issues`), or `invalid_format` where the text is not JSON. `Encode(v)` answers the value's
external form. `Decoder(r)` is the type's reading as a raoh-go decoder of what a host decoded,
reading in `r`, which a host composes with its own decoders the way a JVM host composes a type's
`decoder()`: the value it is handed reaches the library as raoh-go observes it, a member that is not
there as one, a `json.Number` as its text, an integer as its decimal and a float as the float64 it
is, and what the library finds wrong, a member that is required included, is an issue at the path it
is reached at. A decoder holds `r`, so it is made for one decode inside the run and not kept past
it.

A sum's package has `Which`, answering the value as the type of its case (`shop.Owed`), which is
marked as one of the sum's cases (`Case`); a case the model does not publish is a `Kept`, holding
the value as the sum, and there is a `From<Type>` for each case and each narrower sum. Every case
of a sum is a type the model declares; one declared in another module is held by a type of the
sum's package (`Case<Type>`), since Go lets a package write a method only on its own types.

An `Int`, a `Bool` and a `String` are Go's own. A `String` handed to the library has to be UTF-8,
and one that is not is `souther.ErrNotUTF8` before anything is called; the library puts text in NFC,
and text whose canonical form is longer than a `String` holds is an `*souther.Abort` of
`REQUIRED_FORM_HAS_NO_PLACE`. A `Decimal` is Raoh's `raoh.Decimal`, with the scale it was written
with: it crosses as its unscaled digits and its scale, and comes back with the scale the library
has, so `1.50` and `1.5` are equal by `Cmp` and not as Go values. Every `raoh.Decimal` names a
Decimal, so a library that answers it could not make one disagrees with this module, and handing
the value over is `souther.ErrProtocolViolation`.

A `Date`, a `Time`, a `DateTime` and an `Instant` are this module's own types, held as the numbers
they mean and handed to the library as those numbers. Each is checked where it is made: `NewDate`,
`NewTime` and `NewInstant` answer `souther.ErrNotTemporal` for numbers that name no value of the
type, such as a day the calendar does not have or a year past what a `Date` holds, and `NewDateTime`
is a `Date` and a `Time` that are both values already. The library decides the same again where it
is handed one, and answers whether the numbers name a value rather than ending the process, so a
value a Go program has is always one, and a refusal from the library is reported as
`souther.ErrProtocolViolation`, a disagreement between the library and this module. Each type's
`String` writes the text `java.time` writes for it, for a Go program to show; that text never
crosses to the library. They are not `time.Time`, since none of them is what one is: a `Date` and
a `Time` have no zone and no instant, and an `Instant` reaches a billion years either way.
`InstantOf` and `Instant.Time` convert. Each writes itself to JSON as the string of its text, as Raoh
observes one, so an issue whose metadata holds one (an element `duplicates` lists) is written by
raoh-go's `Issues.Render` as raoh-go writes its own.

An optional is a `souther.Option`, at every depth, since a pointer cannot tell an optional of
nothing from nothing. A tuple is a `souther.Tuple2` and its like up to eight members. A list is a
slice. A set is the slice of its members and a map the slice of its entries, each a `souther.Tuple2`
of the key and the value, not a Go map: a `Map<String, Int>` is a `[]souther.Tuple2[string, int64]`.
The library makes a set of what it is handed, two members that are one being one, and refuses a map
with two entries under keys that are one with `souther.ErrDuplicateKey`. What it hands back is in the order it holds them,
which the language says nothing of; written in the external form (`Encode`), a set's members and a
map's keys are in ascending order, as [the coverage document](../../../docs/language-coverage.md)
says.

A union no declaration names is an interface, handed over as one of its members and handed back
where the library says which case it is. A behavior that answers one names it `Result` in its own
package, which is what a host writes; in `data/shape` it is spelled from its members in the
manifest's order, each declared name after its length (`OneOf2_4Free_Int`). A member declared in
the union's own module is a value of it as it is (`shop.Free`); any other, a primitive or a type of
another module, is held by a type of the union's, as its `Value` (`quantityOf.ResultInt{Value: n}`,
which is `shape.OneOf2_4Free_Int_Int`). A union, like a function type, belongs to the module that
says it: two modules that say one alike each have their own type. Each is written where something
the binding writes holds a value of it. `Which` of a sum's package answers the case a value of the
sum is, the same way: a case of the sum's module as itself, any other in a `Case<Variant>`.

Every interface a union or a sum's cases is ends its doc comment with `//sumtype:decl`, so
[go-check-sumtype](https://github.com/alecthomas/go-check-sumtype), or golangci-lint's
`gochecksumtype`, fails a type switch over it that leaves a case out. Go does not, and the model's
cases are closed, so a host that runs the check learns of a case added to the model at every switch
that does not answer it.

A function value is a type of its own in `data/shape` (`Fn1_Int_Int` for `(Int) -> Int`), made by
the library or by `Fn1_Int_Int_Of` of a Go function, and called with `Call(r, ...)`, since a call makes values in the innermost run. A
function of the host's handed over again and again in one run is one function value.

## Behaviors and a host's implementations

A behavior is a package of its own. One that requires nothing is the `Call` of its package. One
that requires something, or is required, is also the type `Bound`, with `Bind`, taking what stands
for each behavior it requires, in order, and the method `Call`. A behavior a host implements is the
interface `Behavior`, with an `Apply` typed as the model says, and `Implement(r, implementation)`
makes an implementation into what stands for it, an `Implementation`. What stands for a behavior is laid out in C memory and held until the run it was made in ends.

The library calls `Apply` in the run of the call that reached it. An error `Apply` returns comes
back out of that call as a `*souther.HostError`, which unwraps to the error, except where the
generated code met it while handing over what `Apply` answered (text that is not UTF-8, a value
another runtime made), which comes back as itself; a panic is caught
before it reaches the library and raised again where the call returns. A behavior reached through a
requirement it was handed nothing for is `souther.ErrUnbound`, and a computation the library ended
without an answer for a reason of its own is a `*souther.Abort` carrying the status and the name
the manifest gives it. A call the library had no room to work out the answer of, at the working
width an exact answer needs (`RUN_NO_ROOM`), is `souther.ErrRunNoRoom`: the language gives no reason
for it, so it is no `*souther.Abort`. The call is over and nothing else is: the runs open around it
stay open, what was made in them is good until they end, and the next call is made as any other.

A map handed to the library under two keys the model's equality holds one, as an argument, a field
a value is built with or what an implementation answers, is `souther.ErrDuplicateKey`
(`HOST_ADMISSION_DUPLICATE_KEY`). Nothing was run over it, and as with `ErrRunNoRoom` only the call
is over. It is no `*souther.HostError` where an implementation answered it. An implementation that
returns `ErrDuplicateKey` itself, from a call it made, comes back as a `*souther.HostError` wrapping
it, which `errors.Is` sees through: compare the error with `ErrDuplicateKey` itself, or ask
`errors.As` for a `*souther.HostError` first, to tell the call's own refusal from the
implementation's. Two keys a Go map had already made one before the map was turned into a slice are
not seen.

## Holding an implementation to the rows of its behavior

The rows of a behavior a host implements are what its implementation is held to, and
`Examples()` of the behavior's package lists them in the order they are written, each a `souther.Row`. A row says where
it stands (`At`), what it names itself (`Identity`, and `Shown` for a report: its name, or `row n`
where it has none), and what can be done with it (`Kind`): `Asserted`, a row stating an answer;
`Owed`, a row whose answer is owed (`<?>`); and two with nothing to run, `NotComparable`, a row
stating an answer the library cannot compare one with, and `Unreproducible`, a row the compile could
not read, each with `Why`.

`row.Evaluate(r, implementation)` makes the implementation into the behavior's capability in `r`,
as `Implement` does, and runs that one row with it. Whether the answer keeps the row is the
library's to say, by the language's equality: a decimal at another scale than the row writes, or a
set in another order, keeps it, which the external form does not. The `souther.RowOutcome` says
which of `Kept`, `NotKept`, `Answered` (an owed row's answer, with no verdict), `Ended` and `NotRun`
it came to. `Answer` is the answer in external form, for a report and nothing else; `Err` is what an
ended row came to, as a call of the behavior would (a `*souther.HostError` where the implementation
returned an error, a `*souther.Abort` where the library ended it, `souther.ErrRunNoRoom` where it
had no room to work the answer out); a panic in the implementation is
raised again. `Failed` is whether the answer did not keep the row or the row ended, and `String`
says the outcome in one line. A row that was `NotRun` has not failed and was not held to anything
either, so the test below skips it rather than letting it pass: `Kept` is what says the
implementation kept the row.

Nothing runs every row at once. What an implementation answers from, a database or a clock, is the
test's, and each subtest runs on a goroutine of its own, so a test opens a run in each:

    func TestTheQuotesKeepTheRows(t *testing.T) {
        for _, row := range quoted.Examples() {
            t.Run(row.Shown(), func(t *testing.T) {
                err := library.Run(func(r *quotes.Run) error {
                    outcome := row.Evaluate(r, priceList{db: openFixture(t)})
                    switch {
                    case outcome.Failed():
                        t.Error(outcome)
                    case outcome.Disposition() == souther.NotRun:
                        t.Skip(outcome)
                    default:
                        t.Log(outcome)
                    }
                    return nil
                })
                if err != nil {
                    t.Fatal(err)
                }
            })
        }
    }

A row of the behavior `I` is a `quotes.Row[I]` for a host that names one, and a row of another
behavior is another type.

## Names

A type, a field's method and a published value are the model's name with its first letter a
capital, which is what Go exports. A field's method that Go's own packages would call on any value,
`String() string`, `Error() string` or `GoString() string`, is written with an underscore after
it, as protoc-gen-go writes one: a field `string` of type `String` is read by `String_()`, `error`
by `Error_()` and `goString` by `GoString_()`, so that no value is a `fmt.Stringer`, an `error` or
a `fmt.GoStringer` because of what its fields are called. A field of one of those names and another
type keeps its name, since `String() int64` implements nothing. Where the name with one underscore
is another field's, it gets as many more as it takes, and the field keeping its own name has it
first, whichever is declared first: beside a field `string_`, a `String` field `string` is read by
`String__()`. A parameter named what Go declares is named the same way. A name
whose first letter has no capital (a letter of a script without case) is refused, and two of the
model's names that come to one in a package are refused with both named. A parameter or a field is named as the
model names it, with an underscore after it where the name means something in Go already (a word
of the language, an identifier Go declares, what a signature calls the run and a receiver, what a
file calls an import); a caller reads a function by its types and not by these names. What a
generated function writes of its own yields to the model's names and is never refused against them.

## What a binding leaves out

What a host has no way to reach is not written, as in the PHP and the Rust bindings, and nothing
says so where it is missing: a behavior, a value or a field the manifest says nothing reaches; a
type Go has no way to hold here (a tuple of more than eight members, a list, a set or a map the
library gives no way to build where it is handed over or to read where it is handed back, a union
with a member the language gives, such as `NotADate`). A name is never a reason.

## The protocol and the ABI generation

What a generated package may call of this module is its protocol (`souther.Protocol`, now 10). The
surface of each protocol is recorded under [`protocol`](protocol), a test fails where the surface
is not what the record says, and a generated package does not compile against another protocol
than the one it was written for. A change to what a generated package may call is a new protocol,
not an edit of one.

That is separate from the library's ABI generation. This module calls a library of one generation
(`souther.ABIGeneration`) and asks each library for its generation before anything else, as above.
A function generated for a behavior or a type also carries the generation in its name
(`souther16_m_shop_b_quote`), so a binding generated against another generation finds none of its
functions.

## Platforms and versions

This module is built for Unix only (`//go:build unix`), since it loads a library with `dlopen`, and
this repository builds and tests it on Linux and macOS. Windows is not written yet
(souther-native-compiler#96).

The modules a binding writes need the Go this module's `go.mod` names, which Raoh's needs are part
of. This module and a generated `go.mod` require one release of
[raoh-go](https://github.com/raoh-project/raoh-go), which a test holds to one.

## The cart example

[`examples/go-cart`](../../../examples/go-cart) is the cart example as a Go application:
`examples/cart-model` served by `net/http`, its HTTP boundary decoded by raoh-go with the model's
constructors and decoders as steps of the same decoders, and its injected behaviors implemented
over SQLite, each row written by a raoh encoder in the form the model reads. Besides the HTTP
contract, its tests hold what the Go runtime refuses a host of the model where Rust's types do.
`scripts/go-cart-example.sh` builds it and runs its tests in CI.
