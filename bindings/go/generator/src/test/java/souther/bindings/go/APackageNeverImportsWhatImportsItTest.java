package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Souther's modules depend on one another without a cycle, and Go's packages may not. A type that
 * no declaration names, a union or a function, belongs to the module that says it, so two modules
 * that say one alike each have their own and the package of the one that depends on the other is
 * the only import between them. What a type of a module is written as is never a reason for a
 * package to import another that is not one of the module's dependencies.
 */
class APackageNeverImportsWhatImportsItTest {

    private static final String Z = """
            module z exposing ( Item, numberOrText )

            data Item = { n: Int }

            behavior numberOrText : (n: Int) -> Int | String
            let numberOrText (n) = if n > 0 then n else "none"
            """;

    private static final String A = """
            module a exposing ( wrap, either )

            import z ( Item )

            behavior wrap : (n: Int) -> Item
            let wrap (n) = Item { n = n }

            behavior either : (n: Int) -> Int | String
            let either (n) = if n > 0 then n else "nothing"
            """;

    private static final String HOST = """
            package main

            import (
            	"fmt"
            	"os"

            	"example.com/cycle"
            	"example.com/cycle/a/behavior/either"
            	"example.com/cycle/a/behavior/wrap"
            	"example.com/cycle/z/behavior/numberOrText"
            )

            func made[T any](value T, err error) T {
            	if err != nil {
            		panic(err)
            	}
            	return value
            }

            func main() {
            	library := made(cycle.Load(os.Args[1]))
            	made(0, library.Run(func(r *cycle.Run) error {
            		for _, n := range []int64{1, 0} {
            			switch it := made(numberOrText.Call(r, n)).(type) {
            			case numberOrText.ResultInt:
            				fmt.Printf("z: int %d\\n", it.Value)
            			case numberOrText.ResultString:
            				fmt.Printf("z: text %s\\n", it.Value)
            			}
            			switch it := made(either.Call(r, n)).(type) {
            			case either.ResultInt:
            				fmt.Printf("a: int %d\\n", it.Value)
            			case either.ResultString:
            				fmt.Printf("a: text %s\\n", it.Value)
            			}
            		}
            		fmt.Printf("wrapped: %d\\n", made(wrap.Call(r, 5)).N())
            		return nil
            	}))
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            GoHost.HOSTS.scenario(HOST, "example.com/cycle", Z, A);

    @Test
    void twoModulesSayingOneUnionAlikeEachHaveTheirOwn() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                z: int 1
                a: int 1
                z: text none
                a: text nothing
                wrapped: 5
                """);
    }
}
