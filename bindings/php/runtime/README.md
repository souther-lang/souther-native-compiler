# souther-lang/php-runtime

This package is what every PHP binding of a Souther library built by souther-native-compiler runs
on. A binding is PHP generated from the library's manifest, and it calls the shared library through
PHP's FFI; this package loads the library, keeps each run's scope of its arena, holds every value to
the run it belongs to, and says what each failure is. It needs PHP 8.2 or later with `ext-ffi`, and
[raoh-php](https://github.com/kawasima/raoh-php), whose `Result`, `Decoder` and issues a binding
answers in. How the library itself is called, function by function, is in
[the host ABI](../../../docs/host-abi.md), and how a binding is generated from the manifest is in
[writing a binding](../../../docs/writing-a-binding.md).

## Generating a binding and reaching the runtime

A binding is written by the same command that builds the library, and the namespace it is written
under is the caller's to name:

    souther compile --target native --library build/native \
        --binding php build/php --binding-option 'namespace=Acme\Shop' model

`--library` writes the shared library, its C declarations and its manifest into `build/native`, and
`--binding php` writes the binding into `build/php`, under the namespace its option `namespace`
names, with a copy of those declarations as `souther.ffi.h` beside it. The [top-level README](../../../README.md) says how the command is installed, and how a
clone runs it. A namespace PHP will not take is refused before the library is built.

The runtime is the Composer package `souther-lang/php-runtime` on Packagist, which an application
requires beside the binding it maps:

    {
        "require": {
            "souther-lang/php-runtime": "^0.1"
        },
        "autoload": { "psr-4": { "Acme\\Shop\\": "build/php/" } }
    }

The binding is mapped by the application like its own classes, or loaded with the `autoload.php`
written beside it. The application then loads the library, `libsouther.so` or `libsouther.dylib`
in the `--library` directory, and makes its calls inside a run:

    $binding = \Acme\Shop\Binding::load(__DIR__ . '/build/native/libsouther.so');
    echo $binding->run(fn () => \Acme\Shop\Cart\Lines\Behavior\Total::call($line));

[`scripts/php-from-the-command-line.sh`](../../../scripts/php-from-the-command-line.sh) does all of
this in CI, with no Java calling the API. [`examples/php-cart`](../../../examples/php-cart) is an
application built this way: `examples/cart-model`, the cart model every host's cart example runs,
with its HTTP boundary decoded by raoh-php and its injected behaviors implemented over PDO. Its
README says how to build and run it, and what differs from the Java `raoh-souther` example.
`scripts/php-cart-example.sh` builds it and runs its tests in CI.

## What the binding is made of

A binding is written under the namespace the command was given, so two libraries publishing a
module of the same name can stand in one application. A module is a namespace under it, each part
of its name with its first letter made capital (`shop` is `Acme\Shop\Shop`, `cart.lines` is
`Acme\Shop\Cart\Lines`).

A module's namespace holds the model's types and nothing else, each under the name the model gives
it. Everything the binding generates beside them is in two namespaces under the module's, `Behavior`
and `Data`, which are keywords of the language, so no module, type or behavior of a model is called
either. A model therefore names its own things what it likes: a type called `Values` or `Bound`, a
field called `encode` or `new`, and a behavior called `call` or `bind` are each written as the model
says, and what is written for one declaration is the same whatever else the model declares.

    Acme\Shop\Cart\Lines\Line                          the type `Line`
    Acme\Shop\Cart\Lines\Data\Declared\Line            makes, reads and writes a `Line`
    Acme\Shop\Cart\Lines\Data\Declared\State\Kept      a value of the sum `State` no class names
    Acme\Shop\Cart\Lines\Data\Values                   the values the module publishes
    Acme\Shop\Cart\Lines\Behavior\Total                the behavior `total`
    Acme\Shop\Cart\Lines\Behavior\Quote\Bound          `quote` bound to what it requires
    Acme\Shop\Cart\Lines\Behavior\PriceOf\Behavior     what a host extends to implement `priceOf`
    Acme\Shop\Cart\Lines\Behavior\PriceOf\Implementation   a closure implementing `priceOf`

A product, a newtype and a unit are each a `final readonly` class holding the value where the
library made it, with a reader for each field. Its only other methods are `__construct` and
`_nativeHandle`, which the binding calls and a host does not; no name of a model's begins with an
underscore, so every method a host reads is a field. What makes, reads and writes a value of the
type is the class of the same name under `Data\Declared`: a static `new` building one and answering
a raoh-php `Result`, a static `decode` reading one out of its external form, and a static `encode`
taking a value and writing it. A host that names both imports the namespace:

    use Acme\Shop\Cart\Lines\Data\Declared;
    use Acme\Shop\Cart\Lines\Line;

    $line = Declared\Line::new($price, 2)->getOrThrow();
    echo Declared\Line::encode($line);

`decoder` is a raoh-php `Decoder` over a PHP value, which a host composes with its own
the way a JVM host composes a type's `decoder()`: what the library finds wrong is an issue at the
path the decoder was reached at. The value is handed to the library as raoh-php's `InputModel`
reads it, and not as text: a list is an array, an associative array or a `stdClass` an object, and
`[]`, which PHP does not tell apart, the empty array or the empty object, whichever the position
holds. So a non-empty list where an object is taken is refused, and so is a `stdClass` where a list
is. A float is the canonical lexeme of the float64 it is, so `1.0` handed where an `Int` is taken is
refused rather than read as `1`.

A sum is an interface, which a sum whose cases are all its cases extends, and each case's class
implements it. The class of the sum's name under `Data\Declared` finds which class a value is
through the sum's `case` function, and reads and writes the sum's own external form, which says
which case it is, with a `decoder` of its own. A case the model keeps, or a sum whose cases the
library cannot tell apart, is `Data\Declared\<Sum>\Kept`, which is still the sum and can still be
written.

The values a module publishes are static functions on `Data\Values`, each named as the model names
the value.

Each behavior has a class under `Behavior`, named after it with its first letter made capital
(`quote` is `Behavior\Quote`), and after an underscore where PHP reserves the word (`clone` is
`Behavior\_Clone`, `list` is `Behavior\_List`) or Windows reads it as a device (`nul` is
`Behavior\_Nul`). For a behavior the library defines, the static
`call` calls it in the innermost run going, constructed from what the run was handed:

    use Acme\Shop\Cart\Lines\Behavior;

    $total = Behavior\Total::call($line);

A behavior that requires another, or that another requires, is also bound, which is how an
application holds one the way the JVM backend's does. `bind` takes an instance of what stands for
each behavior it `requires`, in that order, each parameter named after the behavior, or by its
place (`$dependency0`) where two of one name from two modules are both required, and answers
`Behavior\Quote\Bound`. Its `call` calls the behavior with the capabilities of what it was bound to,
and it is callable, so `($placeOrder)($orderId, $userId, $orderer)` is the same call. It answers a
value of the caller's run, as every function does, and opens no run of its own, whose values would
be gone by the time the caller held them. A missing or mistyped implementation is PHP's `TypeError`
at `bind`, not an `UnboundInjection` at the call. A behavior bound to another holds that one as it
was bound, so one behavior bound to two implementations of another at two places calls each at its
own place, as the JVM's does. A behavior that requires nothing and that nothing requires has `call`
alone.

For a behavior a host implements, the class under `Behavior` has `implement`, which takes a closure
and answers `Behavior\PriceOf\Implementation`, to hand to a run. `Behavior\PriceOf\Behavior` is the
abstract class an application extends instead, with an `apply` typed as the model says: an instance
is what `bind` takes where a behavior requires `priceOf`.

    final class ListedPrice extends Behavior\PriceOf\Behavior
    {
        public function apply(string $sku): Price
        {
            ...
        }
    }

    $quote = Behavior\Quote::bind(new ListedPrice());

## How values cross

How each value crosses is the shape the manifest says for it, and the binding decides only how PHP
holds what crosses in that shape. An `Int`, a `Bool` and a `String` are PHP's own `int`, `bool` and
`string`, and a value of a declared type is an object of its class.

Text is checked to be UTF-8 before it is handed over, and a PHP string that is not is an
`\InvalidArgumentException`. The library puts what it takes in NFC by the Unicode version the
language names, whichever ICU PHP was built with, so a string read back may differ in its bytes from
the one handed over. Text whose NFC form is longer than a `String` holds is refused by the library,
and the binding throws that refusal as a `SoutherAbort` naming `REQUIRED_FORM_HAS_NO_PLACE`.

A `Decimal` is a `Souther\Runtime\Decimal` both ways: its integer as a string of digits and its
scale as an `int`, the two it is made of, since no type of PHP's own keeps a scale below nought. The
scale is kept as it was, so `1.50` is `150` at scale 2 and `1.5` is `15` at scale 1. What PHP does
with them, a `BcMath\Number`, text, a money library, is the application's. A `Date`, a `Time`, a
`DateTime` and an `Instant` are `Souther\Runtime\Date` and the classes of the other three names,
held as their numbers: a year, month and day; an hour, minute and second; a date and a time; the
second from the epoch and the nanosecond. Each is checked where PHP makes it against what the type
holds, and a constructor handed numbers that name no such value throws `\InvalidArgumentException`.
Each crosses to the library as those numbers, each a 64-bit integer, and never as text, and the
library answers whether they name a value. The runtime has already held them to that, so a refusal
there is the runtime and the library disagreeing and is a `\LogicException`; the same holds for a
`Decimal`. The text `java.time` writes for each is only for PHP to show, through `__toString`. None
of them is a `\DateTimeInterface`, a moment in a zone, which only an `Instant` is and which does not
reach every year one does; `Date::of` and `Instant::of` take one, and `Instant::toDateTime` gives
one, to the microsecond.

What a host hands over is asked of as it was handed, before the library is called, and a value
that is not one of the type is a `TypeError`: an argument, a field a value is built with, what a
function value is called with, and what an implementation or a closure handed over as a function
value returns. Everything it holds is asked of too, each element of a list and each member of a
tuple. PHP converts a scalar handed to a parameter typed `int`, `bool` or `string` in a file
without `strict_types`, so a parameter taking one, an optional one or a union with one is typed
`mixed`, with the type in the docblock: `"4"` is not an `Int`, wherever it is handed from. A class,
an `array` and a `\Closure` are typed as themselves, since PHP converts none of them. Where an
implementation's own declared return type converted what it returned, that was the host's own doing,
and the binding asks of what came back. Every field is named when a value is built, an optional
one too: an optional says what the field holds, and is no leave to leave it out.

A list is a PHP list both ways, typed `array` for PHP and `list<T>` in the docblock for PHPStan. An
element is handed over as a value of its type is anywhere else, in the run the list is built in, so
an array with a key out of order is a `TypeError`, as is an element of another type. A list read is copied into a PHP array when it is
read, each element held as a field's value is. A list is built and read through the functions the
module offers for a list of its element, and a function handing a list that the module offers no way
to build or read is not written. A tuple is a PHP list of its members, typed `array` for PHP and
`array{0: T0, 1: T1}` in the docblock. A set is the list of its members and a map the list of its
entries, each a tuple of the key and the value: a `Map<String, Int>` is
`[['classic', 1], ['sf', 1]]` both ways, not an array keyed by the map's keys. The library makes a
set of what it is handed, two members that are one being one, and refuses a map with two entries
under keys that are one with `DuplicateKey`. What it hands back is in the order it holds them, which the language says
nothing of; written in the external form (`encode`), a set's members and a map's keys are in
ascending order, as [the coverage document](../../../docs/language-coverage.md) says. An optional is
null where it holds nothing and what it holds where it holds something, except where what it holds
may itself be null: an optional of an optional holds its value in a `Souther\Runtime\Some`, so
`Int??` is null, `Some(null)` or `Some(1)`, and holding nothing is told apart at each depth.

A function value is a `Closure`, typed `\Closure(T): R` in the docblock. One the library answered is
called in the innermost run going when it is called, and is refused, as any value is, once the run it
was answered in has ended. A closure PHP hands over where a function value is taken is made into one
through a slot the binding keeps for each function type, made once for the binding for the reason an
implementation's is, and the closure is kept for as long as the run it was handed over in: what it
throws comes back out of the call into the library that reached it.

A union no declaration names crosses in two places. PHP hands one over wherever the model takes it,
as a parameter typed with the PHP union of its members' types, a declared member as its object and a
primitive member as PHP's own type. PHP is handed one only as a behavior's answer, which says which
case the value is: the behavior answers the PHP union of its members' types (`Found|Missing`), each
value made as the class of the case the library says it is, or, for a case with no class of its own,
through the `Data\Declared` class of the member sum it is a case of. Nothing is generated for the union itself, which
has no name in the model. A host implementing a behavior that answers one hands back a value of one
of those types as it is.

## What is left out, and what is refused

What a host has no way to reach is not written: a behavior, a value or a field the manifest says
nothing reaches, whatever the reason it gives, and what PHP has no way to hold in the shape it crosses
in. That is a value of a declared type the binding has no class for, and a union no declaration names
anywhere PHP would be handed one other than a behavior's answer, including one inside a tuple, a list,
an optional or a function value.

A name the model gives that PHP will not take where the model's name stands is refused with the
name, rather than spelt some other way, and the binding is not written: a type called a word PHP
reserves as a class's name (`Match`, `List`), `this` or a superglobal for a parameter, two
parameters of one function under one name, and two names that are one where they are looked up,
two behaviors `itemA` and `itema` of one module among them. A module's name may hold a word PHP
reserves (`cart.list` is `Cart\List`), which PHP takes inside a namespace's name, and a behavior
called one has its class after an underscore. What `bind` and an implementation's `apply` take is
named by the binding, after the model's names where PHP takes them and by place where it does not.
Two methods are one where they differ in the case of ASCII letters, as PHP compares them. Two
classes or namespaces are one where they differ in the case of any letter, since each is also a
file or a directory, and the file systems macOS and Windows use by default do not tell those apart.
For the same reason a type or a module called what Windows reads as a device is refused wherever
the binding is generated: PSR-4 would put it in a file or a directory Windows cannot make. The
devices are `CON`, `PRN`, `AUX`, `NUL`, `CONIN$`, `CONOUT$`, `COM1` to `COM9` and `LPT1` to
`LPT9`, and `COM¹`, `COM²`, `COM³`, `LPT¹`, `LPT²`, `LPT³` with superscript digits, in any case.

The binding's directory is replaced whole on every build. The command writes it beside where it goes
and puts it there once every binding asked for has been written, so it is the binding of one
manifest: a class the model no longer declares does not survive a build, and a refused build leaves
the directory as it was. The directory carries a `.souther-binding` file naming the generator that
wrote it. A directory without one, holding anything, is refused rather than replaced, but one with it
is replaced whole, so a file an application puts in it is gone after the next build.

## Runs and the values in them

A host calls `$binding->run(fn () => ...)`: the run opens a scope of the library's arena, and when it
ends it expires the run's session and closes the scope. The library closes a scope only as the
innermost one open on the calling thread, which runs always are, since they nest as calls do. No
function of a binding takes a session. Each finds the innermost run going on this fiber of a library
the binding was loaded for, and one called outside any run throws `OutsideAnyRun`. There is nothing
for a caller to choose there: a computation belongs to the innermost run of its library, and a
library's runs are on one fiber at a time. A decoder holds no run, so it can be made once and kept,
and it finds the run it reads in when it is used.

Every value holds a handle to the session it was made in, and every read of one goes through the
handle, which refuses a value whose run has ended (`Expired`) or that another library made
(`ForeignHandle`) before anything reads the memory. A value that has to outlive its run leaves it as
its external form, through its type's `encode`. Runs nest, and a value from an outer run may be handed to a call
in an inner one. What a computation (a construction, a reading, a behavior, a published value)
answers is made in the scope of the innermost run going, and belongs to it. What a field reader
answers is a value the one read already held, made no later, so it belongs to that value's run,
whichever run it is read in. What an implementation is handed belongs to the innermost run, which is
no longer than it lives.

## Failures

A construction that does not hold its type's invariants is an `Err` with the issue the type's
`decode` answers for the same value: `invalid_format` with its `pattern` for a clause that is a
pattern, and `invariant_violation` naming the `module`, the `type` and the `clause` for one no
constraint states. A reading answers the issues the library found, their codes being Raoh's already,
or `invalid_format` where the text is not JSON. A Souther computation that ends without a value
throws `SoutherAbort`, naming the status. The binding is generated from the manifest the library
was linked beside, which names every status the library answers, so a status the binding does not
name is the library breaking that contract and not an abort: the runtime throws a `\LogicException`
for it, as it does for an outcome of a reading the binding does not name. A call the library had no room to answer, where the
working width an exact answer is worked out at is past what it keeps one in, throws `RunNoRoom`
instead: that is the library's limit and not an abort the language gives a reason for, and the run
the call was made in goes on, its values good and its next call made as any other. A map handed
over under two keys the model's equality holds one, as an argument, a field a value is built with or
what an implementation returns, throws `DuplicateKey` (`HOST_ADMISSION_DUPLICATE_KEY`) in the same
way: nothing was run over it, and it is not the implementation's own exception where an
implementation returned it. Two keys a PHP array had already made one are not seen. What the
runtime throws about runs, handles and the library's statuses implements
`Souther\Runtime\SoutherFailure`; a host's own exception coming back out of a call does not, and
neither do the refusals of a value PHP made (`\InvalidArgumentException`, `TypeError`) or of a
library at loading, described below.

A behavior a host implements is handed to a run as what its class's `implement` answers,
`$binding->run($body, Behavior\PriceOf::implement(fn (...) => ...), ...)`, one for each behavior,
which is what a behavior called through `call` in that run is constructed from; or it is bound to
a behavior as an instance of the class a host extends. Each behavior a host implements is one C function
pointer, made once for each library a binding is loaded for, and each implementation handed over is a
capability of it and a number of its own, so a worker does not grow with every request. What turns
what the library hands an implementation into the binding's classes is the binding's, and an
implementation keeps the binding it was written against: one library loaded by bindings generated
under two namespaces calls each implementation through its own binding's, and the library itself
holds nothing of either. A call reaching what nothing was handed for throws `UnboundInjection`. An
exception an implementation throws is the one that comes back out of the call that reached it, and
an implementation answering a value of another type than the behavior answers comes back as a
`TypeError`. One of this runtime's failures that an implementation throws, a `DuplicateKey` of a
call it made itself among them, comes back as an `ImplementationFailed` holding it as
`getPrevious()`: a `SoutherFailure` a call throws is always what the library said of that call, and
a function value's closure is held to the same.

## Holding an implementation to a behavior's rows

The class a host extends to implement a behavior lists the behavior's `example` rows and evaluates
one of them against an instance, so a host's own implementation, over its own database or clock, is
held to the rows the model states beside the behavior. For a behavior `labelOf`,
`Behavior\LabelOf\Behavior::examples()` answers the rows in the order they are written, each a
`Souther\Runtime\Row` in an array of one and keyed by what it names itself, which is what a PHPUnit
data provider hands a test:

    use Acme\Shop\Shelf\Behavior\LabelOf;

    public static function rows(): array
    {
        return LabelOf\Behavior::examples();
    }

    #[DataProvider('rows')]
    public function testTheShelfAnswersTheRow(Row $row): void
    {
        $outcome = $this->binding->run(fn () => LabelOf\Behavior::evaluate($this->shelf, $row));
        $this->assertInstanceOf(RowKept::class, $outcome);
    }

A row says where it stands (`$at`, from nought), the name it was written with (`$name`, null for a
row written with none, which a key and `$shown` call `row 2`), and what it is (`$kind`, a `RowKind`):
`Asserted`, a row stating an answer; `Owed`, a row whose answer is `<?>`; `Unreproducible`, one the
compile could not read; and `NotComparable`, one stating what the library has no way to compare an
answer with. The last two have nothing to run, and `$why` says why. A `RowNotRun` held the
implementation to nothing, so a test asserting `RowKept`, as the one above does, fails it rather
than letting it pass unseen; one that would rather skip it says so with `markTestSkipped`. The rows are written into the
binding from the manifest, so listing them needs no library loaded and no run.

`LabelOf\Behavior::evaluate($implementation, $row)` is called inside a run. It makes a capability of the
implementation as a run handed it would, calls the row's function in the library, and answers a
`RowOutcome`: `RowKept` or `RowNotKept`, each with the answer in the language's external form; or
`RowAnswered`, with the answer and no verdict, for an owed row; or `RowEnded`, where the run ended
without an answer, holding what a call of the behavior would have thrown for the same end (the
exception the implementation threw, itself, an `UnboundInjection`, a `RunNoRoom`, or a
`SoutherAbort`); or
`RowNotRun`, with why, where there is nothing to run, and nothing is called. Whether an answer keeps
the row is the library's to say, by the language's equality: `1.5` keeps a row stating `1.50m`, and
a set keeps one in any order. The answer's text is there for a report and is not compared with
anything. A row handed to the evaluation of another behavior is an `\InvalidArgumentException`.

There is no function that runs every row. What an implementation answers depends on what the world
it reads holds when it is asked, and that is the test's to arrange between one row and the next, so
the loop is the test's too. A row may be evaluated as often as a test likes, and nothing of one
evaluation is kept for the next. `examples` and `evaluate` are final, so an implementation that
declares a method of either name is refused when its class is declared.

## Loading the library

The runtime holds one instance of a library per process, however it is reached, and tells two
apart by the address of their `souther_scope_open`, as the Go and Rust runtimes do: that is the
library the loader answered, and not the path or scope it was asked for, and two instances over one
library would be two stacks of runs over one arena. `Binding::load($library)` reads the
declarations copied beside the binding with `FFI::cdef`, and no others: they are part of the
binding, written with it, and another binding's would call the library as another model. Under
`ffi.enable=preload`, where a request cannot declare a library itself, a preload script hands
`FFI::load()` what `Binding::preloadHeader($scope, $library)` answers, which names the library on
the machine it is deployed to, and a request calls `Binding::preloaded($scope)`: the scope says
which library it is, and one reached by its scope and by its path is one instance. Loading again a
library the process holds costs one declaration, which is what tells the library apart.

Before any class of the binding is declared or calls the runtime, the binding reads
`Souther\Runtime\Binding::PROTOCOL`, the version of the runtime's surface, and refuses a runtime of
another (17 at present) with a `\LogicException` naming both. Every class of the binding is declared
inside a condition that compares `Binding::PROTOCOL` with the protocol the file was generated for,
and a file whose comparison fails throws instead: a class refused once is not declared, and reaching
it again is refused again, where a class at the top of a file would be declared when PHP compiled the
file, before any check in it ran. Each file compares for itself, so a file generated for another
protocol and left under the same namespace is refused whatever was declared before it.

The runtime then asks the library `souther_abi_generation()` and refuses one that answers another
generation than the one it calls, or none, with `UnsupportedGeneration`. A library that cannot be
declared, since declaring one resolves every function the declarations name and a library of
another generation lacks some, is asked through a declaration of that one function. It then asks
`souther_surface_fingerprint()`, the digest of the manifest and declarations the library was linked
beside, and refuses with `SurfaceMismatch` a library that answers another digest than the binding was
generated from: two libraries whose models name the same things in another order export the same
functions. The declarations the binding carries say the same digest, as the constants
`SOUTHER_SURFACE_0` to `SOUTHER_SURFACE_15` its generator appended, so a scope a preload script
declared by another binding's header is refused the same way, though the library is the binding's
own. A second binding loading a library already loaded is held to the digest the library said, as
the first was. A binding whose numbering of the library's statuses differs from the declarations it
loads, or from another binding's that loaded the same library first, is refused with a
`\LogicException`.

The arena is per thread, and a handle is PHP's, which a ZTS runtime such as FrankenPHP does not hand
from one thread to another; nothing here checks for one that was. A fiber is checked for: runs are one
stack, ended in the order they nest, so while a run is going on one fiber, another fiber can neither
start one nor use a value of it (`RunOnAnotherFiber`), a call made there finds no run of its own
(`OutsideAnyRun`), and one suspended in a run holds the library until it ends that run.
