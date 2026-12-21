package souther.bindings.php;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP host hands the library a set as a PHP list of its members, and a map as a PHP list of its
 * entries, each a list of its key and its value, and is handed each back the same way: what a
 * behavior takes and answers, a field it builds a value with and reads back, and what a behavior
 * the host implements answers.
 *
 * <p>The library makes a set of what it is handed, so two members that are one are one. A map
 * handed over under two keys that are one is refused with {@code DuplicateKey}, whether it is an
 * argument, a field a value is built with or what an implementation returns, and the run goes on.
 * The order a set or a map is handed back in is no order the language says anything of, so the
 * host sorts what it prints; what the value is written as at a boundary is in the order the
 * language fixes.
 */
class APhpHostHandsOverAndReadsBackASetAndAMapTest {

    private static final String TALLY = """
            module tally exposing ( Tally, sized, counted, total, tallied, asked, heavy )

            data Tally = { tags: Set<String>, counts: Map<String, Int> }

            behavior sized : (s: Set<Int>) -> Int
            let sized (s) = Set.size(s)

            behavior counted : (words: List<String>) -> Map<String, Int>
            let counted (words) =
                List.fold((acc, w) -> Map.updateOrInsert(w, 1, n -> n + 1, acc), Map.empty, words)

            behavior total : (m: Map<String, Int>) -> Int
            let total (m) = Map.fold((acc, k, v) -> acc + v, 0, m)

            behavior tallied : (t: Tally) -> Int
            let tallied (t) = Set.size(t.tags) * 100 + Map.size(t.counts)

            behavior drawn : (n: Int) -> Set<Int>

            behavior asked : (n: Int) -> Int
                depends on drawn
            let asked (n, drawn) = Set.size(drawn(n))

            behavior weighed : (n: Int) -> Map<String, Int>

            behavior heavy : (n: Int) -> Int
                depends on weighed
            let heavy (n, weighed) = Map.size(weighed(n))
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Tallying\\Binding;
            use Acme\\Tallying\\Tally\\Behavior;
            use Acme\\Tallying\\Tally\\Data\\Declared;
            use Souther\\Runtime\\DuplicateKey;

            function refused(\\Closure $call): string {
                try {
                    return 'answered ' . $call();
                } catch (DuplicateKey $refused) {
                    return 'refused';
                }
            }

            /** @param list<string|int> $members */
            function sorted(array $members): string {
                sort($members);
                return implode(',', $members);
            }

            /** @param list<array{0: string, 1: int}> $entries */
            function entries(array $entries): string {
                usort($entries, fn ($a, $b) => strcmp($a[0], $b[0]));
                return implode(',', array_map(fn ($it) => $it[0] . '=' . $it[1], $entries));
            }

            $binding = Binding::load($argv[3]);

            $binding->run(function (): void {
                echo "sized: ", Behavior\\Sized::call([3, 1, 3, 2]), "\\n";
                echo "counted: ", entries(Behavior\\Counted::call(['b', 'a', 'b'])), "\\n";
                echo "total: ", Behavior\\Total::call([['a', 1], ['b', 2], ['c', 4]]), "\\n";
                echo "total of a key twice: ", refused(fn () => Behavior\\Total::call([['a', 1], ['b', 2], ['a', 5]])), "\\n";
                echo "built with a key twice: ", refused(fn () => Declared\\Tally::new([], [['k', 1], ['k', 2]])->isOk()), "\\n";
                $tally = Declared\\Tally::new(['y', 'x', 'y'], [['k', 1], ['j', 2]])->getOrThrow();
                echo "tags: ", sorted($tally->tags()), "\\n";
                echo "counts: ", entries($tally->counts()), "\\n";
                echo "tallied: ", Behavior\\Tallied::call($tally), "\\n";
                echo "written: ", Declared\\Tally::encode($tally), "\\n";
                echo "read: ", sorted(Declared\\Tally::decode(Declared\\Tally::encode($tally))->getOrThrow()->tags()), "\\n";
            });

            $drawing = Behavior\\Drawn::implement(fn (int $n): array => [$n, 1, $n, 2]);
            echo "asked: ", $binding->run(fn (): int => Behavior\\Asked::call(5), $drawing), "\\n";

            $weighing = Behavior\\Weighed::implement(fn (int $n): array => [['a', $n], ['b', 1]]);
            echo "heavy: ", $binding->run(fn (): int => Behavior\\Heavy::call(5), $weighing), "\\n";
            $twice = Behavior\\Weighed::implement(fn (int $n): array => [['a', $n], ['a', 1]]);
            echo "heavy of a key twice: ", $binding->run(function (): string {
                $said = refused(fn () => Behavior\\Heavy::call(5));
                return $said . ', then ' . Behavior\\Sized::call([1, 2]);
            }, $twice), "\\n";
            """;

    private static final String ANSWERED = """
            sized: 3
            counted: a=1,b=2
            total: 7
            total of a key twice: refused
            built with a key twice: refused
            tags: x,y
            counts: j=2,k=1
            tallied: 202
            written: {"tags":["x","y"],"counts":{"j":2,"k":1}}
            read: x,y
            asked: 3
            heavy: 2
            heavy of a key twice: refused, then 2
            """;

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(HOST, "Acme\\Tallying", TALLY);

    @Test
    void aSetAndAMapCrossAsListsOfWhatTheyHold() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo(ANSWERED);
    }
}
