package souther.bindings.go;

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
 * A Go host answers what every binding answers at the boundary ({@link BoundaryConformance}),
 * each value written as a Go literal raoh-go reads: an object a {@code map[string]any}, an array
 * a {@code []any} and a number an {@code int64}.
 *
 * <p>Who refused a call is asked as a Go host asks it: a {@code *souther.HostError} first, which
 * wraps what an implementation returned and which {@code errors.Is} sees through, then an
 * {@code *souther.Abort}, and only then {@code souther.ErrDuplicateKey}, which must be the error
 * itself.
 */
class AGoHostAnswersTheBoundaryConformanceTest {

    private static String go(Value value) {
        return switch (value) {
            case Value.Obj it -> it.members().stream()
                    .map(member -> quoted(member.key()) + ": " + go(member.value()))
                    .collect(Collectors.joining(", ", "map[string]any{", "}"));
            case Value.Arr it -> it.elements().stream().map(AGoHostAnswersTheBoundaryConformanceTest::go)
                    .collect(Collectors.joining(", ", "[]any{", "}"));
            case Value.Text it -> quoted(it.text());
            case Value.Whole it -> "int64(" + it.number() + ")";
            case Value.Truth it -> String.valueOf(it.truth());
            case Value.Null it -> "nil";
            case Value.Nested it -> "nested(" + it.levels() + ", " + go(it.inner()) + ")";
        };
    }

    /** {@code text} as a Go string literal, every character past ASCII escaped. */
    private static String quoted(String text) {
        StringBuilder quoted = new StringBuilder("\"");
        text.codePoints().forEach(it -> {
            if (it == '"' || it == '\\') {
                quoted.append('\\').appendCodePoint(it);
            } else if (it < 0x20 || it > 0x7e) {
                quoted.append("\\U%08x".formatted(it));
            } else {
                quoted.appendCodePoint(it);
            }
        });
        return quoted.append('"').toString();
    }

    private static String pairs(List<Pair> pairs) {
        return pairs.stream().map(it -> "{V0: " + quoted(it.key()) + ", V1: " + it.value() + "}")
                .collect(Collectors.joining(", ", "[]souther.Tuple2[string, int64]{", "}"));
    }

    private static String host() {
        StringBuilder main = new StringBuilder();
        for (Reading it : BoundaryConformance.READINGS) {
            String asked = it.asked().map(behavior -> " + asked(" + behavior + ".Call(r, v))").orElse("");
            main.append("\t\t{\n\t\t\tv, err := ").append(it.type()).append(".Decoder(r).Decode(")
                    .append(go(it.value())).append(")\n\t\t\tfmt.Println(").append(quoted(it.name() + ":"))
                    .append(", said(err, func() string { return ").append(it.type()).append(".Encode(v)")
                    .append(asked).append(" }))\n\t\t}\n");
        }
        for (Handing it : BoundaryConformance.HANDINGS) {
            String called = switch (it.into()) {
                case TOTAL -> "total.Call(r, " + pairs(it.maps().getFirst()) + ")";
                case TOTALS -> "totals.Call(r, " + it.maps().stream()
                        .map(AGoHostAnswersTheBoundaryConformanceTest::pairs)
                        .collect(Collectors.joining(", ", "[][]souther.Tuple2[string, int64]{", "}")) + ")";
                case HELD -> "heldOf(r, " + (it.maps().isEmpty() ? "souther.None[[]souther.Tuple2[string, int64]]()"
                        : "souther.Some(" + pairs(it.maps().getFirst()) + ")") + ")";
            };
            main.append("\t\tfmt.Println(").append(quoted(it.name() + ":")).append(", outcome(")
                    .append(called).append("))\n");
        }
        for (Answering it : BoundaryConformance.ANSWERINGS) {
            main.append("\t\tfmt.Println(").append(quoted(it.name() + ":"))
                    .append(", outcome(heavy.Bind(r, weighed.Implement(r, weighing{")
                    .append(pairs(it.pairs())).append(", ").append(quoted(it.does().name()))
                    .append("})).Call(r, 5)))\n");
        }
        main.append("\t\tfmt.Println(\"then:\", outcome(total.Call(r, ")
                .append(pairs(List.of(new Pair("a", 1)))).append(")))\n");
        return """
                package main

                import (
                	"errors"
                	"fmt"
                	"os"
                	"strings"

                	"example.com/conformbinding"
                	"example.com/conformbinding/conform/behavior/heavy"
                	"example.com/conformbinding/conform/behavior/held"
                	"example.com/conformbinding/conform/behavior/measured"
                	"example.com/conformbinding/conform/behavior/scored"
                	"example.com/conformbinding/conform/behavior/total"
                	"example.com/conformbinding/conform/behavior/totals"
                	"example.com/conformbinding/conform/behavior/weighed"
                	"example.com/conformbinding/conform/data/declared/Basket"
                	"example.com/conformbinding/conform/data/declared/Kept"
                	"example.com/conformbinding/conform/data/declared/Line"
                	"example.com/conformbinding/conform/data/declared/Quantity"
                	"example.com/conformbinding/conform/data/declared/Scores"

                	"github.com/raoh-project/raoh-go"
                	souther "github.com/souther-lang/souther-native-compiler/bindings/go/runtime"
                )

                // said is read where err is nil, and err's issues where it is not.
                func said(err error, read func() string) string {
                	if err == nil {
                		return "ok " + read()
                	}
                	issues, ok := errors.AsType[*raoh.Issues](err)
                	if !ok {
                		return "failed: " + err.Error()
                	}
                	var each []string
                	for _, it := range issues.All() {
                		path := it.Path().String()
                		if path == "" {
                			path = "/"
                		}
                		key := ""
                		if it.MessageKey() != it.Code() {
                			key = " key=" + it.MessageKey()
                		}
                		each = append(each, "["+path+" "+it.Code()+key+"]")
                	}
                	return strings.Join(each, " ")
                }

                func asked(n int64, err error) string {
                	if err != nil {
                		return " failed: " + err.Error()
                	}
                	return fmt.Sprintf(" asked %%d", n)
                }

                // nested is inner inside levels arrays.
                func nested(levels int, inner any) any {
                	for range levels {
                		inner = []any{inner}
                	}
                	return inner
                }

                func outcome(n int64, err error) string {
                	var host *souther.HostError
                	var abort *souther.Abort
                	switch {
                	case err == nil:
                		return fmt.Sprintf("answered %%d", n)
                	case errors.As(err, &host):
                		return "host's own"
                	case errors.As(err, &abort):
                		return "aborted: " + abort.Name
                	case err == souther.ErrDuplicateKey:
                		return "refused"
                	}
                	return "failed: " + err.Error()
                }

                // heldOf is what held answers of a Kept built with counts.
                func heldOf(r *conformbinding.Run, counts souther.Option[[]souther.Tuple2[string, int64]]) (int64, error) {
                	kept, err := Kept.New(r, counts)
                	if err != nil {
                		return 0, err
                	}
                	return held.Call(r, kept)
                }

                // weighing does what it is told with pairs.
                type weighing struct {
                	pairs []souther.Tuple2[string, int64]
                	does  string
                }

                func (w weighing) Apply(r *conformbinding.Run, n int64) ([]souther.Tuple2[string, int64], error) {
                	switch w.does {
                	case "FAILS":
                		return nil, errors.New("its own")
                	case "PASSES_ON":
                		if _, err := total.Call(r, w.pairs); err != nil {
                			return nil, err
                		}
                		return nil, errors.New("total took what it should have refused")
                	}
                	return w.pairs, nil
                }

                func main() {
                	library, err := conformbinding.Load(os.Args[1])
                	if err != nil {
                		panic(err)
                	}
                	err = library.Run(func(r *conformbinding.Run) error {
                %s		return nil
                	})
                	if err != nil {
                		panic(err)
                	}
                }
                """.formatted(main);
    }

    private static final HostSuite.Scenario SCENARIO = GoHost.HOSTS.scenario(host(),
            "example.com/conformbinding", BoundaryConformance.MODEL);

    @Test
    void aGoHostAnswersWhatEveryBindingAnswers() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo(BoundaryConformance.ANSWERED);
    }
}
