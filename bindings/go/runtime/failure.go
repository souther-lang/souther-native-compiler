package souther

import (
	"errors"
	"fmt"
)

// Status is what a function of the library answers: whether it answered, and why not.
type Status = uint32

// statusTable is what each status a library answers is, by the names its manifest gives them.
type statusTable struct {
	answered          Status
	unbound           Status
	protocolViolation Status
	hostException     Status
	runNoRoom         Status
	duplicateKey      Status
	noPlace           Status
	named             map[string]Status
	names             map[Status]string
}

// UnnamedOutcome is what a reading comes to that a host has to tell apart and a manifest does not
// name.
type UnnamedOutcome struct{ Name string }

func (e *UnnamedOutcome) Error() string {
	return fmt.Sprintf("the library numbers no outcome %s of a reading", e.Name)
}

// UnnamedStatus is a status a host has to tell apart that a manifest does not name.
type UnnamedStatus struct{ Name string }

func (e *UnnamedStatus) Error() string {
	return fmt.Sprintf("the library numbers no status %s", e.Name)
}

// newStatuses reads the statuses a manifest names.
//
// It returns an [*UnnamedStatus] where one a host has to tell apart is not among them: each is
// asked for here, when the library is loaded, and none where it is first used.
func newStatuses(named map[string]Status) (statusTable, error) {
	of := func(name string) (Status, error) {
		status, ok := named[name]
		if !ok {
			return 0, &UnnamedStatus{name}
		}
		return status, nil
	}
	s := statusTable{named: make(map[string]Status, len(named)), names: make(map[Status]string, len(named))}
	for name, status := range named {
		s.named[name] = status
		s.names[status] = name
	}
	var err error
	for _, one := range []struct {
		name string
		into *Status
	}{
		{"ANSWERED", &s.answered},
		{"INJECTION_UNBOUND", &s.unbound},
		{"INJECTION_PROTOCOL_VIOLATION", &s.protocolViolation},
		{"HOST_EXCEPTION", &s.hostException},
		{"RUN_NO_ROOM", &s.runNoRoom},
		{"HOST_ADMISSION_DUPLICATE_KEY", &s.duplicateKey},
		{"REQUIRED_FORM_HAS_NO_PLACE", &s.noPlace},
	} {
		if *one.into, err = of(one.name); err != nil {
			return statusTable{}, err
		}
	}
	if s.hostException != hostException {
		return statusTable{}, &StatusRenumbered{"HOST_EXCEPTION", s.hostException, hostException}
	}
	return s, nil
}

// StatusRenumbered is a status the ABI fixes that a manifest numbers otherwise: a library of
// another generation than this package answers to, which the two would read each other's statuses
// wrongly with.
type StatusRenumbered struct {
	Name string
	// Numbered is what the manifest numbers it, and Fixed what the ABI does.
	Numbered, Fixed Status
}

func (e *StatusRenumbered) Error() string {
	return fmt.Sprintf("the library numbers %s %d, where the ABI this package answers to numbers it %d",
		e.Name, e.Numbered, e.Fixed)
}

// Abort is a computation that ended without an answer, for the reason the library numbers.
type Abort struct {
	Status Status
	// Name is what the manifest calls the status. The manifest names every status the library
	// answers, so every Abort has one.
	Name string
}

func (e *Abort) Error() string {
	return fmt.Sprintf("the library aborted the call: %s (%d)", e.Name, e.Status)
}

var (
	// ErrUnbound is a behavior reached through a requirement it was handed nothing for.
	ErrUnbound = errors.New("a behavior was reached through a requirement it was handed nothing for")
	// ErrProtocolViolation is a host implementation that answered what it may not, or said it
	// failed and nothing was kept.
	ErrProtocolViolation = errors.New("a host implementation answered what it may not, or failed and left nothing")
	// ErrForeignHandle is a value, a function value or what stands for a required behavior that
	// another runtime made, handed to this one's. The call was not made.
	ErrForeignHandle = errors.New("a value that another library's runtime made was handed to this one's")
	// ErrAlreadyRunning is a root run asked for where one of the same runtime is already open on
	// this thread. A run inside it is opened from it with [Run.Scope].
	ErrAlreadyRunning = errors.New("a run of this library is already open on this thread; a run inside it is opened from it with Scope")
	// ErrRunNoRoom is a call the library had no room to work out the answer of, at the working
	// width an exact answer needs: the answer exists, and the language gives no reason it does
	// not, so it is no [*Abort]. The call is over and nothing else is: the runs open around it
	// stay open, what was made in them is good until they end, and the next call is made as any
	// other.
	ErrRunNoRoom = errors.New("the library had no room to work out the answer at the width it needs")
	// ErrDuplicateKey is a map handed to the library, or answered to it by a host implementation,
	// under two keys the model's equality holds one, which no map of the model is. Nothing was run
	// over the value: the call is over, it is no [*Abort] and no [*HostError], and the runs open
	// around it stay open. Two keys a Go map had already made one are not seen. A call refused so
	// answers this error itself; a host implementation that returns it, from a call it made, is a
	// [*HostError] wrapping it, which errors.Is sees through, so ask errors.As for a [*HostError]
	// first to tell whose map it was.
	ErrDuplicateKey = errors.New("a map handed over holds two keys the model holds equal")
)

// HostError is a call that a host implementation it called back answered a failure of its own
// for. Err is the failure the implementation returned.
type HostError struct{ Err error }

func (e *HostError) Error() string { return "a host implementation failed: " + e.Err.Error() }

func (e *HostError) Unwrap() error { return e.Err }

// crossing marks an error that a host implementation's generated code met while crossing what it
// answers, and not one of the implementation's own. It is what the call comes to as it stands.
type crossing struct{ error }

func (e crossing) Unwrap() error { return e.error }

// Crossing marks err as one met while crossing a host implementation's answer, such as text with
// no place as a String or a value another runtime made. The call into the library comes to err
// itself, where any other error an implementation returns comes to a [*HostError].
func Crossing(err error) error { return crossing{err} }

// caught is what a host implementation left for the call it was reached from: a panic to raise
// again, or a failure to answer.
type caught struct {
	panicked bool
	payload  any
	err      error
}

// outcome is what a call that answered status comes to, where a host implementation it called
// back left caught: a panic raised again, and a failure answered, whatever the status.
//
// Each status is read as what the manifest names it, and none by elimination. The manifest names
// every status the library answers, which its ABI generation and surface fingerprint hold it to,
// so a status it does not name is the library breaking its contract and not a computation the
// language ended, and it panics.
func (s statusTable) outcome(status Status, c *caught) error {
	if c != nil {
		if c.panicked {
			panic(c.payload)
		}
		var crossed crossing
		if errors.As(c.err, &crossed) {
			return crossed.error
		}
		return &HostError{c.err}
	}
	switch status {
	case s.answered:
		return nil
	case s.hostException, s.protocolViolation:
		return ErrProtocolViolation
	case s.unbound:
		return ErrUnbound
	case s.runNoRoom:
		return ErrRunNoRoom
	case s.duplicateKey:
		return ErrDuplicateKey
	}
	name, ok := s.names[status]
	if !ok {
		panic(fmt.Sprintf("souther: the library answered a status %d its manifest does not name", status))
	}
	return &Abort{Status: status, Name: name}
}

// Misuse is a program that uses a run in a way Rust's types do not let it: a value after its run
// ended, a run from another goroutine, or a run that is not the innermost. It is a fault of the
// program and not a condition to handle, so it is raised as a panic. Err is one of
// [ErrExpired], [ErrRunOnAnotherGoroutine], [ErrNotTheInnermostRun], [ErrNoValue] and
// [ErrNoCallOpen].
type Misuse struct{ Err error }

func (m *Misuse) Error() string { return m.Err.Error() }

func (m *Misuse) Unwrap() error { return m.Err }

var (
	// ErrExpired is a value used after the run it was made in ended.
	ErrExpired = errors.New("the run this was made in has ended")
	// ErrRunOnAnotherGoroutine is a run, or a value made in one, used from another goroutine than
	// the one that opened it.
	ErrRunOnAnotherGoroutine = errors.New("a run belongs to the goroutine that opened it")
	// ErrNotTheInnermostRun is something made through a run while a run inside it is open.
	ErrNotTheInnermostRun = errors.New("something was made through a run that is not the innermost one")
	// ErrNoValue is a value that was never made: the zero value of a handle, or a zero [Date] or
	// a [DateTime] on one, handed to the library.
	ErrNoValue = errors.New("this holds no value: it is a zero value, and was never made")
	// ErrNoCallOpen is a host implementation the library reached while no call is open through
	// the run it was made in: one made in a run and handed to a call of another library.
	ErrNoCallOpen = errors.New("a host implementation was reached by no call open through the run it was made in")
)

// ErrScopeRefused is the library refusing to close the innermost scope this package opened, which
// is this package and the library disagreeing about which scopes are open, and nothing a program
// did. What a run came to stays what it came to, and this is joined to it.
var ErrScopeRefused = errors.New("the library refused to close the innermost scope this package opened")

func misuse(err error) { panic(&Misuse{err}) }
