package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.SoutherBindingTest;
import souther.bindings.testkit.TestLibrary;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A function the library calls back is exported from Go, and what is exported is one name in the
 * whole program: a Go binary that holds two bindings, or one binding with two modules whose packages
 * end alike, links one set of them. So no two behaviors of any two bindings may be exported under
 * one name, however their paths and names are spelled.
 */
class TheCallbacksOfEveryBindingOfAProgramAreDistinctTest {

    private static final String AX = """
            module a.x exposing ( choose )

            behavior pick : (n: Int) -> Int

            behavior choose : (n: Int) -> Int
                depends on pick
            let choose (n, pick) = pick(n) + 1
            """;

    private static final String BX = """
            module b.x exposing ( choose )

            behavior pick : (n: Int) -> Int

            behavior choose : (n: Int) -> Int
                depends on pick
            let choose (n, pick) = pick(n) + 2
            """;

    private static final String HOST = """
            package main

            import (
            	"fmt"
            	"os"

            	first "example.com/a-b"
            	faxChoose "example.com/a-b/a/x/behavior/choose"
            	faxPick "example.com/a-b/a/x/behavior/pick"
            	fbxChoose "example.com/a-b/b/x/behavior/choose"
            	fbxPick "example.com/a-b/b/x/behavior/pick"
            	second "example.com/a_b"
            	saxChoose "example.com/a_b/a/x/behavior/choose"
            	saxPick "example.com/a_b/a/x/behavior/pick"
            	sbxChoose "example.com/a_b/b/x/behavior/choose"
            	sbxPick "example.com/a_b/b/x/behavior/pick"
            )

            func made[T any](value T, err error) T {
            	if err != nil {
            		panic(err)
            	}
            	return value
            }

            type tenfold struct{}

            func (tenfold) Apply(r *first.Run, n int64) (int64, error) { return n * 10, nil }

            type hundredfold struct{}

            func (hundredfold) Apply(r *second.Run, n int64) (int64, error) { return n * 100, nil }

            func main() {
            	f := made(first.Load(os.Args[1]))
            	s := made(second.Load(os.Args[2]))
            	made(0, f.Run(func(r *first.Run) error {
            		fmt.Printf("first a.x: %d\\n", made(faxChoose.Bind(r, faxPick.Implement(r, tenfold{})).Call(r, 3)))
            		fmt.Printf("first b.x: %d\\n", made(fbxChoose.Bind(r, fbxPick.Implement(r, tenfold{})).Call(r, 3)))
            		return nil
            	}))
            	made(0, s.Run(func(r *second.Run) error {
            		fmt.Printf("second a.x: %d\\n", made(saxChoose.Bind(r, saxPick.Implement(r, hundredfold{})).Call(r, 3)))
            		fmt.Printf("second b.x: %d\\n", made(sbxChoose.Bind(r, sbxPick.Implement(r, hundredfold{})).Call(r, 3)))
            		return nil
            	}))
            }
            """;

    private static final HostSuite.Scenario SCENARIO = GoHost.HOSTS.scenario(HOST, into -> {
        TestLibrary one = SoutherBindingTest.compile(into.resolve("native1"), AX, BX);
        TestLibrary two = one.copiedTo(into.resolve("native2"));
        // Two import paths that spell alike once what Go does not take in a name is set aside.
        return new HostSuite.Prepared(List.of(
                new HostSuite.Bound(one.bindingInput(), "example.com/a-b"),
                new HostSuite.Bound(two.bindingInput(), "example.com/a_b")),
                List.of(one.library().toString(), two.library().toString()));
    });

    @Test
    void twoBindingsAndTwoModulesEndingAlikeAreOneProgram() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                first a.x: 31
                first b.x: 32
                second a.x: 301
                second b.x: 302
                """);
    }
}
