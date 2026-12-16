package souther.bindings.php;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.BoundaryConformance;
import souther.bindings.testkit.BoundaryConformance.Answering;
import souther.bindings.testkit.BoundaryConformance.Handing;
import souther.bindings.testkit.BoundaryConformance.Pair;
import souther.bindings.testkit.BoundaryConformance.Reading;
import souther.bindings.testkit.BoundaryConformance.Value;
import souther.bindings.testkit.HostSuite;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP host answers what every binding answers at the boundary ({@link BoundaryConformance}),
 * each value written as a PHP literal raoh-php reads: an object a {@code stdClass}, so that a key
 * of digits stays a member's name and no object is a list, an array a list and a number an
 * {@code int}. An empty array is PHP's {@code []}, which raoh-php reads both as an array and as an
 * object, so the containers nested to the deepest hold one as their innermost.
 */
class APhpHostAnswersTheBoundaryConformanceTest {

    private static String php(Value value) {
        return switch (value) {
            case Value.Obj it when it.members().isEmpty() -> "new \\stdClass()";
            case Value.Obj it -> it.members().stream()
                    .map(member -> quoted(member.key()) + " => " + php(member.value()))
                    .collect(Collectors.joining(", ", "(object) [", "]"));
            case Value.Arr it -> it.elements().stream().map(APhpHostAnswersTheBoundaryConformanceTest::php)
                    .collect(Collectors.joining(", ", "[", "]"));
            case Value.Text it -> quoted(it.text());
            case Value.Whole it -> String.valueOf(it.number());
            case Value.Truth it -> String.valueOf(it.truth());
            case Value.Null it -> "null";
            case Value.Nested it -> "nested(" + it.levels() + ", " + php(it.inner()) + ")";
        };
    }

    /** {@code text} as a PHP double-quoted string, every character past ASCII escaped. */
    private static String quoted(String text) {
        StringBuilder quoted = new StringBuilder("\"");
        text.codePoints().forEach(it -> {
            if (it == '"' || it == '\\' || it == '$') {
                quoted.append('\\').appendCodePoint(it);
            } else if (it < 0x20 || it > 0x7e) {
                quoted.append("\\u{%x}".formatted(it));
            } else {
                quoted.appendCodePoint(it);
            }
        });
        return quoted.append('"').toString();
    }

    private static String pairs(List<Pair> pairs) {
        return pairs.stream().map(it -> "[" + quoted(it.key()) + ", " + it.value() + "]")
                .collect(Collectors.joining(", ", "[", "]"));
    }

    /** {@code behavior} as the class PHP calls it through. */
    private static String capitalized(String behavior) {
        return Character.toUpperCase(behavior.charAt(0)) + behavior.substring(1);
    }

    private static String host() {
        StringBuilder readings = new StringBuilder();
        for (Reading it : BoundaryConformance.READINGS) {
            String asked = it.asked().map(behavior -> " . ' asked ' . Behavior\\" + capitalized(behavior)
                    + "::call($v)").orElse("");
            readings.append("    echo ").append(quoted(it.name() + ": ")).append(", said(Declared\\")
                    .append(it.type()).append("::decoder()->decode(").append(php(it.value()))
                    .append("), fn ($v): string => Declared\\").append(it.type()).append("::encode($v)")
                    .append(asked).append("), \"\\n\";\n");
        }
        for (Handing it : BoundaryConformance.HANDINGS) {
            String called = switch (it.into()) {
                case TOTAL -> "Behavior\\Total::call(" + pairs(it.maps().getFirst()) + ")";
                case TOTALS -> "Behavior\\Totals::call(" + it.maps().stream()
                        .map(APhpHostAnswersTheBoundaryConformanceTest::pairs)
                        .collect(Collectors.joining(", ", "[", "]")) + ")";
                case HELD -> "Behavior\\Held::call(Declared\\Kept::new(" + (it.maps().isEmpty() ? "null"
                        : pairs(it.maps().getFirst())) + ")->getOrThrow())";
            };
            readings.append("    echo ").append(quoted(it.name() + ": ")).append(", outcome(fn () => ")
                    .append(called).append("), \"\\n\";\n");
        }
        StringBuilder answerings = new StringBuilder();
        for (Answering it : BoundaryConformance.ANSWERINGS) {
            answerings.append("echo ").append(quoted(it.name() + ": "))
                    .append(", $binding->run(fn (): string => outcome(fn () => Behavior\\Heavy::call(5)), ")
                    .append("weighing(").append(pairs(it.pairs())).append(", ").append(quoted(it.does().name()))
                    .append(")), \"\\n\";\n");
        }
        return """
                <?php
                declare(strict_types=1);

                require $argv[1] . '/vendor/autoload.php';
                require $argv[2] . '/autoload.php';

                use Acme\\Conforming\\Binding;
                use Acme\\Conforming\\Conform\\Behavior;
                use Acme\\Conforming\\Conform\\Data\\Declared;
                use Raoh\\Issue;
                use Raoh\\Result;
                use Souther\\Runtime\\DuplicateKey;
                use Souther\\Runtime\\ImplementationFailed;

                function said(Result $result, \\Closure $read): string {
                    return $result->fold(
                        fn (mixed $value): string => 'ok ' . $read($value),
                        fn ($issues): string => implode(' ', array_map(
                            fn (Issue $it): string => '[' . ($it->path->toJsonPointer() ?: '/') . ' ' . $it->code
                                . ($it->messageKey === $it->code ? '' : ' key=' . $it->messageKey) . ']',
                            $issues->toArray())));
                }

                function nested(int $levels, mixed $inner): mixed {
                    for ($at = 0; $at < $levels; $at++) {
                        $inner = [$inner];
                    }
                    return $inner;
                }

                final class ItsOwn extends \\RuntimeException {}

                function outcome(\\Closure $call): string {
                    try {
                        return 'answered ' . $call();
                    } catch (DuplicateKey $refused) {
                        return 'refused';
                    } catch (ItsOwn | ImplementationFailed $own) {
                        return "host's own";
                    }
                }

                /** @param list<array{0: string, 1: int}> $pairs */
                function weighing(array $pairs, string $does): mixed {
                    return Behavior\\Weighed::implement(fn (int $n): array => match ($does) {
                        'FAILS' => throw new ItsOwn('its own'),
                        'PASSES_ON' => throw new \\LogicException('total took ' . Behavior\\Total::call($pairs)),
                        default => $pairs,
                    });
                }

                $binding = Binding::load($argv[3]);

                $binding->run(function (): void {
                %s});
                %s
                echo 'then: ', $binding->run(fn (): string => outcome(fn () => Behavior\\Total::call(%s))), "\\n";
                """.formatted(readings, answerings, pairs(List.of(new Pair("a", 1))));
    }

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(host(), "Acme\\Conforming", BoundaryConformance.MODEL);

    @Test
    void aPhpHostAnswersWhatEveryBindingAnswers() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo(BoundaryConformance.ANSWERED);
    }
}
