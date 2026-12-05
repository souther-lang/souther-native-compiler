package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A model names its types, fields, behaviors and modules what the binding and Rust name their own,
 * and the crate is written all the same, with every name of the model's where the model put it.
 *
 * <p>A module of the crate that holds a name of the model's holds nothing else that resolves a
 * name: what is generated is in modules the model cannot name ({@code behavior}, {@code data}), or
 * begins with an underscore, which no name of a model's does. So a type called {@code Result} is
 * not the one a signature of the binding's means, a module called {@code std} is not the one the
 * crate reads the standard library through, and a field is read by its name whatever a value of
 * the binding's does under that name.
 */
class WhatTheBindingGeneratesTakesNoNameOfTheModelsTest {

    /**
     * Types called what Rust's prelude and the binding's places call theirs, fields called what
     * the binding does with a value and what its functions call their own parameters, and
     * behaviors called the functions of a behavior's place and two of Rust's keywords.
     */
    private static final String NAMES = """
            module names exposing ( Order, Result, Send, Vec, Box, From, Type, Case, Bound,
                                    Behavior, Implementation, Kept, Paid, Tri, call, bind,
                                    implement, examples, impl, loop, Text, textOf )

            data Order = { new: Int, decode: Int, encode: Int, which: Int, into: Int, held: Int,
                           library: Int, run: Int, given0: Int, answer0: Int, value: Int, len: Int }
            data Text = { to_string: String, next: Int }
            data Result = Int
            data Send = Int
            data Vec = Int
            data Box = Int
            data From = Int
            data Type = Int
            data Case = Int
            data Bound = Int
            data Behavior = Int
            data Implementation = Int

            data Kept = Int
            data Hidden = Int
            data Paid
            data Tri = Kept | Hidden | Paid

            behavior pick : (run: Int) -> Int

            behavior call : (library: Int, answer0: Int) -> Result
                depends on pick
            let call (library, answer0, pick) = Result(pick(library) + answer0)

            behavior bind : (requirements: Int) -> Send
            let bind (requirements) = Send(requirements)

            behavior implement : (n: Int) -> Order
            let implement (n) = Order { new = n, decode = n + 1, encode = n + 2, which = n + 3,
                                        into = n + 4, held = n + 5, library = n + 6, run = n + 7,
                                        given0 = n + 8, answer0 = n + 9, value = n + 10, len = n + 11 }

            behavior textOf : (n: Int) -> Text
            let textOf (n) = Text { to_string = "text", next = n }

            behavior examples : (n: Int) -> Tri
            let examples (n) = if n > 1 then Kept(n) else if n > 0 then Hidden(n) else Paid

            behavior impl : (n: Int) -> Type
            let impl (n) = Type(n)

            behavior loop : (n: Int) -> Case
            let loop (n) = Case(n)
            """;

    /** A top module and a module under it called what the crate reads Rust's own libraries by. */
    private static final String STD = """
            module std exposing ( Vec, len )

            data Vec = Int

            behavior len : (n: Int) -> Vec
            let len (n) = Vec(n)
            """;

    private static final String CORE = """
            module std.core exposing ( Box, boxed )

            data Box = Int

            behavior boxed : (n: Int) -> Box
            let boxed (n) = Box(n)
            """;

    private static final String HOST = """
            use hostile::names::behavior::{bind, call, examples, implement, pick};
            use hostile::names::data::declared::{Order, Tri};
            use hostile::{HostError, Library, Run};

            struct Doubled;

            impl pick::Behavior for Doubled {
                fn apply<'run>(&self, _run: &mut Run<'run>, n: i64) -> Result<i64, HostError> {
                    Ok(n * 2)
                }
            }

            fn main() {
                let path = std::env::args().nth(1).expect("the library's path");
                // SAFETY: the library the binding was generated from.
                let library = unsafe { Library::load(&path) }.expect("the library loads");
                let picked = pick::implement(&library, Doubled);
                let called = call::bind(&library, &picked);
                library
                    .run(|run| {
                        let result: hostile::names::Result<'_> = called.call(run, 3, 1).unwrap();
                        println!("call: {}", result.value());
                        let sent: hostile::names::Send<'_> = bind::call(run, 4).unwrap();
                        println!("bind: {}", sent.value());
                        let order: hostile::names::Order<'_> = implement::call(run, 10).unwrap();
                        println!(
                            "order: {} {} {} {} {} {} {} {} {} {} {} {}",
                            order.new(),
                            order.decode(),
                            order.encode(),
                            order.which(),
                            // A method of every value's that takes the value itself is what Rust
                            // finds first under this name, so the field is read by its path.
                            hostile::names::Order::into(&order),
                            order.held(),
                            order.library(),
                            order.run(),
                            order.given0(),
                            order.answer0(),
                            order.value(),
                            order.len()
                        );
                        let made = Order::new(run, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
                            .unwrap()
                            .into_result()
                            .unwrap();
                        println!("made: {} {}", made.new(), made.value());
                        println!("encoded: {}", Order::encode(&made));
                        for n in [0, 1, 2] {
                            let tri = examples::call(run, n).unwrap();
                            match Tri::which(&tri) {
                                Tri::Case::Paid(_) => println!("tri: paid"),
                                Tri::Case::Kept(kept) => {
                                    let kept: hostile::names::Kept<'_> = kept;
                                    println!("tri: the type called Kept {}", kept.value());
                                }
                                Tri::Case::_Kept(_) => println!("tri: kept by the model"),
                            }
                        }
                        let text = hostile::names::behavior::textOf::call(run, 9).unwrap();
                        println!("text: {} {}", text.to_string(), text.next());
                        let typed: hostile::names::Type<'_> =
                            hostile::names::behavior::r#impl::call(run, 5).unwrap();
                        println!("impl: {}", typed.value());
                        let cased: hostile::names::Case<'_> =
                            hostile::names::behavior::r#loop::call(run, 6).unwrap();
                        println!("loop: {}", cased.value());
                        let vec: hostile::std::Vec<'_> =
                            hostile::std::behavior::len::call(run, 7).unwrap();
                        println!("std: {}", vec.value());
                        let boxed: hostile::std::core::Box<'_> =
                            hostile::std::core::behavior::boxed::call(run, 8).unwrap();
                        println!("std.core: {}", boxed.value());
                    })
                    .unwrap();
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            RustHost.HOSTS.scenario(HOST, "hostile", NAMES, STD, CORE);

    @Test
    void aHostReachesEveryNameOfTheModelsBesideWhatIsGenerated() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                call: 7
                bind: 4
                order: 10 11 12 13 14 15 16 17 18 19 20 21
                made: 1 11
                encoded: {"new":1,"decode":2,"encode":3,"which":4,"into":5,"held":6,"library":7,"run":8,"given0":9,"answer0":10,"value":11,"len":12}
                tri: paid
                tri: kept by the model
                tri: the type called Kept 2
                text: text 9
                impl: 5
                loop: 6
                std: 7
                std.core: 8
                """);
    }

    /**
     * What is written for a declaration says nothing of what else the model declares: a model that
     * adds a module leaves the file of every other module as it was, and adds to the file of the
     * module it is under the one line that names it.
     */
    @Test
    void addingToAModelLeavesWhatWasWrittenForTheRestAsItWas(@TempDir Path into) throws Exception {
        // One library is built: the model before is the same one without the module added.
        BindingInput after =
                SoutherBindingTest.compile(into.resolve("after"), NAMES, STD, CORE).bindingInput();
        BindingInput before = TestLibrary.restated(after, modules -> modules.stream()
                .filter(it -> !it.name().equals("std.core")).toList());

        Generated first = RustHost.generated(before, into.resolve("first"), "hostile");
        Generated second = RustHost.generated(after, into.resolve("second"), "hostile");

        Path names = Path.of("src", "names", "mod.rs");
        assertThat(first.root().resolve(names)).exists();
        assertThat(Files.readString(second.root().resolve(names)))
                .as("the module nothing was added to")
                .isEqualTo(Files.readString(first.root().resolve(names)));
        Path std = Path.of("src", "std", "mod.rs");
        String added = "pub mod core;\n";
        assertThat(Files.readString(second.root().resolve(std)).replace(added, ""))
                .as("the module a module was added under, but for the line that names it")
                .isEqualTo(Files.readString(first.root().resolve(std)));
        assertThat(Files.readString(second.root().resolve(std))).contains(added);
    }
}
