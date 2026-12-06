package souther.bindings.php;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A model calls its own things what it likes. In a module's namespace there are the model's types
 * and nothing else, and a class of a value has the model's fields as its methods and nothing else
 * a model can name; what the binding generates is under {@code Behavior} and {@code Data}, which
 * no module, type or behavior of a model is called. So a type, a behavior, a field or a value
 * called what the binding calls something is written as the model says, with everything the
 * binding generates for it, and what is written for one declaration does not change with what
 * else is declared.
 */
class WhatTheBindingGeneratesTakesNoNameOfTheModelsTest {

    /**
     * Types called what the binding writes for a behavior, for a type and for a sum's kept case,
     * fields called what makes, reads, writes and holds a value, and behaviors called what the
     * class of a behavior offers and words PHP reserves. One case of {@code State} is a type the
     * module keeps, beside a type called what a kept case is made as.
     */
    private static final String NAMES = """
            module names exposing ( Behaviors, Injections, Kept, Implementation, Declared,
                                    StateCodec, Open, State, Line, lineOf, stateOf, call, bind,
                                    implement, new, list, values, examples, nul, viaPort%s )

            data Behaviors = Int
            data Injections = Int
            data Implementation = Int
            data Declared = Int
            data StateCodec = Int

            data Kept = Int
            data Hidden = Int
            data Open
            data State = Kept | Hidden | Open

            data Line = { of: Int, new: Int, decode: Int, decoder: Int, encode: Int,
                          nativeHandle: Int, handle: Int, call: Int, bind: Int }

            behavior lineOf : (n: Int) -> Line
            let lineOf (n) = Line { of = n, new = n + 1, decode = n + 2, decoder = n + 3,
                                    encode = n + 4, nativeHandle = n + 5, handle = n + 6,
                                    call = n + 7, bind = n + 8 }

            behavior stateOf : (n: Int) -> State
            let stateOf (n) = if n > 1 then Kept(n) else if n > 0 then Hidden(n) else Open

            behavior bound : (n: Int) -> Int

            example bound
                | "as it was handed" : (1) -> 1

            behavior call : (n: Int) -> Int
                depends on bound
            let call (n, bound) = bound(n) + 10

            behavior bind : (n: Int) -> Behaviors
            let bind (n) = Behaviors(n + 20)

            behavior implement : (v: Behaviors, i: Injections) -> Int
            let implement (v, i) = v.value + i.value

            behavior new : (n: Int) -> Implementation
            let new (n) = Implementation(n + 30)

            behavior list : (n: Int) -> Declared
            let list (n) = Declared(n + 40)

            behavior values : (n: Int) -> StateCodec
            let values (n) = StateCodec(n + 50)

            behavior examples : (n: Int) -> Int
            let examples (n) = n + 60

            behavior nul : (n: Int) -> Int
            let nul (n) = n + 80

            behavior lpt1 : (n: Int) -> Int

            example lpt1
                | "as it was handed" : (1) -> 1

            behavior viaPort : (n: Int) -> Int
                depends on lpt1
            let viaPort (n, lpt1) = lpt1(n) + 1
            %s""";

    /**
     * A module one part of whose name is a word PHP reserves, with types called what the binding
     * writes beside a module's types, published values called what the class of a behavior and
     * of a type offer, and a behavior called as a type of the other module is.
     */
    private static final String LIST = """
            module names.list exposing ( Values, Bound, Item, call, new, line )

            data Values = Int
            data Bound = Int
            data Item = { list: Values, bound: Bound }

            let call = Item { list = Values(7), bound = Bound(8) }

            let new: Int = 9

            behavior line : (n: Int) -> Int
            let line (n) = n + 70
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Naming\\Binding;
            use Acme\\Naming\\Names;
            use Acme\\Naming\\Names\\Behavior;
            use Acme\\Naming\\Names\\Data\\Declared;
            use Acme\\Naming\\Names\\List as Listed;

            final class Echoing extends Behavior\\Bound\\Behavior
            {
                public function apply(int $n): int
                {
                    return $n;
                }
            }

            final class Porting extends Behavior\\_Lpt1\\Behavior
            {
                public function apply(int $n): int
                {
                    return $n * 10;
                }
            }

            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                $line = Behavior\\LineOf::call(1);
                echo "fields: ", implode(' ', [$line->of(), $line->new(), $line->decode(),
                    $line->decoder(), $line->encode(), $line->nativeHandle(), $line->handle(),
                    $line->call(), $line->bind()]), "\\n";
                $made = Declared\\Line::new(of: 9, new: 8, decode: 7, decoder: 6, encode: 5,
                    nativeHandle: 4, handle: 3, call: 2, bind: 1)->getOrThrow();
                echo "made: ", Declared\\Line::encode($made), "\\n";
                echo "read: ", Declared\\Line::decode(Declared\\Line::encode($line))->getOrThrow()->bind(),
                    " ", Declared\\Line::decoder()->decode(['of' => 1, 'new' => 2, 'decode' => 3,
                        'decoder' => 4, 'encode' => 5, 'nativeHandle' => 6, 'handle' => 7,
                        'call' => 8, 'bind' => 9])->getOrThrow()->decoder(), "\\n";

                foreach ([2, 1, 0] as $n) {
                    $state = Behavior\\StateOf::call($n);
                    echo "state: ", match (true) {
                        $state instanceof Names\\Kept => 'the type called Kept ' . $state->value(),
                        $state instanceof Declared\\State\\Kept => 'kept by the model',
                        $state instanceof Names\\Open => 'open',
                    }, ", a state ", var_export($state instanceof Names\\State, true), "\\n";
                }
                echo "state read: ", Declared\\State::decode('{"type":"Kept","value":5}')
                    ->getOrThrow()::class, "\\n";

                echo "types: ", Behavior\\Bind::call(1)->value(), " ",
                    Behavior\\_New::call(1)->value(), " ", Behavior\\_List::call(1)->value(), " ",
                    Behavior\\Values::call(1)->value(), " ", Behavior\\Examples::call(1), " ",
                    Behavior\\Implement::call(Declared\\Behaviors::new(2)->getOrThrow(),
                        Declared\\Injections::new(3)->getOrThrow()), " ",
                    Declared\\Implementation::new(4)->getOrThrow()->value(), " ",
                    Declared\\Declared::new(5)->getOrThrow()->value(), " ",
                    Declared\\StateCodec::new(6)->getOrThrow()->value(), "\\n";

                $item = Listed\\Data\\Values::call();
                echo "a module called list: ", $item->list()->value(), " ", $item->bound()->value(),
                    " ", Listed\\Data\\Values::new(), " ",
                    Listed\\Data\\Declared\\Values::new(4)->getOrThrow()->value(), " ",
                    Listed\\Data\\Declared\\Bound::new(5)->getOrThrow()->value(), " ",
                    Listed\\Behavior\\Line::call(1), "\\n";

                echo "devices: ", Behavior\\_Nul::call(1), " ",
                    Behavior\\ViaPort::bind(new Porting())->call(2), "\\n";

                $call = Behavior\\Call::bind(new Echoing());
                echo "bound: ", $call::class, " ", $call->call(1), " ", $call(2), "\\n";
                foreach (Behavior\\Bound\\Behavior::examples() as $key => [$row]) {
                    echo "row: ", $key, ", ",
                        Behavior\\Bound\\Behavior::evaluate(new Echoing(), $row)::class, "\\n";
                }
            });

            $doubling = Behavior\\Bound::implement(fn (int $n): int => $n * 2);
            echo "implemented: ", $doubling::class, " ",
                $binding->run(fn (): int => Behavior\\Call::call(1), $doubling), "\\n";
            """;

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(HOST, "Acme\\Naming", NAMES.formatted("", ""), LIST);

    @Test
    void whatAModelCallsItsOwnIsWrittenAsItSays() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo("""
                fields: 1 2 3 4 5 6 7 8 9
                made: {"of":9,"new":8,"decode":7,"decoder":6,"encode":5,"nativeHandle":4,"handle":3,"call":2,"bind":1}
                read: 9 4
                state: the type called Kept 2, a state true
                state: kept by the model, a state true
                state: open, a state true
                state read: Acme\\Naming\\Names\\Kept
                types: 21 31 41 51 61 5 4 5 6
                a module called list: 7 8 9 4 5 71
                devices: 81 21
                bound: Acme\\Naming\\Names\\Behavior\\Call\\Bound 11 12
                row: as it was handed, Souther\\Runtime\\RowKept
                implemented: Acme\\Naming\\Names\\Behavior\\Bound\\Implementation 12
                """);
    }

    /**
     * In a module's namespace are the model's types and no other class, and under it the two
     * namespaces of what is generated and the module whose name goes on from it.
     */
    @Test
    void aModulesNamespaceHoldsItsTypesAndNothingElse(@TempDir Path into) throws Exception {
        Generated binding = LibraryBinding.generated(SoutherBindingTest.compile(
                into.resolve("native"), NAMES.formatted("", ""), LIST), into.resolve("php"), "Acme");

        try (var held = Files.list(binding.root().resolve("Names"))) {
            assertThat(held.map(it -> it.getFileName().toString())).containsExactlyInAnyOrder(
                    "Behaviors.php", "Injections.php", "Implementation.php", "Declared.php",
                    "StateCodec.php", "Kept.php", "Open.php", "State.php", "Line.php",
                    "Behavior", "Data", "List");
        }
        try (var held = Files.list(binding.root().resolve("Names").resolve("List"))) {
            assertThat(held.map(it -> it.getFileName().toString())).containsExactlyInAnyOrder(
                    "Values.php", "Bound.php", "Item.php", "Behavior", "Data");
        }
    }

    /**
     * What is written for a declaration is of that declaration alone: every class file of a
     * binding is the same, byte for byte, in the binding of a model that declares a type and a
     * behavior more. The binding's own class is the one file that lists every behavior, and is
     * not held to this.
     */
    @Test
    void whatIsWrittenForADeclarationDoesNotChangeWithWhatElseIsDeclared(@TempDir Path into)
            throws Exception {
        Map<String, String> alone = classes(LibraryBinding.generated(SoutherBindingTest.compile(
                into.resolve("alone"), NAMES.formatted("", ""), LIST), into.resolve("binding"),
                "Acme"));
        Map<String, String> among = classes(LibraryBinding.generated(SoutherBindingTest.compile(
                into.resolve("among"), NAMES.formatted(", Added, addedOf", """

                        data Added = Int

                        behavior addedOf : (n: Int) -> Added
                        let addedOf (n) = Added(n)
                        """), LIST), into.resolve("more"), "Acme"));

        assertThat(alone).containsKeys("Names/Line.php", "Names/Data/Declared/Line.php",
                "Names/Data/Declared/State/Kept.php", "Names/Behavior/Call.php",
                "Names/Behavior/Call/Bound.php", "Names/Behavior/Bound/Behavior.php",
                "Names/List/Data/Values.php", "autoload.php");
        assertThat(among).containsAllEntriesOf(alone)
                .containsKeys("Names/Added.php", "Names/Data/Declared/Added.php",
                        "Names/Behavior/AddedOf.php");
        assertThat(among).hasSize(alone.size() + 3);
    }

    /** Each PHP file of {@code binding} but the binding's own class, by its place, as it is written. */
    private static Map<String, String> classes(Generated binding) throws IOException {
        Map<String, String> classes = new TreeMap<>();
        for (Path file : binding.files()) {
            String place = binding.root().relativize(file).toString();
            if (place.endsWith(".php") && !place.equals("Binding.php")) {
                classes.put(place, Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        return classes;
    }
}
