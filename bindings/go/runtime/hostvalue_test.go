package souther

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"math"
	"slices"
	"testing"

	"github.com/raoh-project/raoh-go"
)

func count(n int) []byte {
	return binary.LittleEndian.AppendUint64(nil, uint64(n))
}

func text(s string) []byte {
	return append(count(len(s)), s...)
}

// A value is written as raoh observes it: a json.Number as its lexeme, an integer as its decimal,
// a float as the float64 it is and the decimal raoh reads it as, and a value of no kind of the
// input model as what raoh names it.
func TestAValueIsWrittenAsRaohObservesIt(t *testing.T) {
	var want []byte
	want = append(want, hostValueArray)
	want = append(want, count(5)...)
	want = append(want, hostValueNumber)
	want = append(want, text("1.50")...)
	want = append(want, hostValueNumber)
	want = append(want, text("7")...)
	want = append(want, hostValueFloat)
	want = binary.LittleEndian.AppendUint64(want, math.Float64bits(2.5))
	want = append(want, text("2.5")...)
	want = append(want, hostValueObject)
	want = append(want, count(1)...)
	want = append(want, text("a")...)
	want = append(want, hostValueNull)
	want = append(want, hostValueUnsupported)
	outside := make(chan int)
	want = append(want, text(raoh.ActualOf(outside))...)

	got := hostValue([]any{json.Number("1.50"), 7, 2.5, map[string]any{"a": nil}, outside})
	if !bytes.Equal(got, want) {
		t.Fatalf("written as\n%v\nnot\n%v", got, want)
	}
}

// The decimal written beside a float is the one raoh's decoder of a decimal reads the float as,
// for floats of every size and in both directions of the point, and none for one that is no
// number.
func TestAFloatIsWrittenWithTheDecimalRaohReadsItAs(t *testing.T) {
	floats := []float64{0, math.Copysign(0, -1), 0.1, 0.5, 1, 100, 1e6, 1234567, 1e20, 1e21,
		1e-4, 1e-5, -2.5e-7, math.SmallestNonzeroFloat64, math.MaxFloat64, 1.0 / 3, 9007199254740993}
	for _, f := range floats {
		want, issue := raoh.DecimalNumber().Decode(f)
		if issue != nil {
			t.Fatalf("raoh reads %v as no decimal: %v", f, issue)
		}
		got, err := raoh.ParseDecimal(floatDecimal(f))
		if err != nil || got.Unscaled().Cmp(want.Unscaled()) != 0 || got.Scale() != want.Scale() {
			t.Fatalf("%v is written as %q, which raoh reads as %v, not %v", f, floatDecimal(f), got, want)
		}
	}
	for _, f := range []float64{math.NaN(), math.Inf(1), math.Inf(-1)} {
		if written := floatDecimal(f); written != "" {
			t.Fatalf("%v, no number, is written with the decimal %q", f, written)
		}
	}
}

// A container is past the deepest wherever its tag opens one, an empty one included, and a place
// that is no container is written at any depth.
func TestEachContainerCountsALevel(t *testing.T) {
	if !slices.Equal(hostValueContainers, []byte{hostValueArray, hostValueObject, hostValueEmptyArrayOrObject}) {
		t.Fatalf("the containers are %v", hostValueContainers)
	}
	nested := func(levels int, inner any) any {
		for range levels {
			inner = []any{inner}
		}
		return inner
	}
	for _, inner := range []any{[]any{}, map[string]any{}} {
		if got := hostValue(nested(hostValueDeepest-1, inner)); bytes.Contains(got, []byte{hostValueDeeper}) {
			t.Fatalf("%T inside %d is written as going deeper", inner, hostValueDeepest-1)
		}
		got := hostValue(nested(hostValueDeepest, inner))
		if got[len(got)-1] != hostValueDeeper {
			t.Fatalf("%T inside %d is not written as going deeper", inner, hostValueDeepest)
		}
	}
	if got := hostValue(nested(hostValueDeepest, nil)); got[len(got)-1] != hostValueNull {
		t.Fatalf("null inside %d is not written as null", hostValueDeepest)
	}
}

// A value nesting deeper than the form does goes on deeper where it passes the deepest, and one
// that holds itself is written no deeper than that.
func TestAValueDeeperThanTheFormGoesOnDeeper(t *testing.T) {
	looped := []any{nil}
	looped[0] = looped

	var want []byte
	for range hostValueDeepest {
		want = append(want, hostValueArray)
		want = append(want, count(1)...)
	}
	want = append(want, hostValueDeeper)
	if got := hostValue(looped); !bytes.Equal(got, want) {
		t.Fatalf("a value that holds itself is written as %d bytes, not %d", len(got), len(want))
	}
}
