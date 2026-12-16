package souther

import (
	"github.com/raoh-project/raoh-go"
)

// Decoder is decodeHost, a type's reading of a value of a host's own, as a raoh decoder of what a
// host has decoded already, reading in r: a host composes it with decoders of its own, as a JVM
// host composes a type's decoder(), so that the issues of both come back together.
//
// What it is handed is a value of raoh's input model, such as what raoh.DecodeJSON read, or a
// member that is not there, and the library is handed it as raoh observes it (the host value
// form): a member that is not there as one, a number in the form raoh holds it, and a value of no
// kind of the input model as what raoh names it. Which of them the type takes, and what is wrong
// where it does not, is the library's to say, at the path the decoder was reached at, as it says
// it of text. Any other error of decodeHost, the run ending, stops the decode and is not taken for
// invalid input.
//
// Unlike raoh's own decoders, it holds r, and is good only while r is the innermost run open, on
// the goroutine that opened it: made for one decode inside the run, not kept past it or shared
// with another goroutine. A decode outside that panics with a *Misuse, as any other use of r does.
func Decoder[B, T any](r *Run[B], decodeHost func(*Run[B], []byte) (T, error)) raoh.Decoder[any, T] {
	r.checkMaking()
	return raoh.NewDecoder(func(in any) (T, error) {
		r.checkMaking()
		return decodeHost(r, hostValue(in))
	})
}
