package souther

import "fmt"

// outcomeRead is what a reading came to.
type outcomeRead int

const (
	readValue outcomeRead = iota
	readIssues
	readMalformed
	readUnreadable
)

// readingOutcome is what outcome is, read as each of the four numbers named may be and nothing
// by elimination. A number that is none of them is the library answering what its manifest does
// not say a reading comes to, which no reading of the text was, and it panics.
func readingOutcome(named map[string]int32, outcome int32) outcomeRead {
	switch outcome {
	case named["VALUE"]:
		return readValue
	case named["ISSUES"]:
		return readIssues
	case named["MALFORMED"]:
		return readMalformed
	case named["UNREADABLE"]:
		return readUnreadable
	}
	panic(fmt.Sprintf("souther: the library answered a reading outcome %d its manifest does not name", outcome))
}
