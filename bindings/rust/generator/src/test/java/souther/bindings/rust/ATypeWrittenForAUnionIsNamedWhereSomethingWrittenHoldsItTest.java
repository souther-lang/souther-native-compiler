package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The enum written for a union no declaration names is named by the generator, from the union's
 * members, among the shapes of the module that says the union ({@code data::shape}), where no type
 * of the model's is, and a behavior answering it offers it as its {@code Result}: a type of the
 * model's called what the members come to is written beside it. The enum is written where
 * something the binding writes holds the union: a union only a behavior out of a host's reach
 * answers has none.
 *
 * <p>Which case a value of a sum is, is told through a variant for each case, and a case the model
 * does not publish through a variant no case can be called.
 */
class ATypeWrittenForAUnionIsNamedWhereSomethingWrittenHoldsItTest {

    @Test
    void aTypeCalledWhatAUnionIsCalledIsWrittenBesideIt(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Owed, Settled, OneOf2_4Owed_7Settled, charge )

                data Owed = Int
                data Settled
                data OneOf2_4Owed_7Settled = Bool

                behavior charge : (paid: Int) -> Owed | Settled
                let charge (paid) = if paid > 0 then Settled else Owed(paid)
                """);

        String called = written(RustHost.generated(library, into.resolve("called"), "m-binding"));

        assertThat(called)
                .contains("pub use self::data::declared::OneOf2_4Owed_7Settled::Type"
                                + " as OneOf2_4Owed_7Settled;",
                        "        pub mod OneOf2_4Owed_7Settled {",
                        "pub type Result<'run> = crate::m::data::shape::OneOf2_4Owed_7Settled<'run>;",
                        "pub fn call<'run>(")
                .containsOnlyOnce("        pub enum OneOf2_4Owed_7Settled<'run> {");

        assertThat(written(RustHost.generated(library.withNoCallTo("m", "charge"),
                into.resolve("binding"), "m-binding")))
                .contains("        pub mod OneOf2_4Owed_7Settled {")
                .doesNotContain("pub fn call<", "pub enum OneOf2_4Owed_7Settled", "pub mod shape",
                        "pub mod behavior");
    }

    /**
     * A union belongs to the module that says it. Here {@code a.first} answers the union and is
     * out of a host's reach, since what it requires has no call, so {@code a} has no enum:
     * {@code b.second}, answering the same union, is written with an enum of {@code b}'s.
     */
    @Test
    void aModuleOutOfReachSaysNothingOfAnotherModulesEnum(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module t exposing ( Owed, Settled )

                data Owed = Int
                data Settled
                """, """
                module a exposing ( inner, first )

                import t ( Owed, Settled )

                behavior rate : (paid: Int) -> Int

                behavior inner : (paid: Int) -> Int
                    depends on rate
                let inner (paid, rate) = rate(paid)

                behavior first : (paid: Int) -> Owed | Settled
                    depends on inner
                let first (paid, inner) = if inner(paid) > 0 then Settled else Owed(paid)
                """, """
                module b exposing ( second )

                import t ( Owed, Settled )

                behavior second : (paid: Int) -> Owed | Settled
                let second (paid) = if paid > 0 then Settled else Owed(paid)
                """);

        Generated generated = RustHost.generated(library.withNoCallTo("a", "inner"),
                into.resolve("binding"), "m-binding");

        assertThat(Files.readString(generated.root().resolve("src/b/mod.rs")))
                .contains("        pub enum OneOf2_In1_1t_4Owed_In1_1t_7Settled<'run> {",
                        "    pub mod second {", "pub fn call<'run>(");
        assertThat(Files.readString(generated.root().resolve("src/a/mod.rs")))
                .doesNotContain("pub enum OneOf2", "pub mod first", "pub mod shape");
    }

    /**
     * A union first held by the call of a behavior bound to what it requires has its enum written
     * among the module's shapes all the same, and the behavior's place calls it {@code Result}.
     */
    @Test
    void theEnumIsAmongTheModulesShapesWhereverItsFirstHolderIsWritten(@TempDir Path into)
            throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Owed, Settled, charge )

                data Owed = Int
                data Settled

                behavior rate : (paid: Int) -> Int

                behavior charge : (paid: Int) -> Owed | Settled
                    depends on rate
                let charge (paid, rate) = if rate(paid) > 0 then Settled else Owed(paid)
                """);

        String written = written(RustHost.generated(library, into.resolve("binding"), "m-binding"));

        String shape = written.substring(written.indexOf("\n    pub mod shape {"));
        assertThat(shape).contains("\n        pub enum OneOf2_4Owed_7Settled<'run> {");
        String charge = written.substring(written.indexOf("\n    pub mod charge {"),
                written.indexOf("\npub mod data {"));
        assertThat(charge)
                .contains("pub type Result<'run> = crate::m::data::shape::OneOf2_4Owed_7Settled<'run>;",
                        "pub struct Bound<'a> {")
                .doesNotContain("pub enum");
    }

    /**
     * A case the model does not publish is told as a variant no type's name is, so a case called
     * {@code Kept} is told beside it.
     */
    @Test
    void aCaseTheModelKeepsIsToldBesideACaseOfAnyName(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Kept, Outcome, pick )

                data Kept = Int
                data Hidden = Bool
                data Outcome = Kept | Hidden

                behavior pick : (n: Int) -> Outcome
                let pick (n) = if n > 0 then Kept(n) else Hidden(true)
                """);

        assertThat(written(RustHost.generated(library, into.resolve("binding"), "m-binding")))
                .contains("""
                                    pub enum Case<'run> {
                                        Kept(crate::m::Kept<'run>),
                                        /// A case the model does not publish, as the value of `m.Outcome` it is.
                                        _Kept(crate::m::Outcome<'run>),
                                    }
                        """);
    }

    private static String written(Generated generated) throws IOException {
        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        return written.toString();
    }
}
