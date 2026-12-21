package souther

import "testing"

// Each of the four a reading comes to is read as itself, and a number that is none of them is the
// library breaking its manifest, which is not read as text that was not JSON.
func TestAReadingOutcomeIsOneOfTheFourOrABrokenManifest(t *testing.T) {
	named := map[string]int32{"VALUE": 0, "ISSUES": 1, "MALFORMED": 2, "UNREADABLE": 3}
	for outcome, want := range map[int32]outcomeRead{
		0: readValue, 1: readIssues, 2: readMalformed, 3: readUnreadable,
	} {
		if got := readingOutcome(named, outcome); got != want {
			t.Fatalf("outcome %d read as %d, not %d", outcome, got, want)
		}
	}
	defer func() {
		if recover() == nil {
			t.Fatal("an outcome the manifest does not name was read as one it does")
		}
	}()
	readingOutcome(named, 4)
}
