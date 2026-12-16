<?php

declare(strict_types=1);

namespace Souther\Runtime;

use FFI;

/**
 * A shared library a binding was generated for, loaded once per process, with the numbers its
 * functions answer.
 *
 * One instance for each library, however many bindings load it and however it was reached, by a
 * path or by a scope `opcache.preload` declared: what the library keeps (its arena) is the
 * library's and not a binding's, so a value one binding made is one another binding of the same
 * library may hand over, and two instances over one arena would be two stacks of runs over it, each
 * taking the other's inner run for its own. A library is told apart by the address of its
 * `souther_scope_open`, as the Go and Rust runtimes tell one apart: that is the library the loader
 * answered, whichever path or scope named it.
 */
final class NativeLibrary
{
    /**
     * The ABI generation this runtime calls a library as, which a library is asked for before
     * anything else and refused where it answers another ({@see UnsupportedGeneration}).
     */
    public const ABI_GENERATION = 17;

    /** The statuses this runtime tells apart, which a binding that numbers none of one is refused for. */
    private const TOLD_APART = [
        'ANSWERED',
        'HOST_EXCEPTION',
        'INJECTION_UNBOUND',
        'INJECTION_PROTOCOL_VIOLATION',
        'RUN_NO_ROOM',
        'HOST_ADMISSION_DUPLICATE_KEY',
        'REQUIRED_FORM_HAS_NO_PLACE',
    ];

    /**
     * The least of the statuses the ABI keeps for what no Souther computation answers. Every
     * language abort is numbered below it, so a status from here up that this runtime does not
     * tell apart is no abort, whatever the binding calls it.
     */
    private const RESERVED_FROM = 0x7fff_fff0;

    /** @var array<int, self> by the address of the library's `souther_scope_open` */
    private static array $loaded = [];

    /** @var array<int, string> */
    private readonly array $named;

    /**
     * The runs going, innermost last. They nest as calls do, and each ends before the one it was
     * started in: each run's scope of the arena is closed in that order and no other.
     *
     * @var list<Session>
     */
    private array $open = [];


    /**
     * The fiber the runs going are on, the main one being null; meaningful while any is going.
     *
     * A fiber can be suspended in the middle of a run and another resumed, which would start a run
     * of its own on top and could end its first. So while a run is going, the fiber it is on is the
     * only one that may start another or use one: the runs stay one stack whatever fibers there
     * are.
     */
    private ?\Fiber $holder = null;

    /** How many digits of the surface each constant the declarations number it by holds. */
    private const SURFACE_DIGITS = 4;

    /** How many bytes a surface is: a SHA-256 digest. */
    private const SURFACE_BYTES = 32;

    /** How many hexadecimal digits a surface is written in. */
    private const SURFACE_LENGTH = self::SURFACE_BYTES * 2;

    /** The one query every generation has and none changes, declared alone. */
    private const GENERATION_QUERY = 'uint32_t souther_abi_generation(void);';

    /** What a library of this generation says its surface by, declared alone. */
    private const SURFACE_QUERY = 'void souther_surface_fingerprint(uint8_t *out);';

    /**
     * What the library said its surface is: the digest of the manifest and declarations it was
     * linked beside, which every binding that loads it is held to.
     */
    private readonly string $surface;

    /**
     * The library `$ffi` declares, which {@see admitted()} held to its generation and to
     * declarations of `$surface`.
     *
     * @param string $named what the library was reached by, named where it is refused
     * @param string $surface the surface of the binding loading it, which the library says or is
     *        refused
     * @param array<string, int> $statuses every status the library answers, by name
     * @param array<string, int> $outcomes what a reading comes to, by name
     */
    private function __construct(
        private readonly FFI $ffi,
        string $named,
        string $surface,
        private readonly array $statuses,
        private readonly array $outcomes,
    ) {
        $this->surface = self::surface($ffi, $named, $surface);
        foreach ($statuses as $name => $number) {
            if ($ffi->{'SOUTHER_' . $name} !== $number) {
                throw new \LogicException(
                    "the declarations number {$name} otherwise than the binding was generated with");
            }
        }
        foreach ($outcomes as $name => $number) {
            if ($ffi->{'SOUTHER_DECODED_' . $name} !== $number) {
                throw new \LogicException(
                    "the declarations number the outcome {$name} otherwise than the binding was generated with");
            }
        }
        $this->named = array_flip($statuses);
        // Every status this runtime tells apart, asked for here, when the library is loaded, and
        // none where it is first used: what a callback answers among them, so that answering it is
        // a number and nothing that can throw, as an exception out of a callback has no PHP frame
        // to go to.
        foreach (self::TOLD_APART as $name) {
            if (!isset($statuses[$name])) {
                throw new \LogicException("the binding numbers no status {$name}, which this runtime tells apart");
            }
        }
        $this->answered = $statuses['ANSWERED'];
        $this->hostException = $statuses['HOST_EXCEPTION'];
    }

    /** What a function answers to say it answered. */
    private readonly int $answered;

    /** What an implementation answers to say it threw. */
    private readonly int $hostException;

    /** @internal What a callback answers where the host's code returned. */
    public function answeredStatus(): int
    {
        return $this->answered;
    }

    /**
     * @internal What a callback answers where the host's code threw `$thrown`: it is kept for the
     * call into the library going through the innermost run, which throws it again where that call
     * returns ({@see Session::threw()}). Nothing here throws, since what a callback throws has no
     * PHP frame to go to; with no run going there is no call for it, and the call is answered that
     * nothing was kept.
     */
    public function kept(\Throwable $thrown): int
    {
        $current = end($this->open);
        if ($current !== false) {
            $current->threw($thrown);
        }
        return $this->hostException;
    }

    /**
     * The library at `$library`, declared by the preprocessor-free declarations the binding carries,
     * for a binding generated from `$surface`.
     *
     * Declaring a library resolves every function the declarations name, so a library of another
     * generation, which lacks some, fails there and says nothing of its generation. Where it does,
     * the library is asked its generation and its surface each through the one declaration of its
     * query, and refused as what it is. A library that declares whole is asked the same by what it
     * was declared as, before anything else of it is called, so loading one costs one declaration.
     *
     * @param array<string, int> $statuses
     * @param array<string, int> $outcomes
     */
    public static function load(string $declarations, string $library, string $surface,
                                array $statuses, array $outcomes): self
    {
        if (!is_file($library)) {
            throw new \InvalidArgumentException("no library at {$library}");
        }
        $declared = file_get_contents($declarations);
        if ($declared === false) {
            throw new \InvalidArgumentException("no declarations at {$declarations}");
        }
        try {
            $ffi = FFI::cdef($declared, $library);
        } catch (\FFI\Exception $unresolved) {
            self::refusing($library, $surface);
            throw $unresolved;
        }
        return self::admitted($ffi, $library, $surface, $statuses, $outcomes);
    }

    /**
     * Refuses the library at `$library` as what it is, where its declarations could not be
     * declared: of another generation, or of this one and another surface than `$surface`. Answers
     * where it is neither, and the failure to declare it is something else.
     */
    private static function refusing(string $library, string $surface): void
    {
        try {
            $asked = FFI::cdef(self::GENERATION_QUERY, $library);
        } catch (\FFI\Exception) {
            $asked = null;
        }
        self::generation($asked);
        try {
            $said = FFI::cdef(self::SURFACE_QUERY, $library);
        } catch (\FFI\Exception) {
            $said = null;
        }
        self::surface($said, $library, $surface);
    }

    /**
     * The library `opcache.preload` declared under `$scope`, for `ffi.enable=preload`, where a
     * request cannot declare one itself, for a binding generated from `$surface`. The scope says
     * which library it is: the preload script named the file, and the loader answered it.
     *
     * @param array<string, int> $statuses
     * @param array<string, int> $outcomes
     */
    public static function preloaded(string $scope, string $surface, array $statuses,
                                     array $outcomes): self
    {
        try {
            $ffi = FFI::scope($scope);
        } catch (\FFI\Exception $none) {
            throw new \InvalidArgumentException("no scope {$scope} was preloaded", 0, $none);
        }
        return self::admitted($ffi, "the library preloaded under the scope {$scope}", $surface,
            $statuses, $outcomes);
    }

    /**
     * The one instance of the library `$ffi` declares, made the first time any binding reaches it
     * by any path or scope, and held to the binding reaching it every time.
     *
     * The library is asked its generation first, by the one query every generation has. The
     * declarations `$ffi` was declared by say the surface they are of, which is the binding's own or
     * another binding's: the binding calls the library through declarations of its surface or not
     * at all. The library is then told apart from every other by the address of its
     * `souther_scope_open` in this process, which is the library the loader answered and not the
     * name it was asked for; the instance holding that library says its surface, and the binding is
     * held to it, whether or not it is the first to reach it.
     *
     * @param array<string, int> $statuses
     * @param array<string, int> $outcomes
     */
    private static function admitted(FFI $ffi, string $named, string $surface, array $statuses,
                                     array $outcomes): self
    {
        self::generation($ffi);
        try {
            $declared = '';
            for ($at = 0; $at < self::SURFACE_LENGTH / self::SURFACE_DIGITS; $at++) {
                $declared .= sprintf('%0' . self::SURFACE_DIGITS . 'x', $ffi->{'SOUTHER_SURFACE_' . $at});
            }
        } catch (\FFI\Exception) {
            $declared = null;
        }
        if ($declared !== $surface) {
            throw new SurfaceMismatch($declared === null
                ? "the declarations {$named} is declared by say no surface, so they are not the ones"
                    . ' a binding was generated with'
                : "the declarations {$named} is declared by say the surface {$declared}, and the"
                    . " binding loading it was generated from {$surface}: declare it by the binding's"
                    . ' own');
        }
        $key = $ffi->cast('uintptr_t', $ffi->souther_scope_open)->cdata;
        if (isset(self::$loaded[$key])) {
            return self::$loaded[$key]->held($named, $surface, $statuses, $outcomes);
        }
        return self::$loaded[$key] = new self($ffi, $named, $surface, $statuses, $outcomes);
    }

    /**
     * Refuses `$ffi` where it is not of this generation, or is null, where the library could not be
     * declared by the query: one from before a library said its generation.
     */
    private static function generation(?FFI $ffi): void
    {
        try {
            $found = $ffi?->souther_abi_generation();
        } catch (\FFI\Exception) {
            $found = null;
        }
        if ($found !== self::ABI_GENERATION) {
            throw new UnsupportedGeneration($found === null
                ? 'the library says no ABI generation, so it is of generation 8 or earlier, and this'
                    . ' runtime calls a library of generation ' . self::ABI_GENERATION
                : "the library answers to ABI generation {$found}, and this runtime calls a library"
                    . ' of generation ' . self::ABI_GENERATION);
        }
    }

    /**
     * The surface the library `$ffi` declares says, refused where it is not `$surface`, or where it
     * says none, which no library of this generation built by souther-native-compiler does.
     */
    private static function surface(?FFI $ffi, string $named, string $surface): string
    {
        try {
            $out = $ffi?->new('uint8_t[' . self::SURFACE_BYTES . ']');
            $ffi?->souther_surface_fingerprint($out);
            $said = $out === null ? null : bin2hex(FFI::string($out, self::SURFACE_BYTES));
        } catch (\FFI\Exception) {
            $said = null;
        }
        if ($said !== $surface) {
            throw new SurfaceMismatch($said === null
                ? "{$named} says no surface, and is not a library of generation "
                    . self::ABI_GENERATION . ' built by souther-native-compiler'
                : "{$named} was linked beside another manifest than the binding loading it was"
                    . " generated from (the binding's surface is {$surface}, the library's {$said}):"
                    . ' generate the binding from the library it loads');
        }
        return $said;
    }

    /**
     * This library, where a binding loading it again was generated from the surface it says, and
     * numbers its statuses and a reading's outcomes as the one that loaded it first did.
     *
     * Every binding is held to the surface whether or not it is the first to load the library: a
     * second binding's is compared with what the library said when it was loaded, since the library
     * is one however many bindings load it and the first's answering for both would let the second
     * call it as another model.
     *
     * @param array<string, int> $statuses
     * @param array<string, int> $outcomes
     */
    private function held(string $named, string $surface, array $statuses, array $outcomes): self
    {
        if ($surface !== $this->surface) {
            throw new SurfaceMismatch("{$named} was linked beside another manifest than the"
                . " binding loading it was generated from (the binding's surface is {$surface}, the"
                . " library's {$this->surface}): generate the binding from the library it loads");
        }
        return $this->numbering($statuses, $outcomes);
    }

    /**
     * This library, where a binding loading it again numbers its statuses and a reading's outcomes
     * as the one that loaded it first did.
     *
     * The numbers are the library's, and every binding generated for it says them; the library is
     * one however many bindings load it, so a second binding is held to them rather than the first
     * one's answering for both.
     *
     * @param array<string, int> $statuses
     * @param array<string, int> $outcomes
     */
    private function numbering(array $statuses, array $outcomes): self
    {
        ksort($statuses);
        ksort($outcomes);
        $mine = $this->statuses;
        $theirs = $this->outcomes;
        ksort($mine);
        ksort($theirs);
        if ($statuses !== $mine || $outcomes !== $theirs) {
            throw new \LogicException('a binding loading this library again numbers its statuses or'
                . ' outcomes otherwise than the binding that loaded it first');
        }
        return $this;
    }

    /**
     * What a preload script hands `FFI::load()`: the declarations, under the scope a request asks
     * for and naming where the library is on the machine it is deployed to. Written at deployment
     * and not by the build, which does not know that path.
     */
    public static function preloadHeader(string $declarations, string $scope, string $library): string
    {
        $declared = file_get_contents($declarations);
        if ($declared === false) {
            throw new \InvalidArgumentException("no declarations at {$declarations}");
        }
        return '#define FFI_SCOPE "' . addcslashes($scope, "\"\\") . "\"\n"
            . '#define FFI_LIB "' . addcslashes($library, "\"\\") . "\"\n"
            . $declared;
    }

    /** @internal */
    public function ffi(): FFI
    {
        return $this->ffi;
    }

    /** @internal */
    public function status(string $name): int
    {
        return $this->statuses[$name]
            ?? throw new \LogicException("the library numbers no status {$name}");
    }

    /** @internal */
    public function outcome(string $name): int
    {
        return $this->outcomes[$name]
            ?? throw new \LogicException("the library numbers no outcome {$name}");
    }

    /**
     * @internal A session for a run starting now, inside whichever runs are going, handed
     * `$injected`.
     *
     * @param array<string, Implemented> $injected by the declared name of the behavior each
     *        implements, each with the binding it was written against
     */
    public function open(array $injected): Session
    {
        $fiber = \Fiber::getCurrent();
        if ($this->open !== [] && $fiber !== $this->holder) {
            throw new RunOnAnotherFiber(
                'a run of this library is going on another fiber, which has to end it first');
        }
        $this->holder = $fiber;
        return $this->open[] = new Session($this, $fiber, $injected);
    }

    /** @internal Ends the run `$session` is for, which is the innermost one. */
    public function close(Session $session): void
    {
        if (end($this->open) !== $session) {
            throw new \LogicException('runs end in the order opposite the one they started in');
        }
        array_pop($this->open);
        $session->expire();
        if ($this->open === []) {
            $this->holder = null;
        }
    }

    /** @internal The session of the innermost run going. */
    public function current(): Session
    {
        $current = end($this->open);
        if ($current === false) {
            throw new \LogicException('the library was called outside any run');
        }
        return $current;
    }

    /** @internal The session of the innermost run going on this fiber, or null where none is. */
    public function innermostHere(): ?Session
    {
        $current = end($this->open);
        return $current !== false && $this->holder === \Fiber::getCurrent() ? $current : null;
    }

    /**
     * @internal What a status other than `ANSWERED` means, as something to throw: `$kept` is what
     * an implementation threw in the call that answered it ({@see Session::thrown()}).
     *
     * The binding was generated from the manifest the library was linked beside, which the surface
     * it is held to at loading says, and that manifest names every status the library answers:
     * `ANSWERED`, every language abort, the host's statuses, `RUN_NO_ROOM` and
     * `HOST_ADMISSION_DUPLICATE_KEY`. A named status below the range the ABI reserves and not
     * matched here is a language abort, a `SoutherAbort` naming it. `RUN_NO_ROOM` is not one: the
     * library had no room to work the answer out, and the run it was answered in goes on
     * ({@see RunNoRoom}). Nor is `HOST_ADMISSION_DUPLICATE_KEY`: a map handed over was refused
     * before anything ran over it ({@see DuplicateKey}).
     *
     * @throws \LogicException where `$status` is one the binding does not name, or a reserved one
     *         this runtime does not tell apart, which is the library answering what its manifest
     *         does not say it answers, or is `ANSWERED`, which is no failure
     */
    public function failure(int $status, ?\Throwable $kept = null): \Throwable
    {
        $name = $this->named[$status] ?? throw new \LogicException(
            "the library answered a status {$status} its binding does not name");
        return match ($name) {
            'ANSWERED' => throw new \LogicException('a status that answered was read as a failure'),
            'HOST_EXCEPTION' => $kept
                ?? new InjectionProtocolViolation('an implementation answered that it threw, and nothing was kept'),
            'INJECTION_UNBOUND' => new UnboundInjection(
                'a behavior the host implements was reached with nothing handed for it'),
            'INJECTION_PROTOCOL_VIOLATION' => new InjectionProtocolViolation(
                'an implementation answered something other than a value or an exception'),
            'RUN_NO_ROOM' => new RunNoRoom($status),
            'HOST_ADMISSION_DUPLICATE_KEY' => new DuplicateKey($status),
            default => $status >= self::RESERVED_FROM
                ? throw new \LogicException(
                    "the library answered a reserved status {$status} this runtime does not tell apart")
                : new SoutherAbort($name, $status),
        };
    }
}
