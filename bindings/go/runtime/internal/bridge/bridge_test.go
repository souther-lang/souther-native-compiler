package bridge_test

import (
	"errors"
	"fmt"
	"math"
	"os"
	"os/exec"
	"path/filepath"
	"reflect"
	"runtime"
	"slices"
	"strings"
	"sync"
	"testing"
	"unsafe"
	"weak"

	souther "github.com/souther-lang/souther-native-compiler/bindings/go/runtime"
	"github.com/souther-lang/souther-native-compiler/bindings/go/runtime/internal/bridge"
)

var libraries string

func TestMain(m *testing.M) {
	dir, err := os.MkdirTemp("", "souther-bridge")
	if err != nil {
		panic(err)
	}
	libraries = dir
	// Each library is a compiler started for one small file, so they are built at once.
	var built sync.WaitGroup
	failed := make(chan string, 6)
	build := func(name string, flags ...string) {
		out := filepath.Join(dir, name+sharedExtension())
		if !slices.ContainsFunc(flags, func(flag string) bool { return strings.HasPrefix(flag, "-DABI=") }) {
			flags = append(flags, fmt.Sprintf("-DABI=%d", souther.ABIGeneration))
		}
		args := append([]string{"-shared", "-fPIC", "-o", out}, flags...)
		args = append(args, "testdata/fake.c")
		built.Go(func() {
			if output, err := exec.Command("cc", args...).CombinedOutput(); err != nil {
				failed <- string(output)
			}
		})
	}
	build("fake")
	build("second")
	build("nodouble", "-DNO_DOUBLE", "-DNO_TLS")
	build("othergeneration", "-DABI=8", "-DNO_TLS")
	build("nogeneration", "-DNO_GENERATION_QUERY", "-DNO_TLS")
	build("othersurface", "-DSURFACE_BYTE=0xcd", "-DNO_TLS")
	built.Wait()
	close(failed)
	for output := range failed {
		panic(output)
	}
	code := m.Run()
	_ = os.RemoveAll(dir)
	os.Exit(code)
}

func sharedExtension() string {
	if runtime.GOOS == "darwin" {
		return ".dylib"
	}
	return ".so"
}

func path(name string) string { return filepath.Join(libraries, name+sharedExtension()) }

func load(t *testing.T, name string) *bridge.Library {
	t.Helper()
	lib, err := bridge.Load(path(name))
	if err != nil {
		t.Fatal(err)
	}
	return lib
}

func TestALibraryIsCalledThroughItsAddress(t *testing.T) {
	lib := load(t, "fake")
	err := lib.Run(func(r *bridge.Run) error {
		got, err := bridge.Double(r, 21)
		if err != nil || got != 42 {
			t.Errorf("Double(21) = %d, %v", got, err)
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
}

// A call the library had no room for is over, and the run it was made in is not: the next call in
// it answers.
func TestACallWithNoRoomEndsAndTheNextCallAnswers(t *testing.T) {
	lib := load(t, "fake")
	_ = lib.Run(func(r *bridge.Run) error {
		if _, err := bridge.Double(r, math.MaxInt64); !errors.Is(err, souther.ErrRunNoRoom) {
			t.Errorf("Double(MaxInt64): %v", err)
		}
		if got, err := bridge.Double(r, 21); err != nil || got != 42 {
			t.Errorf("Double(21) after it = %d, %v", got, err)
		}
		return nil
	})
}

func TestAFileThatIsNoLibraryIsNotLoaded(t *testing.T) {
	notLibrary := filepath.Join(libraries, "text.dylib")
	if err := os.WriteFile(notLibrary, []byte("not a library"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := bridge.Load(notLibrary); err == nil {
		t.Fatal("loaded a text file")
	}
	if _, err := bridge.Load(filepath.Join(libraries, "absent.dylib")); err == nil {
		t.Fatal("loaded a file that is not there")
	}
}

func TestALibraryWithoutAFunctionTheBindingCallsIsRefused(t *testing.T) {
	_, err := bridge.Load(path("nodouble"))
	var missing *souther.MissingSymbols
	if !errors.As(err, &missing) || len(missing.Names) != 1 || missing.Names[0] != "fake_double" {
		t.Fatalf("got %v", err)
	}
}

// A library is asked its generation before anything else, and one of another is refused as that,
// as is one from before the query existed. Nothing else of it is called, its souther_release
// neither, since what that is belongs to a generation: the file is unloaded without a call.
func TestALibraryOfAnotherGenerationIsRefusedAsThat(t *testing.T) {
	for name, found := range map[string]uint32{"othergeneration": 8, "nogeneration": 0} {
		unloaded := filepath.Join(t.TempDir(), "unloaded")
		t.Setenv("SOUTHER_FAKE_UNLOADED", unloaded)
		_, err := bridge.Load(path(name))
		var other *souther.UnsupportedGeneration
		if !errors.As(err, &other) || other.Found != found {
			t.Errorf("%s: got %v", name, err)
		}
		if said, err := os.ReadFile(unloaded); err != nil || string(said) != "x" {
			t.Errorf("%s: unloaded as %q, %v, where only unloading was written", name, said, err)
		}
	}
}

// A library of this generation linked beside another manifest is refused by what it says of its
// surface, before anything of it is held or called: unloaded, and not released.
func TestALibraryOfAnotherSurfaceIsRefusedBeforeAnythingIsCalled(t *testing.T) {
	unloaded := filepath.Join(t.TempDir(), "unloaded")
	t.Setenv("SOUTHER_FAKE_UNLOADED", unloaded)
	_, err := bridge.Load(path("othersurface"))
	var other *souther.SurfaceMismatch
	if !errors.As(err, &other) || other.Found != strings.Repeat("cd", 32) ||
		other.Expected != bridge.Spec.Surface {
		t.Fatalf("got %v", err)
	}
	if said, err := os.ReadFile(unloaded); err != nil || string(said) != "x" {
		t.Errorf("unloaded as %q, %v, where only unloading was written", said, err)
	}
}

func TestTwoLibrariesInOneProgramEachKeepTheirOwnRuntime(t *testing.T) {
	first, second := load(t, "fake"), load(t, "second")
	sameFile := load(t, "fake")
	if first.Runtime().Identity() == second.Runtime().Identity() {
		t.Error("two files are one runtime")
	}
	if first.Runtime().Identity() != sameFile.Runtime().Identity() {
		t.Error("one file, loaded twice, is two runtimes")
	}
	// Each answers through its own functions, and a run of one is open inside a run of the other.
	err := first.Run(func(a *bridge.Run) error {
		return second.Run(func(b *bridge.Run) error {
			x, errA := bridge.Double(a, 1)
			y, errB := bridge.Double(b, 2)
			if errA != nil || errB != nil || x != 2 || y != 4 {
				t.Errorf("got %d %v, %d %v", x, errA, y, errB)
			}
			return nil
		})
	})
	if err != nil {
		t.Fatal(err)
	}
	// One file loaded twice has one arena: a root run of it while the other is open is refused.
	err = first.Run(func(*bridge.Run) error {
		return sameFile.Run(func(*bridge.Run) error { return nil })
	})
	if !errors.Is(err, souther.ErrAlreadyRunning) {
		t.Errorf("got %v", err)
	}
}

// double is an implementation that answers twice what it is asked.
type double struct{}

func (double) Apply(r *bridge.Run, x int64) (int64, error) { return x * 2, nil }

type failing struct{ err error }

func (f failing) Apply(*bridge.Run, int64) (int64, error) { return 0, f.err }

type panicking struct{}

func (panicking) Apply(*bridge.Run, int64) (int64, error) { panic("in the host") }

type function func(r *bridge.Run, x int64) (int64, error)

func (f function) Apply(r *bridge.Run, x int64) (int64, error) { return f(r, x) }

func TestALibraryCallsAHostImplementationBack(t *testing.T) {
	lib := load(t, "fake")
	_ = lib.Run(func(r *bridge.Run) error {
		capability := bridge.Implement(r, double{})
		got, err := bridge.Call(r, capability, 5)
		if err != nil || got != 10 {
			t.Errorf("Call = %d, %v", got, err)
		}
		return nil
	})
}

func TestAHostImplementationsErrorComesBackWhereTheLibraryReturns(t *testing.T) {
	lib := load(t, "fake")
	no := errors.New("no such product")
	_ = lib.Run(func(r *bridge.Run) error {
		_, err := bridge.Call(r, bridge.Implement(r, failing{no}), 1)
		var host *souther.HostError
		if !errors.As(err, &host) || !errors.Is(err, no) {
			t.Errorf("got %v", err)
		}
		return nil
	})
}

func TestAHostImplementationsPanicIsRaisedAgainWhereTheLibraryReturns(t *testing.T) {
	lib := load(t, "fake")
	_ = lib.Run(func(r *bridge.Run) error {
		defer func() {
			if got := recover(); got != "in the host" {
				t.Errorf("raised %v", got)
			}
		}()
		capability := bridge.Implement(r, panicking{})
		_, _ = bridge.Call(r, capability, 1)
		t.Error("the call returned")
		return nil
	})
}

func TestAHostImplementationThatCallsTheLibraryBackHasEachFailureKeptWithItsOwnCall(t *testing.T) {
	lib := load(t, "fake")
	outer, inner := errors.New("outer"), errors.New("inner")
	_ = lib.Run(func(r *bridge.Run) error {
		var innerErr error
		var again bridge.Capability
		again = bridge.Implement(r, failing{inner})
		outerImpl := bridge.Implement(r, function(func(in *bridge.Run, x int64) (int64, error) {
			// Go called into C, which called Go, which calls into C, which calls Go again.
			_, innerErr = bridge.Call(in, again, x)
			got, err := bridge.Double(in, x)
			if err != nil || got != 2*x {
				t.Errorf("the library answers inside a callback: %d, %v", got, err)
			}
			return 0, outer
		}))
		_, outerErr := bridge.Call(r, outerImpl, 3)
		if !errors.Is(innerErr, inner) || errors.Is(innerErr, outer) {
			t.Errorf("inner: %v", innerErr)
		}
		if !errors.Is(outerErr, outer) || errors.Is(outerErr, inner) {
			t.Errorf("outer: %v", outerErr)
		}
		return nil
	})
}

func TestAReentrantCallbackFiveDeep(t *testing.T) {
	lib := load(t, "fake")
	_ = lib.Run(func(r *bridge.Run) error {
		var capability bridge.Capability
		depth := 0
		capability = bridge.Implement(r, function(func(in *bridge.Run, x int64) (int64, error) {
			depth++
			if x == 0 {
				return 100, nil
			}
			below, err := bridge.Call(in, capability, x-1)
			return below + 1, err
		}))
		got, err := bridge.Call(r, capability, 4)
		if err != nil || got != 104 || depth != 5 {
			t.Errorf("got %d, %v after %d calls", got, err, depth)
		}
		return nil
	})
}

func TestWhatAnImplementationMadeIsHeldUntilTheRunEnds(t *testing.T) {
	lib := load(t, "fake")
	var capability bridge.Capability
	_ = lib.Run(func(r *bridge.Run) error {
		capability = bridge.Implement(r, double{})
		return nil
	})
	// The run ended, and its rooms were freed: a second run works and holds nothing over.
	_ = lib.Run(func(r *bridge.Run) error {
		got, err := bridge.Call(r, bridge.Implement(r, double{}), 7)
		if err != nil || got != 14 {
			t.Errorf("got %d, %v", got, err)
		}
		return nil
	})
	_ = capability
}

func TestABehaviorIsBoundToWhatItRequiresAndAsksIt(t *testing.T) {
	lib := load(t, "fake")
	_ = lib.Run(func(r *bridge.Run) error {
		bound := bridge.Bind(r, bridge.Implement(r, double{}))
		got, err := bridge.RunBound(r, bound, 21)
		if err != nil || got != 42 {
			t.Errorf("RunBound = %d, %v", got, err)
		}
		// A behavior bound to a behavior bound to an implementation, which asks the first.
		deeper := bridge.Bind(r, bound)
		got, err = bridge.RunBound(r, deeper, 4)
		if err != nil || got != 8 {
			t.Errorf("RunBound = %d, %v", got, err)
		}
		return nil
	})
}

func TestABehaviorBoundToWhatAnotherRuntimeMadeIsRefusedBeforeTheCall(t *testing.T) {
	first, second := load(t, "fake"), load(t, "second")
	_ = first.Run(func(a *bridge.Run) error {
		return second.Run(func(b *bridge.Run) error {
			foreign := bridge.Implement(b, double{})
			bound := bridge.Bind(a, foreign)
			_, err := bridge.RunBound(a, bound, 1)
			if !errors.Is(err, souther.ErrForeignHandle) {
				t.Errorf("bound to what another runtime made: %v", err)
			}
			// At any depth.
			_, err = bridge.RunBound(a, bridge.Bind(a, bound), 1)
			if !errors.Is(err, souther.ErrForeignHandle) {
				t.Errorf("bound to what is bound to it: %v", err)
			}
			return nil
		})
	})
}

func TestACapabilityUsedAfterItsRunEndedIsExpired(t *testing.T) {
	lib := load(t, "fake")
	var kept bridge.Capability
	_ = lib.Run(func(r *bridge.Run) error {
		kept = bridge.Implement(r, double{})
		return nil
	})
	_ = lib.Run(func(r *bridge.Run) error {
		defer func() {
			var m *souther.Misuse
			got, _ := recover().(error)
			if !errors.As(got, &m) || !errors.Is(m, souther.ErrExpired) {
				t.Errorf("got %v", got)
			}
		}()
		_, _ = bridge.RunBound(r, bridge.Bind(r, kept), 1)
		return nil
	})
}

func BenchmarkACallThroughItsAddress(b *testing.B) {
	lib, err := bridge.Load(path("fake"))
	if err != nil {
		b.Fatal(err)
	}
	_ = lib.Run(func(r *bridge.Run) error {
		for b.Loop() {
			if _, err := bridge.Double(r, 21); err != nil {
				b.Fatal(err)
			}
		}
		return nil
	})
}

func BenchmarkTheCheckAloneOfARun(b *testing.B) {
	lib, err := bridge.Load(path("fake"))
	if err != nil {
		b.Fatal(err)
	}
	_ = lib.Run(func(r *bridge.Run) error {
		for b.Loop() {
			souther.Making(r)
		}
		return nil
	})
}

func BenchmarkTheSymbolLookupAlone(b *testing.B) {
	lib, err := bridge.Load(path("fake"))
	if err != nil {
		b.Fatal(err)
	}
	_ = lib.Run(func(r *bridge.Run) error {
		for b.Loop() {
			_ = r.Library().Symbol("fake_double")
		}
		return nil
	})
}

// A file is released before it is unloaded, as every host that unloads a library releases it first.
func TestAFileThatFailedToLoadIsReleasedAndUnloaded(t *testing.T) {
	unloaded := filepath.Join(t.TempDir(), "unloaded")
	t.Setenv("SOUTHER_FAKE_UNLOADED", unloaded)
	if _, err := bridge.Load(path("nodouble")); err == nil {
		t.Fatal("loaded a file that lacks what the binding calls")
	}
	said, err := os.ReadFile(unloaded)
	if err != nil || string(said) != "rx" {
		t.Fatalf("the file was not released and then unloaded: %q, %v", said, err)
	}
}

// Two loads of one file are one library, which the loader unloads when the last is closed. A load
// that fails beside one that holds the library neither releases it nor unloads it: what the release
// would drop is what a call through the other may be reading.
func TestALoadThatFailsBesideOneHoldingTheLibraryLeavesItAsItIs(t *testing.T) {
	unloaded := filepath.Join(t.TempDir(), "unloaded")
	t.Setenv("SOUTHER_FAKE_UNLOADED", unloaded)
	held := load(t, "fake")
	spec := bridge.Spec
	spec.Symbols = append(slices.Clone(spec.Symbols), "fake_nothing_by_this_name")
	if _, err := souther.Load[bridge.Tag](path("fake"), spec); err == nil {
		t.Fatal("loaded a file that lacks what the binding calls")
	}
	if said, err := os.ReadFile(unloaded); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("the library another load holds was released or unloaded: %q, %v", said, err)
	}
	_ = held.Run(func(r *bridge.Run) error {
		if got, err := bridge.Double(r, 21); err != nil || got != 42 {
			t.Errorf("the library another load holds does not answer as before: %d, %v", got, err)
		}
		return nil
	})
}

func TestWhatARunKeptForTheHostIsLetGoOfWhenItEnds(t *testing.T) {
	lib := load(t, "fake")
	type witness struct{ bytes [64]byte }
	seen := &witness{}
	watch := weak.Make(seen)
	var kept *bridge.Run
	_ = lib.Run(func(r *bridge.Run) error {
		kept = r
		captured := seen
		// A function of the host's, held by what says which function it is.
		host := &struct{ fn func() *witness }{func() *witness { return captured }}
		souther.HostFunction(r, host, func() any { return host },
			func(room, userdata unsafe.Pointer) unsafe.Pointer { return room })
		return nil
	})
	seen = nil
	runtime.GC()
	runtime.GC()
	if watch.Value() != nil {
		t.Fatal("what the host gave a run is held by it after it ended")
	}
	// A run a host keeps after it ended is expired, and says who it was and nothing more.
	runtime.KeepAlive(kept)
}

// A run that ended holds nothing but what says which run it was. Every field there is or will be is
// held to it, so that what a run comes to keep, and lets go of one place and not another, is found
// here and not by a program that keeps a run after it ended.
func TestARunThatEndedHoldsOnlyWhoItWas(t *testing.T) {
	lib := load(t, "fake")
	var ended *bridge.Run
	_ = lib.Run(func(r *bridge.Run) error {
		ended = r
		// Everything a run comes to keep, kept.
		_ = r.Scope(func(inner *bridge.Run) error {
			impl := bridge.Implement(inner, double{})
			_, _ = bridge.Call(inner, impl, 1)
			_ = bridge.Bind(inner, impl)
			souther.HostFunction(inner, new(int), func() any { return 1 },
				func(room, userdata unsafe.Pointer) unsafe.Pointer { return room })
			return nil
		})
		_ = souther.Call(r, func() souther.Status { return 0 })
		failing := bridge.Implement(r, panicking{})
		func() {
			defer func() { _ = recover() }()
			_, _ = bridge.Call(r, failing, 1)
		}()
		return nil
	})
	whoItWas := map[string]bool{"lib": true, "thread": true, "live": true}
	value := reflect.ValueOf(ended).Elem()
	for at := range value.NumField() {
		name := value.Type().Field(at).Name
		if whoItWas[name] {
			continue
		}
		if !allEmpty(value.Field(at)) {
			t.Errorf("a run that ended still holds its %s", name)
		}
	}
}

// allEmpty is whether nothing is referred to by what is held: a nil or an empty thing, whatever it
// is made of, and no spare room beyond it.
func allEmpty(v reflect.Value) bool {
	switch v.Kind() {
	case reflect.Pointer, reflect.Map, reflect.Func, reflect.Interface:
		return v.IsNil()
	case reflect.Slice:
		return v.IsNil()
	case reflect.Struct:
		for at := range v.NumField() {
			if !allEmpty(v.Field(at)) {
				return false
			}
		}
		return true
	}
	return v.IsZero()
}

func TestASpecThatNamesNoOutcomeOfAReadingIsRefused(t *testing.T) {
	spec := bridge.Spec
	spec.Outcomes = nil
	_, err := souther.Load[bridge.Tag](path("fake"), spec)
	var unnamed *souther.UnnamedOutcome
	if !errors.As(err, &unnamed) {
		t.Fatalf("got %v", err)
	}
}
