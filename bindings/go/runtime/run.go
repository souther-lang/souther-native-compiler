package souther

import (
	"errors"
	"fmt"
	"os"
	"runtime"
	"sync"
	"sync/atomic"
	"unsafe"
)

// Runtime is one library's runtime: the functions that open a scope of its arena and close it, and
// what its statuses are numbered.
type Runtime struct {
	identity uintptr
	open     func() int64
	close    func(int64) bool
	statuses statusTable
}

// newRuntime is the runtime of a library whose souther_scope_open is at identity.
//
// open and close are that library's souther_scope_open and souther_scope_close, and stay callable
// for as long as the runtime is used. Two runtimes with one identity are two handles on one arena.
func newRuntime(identity uintptr, open func() int64, close func(int64) bool, statuses statusTable) *Runtime {
	return &Runtime{identity, open, close, statuses}
}

// Identity is the address of the library's souther_scope_open.
func (r *Runtime) Identity() uintptr { return r.identity }

// Library is a loaded library, of the binding B was made for.
type Library[B any] struct {
	rt       *Runtime
	native   *nativeFile
	symbols  map[string]unsafe.Pointer
	outcomes map[string]int32
	layout   Layout
}

// Layout is what the library's declarations say a host lays out room for, in bytes, as the C
// compiler says them: the size of a pointer, of a capability, of what a host's implementation is
// read out of, and of what a function value of the host's is. It is never worked out here, since it
// is the declarations' and not this package's: a room a size too small is one the library writes
// past.
type Layout struct {
	// Pointer is the size of a pointer to a capability, which the capabilities of what a behavior
	// requires are laid out as an array of.
	Pointer uintptr
	// Capability is the size of souther_capability.
	Capability uintptr
	// Hosted is the size of souther_hosted.
	Hosted uintptr
	// HostedFunction is the size of souther_hosted_function.
	HostedFunction uintptr
}

// newLibrary is the library whose runtime is rt.
func newLibrary[B any](rt *Runtime) *Library[B] { return &Library[B]{rt: rt} }

// Runtime is the runtime the library was built with.
func (l *Library[B]) Runtime() *Runtime { return l.rt }

// rootKey is a root run open: which runtime, and the thread it holds.
type rootKey struct {
	identity uintptr
	thread   thread
}

var roots struct {
	sync.Mutex
	open []rootKey
}

func enterRoot(key rootKey) bool {
	roots.Lock()
	defer roots.Unlock()
	for _, it := range roots.open {
		if it.identity == key.identity && it.thread.equal(key.thread) {
			return false
		}
	}
	roots.open = append(roots.open, key)
	return true
}

func leaveRoot(key rootKey) {
	roots.Lock()
	defer roots.Unlock()
	for i, it := range roots.open {
		if it.identity == key.identity && it.thread.equal(key.thread) {
			roots.open = append(roots.open[:i], roots.open[i+1:]...)
			return
		}
	}
}

// Run is a run: what a computation is made in.
//
// It belongs to the goroutine that opened it, and ends when the function it was handed to
// returns, or panics.
type Run[B any] struct {
	lib    *Library[B]
	thread thread
	live   atomic.Bool
	// held is everything the run keeps for as long as it lasts, and nothing else does: it is one
	// value so that it is let go of at once, all of it, and a run that a host keeps after it ended
	// (which is not refused, and is only expired) holds no more than what says who it was.
	// A test holds every other field to being empty once the run has ended.
	held  held
	child *Run[B]
}

// held is what a run keeps until it ends.
type held struct {
	// calls are the calls into the library going on in the run, the innermost last.
	calls []frame
	// release are what frees what the library reads, called in the opposite order.
	release []func()
	// functions is the function value each function of the host's own was made into in this run,
	// so that one handed over again is the value it was made into before. Its keys are the host's
	// functions, and its values are addresses in memory that is freed with the run.
	functions map[any]unsafe.Pointer
}

// hold has release called once this run has ended and the arena has been dropped back.
func (r *Run[B]) hold(release func()) { r.held.release = append(r.held.release, release) }

// end lets go of everything the run held: what frees what the library read is called, and then
// nothing is left that refers to what the host gave it.
func (r *Run[B]) end() {
	for i := len(r.held.release) - 1; i >= 0; i-- {
		r.held.release[i]()
	}
	r.held = held{}
}

// frame is a call into the library that is going on in a run, and what a host implementation it
// called back left for it.
type frame struct{ caught *caught }

// Run opens a root run of the library on this goroutine, hands it to f, and drops everything made
// in it once f has returned, or panicked. It holds the goroutine on its OS thread until then.
//
// It returns f's error, and [ErrAlreadyRunning] where a root run of this runtime is open on this
// thread, through this handle on it or another one.
func (l *Library[B]) Run(f func(*Run[B]) error) error {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	key := rootKey{l.rt.identity, currentThread()}
	if !enterRoot(key) {
		return ErrAlreadyRunning
	}
	defer leaveRoot(key)
	return within(&Run[B]{lib: l, thread: key.thread}, f)
}

// Scope opens a run inside this one, hands it to f, and drops what was made in it once f has
// returned, or panicked.
//
// Until then this run is not the innermost, and making anything through it panics. A value made
// in this run can still be read in the run inside, and handed to a computation it starts; one
// made inside cannot be used once it has ended.
func (r *Run[B]) Scope(f func(*Run[B]) error) error {
	r.checkMaking()
	inner := &Run[B]{lib: r.lib, thread: r.thread}
	r.child = inner
	defer func() { r.child = nil }()
	return within(inner, f)
}

// within opens a scope, runs f over run, and ends the run when f returns or panics: the run
// expires first, then the scope is closed, dropping what was made in it, and what the run kept is
// released once nothing in the arena reads it.
//
// The scope is the innermost the thread has open when it is closed, since runs on a thread nest
// and this thread is locked to the goroutine; the library refusing it is this package and the
// library disagreeing about which scopes are open, and nothing a program did.
//
// What f came to is what the run comes to, and closing never takes its place: a refusal is joined
// to the error f returned ([ErrScopeRefused]), and where f panicked its panic goes on as it was,
// unrecovered, with the refusal written to standard error, since a panic carries nothing beside
// what was raised.
func within[B any](run *Run[B], f func(*Run[B]) error) (err error) {
	rt := run.lib.rt
	scope := rt.open()
	run.live.Store(true)
	returned := false
	defer func() {
		run.live.Store(false)
		closed := rt.close(scope)
		run.end()
		switch {
		case closed:
		case returned:
			err = errors.Join(err, ErrScopeRefused)
		default:
			fmt.Fprintln(os.Stderr, "souther:", ErrScopeRefused)
		}
	}()
	err = f(run)
	returned = true
	return err
}

// Library is the library this is a run of.
func (r *Run[B]) Library() *Library[B] { return r.lib }

// checkReading panics unless this run is live and on this goroutine's thread.
//
// Expiry is asked first: a thread that has ended may be numbered again, and a run that has ended
// is no longer on any.
func (r *Run[B]) checkReading() {
	if !r.live.Load() {
		misuse(ErrExpired)
	}
	if !r.thread.isCurrent() {
		misuse(ErrRunOnAnotherGoroutine)
	}
}

// checkMaking panics unless this run may have something made through it: it is checked as for
// reading, and is the innermost.
func (r *Run[B]) checkMaking() {
	r.checkReading()
	if r.child != nil {
		misuse(ErrNotTheInnermostRun)
	}
}

// innermost is the run open innermost of the ones inside this one, or this one.
func (r *Run[B]) innermost() *Run[B] {
	for r.child != nil {
		r = r.child
	}
	return r
}

// Making panics with a [*Misuse] unless something may be made through r: it is live, is on this
// goroutine, and is the innermost run. A generated function that hands the library a list or a
// union it builds itself asks first, before anything is made.
func Making[B any](r *Run[B]) { r.checkMaking() }

// NoValue panics with a [*Misuse] for a value that was never made: a nil interface where the
// model has a union, which has no zero value.
func NoValue() { misuse(ErrNoValue) }

// Ref is a value in a library's arena: where it stands, and the run it was made in. It is good
// until that run ends.
type Ref[B any] struct {
	ptr unsafe.Pointer
	run *Run[B]
}

// NewRef is the value at ptr, which the library answered in run. ptr is memory of the library's
// arena and never Go's.
func NewRef[B any](run *Run[B], ptr unsafe.Pointer) Ref[B] {
	run.checkReading()
	if ptr == nil {
		panic("souther: the library answers a value's address")
	}
	return Ref[B]{ptr, run}
}

// Run is the run the value was made in.
func (v Ref[B]) Run() *Run[B] { return v.run }

// Read is where the value stands, to read it through the library that made it: a field, a case,
// its external form. It panics with a [*Misuse] where the run it was made in has ended or is on
// another goroutine.
func (v Ref[B]) Read() unsafe.Pointer {
	v.checkUsable()
	return v.ptr
}

// In is where the value stands, to hand to a computation started in run.
//
// It panics with a [*Misuse] where either run has ended, is on another goroutine, or where run is
// not the innermost. A value made in a run outside run is good here; one made inside has ended.
// It returns [ErrForeignHandle] where another runtime made the value: its address is one of
// another arena, which the computation would read as its own. Two handles on one library are one
// runtime, and a value one made is the other's.
func (v Ref[B]) In(run *Run[B]) (unsafe.Pointer, error) {
	if v.run == run && run != nil {
		// One run, asked once: making is a check of everything reading is.
		run.checkMaking()
	} else {
		v.checkUsable()
		run.checkMaking()
	}
	if v.run.lib.rt.identity != run.lib.rt.identity {
		return nil, ErrForeignHandle
	}
	return v.ptr, nil
}

func (v Ref[B]) checkUsable() {
	if v.run == nil {
		misuse(ErrNoValue)
	}
	v.run.checkReading()
}

// Call calls into the library: native is the call, made while r is the innermost run, and what it
// answers is the status the call answered.
//
// A host implementation the library calls back meanwhile is lent the innermost run through [Host],
// and a panic it raised is raised again here, once the library has returned.
//
// It returns the failure the status says, where it is not the one saying the call answered: a
// [*HostError] where a host implementation answered one.
func Call[B any](r *Run[B], native func() Status) error {
	r.checkMaking()
	return Called(r, native)
}

// Called is [Call] for a caller that has asked [Making] of r already, as every function a binding
// generates does before anything else, so that the run is asked once and by the first thing a
// function does, whatever it goes on to do. It is not the way to call for one that has not.
func Called[B any](r *Run[B], native func() Status) error {
	r.held.calls = append(r.held.calls, frame{})
	depth := len(r.held.calls) - 1
	var status Status
	var kept *caught
	func() {
		calling.enter(r.thread)
		// What a callback kept is read before the frame is dropped, on the way out either way.
		defer func() {
			kept = r.held.calls[depth].caught
			// Nothing of what a callback kept stays in the slice's spare room.
			r.held.calls[depth] = frame{}
			r.held.calls = r.held.calls[:depth]
			if strayed := calling.leave(r.thread); kept == nil {
				kept = strayed
			}
		}()
		status = native()
	}()
	return r.lib.rt.statuses.outcome(status, kept)
}

// inFlight is a call into a library going on on a thread, and what a callback that could not find
// the run it was reached through met meanwhile.
type inFlight struct {
	thread thread
	caught *caught
}

// calling is every call into a library going on, on any thread, each thread's innermost the last of
// its own. Each is entered by the call it stands for and left by it when the library returns, so
// what a callback keeps here belongs to that call and goes with it.
var calling callingCalls

type callingCalls struct {
	sync.Mutex
	calls []inFlight
}

// enter is a call on t going on.
func (c *callingCalls) enter(t thread) {
	c.Lock()
	defer c.Unlock()
	c.calls = append(c.calls, inFlight{thread: t})
}

// leave is t's innermost call ended, answering what was kept for it.
func (c *callingCalls) leave(t thread) *caught {
	c.Lock()
	defer c.Unlock()
	for i := len(c.calls) - 1; i >= 0; i-- {
		if c.calls[i].thread.equal(t) {
			kept := c.calls[i].caught
			last := len(c.calls) - 1
			copy(c.calls[i:], c.calls[i+1:])
			// Nothing of what a callback kept stays in the slice's spare room.
			c.calls[last] = inFlight{}
			c.calls = c.calls[:last]
			return kept
		}
	}
	return nil
}

// keep keeps what a callback met for the innermost call going on on this thread, where nothing is
// kept for it yet: the first is what the library was told of. Where no call is going on on this
// thread, nothing reached the callback through this package, and nothing is kept.
func (c *callingCalls) keep(met *caught) {
	c.Lock()
	defer c.Unlock()
	here := currentThread()
	for i := len(c.calls) - 1; i >= 0; i-- {
		if c.calls[i].thread.equal(here) {
			if c.calls[i].caught == nil {
				c.calls[i].caught = met
			}
			return
		}
	}
}

// hostException is the status a host's implementation answers to say it failed, which the ABI
// fixes for every library of a generation ([ABIGeneration]) and [Load] holds a manifest to. It is
// what a callback answers before it knows which library reached it.
const hostException Status = 0x7fffffff

// Hosted is [Host] for the implementation userdata was made of ([Run.userdata]): userdata is read
// as an H inside what keeps a panic from unwinding into the library, and origin says which run H
// was made in. What the library hands an implementation first is the one thing of the callback
// that is read before it is known which run to keep a failure for, so a panic reading it is kept
// for the call the thread is in.
func Hosted[B any, H any](userdata unsafe.Pointer, origin func(H) *Run[B], f func(H, *Run[B]) error) Status {
	var held H
	if stray := guarded(func() {
		held = UserdataValue(userdata).(H)
	}); stray != nil {
		calling.keep(stray)
		return hostException
	}
	return Host(origin(held), func(r *Run[B]) error { return f(held, r) })
}

// guarded runs f, and answers what it panicked with, or nil where it returned.
func guarded(f func()) (c *caught) {
	defer func() {
		if payload := recover(); payload != nil {
			c = &caught{panicked: true, payload: payload}
		}
	}()
	f()
	return nil
}

// Host runs a host implementation of a behavior, which the library has just called back, in the
// run the call it was called back from was made in. origin is the run the implementation was made
// in.
//
// No run is opened: what f makes is answered to the library, which is still in the middle of the
// call, and is dropped with the run that call was made in.
//
// Neither a panic in f nor an error it returns unwinds into the library. Either is kept, and the
// call raises the panic again or answers the error once the library has returned. It answers the
// status the library is to be told: that f answered, or that it failed. An implementation whose
// run has ended or is on another thread, or that is reached with no call open through its run, is
// a [*Misuse], and it is kept for the call the thread is in, which raises it once the library has
// returned. Where the thread is in no call, nothing is kept, and the library is told the
// implementation failed.
func Host[B any](origin *Run[B], f func(*Run[B]) error) Status {
	statuses := origin.lib.rt.statuses
	strayed := func(err error) Status {
		calling.keep(&caught{panicked: true, payload: &Misuse{err}})
		return statuses.hostException
	}
	if !origin.live.Load() {
		return strayed(ErrExpired)
	}
	if !origin.thread.isCurrent() {
		return strayed(ErrRunOnAnotherGoroutine)
	}
	inner := origin.innermost()
	if len(inner.held.calls) == 0 {
		return strayed(ErrNoCallOpen)
	}
	// The frame is found again where a failure is kept: a call made meanwhile through this run
	// may have moved the frames, and has dropped its own by then.
	depth := len(inner.held.calls) - 1
	keptOf := func(c caught) {
		// The first is what the library was told of, and what it stopped for.
		if inner.held.calls[depth].caught == nil {
			inner.held.calls[depth].caught = &c
		}
	}
	answered := func() (ok bool) {
		defer func() {
			if payload := recover(); payload != nil {
				keptOf(caught{panicked: true, payload: payload})
				ok = false
			}
		}()
		if err := f(inner); err != nil {
			keptOf(caught{err: err})
			return false
		}
		return true
	}()
	if answered {
		return statuses.answered
	}
	return statuses.hostException
}
