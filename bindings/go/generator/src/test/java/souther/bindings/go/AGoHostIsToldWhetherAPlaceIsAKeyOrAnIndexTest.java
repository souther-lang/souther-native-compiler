package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each step of the place an issue names reaches a Go host as the segment it is in raoh-go: a
 * member's name as a key, digits included, and an element's position as an index. The shared
 * transcript writes a place as a JSON Pointer, where the member {@code "0"} and the element at 0
 * are one text, and raoh-go's own {@code Equal}, {@code Segments} and {@code String} hold them
 * equal too, so nothing raoh-go publishes tells them apart.
 *
 * <p>The host reads each segment's kind out of the {@code raoh.Path} it was handed by reflection.
 * That reading is raoh-go's representation and not its contract, so the host first reads a path
 * it built itself with {@code Key("0")} and {@code Index(0)}: where raoh-go keeps its segments
 * otherwise, the reading fails there, before anything is said of the binding.
 */
class AGoHostIsToldWhetherAPlaceIsAKeyOrAnIndexTest {

    private static final String MODEL = """
            module places exposing ( Quantity, Line, Basket, Scores )

            data Quantity = Int
                invariant value > 0
            data Line = { sku: String, quantity: Quantity }
            data Basket = { lines: List<Line> }
            data Scores = { byName: Map<String, Quantity> }
            """;

    private static final String HOST = """
            package main

            import (
            	"errors"
            	"fmt"
            	"os"
            	"reflect"
            	"strings"

            	"example.com/places"
            	"example.com/places/places/data/declared/Basket"
            	"example.com/places/places/data/declared/Scores"

            	"github.com/raoh-project/raoh-go"
            )

            // segments is p from the root down, each a key "k:name" or an index "i:n", read out of
            // the nodes raoh-go keeps a path as.
            func segments(p raoh.Path) string {
            	var each []string
            	for node := reflect.ValueOf(p).FieldByName("node"); !node.IsNil(); node = node.Elem().FieldByName("parent") {
            		at := node.Elem()
            		if at.FieldByName("isIndex").Bool() {
            			each = append([]string{fmt.Sprintf("i:%d", at.FieldByName("index").Int())}, each...)
            		} else {
            			each = append([]string{"k:" + at.FieldByName("key").String()}, each...)
            		}
            	}
            	return strings.Join(each, " ")
            }

            func placesOf(err error) string {
            	issues, ok := errors.AsType[*raoh.Issues](err)
            	if !ok {
            		return fmt.Sprintf("not refused: %v", err)
            	}
            	var each []string
            	for _, it := range issues.All() {
            		each = append(each, "["+segments(it.Path())+"]")
            	}
            	return strings.Join(each, " ")
            }

            func main() {
            	fmt.Println("read back:", segments(raoh.Path{}.Key("0").Index(0)))
            	library, err := places.Load(os.Args[1])
            	if err != nil {
            		panic(err)
            	}
            	err = library.Run(func(r *places.Run) error {
            		_, err := Scores.Decoder(r).Decode(map[string]any{"byName": map[string]any{"0": int64(0)}})
            		fmt.Println("scores keyed 0:", placesOf(err))
            		_, err = Basket.Decoder(r).Decode(map[string]any{"lines": []any{
            			map[string]any{"sku": "a", "quantity": int64(1)},
            			map[string]any{"sku": "b", "quantity": int64(0)},
            		}})
            		fmt.Println("a basket, its second line of 0:", placesOf(err))
            		return nil
            	})
            	if err != nil {
            		panic(err)
            	}
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            GoHost.HOSTS.scenario(HOST, "example.com/places", MODEL);

    @Test
    void aMembersNameIsAKeyAndAnElementsPositionAnIndex() throws Exception {
        assertThat(HostSuite.ran(SCENARIO)).isEqualTo("""
                read back: k:0 i:0
                scores keyed 0: [k:byName k:0]
                a basket, its second line of 0: [k:lines i:1 k:quantity]
                """);
    }
}
