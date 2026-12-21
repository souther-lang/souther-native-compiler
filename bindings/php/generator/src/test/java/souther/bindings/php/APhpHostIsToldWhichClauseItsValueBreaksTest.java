package souther.bindings.php;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A value a PHP host builds with {@code of} and a clause refuses comes back as the issue the type's
 * {@code decode} answers for the same value: the constraint a clause is, with what Raoh's own
 * constraint says of it, or the type and the clause. So which rule the value broke reaches a host
 * whichever way it built the value, and of a type with two clauses it says which.
 */
class APhpHostIsToldWhichClauseItsValueBreaksTest {

    private static final String MEMBERS = """
            module members exposing ( MemberId, Title, Line )

            data MemberId = String
                invariant shaped = String.matches("M[0-9]{5}", value)

            data Title = String
                invariant named = String.length(String.trim(value)) >= 1

            data Line = { quantity: Int, price: Int }
                invariant counted = quantity >= 1
                invariant priced = price >= 0
            """;

    private static final String HOST = """
            <?php
            declare(strict_types=1);

            require $argv[1] . '/vendor/autoload.php';
            require $argv[2] . '/autoload.php';

            use Acme\\Shop\\Binding;
            use Acme\\Shop\\Members\\Data\\Declared\\Line;
            use Acme\\Shop\\Members\\Data\\Declared\\MemberId;
            use Acme\\Shop\\Members\\Data\\Declared\\Title;
            use Raoh\\Issue;
            use Raoh\\Result;

            function said(Result $result): string {
                return $result->fold(
                    fn (mixed $value): string => 'not refused',
                    fn ($issues): string => implode(' ', array_map(
                        function (Issue $it): string {
                            $meta = $it->meta;
                            ksort($meta, SORT_STRING);
                            $entries = [];
                            foreach ($meta as $name => $value) {
                                $entries[] = $name . '=' . $value;
                            }
                            return '[' . $it->path->toJsonPointer() . ' ' . $it->code . ' '
                                . implode(' ', $entries) . ']';
                        },
                        $issues->toArray())));
            }

            function compared(string $what, Result $built, Result $read): void {
                echo $what, ': ', said($built), ' ', said($built) === said($read) ? 'true' : 'false',
                    "\\n";
            }

            Binding::load($argv[3])->run(function (): void {
                compared('shaped', MemberId::new('x1'), MemberId::decode('"x1"'));
                compared('named', Title::new('  '), Title::decode('"  "'));
                compared('counted', Line::new(0, 1), Line::decode('{"quantity":0,"price":1}'));
                compared('priced', Line::new(1, -1), Line::decode('{"quantity":1,"price":-1}'));
                echo 'held: ', MemberId::encode(MemberId::new('M12345')->getOrThrow()), "\\n";
            });
            """;

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(HOST, "Acme\\Shop", MEMBERS);

    @Test
    void aConstructionIsRefusedWithTheIssueItsDecoderAnswers() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                shaped: [ invalid_format pattern=M[0-9]{5}] true
                named: [ invariant_violation clause=named module=members type=Title] true
                counted: [ invariant_violation clause=counted module=members type=Line] true
                priced: [ invariant_violation clause=priced module=members type=Line] true
                held: "M12345"
                """);
    }
}
