package souther

import (
	"encoding/binary"
	"math"
	"slices"
	"strconv"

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

// hostValueContainers are the tags that open a container, which hostValueDeepest counts, an empty
// one included: the generation's HOST_VALUE_CONTAINERS, which the reading counts by, and which a
// test holds this to.
var hostValueContainers = []byte{hostValueArray, hostValueObject, hostValueEmptyArrayOrObject}

// hostValue is in as raoh observes it, written in the host value form: each place the kind
// raoh.KindOf says it is, read with the reader of that kind, and a value of no kind of the input
// model as what raoh.ActualOf names it. Whether the type takes it, and what is wrong with it where
// it does not, is the library's reading's to say: nothing here answers required or type_mismatch.
//
// A number keeps the form raoh holds it in, since raoh's decoders read the three apart: the text of
// a json.Number as its lexeme, an integer as its decimal, which every decoder reads as it reads the
// lexeme, and a float as the float64 it is beside the decimal raoh reads it as. A container
// nesting deeper than the form does, in a value that holds itself too, is written as going on
// deeper in its place, which the reading comes to as it comes to text that nests deeper.
func hostValue(in any) []byte {
	var out []byte
	written(&out, in, 0)
	return out
}

// written writes in, which depth containers hold, onto out. The tag is settled first, and whether
// the place is past the deepest is asked of the tag, as the reading asks it.
func written(out *[]byte, in any, depth int) {
	tag := tagOf(in)
	if slices.Contains(hostValueContainers, tag) && depth == hostValueDeepest {
		*out = append(*out, hostValueDeeper)
		return
	}
	*out = append(*out, tag)
	switch tag {
	case hostValueString:
		text, _ := raoh.AsString(in)
		sized(out, text)
	case hostValueNumber:
		number, _ := raoh.AsNumber(in)
		if lexeme, ok := number.Text(); ok {
			sized(out, lexeme)
		} else {
			integer, _ := number.Integer()
			sized(out, integer.String())
		}
	case hostValueFloat:
		number, _ := raoh.AsNumber(in)
		float, _, _ := number.Float()
		*out = binary.LittleEndian.AppendUint64(*out, math.Float64bits(float))
		sized(out, floatDecimal(float))
	case hostValueArray:
		elements, _ := raoh.AsArray(in)
		*out = binary.LittleEndian.AppendUint64(*out, uint64(len(elements)))
		for _, element := range elements {
			written(out, element, depth+1)
		}
	case hostValueObject:
		object, _ := raoh.AsObject(in)
		*out = binary.LittleEndian.AppendUint64(*out, uint64(object.Len()))
		for name, member := range object.All() {
			sized(out, name)
			written(out, member, depth+1)
		}
	case hostValueUnsupported:
		sized(out, raoh.ActualOf(in))
	}
}

// floatDecimal is the decimal raoh's decoder of a decimal reads f as, the text it parses, and
// nothing for an infinity or NaN, which it reads as no decimal. It is raoh's reading, handed on so
// that the library never works it out again from the bits.
func floatDecimal(f float64) string {
	if math.IsInf(f, 0) || math.IsNaN(f) {
		return ""
	}
	return strconv.FormatFloat(f, 'g', -1, 64)
}

// tagOf is the tag of the kind raoh.KindOf says in is: a number by the form raoh holds it in.
func tagOf(in any) byte {
	switch raoh.KindOf(in) {
	case raoh.KindMissing:
		return hostValueMissing
	case raoh.KindNull:
		return hostValueNull
	case raoh.KindBoolean:
		if truth, _ := raoh.AsBool(in); truth {
			return hostValueTrue
		}
		return hostValueFalse
	case raoh.KindString:
		return hostValueString
	case raoh.KindNumber:
		number, _ := raoh.AsNumber(in)
		if _, _, ok := number.Float(); ok {
			return hostValueFloat
		}
		return hostValueNumber
	case raoh.KindArray:
		return hostValueArray
	case raoh.KindObject:
		return hostValueObject
	}
	return hostValueUnsupported
}

// sized writes text after its length.
func sized(out *[]byte, text string) {
	*out = binary.LittleEndian.AppendUint64(*out, uint64(len(text)))
	*out = append(*out, text...)
}
