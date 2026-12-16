package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A float a Go host hands a type's decoder is read as raoh-go's own decoders read it: a
 * {@code Decimal} as the value and scale {@code raoh.DecimalNumber} gives, and an {@code Int} as
 * {@code raoh.Int64} gives, or refused with the same codes and message keys. Each float is decoded
 * both ways in one host and compared there, over floats at the edges and over floats of random bits
 * and random whole floats, so that the library is held to raoh-go itself and not to what a test
 * expects of it.
 */
class AGoHostsFloatIsReadAsItsRaohReadsItTest {

    private static final String FLOATS = """
            module floats exposing ( Amount, Count )

            data Amount = Decimal
            data Count = Int
            """;

    private static final String HOST = """
            package main

            import (
            	"errors"
            	"fmt"
            	"math"
            	"math/rand/v2"
            	"os"
            	"strings"

            	"example.com/floatbinding"
            	"example.com/floatbinding/floats/data/declared/Amount"
            	"example.com/floatbinding/floats/data/declared/Count"

            	"github.com/raoh-project/raoh-go"
            )

            // refused is the codes and message keys of err's issues, or what err is where it is
            // none.
            func refused(err error) string {
            	issues, ok := errors.AsType[*raoh.Issues](err)
            	if !ok {
            		return "failed: " + err.Error()
            	}
            	var each []string
            	for _, it := range issues.All() {
            		each = append(each, it.Code()+"/"+it.MessageKey())
            	}
            	return strings.Join(each, " ")
            }

            func main() {
            	floats := []float64{0, math.Copysign(0, -1), 0.1, 0.5, 1, 2.5, 100, 1e6, 1234567, 1e15,
            		1e20, 1e21, 1e22, 1e-4, 1e-5, -2.5e-7, 1.0 / 3, 9007199254740993,
            		9223372036854775807, -9223372036854775808, 9223372036854777856,
            		math.SmallestNonzeroFloat64, math.MaxFloat64, -math.MaxFloat64,
            		math.NaN(), math.Inf(1), math.Inf(-1)}
            	random := rand.New(rand.NewPCG(1, 2))
            	for range 4000 {
            		floats = append(floats, math.Float64frombits(random.Uint64()))
            		floats = append(floats, float64(int64(random.Uint64())>>random.IntN(64)))
            	}

            	library, err := floatbinding.Load(os.Args[1])
            	if err != nil {
            		panic(err)
            	}
            	differ := 0
            	err = library.Run(func(r *floatbinding.Run) error {
            		for _, f := range floats {
            			wanted, wantedErr := raoh.DecimalNumber().Decode(f)
            			read, readErr := Amount.Decoder(r).Decode(f)
            			switch {
            			case wantedErr != nil || readErr != nil:
            				if wantedErr == nil || readErr == nil || refused(wantedErr) != refused(readErr) {
            					differ++
            					fmt.Printf("%v as a Decimal: raoh %v %v, library %v\\n", f, wanted, wantedErr, readErr)
            				}
            			case read.Value().Unscaled().Cmp(wanted.Unscaled()) != 0 || read.Value().Scale() != wanted.Scale():
            				differ++
            				fmt.Printf("%v as a Decimal: raoh %v, library %v\\n", f, wanted, read.Value())
            			}

            			whole, wholeErr := raoh.Int64().Decode(f)
            			count, countErr := Count.Decoder(r).Decode(f)
            			switch {
            			case wholeErr != nil || countErr != nil:
            				if wholeErr == nil || countErr == nil || refused(wholeErr) != refused(countErr) {
            					differ++
            					fmt.Printf("%v as an Int: raoh %v %v, library %v\\n", f, whole, wholeErr, countErr)
            				}
            			case count.Value() != whole:
            				differ++
            				fmt.Printf("%v as an Int: raoh %v, library %v\\n", f, whole, count.Value())
            			}
            		}
            		return nil
            	})
            	if err != nil {
            		panic(err)
            	}
            	fmt.Printf("floats: %d, read otherwise: %d\\n", len(floats), differ)
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            GoHost.HOSTS.scenario(HOST, "example.com/floatbinding", FLOATS);

    @Test
    void eachFloatIsReadAsRaohGoReadsIt() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo("floats: 8027, read otherwise: 0\n");
    }
}
