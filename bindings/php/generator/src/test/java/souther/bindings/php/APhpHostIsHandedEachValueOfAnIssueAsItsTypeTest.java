package souther.bindings.php;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;
import souther.nativecode.IssueMetaContract;

import java.util.StringJoiner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A PHP host is handed each value of an issue's metadata as a value of the type raoh-php holds it
 * as, as the JVM's decoder holds it: what the host reads off its {@code Raoh\Issue} is held to what
 * the JVM answers ({@link IssueMetaContract}), and holds a value of every type the library writes.
 * The library writing each value as its type is held elsewhere; this is the other half, the runtime
 * making it a PHP value, where a type it did not keep would be lost to the host.
 */
class APhpHostIsHandedEachValueOfAnIssueAsItsTypeTest {

    private static String host() {
        StringJoiner rows = new StringJoiner("\n");
        StringJoiner rendered = new StringJoiner("\n");
        for (IssueMetaContract.Row row : IssueMetaContract.ROWS) {
            String reader = row.type() + (IssueMetaContract.SUMS.contains(row.type()) ? "Codec" : "");
            rows.add("    $out[] = '%s: ' . said(from_json(\\Acme\\Issues\\Meta\\%s::decoder())->decode('%s'));"
                    .formatted(row.label(), reader, row.document()));
            rendered.add("    $out[] = '%s: ' . render(from_json(\\Acme\\Issues\\Meta\\%s::decoder())->decode('%s'));"
                    .formatted(row.label(), reader, row.document()));
        }
        return """
                <?php
                declare(strict_types=1);

                require $argv[1] . '/vendor/autoload.php';
                require $argv[2] . '/autoload.php';

                use Acme\\Issues\\Binding;
                use Raoh\\Issue;
                use Raoh\\Result;
                use Raoh\\Value\\Decimal;
                use Raoh\\Value\\Temporal\\Instant;
                use Raoh\\Value\\Temporal\\LocalDate;
                use Raoh\\Value\\Temporal\\LocalDateTime;
                use Raoh\\Value\\Temporal\\LocalTime;

                use function Raoh\\Boundary\\Json\\from_json;

                function written(mixed $value): string {
                    return match (true) {
                        is_int($value) => 'int:' . $value,
                        $value instanceof Decimal => 'decimal:' . $value,
                        is_string($value) => 'string:' . json_encode($value, JSON_UNESCAPED_UNICODE),
                        is_bool($value) => 'bool:' . ($value ? 'true' : 'false'),
                        $value instanceof LocalDate => 'date:' . $value,
                        $value instanceof LocalTime => 'time:' . $value,
                        $value instanceof LocalDateTime => 'datetime:' . $value,
                        $value instanceof Instant => 'instant:' . $value,
                        is_array($value) && array_is_list($value)
                            => 'list:[' . implode(',', array_map(written(...), $value)) . ']',
                        default => throw new \\LogicException(
                            'metadata of no type the library writes: ' . get_debug_type($value)),
                    };
                }

                function said(Result $result): string {
                    return $result->fold(
                        fn (mixed $value): string => 'ok',
                        fn ($issues): string => implode(' ', array_map(
                            function (Issue $it): string {
                                $meta = $it->meta;
                                ksort($meta, SORT_STRING);
                                $entries = [];
                                foreach ($meta as $name => $value) {
                                    $entries[] = json_encode((string) $name) . ':' . written($value);
                                }
                                return '[' . $it->path->toJsonPointer() . ' ' . $it->code
                                    . ($it->messageKey === $it->code ? '' : ' key=' . $it->messageKey)
                                    . ' {' . implode(',', $entries) . '}]';
                            },
                            $issues->toArray())));
                }

                function render(Result $result): string {
                    return $result->fold(
                        fn (mixed $value): string => 'ok',
                        fn ($issues): string => implode(' ', array_map(
                            function (array $it): string {
                                $meta = $it['meta'];
                                ksort($meta, SORT_STRING);
                                return '[' . $it['path'] . ' ' . $it['code'] . ' '
                                    . json_encode((object) $meta, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE)
                                    . ']';
                            },
                            $issues->toJsonList())));
                }

                echo Binding::load($argv[3])->run(function (): string {
                    $out = [];
                %s
                    $out[] = '--';
                %s
                    return implode("\\n", $out) . "\\n";
                });
                """.formatted(rows, rendered);
    }

    private static final HostSuite.Scenario SCENARIO =
            PhpHost.HOSTS.scenario(host(), "Acme\\Issues", IssueMetaContract.MODULE);

    @Test
    void eachValueIsTheTypeTheJvmHoldsItAs() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo(IssueMetaContract.answered(IssueMetaContract.DecimalWritten.STRING));
        assertThat(IssueMetaContract.typesIn(said)).isEqualTo(IssueMetaContract.metaTypes());
    }
}
