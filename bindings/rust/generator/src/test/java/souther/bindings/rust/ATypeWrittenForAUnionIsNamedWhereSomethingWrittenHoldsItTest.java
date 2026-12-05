package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.NotBindable;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The enum written for a union no declaration names is named by the generator, after the union's
 * members. A behavior answering the union is called through that enum and nothing else, so where
 * the name is a type's the binding is refused, saying both, and never written with the behavior
 * left out. The name is asked for where something the binding writes holds the union: a union
 * only a behavior out of a host's reach answers has no enum and takes no name. A behavior's type
 * that only adds to what a host can do gives way to the enum, whichever the generator comes to
 * first.
 */
class ATypeWrittenForAUnionIsNamedWhereSomethingWrittenHoldsItTest {

    @Test
    void aBehaviorAnsweringAUnionIsNotLeftOutByTheEnumsName(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Owed, Settled, OwedOrSettled, charge )

                data Owed = Int
                data Settled
                data OwedOrSettled = Bool

                behavior charge : (paid: Int) -> Owed | Settled
                let charge (paid) = if paid > 0 then Settled else Owed(paid)
                """);

        assertThatThrownBy(() -> RustHost.generated(library, into.resolve("called"), "m-binding"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("the union `m.Owed | m.Settled`")
                .hasMessageContaining("type `m.OwedOrSettled`")
                .hasMessageContaining("`OwedOrSettled`");

        assertThat(written(RustHost.generated(library.withNoCallTo("m", "charge"),
                into.resolve("binding"), "m-binding")))
                .doesNotContain("pub fn charge<", "pub enum OwedOrSettled");
    }

    @Test
    void aBehaviorsTypeThatOnlyAddsGivesWayToTheEnum(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Owed, Settled, owedOrSettled, charge )

                data Owed = Int
                data Settled

                behavior owedOrSettled : (paid: Int) -> Int
                let owedOrSettled (paid) = paid

                behavior charge : (paid: Int) -> Owed | Settled
                let charge (paid) = if paid > 0 then Settled else Owed(paid)
                """);

        assertThat(written(RustHost.generated(library, into.resolve("binding"), "m-binding")))
                .contains("pub enum OwedOrSettled", "pub fn charge<", "pub fn owedOrSettled<")
                .doesNotContain("pub struct OwedOrSettled");
    }

    /**
     * A union belongs to the module that says it, so what one module's enum would be called is
     * held to that module's names alone. Here {@code a.first} answers the union and is out of a
     * host's reach, since what it requires has no call, and {@code a} has a type of the enum's
     * name: {@code b.second}, answering the same union, is written with an enum of {@code b}'s.
     */
    @Test
    void aModuleOutOfReachSaysNothingOfAnotherModulesEnum(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module t exposing ( Owed, Settled )

                data Owed = Int
                data Settled
                """, """
                module a exposing ( OwedOrSettled, inner, first )

                import t ( Owed, Settled )

                data OwedOrSettled = Bool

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
                .contains("pub enum OwedOrSettled", "pub fn second<");
        assertThat(Files.readString(generated.root().resolve("src/a/mod.rs")))
                .doesNotContain("pub enum OwedOrSettled", "First");
    }

    /**
     * A union first held by what is written inside a block, the call of a behavior bound to what
     * it requires, has its enum written as an item of the module all the same.
     */
    @Test
    void theEnumIsAnItemOfTheModuleWhereverItsFirstHolderIsWritten(@TempDir Path into)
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

        String before = written.substring(0, written.indexOf("pub enum OwedOrSettled"));
        assertThat(before.chars().filter(it -> it == '{').count())
                .as("the blocks open where the enum is written")
                .isEqualTo(before.chars().filter(it -> it == '}').count());
    }

    /**
     * Which case a value of a sum is, is told through a variant for each case and nothing else: a
     * case whose variant is the one a case the model keeps is told as refuses the binding.
     */
    @Test
    void aSumsCasesAreNotLeftUntoldByAVariantsName(@TempDir Path into) throws Exception {
        TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
                module m exposing ( Kept, Outcome, pick )

                data Kept = Int
                data Hidden = Bool
                data Outcome = Kept | Hidden

                behavior pick : (n: Int) -> Outcome
                let pick (n) = if n > 0 then Kept(n) else Hidden(true)
                """);

        assertThatThrownBy(() -> RustHost.generated(library, into.resolve("binding"), "m-binding"))
                .isInstanceOf(NotBindable.class)
                .hasMessageContaining("`m.Outcome`")
                .hasMessageContaining("`Kept`");
    }

    private static String written(Generated generated) throws IOException {
        StringBuilder written = new StringBuilder();
        for (Path file : generated.files()) {
            written.append(Files.readString(file));
        }
        return written.toString();
    }
}
