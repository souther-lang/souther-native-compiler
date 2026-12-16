package souther

import (
	"encoding/binary"
	"math"

	"github.com/raoh-project/raoh-go"
)

// The tags of the host value form, in which a value of a host's own is handed to a type's
// reading: what raoh observed of each place, and nothing decided from it. The numbers are the ABI
// generation's (HOST_VALUE_* in its record), which a test holds these to.
const (
	hostValueMissing            byte = 0
	hostValueNull               byte = 1
	hostValueFalse              byte = 2
	hostValueTrue               byte = 3
	hostValueString             byte = 4
	hostValueNumber             byte = 5
	hostValueFloat              byte = 6
	hostValueArray              byte = 7
	hostValueObject             byte = 8
	hostValueEmptyArrayOrObject byte = 9
	hostValueUnsupported        byte = 10
	hostValueDeeper             byte = 11
	// hostValueDeepest is how many containers the form nests at most, as many as text may.
	hostValueDeepest = 200
)

// hostValue is in as raoh observes it, written in the host value form: each place the kind
// raoh.KindOf says it is, read with the reader of that kind, and a value of no kind of the input
// model as what raoh.ActualOf names it. Whether the type takes it, and what is wrong with it where
// it does not, is the library's reading's to say: nothing here answers required or type_mismatch.
//
// A number keeps the form raoh holds it in, since raoh's decoders read the three apart: the text of
// a json.Number as its lexeme, an integer as its decimal, which every decoder reads as it reads the
// lexeme, and a float as the float64 it is. A value nesting deeper than the form does, one that
// holds itself among them, is written as going on deeper where it passes that depth, which the
// reading comes to as it comes to text that nests deeper.
func hostValue(in any) []byte {
	var out []byte
	written(&out, in, 0)
	return out
}

// written writes in, which depth containers hold, onto out.
func written(out *[]byte, in any, depth int) {
	switch raoh.KindOf(in) {
	case raoh.KindMissing:
		*out = append(*out, hostValueMissing)
	case raoh.KindNull:
		*out = append(*out, hostValueNull)
	case raoh.KindBoolean:
		if truth, _ := raoh.AsBool(in); truth {
			*out = append(*out, hostValueTrue)
		} else {
			*out = append(*out, hostValueFalse)
		}
	case raoh.KindString:
		text, _ := raoh.AsString(in)
		*out = append(*out, hostValueString)
		sized(out, text)
	case raoh.KindNumber:
		number, _ := raoh.AsNumber(in)
		if lexeme, ok := number.Text(); ok {
			*out = append(*out, hostValueNumber)
			sized(out, lexeme)
		} else if integer, ok := number.Integer(); ok {
			*out = append(*out, hostValueNumber)
			sized(out, integer.String())
		} else {
			float, _, _ := number.Float()
			*out = append(*out, hostValueFloat)
			*out = binary.LittleEndian.AppendUint64(*out, math.Float64bits(float))
		}
	case raoh.KindArray:
		if depth == hostValueDeepest {
			*out = append(*out, hostValueDeeper)
			return
		}
		elements, _ := raoh.AsArray(in)
		*out = append(*out, hostValueArray)
		*out = binary.LittleEndian.AppendUint64(*out, uint64(len(elements)))
		for _, element := range elements {
			written(out, element, depth+1)
		}
	case raoh.KindObject:
		if depth == hostValueDeepest {
			*out = append(*out, hostValueDeeper)
			return
		}
		object, _ := raoh.AsObject(in)
		*out = append(*out, hostValueObject)
		*out = binary.LittleEndian.AppendUint64(*out, uint64(object.Len()))
		for name, member := range object.All() {
			sized(out, name)
			written(out, member, depth+1)
		}
	default:
		*out = append(*out, hostValueUnsupported)
		sized(out, raoh.ActualOf(in))
	}
}

// sized writes text after its length.
func sized(out *[]byte, text string) {
	*out = binary.LittleEndian.AppendUint64(*out, uint64(len(text)))
	*out = append(*out, text...)
}
