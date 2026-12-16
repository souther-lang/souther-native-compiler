package souther

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"math"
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
// a float as the float64 it is, and a value of no kind of the input model as what raoh names it.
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
