package souther.bindings.rust;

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
 * A Rust host answers what every binding answers at the boundary ({@link BoundaryConformance}),
 * each value written as a {@code serde_json::Value} by {@code json!}, its numbers {@code i64}.
 * Who refused a call is the variant of {@code Failure} it came to.
 */
class ARustHostAnswersTheBoundaryConformanceTest {

    private static String rust(Value value) {
        return switch (value) {
            case Value.Obj it -> it.members().stream()
                    .map(member -> quoted(member.key()) + ": " + rust(member.value()))
                    .collect(Collectors.joining(", ", "json!({", "})"));
            case Value.Arr it -> it.elements().stream().map(ARustHostAnswersTheBoundaryConformanceTest::rust)
                    .collect(Collectors.joining(", ", "json!([", "])"));
            case Value.Text it -> "json!(" + quoted(it.text()) + ")";
            case Value.Whole it -> "json!(" + it.number() + "_i64)";
            case Value.Truth it -> "json!(" + it.truth() + ")";
            case Value.Null it -> "json!(null)";
            case Value.Nested it -> "nested(" + it.levels() + ", " + rust(it.inner()) + ")";
        };
    }

    /** {@code text} as a Rust string literal, every character past ASCII escaped. */
    private static String quoted(String text) {
        StringBuilder quoted = new StringBuilder("\"");
        text.codePoints().forEach(it -> {
            if (it == '"' || it == '\\') {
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
        return pairs.stream().map(it -> "(" + quoted(it.key()) + ".to_owned(), " + it.value() + "_i64)")
                .collect(Collectors.joining(", ", "vec![", "]"));
    }

    private static String host() {
        StringBuilder main = new StringBuilder();
        for (Reading it : BoundaryConformance.READINGS) {
            String asked = it.asked().map(behavior -> "asked(behavior::" + behavior + "::call(run, v))")
                    .orElse("String::new()");
            main.append("                let read = Decoding::read(run, |decoding| ").append(it.type())
                    .append("::decoder(decoding).decode(&").append(rust(it.value())).append("));\n")
                    .append("                let said = match read {\n")
                    .append("                    Ok(Ok(v)) => format!(\"ok {}{}\", ").append(it.type())
                    .append("::encode(&v), ").append(asked).append("),\n")
                    .append("                    other => issues(other),\n")
                    .append("                };\n")
                    .append("                println!(\"{} {}\", ").append(quoted(it.name() + ":"))
                    .append(", said);\n");
        }
        for (Handing it : BoundaryConformance.HANDINGS) {
            String called = switch (it.into()) {
                case TOTAL -> "behavior::total::call(run, &" + pairs(it.maps().getFirst()) + ")";
                case TOTALS -> "behavior::totals::call(run, &" + it.maps().stream()
                        .map(ARustHostAnswersTheBoundaryConformanceTest::pairs)
                        .collect(Collectors.joining(", ", "[", "]")) + ")";
                case HELD -> "held_of(run, " + (it.maps().isEmpty() ? "None"
                        : "Some(&" + pairs(it.maps().getFirst()) + "[..])") + ")";
            };
            main.append("                println!(\"{} {}\", ").append(quoted(it.name() + ":"))
                    .append(", outcome(").append(called).append("));\n");
        }
        for (Answering it : BoundaryConformance.ANSWERINGS) {
            main.append("                println!(\"{} {}\", ").append(quoted(it.name() + ":"))
                    .append(", outcome(behavior::heavy::bind(&library, &weighed::implement(&library, Weighing(")
                    .append(pairs(it.pairs())).append(", ").append(quoted(it.does().name()))
                    .append("))).call(run, 5)));\n");
        }
        main.append("                println!(\"then: {}\", outcome(behavior::total::call(run, &")
                .append(pairs(List.of(new Pair("a", 1)))).append(")));\n");
        return """
                use conform_binding::conform::behavior::{self, weighed};
                use conform_binding::conform::data::declared::{Basket, Kept, Line, Quantity, Scores};
                use conform_binding::raoh::json::prelude::*;
                use conform_binding::raoh::{Decoder, Issues};
                use conform_binding::{Decoding, Failure, HostError, Library, Run};

                fn issues<T>(read: Result<Result<T, Issues>, Failure>) -> String {
                    match read {
                        Ok(Ok(_)) => unreachable!("a value read is printed where it is read"),
                        Ok(Err(issues)) => issues
                            .iter()
                            .map(|it| {
                                let path = it.path().to_string();
                                let key = if it.message_key() == it.code() {
                                    String::new()
                                } else {
                                    format!(" key={}", it.message_key())
                                };
                                format!("[{} {}{}]", if path.is_empty() { "/" } else { &path }, it.code(), key)
                            })
                            .collect::<Vec<_>>()
                            .join(" "),
                        Err(failure) => format!("failed: {failure}"),
                    }
                }

                fn asked(answered: Result<i64, Failure>) -> String {
                    match answered {
                        Ok(n) => format!(" asked {n}"),
                        Err(failure) => format!(" failed: {failure}"),
                    }
                }

                /// `inner` inside `levels` arrays.
                fn nested(levels: usize, inner: Value) -> Value {
                    let mut value = inner;
                    for _ in 0..levels {
                        value = Value::Array(vec![value]);
                    }
                    value
                }

                fn outcome(answered: Result<i64, Failure>) -> String {
                    match answered {
                        Ok(n) => format!("answered {n}"),
                        Err(Failure::DuplicateKey) => "refused".to_owned(),
                        Err(Failure::Host(_)) => "host's own".to_owned(),
                        Err(other) => format!("failed: {other}"),
                    }
                }

                /// What held answers of a Kept built with counts.
                fn held_of(run: &mut Run<'_>, counts: Option<&[(String, i64)]>) -> Result<i64, Failure> {
                    let kept = Kept::new(run, counts)?.into_result().expect("a Kept states nothing to refuse");
                    behavior::held::call(run, kept)
                }

                /// Does what it is told with its pairs.
                struct Weighing(Vec<(String, i64)>, &'static str);

                impl weighed::Behavior for Weighing {
                    fn apply<'run>(&self, run: &mut Run<'run>, _n: i64) -> Result<Vec<(String, i64)>, HostError> {
                        match self.1 {
                            "FAILS" => Err("its own".into()),
                            "PASSES_ON" => match behavior::total::call(run, &self.0) {
                                Err(failure) => Err(Box::new(failure)),
                                Ok(n) => Err(format!("total took what it should have refused: {n}").into()),
                            },
                            _ => Ok(self.0.clone()),
                        }
                    }
                }

                fn main() {
                    let path = std::env::args().nth(1).expect("the library's path");
                    // SAFETY: the library the binding was generated from.
                    let library = unsafe { Library::load(&path) }.expect("the library loads");
                    library
                        .run(|run| {
                %s            })
                        .unwrap();
                }
                """.formatted(main);
    }

    private static final HostSuite.Scenario SCENARIO = RustHost.HOSTS.scenario(host(), "conform-binding",
            BoundaryConformance.MODEL);

    @Test
    void aRustHostAnswersWhatEveryBindingAnswers() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo(BoundaryConformance.ANSWERED);
    }
}
