package souther.nativecode;

import souther.compiler.abort.AbortKind;
import souther.compiler.observe.ObservedValue;
import souther.compiler.observe.StoodIn;
import souther.compiler.program.CheckedBehavior;
import souther.compiler.program.CheckedImplementation;
import souther.compiler.program.CheckedModule;
import souther.compiler.program.CheckedProgram;
import souther.compiler.program.CheckedSignature;
import souther.compiler.program.Publication;
import souther.compiler.program.StandsIn;
import souther.compiler.types.Type;
import souther.compiler.types.ValueName;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;


/**
 * A behavior of this project's, linked and callable.
 *
 * <p>Everything this backend claims is claimed about an object file, so a test that did not link
 * one and run it would be checking this project against itself. This is what runs it: the system
 * linker resolves the symbol, the process answers, and what comes back is read as a Souther value
 * for the row to be asked about.
 *
 * <p>Two ways in, because there are two questions. A behavior the module publishes is reached by
 * its own symbol and handed values on the command line. A row is reached through the entry the
 * object carries for it, whatever the module says about the behavior's name — the values are in
 * the object and running a row is not reaching the behavior.
 *
 * <p>The spelling of a symbol is written here a second time, which is the one place in this project
 * it is. The compiler hands Cranelift the name from the {@code abi} crate and never sees it again;
 * a C declaration is the only other thing that has to say it, and it has to say it in C.
 */
final class Running implements AutoCloseable {

    /**
     * The generation of calling convention a function symbol answers to: the one the manifest
     * reader reads, which refuses a manifest of any other and is held to one the driver wrote. Not
     * written here a second time: a harness compiled against a generation the object it links does
     * not answer to is exactly the silent ABI mismatch embedding this in the symbol exists to turn
     * into a linker error instead.
     */
    static final String ABI = String.valueOf(ManifestReader.ABI);

    /**
     * {@code text}, a harness or a symbol a test writes, with every {@code souther@} spelt as
     * {@code souther} and the generation {@link #ABI} is, so no test spells a generation and none has
     * to change when one moves. A harness handed on without this keeps an {@code @} in a name, which
     * neither a C compiler nor PHP takes.
     */
    static String spelt(String text) {
        return text.replace("souther@", "souther" + ABI);
    }

    /**
     * C a harness that declares what it calls by hand puts after its includes, to build a value
     * through a host's constructor. A constructor writes a reading, as a decoder does, and
     * {@code built} is handed what it answered and where it wrote the reading: it writes the value
     * the reading holds through {@code into} and answers {@code "built"}, or answers
     * {@code "refused "} and the code of the issue the clause that did not hold is, writing nothing,
     * or {@code "ended"} where a clause ended without a value.
     *
     * <p>The reading is handed by its address and read inside, after the constructor has written
     * it: C evaluates a call's arguments in no order it promises, so a reading handed by value
     * beside the call that writes it, {@code built(make(&reading), reading, into)}, is read before
     * it is written where a compiler evaluates the arguments right to left, as GCC does. No
     * {@code %} in it, so a harness formatted after it is whole: the numbers it compares with are
     * the record's ({@link #recorded}), put in before it is handed on.
     */
    static final String BUILT = """
            #include <stdint.h>
            #include <string.h>

            extern int32_t souther_decoded_outcome(const void *);
            extern const void *souther_decoded_value(const void *);
            extern const void *souther_decoded_issue(const void *, int64_t);
            extern const void *souther_issue_code(const void *);
            extern int64_t souther_string_length(const void *);
            extern const uint8_t *souther_string_bytes(const void *);

            static char builtSaid[96];

            static const char *built(uint32_t status, const void *const *written,
                                     const void **into) {
                if (status != %1$d) {
                    return "ended";
                }
                const void *reading = *written;
                if (souther_decoded_outcome(reading) == %2$d) {
                    *into = souther_decoded_value(reading);
                    return "built";
                }
                const void *code = souther_issue_code(souther_decoded_issue(reading, 0));
                size_t length = (size_t) souther_string_length(code);
                if (length > sizeof builtSaid - 9) {
                    length = sizeof builtSaid - 9;
                }
                memcpy(builtSaid, "refused ", 8);
                memcpy(builtSaid + 8, souther_string_bytes(code), length);
                builtSaid[8 + length] = 0;
                return builtSaid;
            }
            """.formatted(recorded("const ANSWERED"), recorded("const DECODED_VALUE"));

    /**
     * One thing a run can reach in the object: a behavior by its own symbol, or a row by the entry
     * the object carries for it. The name is what a run says to select it and the symbol is what
     * the harness declares to reach it; the types are what its call is made of, written into the
     * harness for it and not handed to it as data.
     */
    /**
     * One entry a harness can call: a behavior's boundary, which takes what the behavior was
     * constructed with first, each of {@code requires} in order, or a row's, which takes nothing and
     * has none ({@code requires} null): a row states what it stands in with, and its entry runs it.
     */
    private record Entry(String name, String symbol, List<Type> takes,
                         @Nullable List<ValueName.Behavior> requires) {}

    private final CheckedProgram program;

    /**
     * The executable linked for each set of stand-ins this was built with, the empty set among
     * them: what stands in for a dependency is part of what is linked, so two sets are two
     * executables. A stand-in is read for its dependency and what it states, and a {@link StoodIn}
     * is equal to another stating the same.
     */
    private final Map<List<StoodIn>, Path> executables;

    /**
     * The most a process this starts may grow its stack to, in KiB, or nought for whatever the
     * machine starts one with: for a run whose question is how much stack it takes, which is then
     * the run's to say and not the machine's.
     */
    private final int stack;

    /**
     * The process serving each executable, started the first time it is asked something and owned
     * by this Running, which stops each when it is closed and waits for it to have ended: one
     * Running's processes are no other's, and none outlives the plan that built it. A Running a
     * test builds for itself is the test's to close.
     */
    private final Map<Path, Serving> serving = new java.util.HashMap<>();
    private boolean closed;

    private Running(CheckedProgram program, Map<List<StoodIn>, Path> executables, int stack) {
        this.program = program;
        this.executables = Map.copyOf(executables);
        this.stack = stack;
    }

    /** The program this runs. */
    CheckedProgram program() {
        return program;
    }

    /** These sources, declared to be checked, compiled and linked before the tests start. */
    static Fixture<Running> fixture(String... sources) {
        return Checked.fixture(sources).map(Running::built);
    }

    /** The program compiled and linked, with nothing beside it. */
    static Running built(CheckedProgram program) throws IOException, InterruptedException {
        return built(program, List.of());
    }

    /**
     * The same, with objects another build wrote linked in beside it.
     *
     * <p>Which is the only way to put what two objects agree on to anything: a behavior another
     * build implements is answered by that build's object, and a C stand-in answering it would be
     * this test deciding what the dependency does. An object another Souther build
     * emitted decides it the way a build does, and what the two objects then have to agree about —
     * a symbol, a signature, what a value of a declared type says it is — is agreed through the
     * linker or not at all.
     */
    static Running built(CheckedProgram program, List<byte[]> alongside)
            throws IOException, InterruptedException {
        return built(program, alongside, List.of(), List.of(List.of()));
    }

    /**
     * The program compiled and linked once for each set of stand-ins {@code standingIn} names, and
     * for no other, with {@code alongside} beside it and the program's calls of the runtime's
     * functions {@code runtime} names answered by C functions a test writes instead. A run with no
     * stand-ins is one of the sets, the empty one, where it is asked for: nothing is linked that
     * was not named, so nothing that was not asked for can keep this from being built.
     *
     * <p>Everything is built here, and nothing after: a question asked of what this answers runs a
     * process and links nothing. What is built is kept by {@link NativeArtifacts} for as long as
     * the tests run, so building a program a second time, from another fixture, finds what the
     * first built.
     */
    static Running built(CheckedProgram program, List<byte[]> alongside,
                         List<NativeArtifacts.RuntimeStandIn> runtime,
                         List<List<StandsIn>> standingIn) throws IOException, InterruptedException {
        Fixture.building("a Running");
        if (standingIn.isEmpty()) {
            throw new IllegalArgumentException("a Running built for no set of stand-ins answers"
                    + " nothing; a run with none is the set List.of()");
        }
        // The bytes are this Running's from here on, whatever the caller does with its arrays.
        List<NativeArtifacts.Bytes> beside =
                alongside.stream().map(NativeArtifacts.Bytes::new).toList();
        NativeArtifacts.Built object = NativeArtifacts.built(program);
        List<Entry> entries = entries(program, object);
        Map<List<StoodIn>, Path> executables = new java.util.HashMap<>();
        for (List<StandsIn> standIns : standingIn) {
            List<StoodIn> stated = standIns.stream().map(StandsIn::stated).toList();
            if (!executables.containsKey(stated)) {
                String harness = harnessFor(program, entries, standIns);
                executables.put(stated, NativeArtifacts.executable(object, beside, harness,
                        List.copyOf(runtime)));
            }
        }
        return new Running(program, executables, 0);
    }

    /**
     * The same executables, run by processes of its own whose stack grows to {@code kib} KiB and
     * no further: for a test whose question is how much stack a run takes, which holds its run to
     * a limit it set rather than to whatever the machine starts a process with.
     */
    Running withStackOf(int kib) {
        if (kib <= 0) {
            throw new IllegalArgumentException("a stack of " + kib + " KiB");
        }
        return new Running(program, executables, kib);
    }

    /** Stops every process this started, and waits for each to have ended. */
    @Override
    public synchronized void close() {
        closed = true;
        serving.values().forEach(Serving::stop);
        serving.clear();
    }

    /** The processes this has started and not let go of, for a test holding it to stopping them. */
    synchronized List<ProcessHandle> processes() {
        return serving.values().stream().map(it -> it.process.toHandle()).toList();
    }

    /** The process serving {@code executable}, started where none is, or none still runs. */
    private synchronized Serving serving(Path executable) throws IOException, InterruptedException {
        if (closed) {
            throw new IllegalStateException("a Running asked after its plan closed it");
        }
        Serving running = serving.get(executable);
        if (running == null || !running.alive()) {
            running = Measured.stage("start", () -> new Serving(executable, stack, this));
            serving.put(executable, running);
        }
        return running;
    }

    /** Lets go of {@code dead}, which failed, so that the next question starts another. */
    private synchronized void dropped(Path executable, Serving dead) {
        serving.remove(executable, dead);
    }

    /**
     * A C function standing in for the runtime's function {@code symbol} where a program calls
     * it, of the same parameters and answer: {@code definition} is its body, the parameters named
     * {@code a}, {@code b} and on.
     *
     * <p>For what no input brings about at a cost a test can pay, a run with no room for the
     * working width an exact answer needs above all, so that what generated code does with an
     * answer the runtime gives is held without the runtime having to be brought to give it. The
     * runtime itself is linked as it ships: only the program's own calls are pointed elsewhere.
     */
    static NativeArtifacts.RuntimeStandIn runtimeStandIn(String symbol, String parameters,
                                                         String answers, String definition) {
        return new NativeArtifacts.RuntimeStandIn(symbol, parameters, answers, definition);
    }

    /**
     * What the behavior answers when it is handed these values.
     *
     * <p>An abort is not an answer and does not come back as one: a caller expecting a row's stated
     * value throws rather than reads a {@link RunOutcome.Aborted} as though it were one.
     */
    ObservedValue answering(CheckedModule module, CheckedBehavior behavior,
                            List<ObservedValue> inputs) throws IOException, InterruptedException {
        return answering(module, behavior, inputs, List.of());
    }

    ObservedValue answering(CheckedModule module, CheckedBehavior behavior,
                            List<ObservedValue> inputs, List<StandsIn> standIns)
            throws IOException, InterruptedException {
        return switch (answeredOrEnded(module, behavior, inputs, standIns)) {
            case RunOutcome.Answered it -> it.value();
            case RunOutcome.Aborted it -> throw new AssertionError(
                    "the run ended with " + it.kind() + " rather than answering: "
                            + behavior.name() + " of " + module.name() + ", handed " + inputs);
            case RunOutcome.StoodInForNothing it -> throw new AssertionError(
                    "a stand-in was asked for what nothing states: " + behavior.name() + " of "
                            + module.name() + ", handed " + inputs);
            case RunOutcome.RanOutOfRoom it -> throw new AssertionError(
                    "the run had no room for its answer: " + behavior.name() + " of "
                            + module.name() + ", handed " + inputs);
        };
    }

    /**
     * What the behavior answered, or the reason the run ended without one.
     *
     * <p>For a caller whose question is which of the two happened, and — since issue #9 — which
     * {@link AbortKind} it was where the run ended. A caller asking it is expected to have a pair
     * of runs where one of each happens, since an ended run says nothing on its own about whether
     * the neighbour it is read beside answers instead by chance or by the check this exists for.
     */
    RunOutcome answeredOrEnded(CheckedModule module, CheckedBehavior behavior,
                               List<ObservedValue> inputs)
            throws IOException, InterruptedException {
        return answeredOrEnded(module, behavior, inputs, List.of());
    }

    RunOutcome answeredOrEnded(CheckedModule module, CheckedBehavior behavior,
                               List<ObservedValue> inputs, List<StandsIn> standIns)
            throws IOException, InterruptedException {
        return observed(atItsBoundary(module, behavior, inputs, standIns),
                behavior.signature().answers());
    }

    /**
     * What the behavior answers when it is handed these values, as the JSON value its boundary
     * wrote — the external form itself, for a caller whose question is what the language writes
     * the answer as.
     */
    JsonNode externalAnswer(CheckedModule module, CheckedBehavior behavior,
                            List<ObservedValue> inputs) throws IOException, InterruptedException {
        return switch (atItsBoundary(module, behavior, inputs, List.of())) {
            case BoundaryOutcome.Answered it -> it.written();
            case BoundaryOutcome.Aborted it -> throw new AssertionError(
                    "the run ended with " + it.kind() + " rather than answering: "
                            + behavior.name() + " of " + module.name() + ", handed " + inputs);
            case BoundaryOutcome.StoodInForNothing it -> throw new AssertionError(
                    "a stand-in was asked for what nothing states: " + behavior.name() + " of "
                            + module.name() + ", handed " + inputs);
            case BoundaryOutcome.RanOutOfRoom it -> throw new AssertionError(
                    "the run had no room for its answer: " + behavior.name() + " of "
                            + module.name() + ", handed " + inputs);
        };
    }

    /** What one of the behavior's rows answers, as the JSON value its boundary wrote. */
    JsonNode rowExternalAnswer(CheckedModule module, CheckedBehavior behavior, int at,
                               List<StandsIn> standIns) throws IOException, InterruptedException {
        return switch (rowAtItsBoundary(module, behavior, at, standIns)) {
            case BoundaryOutcome.Answered it -> it.written();
            case BoundaryOutcome.Aborted it -> throw new AssertionError(
                    "row " + at + " of " + behavior.name() + " of " + module.name()
                            + " ended with " + it.kind() + " rather than answering");
            case BoundaryOutcome.StoodInForNothing it -> throw new AssertionError(
                    "row " + at + " of " + behavior.name() + " of " + module.name()
                            + " asked a stand-in for what it states nothing about");
            case BoundaryOutcome.RanOutOfRoom it -> throw new AssertionError(
                    "row " + at + " of " + behavior.name() + " of " + module.name()
                            + " had no room for its answer");
        };
    }

    private BoundaryOutcome atItsBoundary(CheckedModule module, CheckedBehavior behavior,
                                          List<ObservedValue> inputs, List<StandsIn> standIns)
            throws IOException, InterruptedException {
        published(module, behavior);
        String reached = module.name() + "." + behavior.name().name();
        return ran(linked(standIns), reached, inputs, behavior.signature().takes());
    }

    /** What the behavior answered when this one of its rows was run. */
    ObservedValue rowAnswering(CheckedModule module, CheckedBehavior behavior, int at,
                               List<StandsIn> standIns) throws IOException, InterruptedException {
        return switch (rowAnsweredOrEnded(module, behavior, at, standIns)) {
            case RunOutcome.Answered it -> it.value();
            case RunOutcome.Aborted it -> throw new AssertionError(
                    "row " + at + " of " + behavior.name() + " of " + module.name()
                            + " ended with " + it.kind() + " rather than answering");
            case RunOutcome.StoodInForNothing it -> throw new AssertionError(
                    "row " + at + " of " + behavior.name() + " of " + module.name()
                            + " asked a stand-in for what it states nothing about");
            case RunOutcome.RanOutOfRoom it -> throw new AssertionError(
                    "row " + at + " of " + behavior.name() + " of " + module.name()
                            + " had no room for its answer");
        };
    }

    /**
     * What one of the behavior's rows answers, run through the entry the object carries for it.
     *
     * <p>Not the behavior handed the row's values: the values were written into the object when
     * the program crossed, and the entry is what the object offers to whoever runs its rows. Which
     * is what lets a row of a name the module keeps be run at all — a module's surface is what the
     * behavior's own symbol answers to, and a row is a different question.
     */
    RunOutcome rowAnsweredOrEnded(CheckedModule module, CheckedBehavior behavior,
                                  int at, List<StandsIn> standIns)
            throws IOException, InterruptedException {
        return observed(rowAtItsBoundary(module, behavior, at, standIns),
                behavior.signature().answers());
    }

    private BoundaryOutcome rowAtItsBoundary(CheckedModule module, CheckedBehavior behavior,
                                             int at, List<StandsIn> standIns)
            throws IOException, InterruptedException {
        return ran(linked(standIns), rowEntry(module, behavior, at), List.of(), List.of());
    }

    private static String rowEntry(CheckedModule module, CheckedBehavior behavior, int at) {
        return module.name() + "." + behavior.name().name() + ".example." + at;
    }

    /**
     * What a run at a boundary came back with: the JSON value the object wrote, or the reason it
     * wrote none.
     *
     * <p>Kept apart from {@link RunOutcome}, which is what a caller comparing against a row's own
     * value asks for. That comparison is over scalars today and is read off the JSON value by
     * {@link #observed}; nothing here reads the value off the Souther type it was declared at.
     */
    private sealed interface BoundaryOutcome {

        record Answered(JsonNode written) implements BoundaryOutcome {}

        record Aborted(AbortKind kind) implements BoundaryOutcome {}

        record StoodInForNothing() implements BoundaryOutcome {}

        record RanOutOfRoom() implements BoundaryOutcome {}
    }

    /** What questions asked in one scope came to, before the scope closed and as it closed. */
    private record InOneScope(List<BoundaryOutcome> outcomes, List<JsonNode> again,
                              boolean closed) {}

    /** One question: a behavior of the module, and what it is handed. */
    record Question(String behavior, List<ObservedValue> inputs) {

        Question {
            inputs = List.copyOf(inputs);
        }
    }

    /**
     * What questions asked in one scope, opened before the first and closed after the last, came
     * to: what each answered or why it did not, and whether, just before the scope closed, every
     * answer written in it still read as it was written, and the scope closed.
     *
     * <p>For what a run owes past a call that ended: that the scope it was made in and what was
     * made there are as they were. Asked one at a time, each question opens a scope of its own,
     * and the next is asked of the same process and never of the same scope.
     */
    ScopeAnswered inOneScope(CheckedModule module, List<Question> questions)
            throws IOException, InterruptedException {
        List<List<String>> asked = new ArrayList<>();
        List<Type> answers = new ArrayList<>();
        for (Question question : questions) {
            CheckedBehavior behavior = module.behaviors().stream()
                    .filter(it -> it.name().name().equals(question.behavior()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no behavior " + question.behavior()));
            published(module, behavior);
            List<Type> takes = behavior.signature().takes();
            List<String> words = new ArrayList<>();
            words.add(module.name() + "." + behavior.name().name());
            for (int at = 0; at < question.inputs().size(); at++) {
                words.add(written(question.inputs().get(at), takes.get(at)));
            }
            asked.add(words);
            answers.add(behavior.signature().answers());
        }
        InOneScope ran = serving(linked(List.of())).askInOneScope(asked);
        List<RunOutcome> outcomes = new ArrayList<>();
        List<JsonNode> written = new ArrayList<>();
        for (int at = 0; at < ran.outcomes().size(); at++) {
            BoundaryOutcome outcome = ran.outcomes().get(at);
            outcomes.add(observed(outcome, answers.get(at)));
            if (outcome instanceof BoundaryOutcome.Answered it) {
                written.add(it.written());
            }
        }
        return new ScopeAnswered(outcomes, ran.again().equals(written), ran.closed());
    }

    /**
     * What {@link #inOneScope} came to: each question's outcome, whether every answer written in
     * the scope read as it was written just before it closed, and whether it closed.
     */
    record ScopeAnswered(List<RunOutcome> outcomes, boolean keptAsWritten, boolean closed) {

        ScopeAnswered {
            outcomes = List.copyOf(outcomes);
        }
    }

    private static RunOutcome observed(BoundaryOutcome outcome, Type answers) {
        return switch (outcome) {
            case BoundaryOutcome.Answered it ->
                    new RunOutcome.Answered(observed(it.written(), answers));
            case BoundaryOutcome.Aborted it -> new RunOutcome.Aborted(it.kind());
            case BoundaryOutcome.StoodInForNothing it -> new RunOutcome.StoodInForNothing();
            case BoundaryOutcome.RanOutOfRoom it -> new RunOutcome.RanOutOfRoom();
        };
    }

    /**
     * A scalar the boundary wrote, or a list of them, as the value a row states. Decided by what
     * the JSON value is and not by the type the answer was declared at, so a boundary that wrote the
     * wrong kind of value is seen as having written it. Anything else is compared as the external
     * form it is, through {@link #externalAnswer}.
     *
     * <p>But for a number where a {@code Decimal} is declared. JSON writes an {@code Int} and a
     * {@code Decimal} alike, as a number, and a boundary writes a {@code Decimal} as its amount, so
     * {@code 100.00} is written {@code 100}: what the number is read as is the one thing the JSON
     * cannot say. It is read exactly, at the scale it was written at.
     */
    private static ObservedValue observed(JsonNode written, Type answers) {
        if (written.isArray()) {
            Type element = answers instanceof Type.ListOf list ? list.element() : answers;
            List<ObservedValue> elements = new ArrayList<>();
            for (JsonNode each : written) {
                elements.add(observed(each, element));
            }
            return new ObservedValue.Sequence(elements);
        }
        if (written.isNumber() && answers == Type.Prim.DECIMAL) {
            return new ObservedValue.Decimal(written.decimalValue());
        }
        if (written.isIntegralNumber() && written.canConvertToLong()) {
            return new ObservedValue.Integer(written.longValue());
        }
        if (written.isBoolean()) {
            return new ObservedValue.Bool(written.booleanValue());
        }
        if (written.isString() && answers instanceof Type.Prim it && temporal(it)) {
            return new ObservedValue.Temporal(observedTemporal(it, written.stringValue()));
        }
        if (written.isString()) {
            return new ObservedValue.Text(written.stringValue());
        }
        throw new AssertionError("the boundary wrote " + written
                + ", which is neither a scalar nor a list of them; compare external forms with"
                + " externalAnswer");
    }

    /**
     * A temporal the boundary wrote, as the checker's own observation of the same value writes it,
     * which is what a row's answer is compared against. The two agree on what a value is and part
     * on how a clock is spelt: a boundary writes a time of day as {@code LocalTime.toString} does,
     * without its seconds where they are nought, and an observation always writes them
     * ({@code Times.written}, {@code DateTimes.written}). A date and an instant are written alike
     * by both.
     */
    private static String observedTemporal(Type.Prim prim, String written) {
        return switch (prim) {
            case TIME -> souther.compiler.numeric.Times.written(java.time.LocalTime.parse(written));
            case DATETIME -> souther.compiler.numeric.DateTimes.written(
                    java.time.LocalDateTime.parse(written));
            default -> written;
        };
    }

    /** Numbers read as they were written: a fraction as the decimal it spells and not a double. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    /**
     * What the harness's own two lines say: a status on the first, and — only where it is
     * {@code ANSWERED} — the value on the second. A harness that failed on its own account, before
     * it could write either line, is neither {@link RunOutcome} case: it is this harness's own
     * failure and not a Souther computation's, so it is thrown rather than folded into one of them.
     */
    private BoundaryOutcome ran(Path executable, String entry, List<ObservedValue> inputs,
                                List<Type> takes) throws IOException, InterruptedException {
        List<String> asked = new ArrayList<>();
        asked.add(entry);
        for (int at = 0; at < inputs.size(); at++) {
            asked.add(written(inputs.get(at), takes.get(at)));
        }
        return serving(executable).ask(asked);
    }

    /**
     * A harness running for as long as the Running that started it, asked one question at a time.
     *
     * <p>One process for every question a linked program is asked, and not one each: starting a
     * process costs more than every run a row or a behavior makes, and the questions were paying it
     * once each. Each question is still a run of its own: the harness brackets every call, so what
     * one run made is given back before the next is asked. A harness that ends — a stand-in asked
     * for what nothing states ends it — is dropped, and the next question starts another.
     */
    private static final class Serving {

        private final Path executable;
        private final Running owner;
        private final Process process;
        private final java.io.BufferedWriter asking;
        private final java.io.BufferedReader answering;

        /**
         * {@code executable} serving, its stack held to {@code stack} KiB where that is not nought:
         * the limit a process is executed under is the stack its main thread starts with.
         */
        private Serving(Path executable, int stack, Running owner) throws IOException {
            this.executable = executable;
            this.owner = owner;
            List<String> command = stack == 0 ? List.of(executable.toString(), SERVE)
                    : List.of("/bin/sh", "-c", "ulimit -s " + stack + " && exec \"$0\" \"$1\"",
                            executable.toString(), SERVE);
            this.process = new ProcessBuilder(command).redirectErrorStream(true).start();
            this.asking = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                    process.getOutputStream(), StandardCharsets.UTF_8));
            this.answering = new java.io.BufferedReader(new java.io.InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8));
        }

        boolean alive() {
            return process.isAlive();
        }

        /**
         * Ended, and waited for: the harness is told there is nothing more to ask by the end of
         * what it reads, which it ends on, and is ended where it has not within a second.
         */
        void stop() {
            try {
                asking.close();
            } catch (IOException e) {
                // Ended below all the same.
            }
            try {
                if (!process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor();
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }

        /** One question, recorded as the stage it is. */
        BoundaryOutcome ask(List<String> words) throws IOException, InterruptedException {
            return Measured.stage("ask", () -> answer(words));
        }

        /**
         * What one question is answered: the words of its line are the entry and what it is
         * handed, none of which holds a space.
         */
        private synchronized BoundaryOutcome answer(List<String> words) throws IOException {
            asking.write(String.join(" ", words));
            asking.newLine();
            asking.flush();
            String status = answering.readLine();
            if (status == null || !status.strip().matches("[0-9]+")) {
                throw failed(words, status);
            }
            int said = Integer.parseInt(status.strip());
            if (said == ANSWERED) {
                // The JSON the boundary wrote is one line: every character JSON cannot hold bare,
                // a newline among them, is escaped in it.
                String value = answering.readLine();
                if (value == null) {
                    throw failed(words, status);
                }
                return new BoundaryOutcome.Answered(JSON.readTree(value));
            }
            if (said == FAKE_NO_OUTPUT) {
                return new BoundaryOutcome.StoodInForNothing();
            }
            if (said == RUN_NO_ROOM) {
                return new BoundaryOutcome.RanOutOfRoom();
            }
            return new BoundaryOutcome.Aborted(abortKindOf(said));
        }

        /**
         * Each question asked in one scope, which is closed after the last: what each came to,
         * every answer written read again just before the scope closed, and whether it closed.
         */
        InOneScope askInOneScope(List<List<String>> questions)
                throws IOException, InterruptedException {
            return Measured.stage("scope", () -> answerInOneScope(questions));
        }

        private synchronized InOneScope answerInOneScope(List<List<String>> questions)
                throws IOException {
            asking.write(OPEN);
            asking.newLine();
            asking.flush();
            String opened = answering.readLine();
            if (!OPEN.equals(opened)) {
                throw failed(List.of(OPEN), opened);
            }
            List<BoundaryOutcome> outcomes = new ArrayList<>();
            for (List<String> question : questions) {
                outcomes.add(answer(question));
            }
            asking.write(CLOSE);
            asking.newLine();
            asking.flush();
            String counted = answering.readLine();
            if (counted == null || !counted.strip().matches("[0-9]+")) {
                throw failed(List.of(CLOSE), counted);
            }
            List<JsonNode> again = new ArrayList<>();
            for (int at = Integer.parseInt(counted.strip()); at > 0; at--) {
                String value = answering.readLine();
                if (value == null) {
                    throw failed(List.of(CLOSE), counted);
                }
                again.add(JSON.readTree(value));
            }
            String closed = answering.readLine();
            if (closed == null || !closed.strip().matches("[01]")) {
                throw failed(List.of(CLOSE), closed);
            }
            return new InOneScope(outcomes, again, closed.strip().equals("1"));
        }

        /** The harness failing, with whatever it wrote before it did, and dropped. */
        private AssertionError failed(List<String> words, @Nullable String first) throws IOException {
            owner.dropped(executable, this);
            asking.close();
            StringBuilder said = new StringBuilder(first == null ? "" : first);
            for (String line = answering.readLine(); line != null; line = answering.readLine()) {
                said.append('\n').append(line);
            }
            String ended;
            try {
                ended = "exited " + process.waitFor();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                ended = "interrupted";
            }
            return new AssertionError("the harness itself failed rather than answering a status ("
                    + ended + ") when asked " + words + ": " + said);
        }
    }

    /**
     * What the harness is asked to do where its first argument is this: read a question a line,
     * the entry and what it is handed, and answer each as a run given the same on its command line
     * would. No entry is called this, since every name one has is a module's, and a module's name
     * begins with a letter.
     */
    private static final String SERVE = "--serve";

    /**
     * What a serving harness is asked to open a scope that every question after it is asked in,
     * until {@link #CLOSE}: a question then opens and closes no scope of its own, and every answer
     * it writes stays where it was written. No entry is called this, as none is called
     * {@link #SERVE}. Answered with itself.
     */
    private static final String OPEN = "open";

    /**
     * What a serving harness is asked to close the scope {@link #OPEN} opened: it writes how many
     * answers were written in it, each of them again as it stands now, and whether the scope closed.
     */
    private static final String CLOSE = "close";

    /**
     * What a row's entry answers where a stand-in the row states is asked for what the row states
     * nothing about: {@code souther_native_abi::FAKE_NO_OUTPUT}. No Souther computation answers it,
     * so it is not an abort.
     */
    static final int FAKE_NO_OUTPUT = recorded("status FAKE_NO_OUTPUT");

    /**
     * What a run answers where it had no room to work out or write an answer the language owes:
     * {@code souther_native_abi::RUN_NO_ROOM}. No Souther computation answers it, so it is not an
     * abort, and the run that answered it goes on serving the next question.
     */
    static final int RUN_NO_ROOM = recorded("status RUN_NO_ROOM");

    /**
     * The one status a generated function's status answers with when the pointer it was handed
     * holds the value: {@code souther_native_abi::ANSWERED}.
     */
    private static final int ANSWERED = recorded("const ANSWERED");

    /**
     * The number a line of the record of this generation's contract states ({@code
     * native/crates/abi/generations/<n>.txt}, `name = number`), which the abi crate's own test
     * holds to the constant it names. Read there rather than written here a second time, so the
     * harness, a third party to what generated code and the runtime agree on, cannot come to say a
     * number of its own.
     */
    private static int recorded(String name) {
        Path record = Repository.file("native", "crates", "abi", "generations", ABI + ".txt");
        try {
            return java.nio.file.Files.readAllLines(record, StandardCharsets.UTF_8).stream()
                    .filter(line -> line.startsWith(name + " = "))
                    .map(line -> Integer.parseInt(line.substring(name.length() + 3)))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError(record + " states no " + name));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * The wire number a status this harness read that is not {@link #ANSWERED} maps back to, held
     * to {@code native_status} in {@code souther-native-driver} the way {@link #ANSWERED} is held
     * to {@code souther_native_abi}: written here a second time because a test reading a native
     * run's own answer is, like the harness itself, on the far side of that crate's own boundary.
     * No default arm, so a member {@link AbortKind} adds and this driver's own mapping answers for
     * stops this compiling rather than this test reading it as whichever member happened to sit at
     * that number last.
     *
     * <p>Package-visible rather than private so {@code AbortStatusNumbersAgreeAcrossTheDriverAndTheHarnessTest}
     * can hold it to the fixture {@code native/crates/compiler/tests/abort_status.rs} writes it
     * against — the one place this copy and {@code native_status}'s own are checked to agree.
     */
    static AbortKind abortKindOf(int status) {
        return switch (status) {
            case 1 -> AbortKind.INVARIANT_NOT_HELD;
            case 2 -> AbortKind.ENSURES_NOT_HELD;
            case 3 -> AbortKind.UNREACHABLE_REACHED;
            case 4 -> AbortKind.DIVISION_BY_ZERO;
            case 5 -> AbortKind.REQUIRED_FORM_HAS_NO_PLACE;
            case 6 -> AbortKind.INVALID_BOUNDS;
            default -> throw new AssertionError("a status this harness has no AbortKind for: "
                    + status);
        };
    }

    /**
     * That the module publishes the name about to be reached.
     *
     * <p>A name a module keeps is named by that module and nothing else, and the object says so:
     * the symbol is local to it. Asked here rather than found out from a link that came up short,
     * so that reaching one says what was reached for.
     */
    private static void published(CheckedModule module, CheckedBehavior behavior) {
        if (module.publicationOf(behavior.name()) != Publication.PUBLISHED) {
            throw new AssertionError("`" + module.name() + "` keeps " + behavior.name()
                    + ", so nothing outside the object reaches it; a row of it is run through the"
                    + " entry the object carries for that row");
        }
    }

    /**
     * The executable built for these stand-ins, one for the program whichever entry is run
     * through it: which entry is run is handed to the process, so the linker was asked once for
     * however many behaviors and rows are asked about. One these were not built with is refused,
     * and not linked now.
     */
    private Path linked(List<StandsIn> standIns) {
        Path executable = executables.get(standIns.stream().map(StandsIn::stated).toList());
        if (executable == null) {
            throw new AssertionError("this Running was not built with these stand-ins: " + standIns
                    + "; name them where it is built");
        }
        return executable;
    }

    /**
     * Every entry the object carries that a harness here can call.
     *
     * <p>Which of the candidates the object carries is asked of the object, and not worked out
     * from the rules the compiler follows in deciding which behaviors get a boundary: a name kept
     * by its module, or implemented by another build, has none, and a harness declaring one
     * anyway would fail to link for it.
     */
    private static List<Entry> entries(CheckedProgram program, NativeArtifacts.Built object)
            throws IOException, InterruptedException {
        Set<String> carried = object.defined();
        List<Entry> entries = new ArrayList<>();
        for (CheckedModule module : program.modules()) {
            for (CheckedBehavior behavior : module.behaviors()) {
                String reached = module.name() + "." + behavior.name().name();
                List<Type> takes = behavior.signature().takes();
                String boundary = "souther" + ABI + "." + reached + "$boundary";
                if (carried.contains(PREFIX + boundary) && everyOneCrosses(takes)
                        && everyOneStandsIn(program, behavior.requirements())) {
                    entries.add(new Entry(reached, "souther" + ABI + "." + reached, takes,
                            behavior.requirements()));
                }
                // A row of a behavior a host implements is handed what answers it, as a behavior
                // is handed what it requires: the behavior itself is the one thing it requires.
                List<ValueName.Behavior> answering =
                        behavior.implementation() instanceof CheckedImplementation.Injected
                                ? List.of(behavior.name()) : null;
                for (int at = 0; at < behavior.rows().size(); at++) {
                    String symbol = "souther" + ABI + "." + reached + "$example$" + at;
                    if (carried.contains(PREFIX + symbol + "$boundary")
                            && (answering == null || everyOneStandsIn(program, answering))) {
                        entries.add(new Entry(reached + ".example." + at, symbol, List.of(),
                                answering));
                    }
                }
            }
        }
        return entries;
    }

    /**
     * Whether a stand-in here can be written for each of what a behavior requires: a C function
     * taking and answering what the dependency does, which {@link #cType} spells or refuses.
     *
     * <p>A row's entry is not asked this. What stands in for a row's dependencies is the object's
     * own, built from what the row states, and not a function written here.
     */
    private static boolean everyOneStandsIn(CheckedProgram program,
                                            List<ValueName.Behavior> requires) {
        for (ValueName.Behavior dependency : requires) {
            CheckedSignature signature = program.behavior(dependency).signature();
            List<Type> spoken = new ArrayList<>(signature.takes());
            spoken.add(signature.answers());
            for (Type type : spoken) {
                if (!(type instanceof Type.Ref) && !everyOneCrosses(List.of(type))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean everyOneCrosses(List<Type> takes) {
        for (Type taken : takes) {
            if (!(taken instanceof Type.Prim prim) || (prim != Type.Prim.INT
                    && prim != Type.Prim.BOOL && prim != Type.Prim.STRING
                    && prim != Type.Prim.DECIMAL && !temporal(prim))) {
                return false;
            }
        }
        return true;
    }

    /**
     * A C program that reaches whichever of the entries its first argument names, and writes out
     * what it wrote.
     *
     * <p>Which entry is a choice made when the process runs. What each entry's call is made of is
     * not: the arity and the widths are written into the function for that entry, and a harness
     * that took them as data would be making the call from something other than what is being
     * called.
     *
     * <p>The call is bracketed, which is how a Souther value is freed: nothing frees one on its
     * own, and what the run made is dropped in a single go by the caller. Bracketed here even
     * where one call is all that happens, because a harness that never gave the room back would be
     * a harness the contract had never been put to.
     */
    private static String harnessFor(CheckedProgram program, List<Entry> entries,
                                     List<StandsIn> standIns) {
        // What stands in for each dependency an entry requires, counted out here: a C function of
        // what a capability's code is, and a capability of it. What it is called in C means
        // nothing, and two modules declaring a dependency of one name are two of these.
        Map<ValueName.Behavior, String> standing = new LinkedHashMap<>();
        StringJoiner supplied = new StringJoiner("\n");
        for (Entry entry : entries) {
            for (ValueName.Behavior dependency : entry.requires() == null
                    ? List.<ValueName.Behavior>of() : entry.requires()) {
                if (!standing.containsKey(dependency)) {
                    String named = "standsIn" + standing.size();
                    standing.put(dependency, named);
                    supplied.add(standingIn(program, named, dependency,
                            stated(standIns, dependency)));
                }
            }
        }
        StringBuilder declared = new StringBuilder();
        StringBuilder reaching = new StringBuilder();
        StringBuilder chosen = new StringBuilder();
        boolean text = false;
        for (int number = 0; number < entries.size(); number++) {
            Entry entry = entries.get(number);
            List<String> taken = new ArrayList<>();
            List<String> given = new ArrayList<>();
            for (int at = 0; at < entry.takes().size(); at++) {
                taken.add(cType(entry.takes().get(at)));
                // What a run hands over starts after the process's name and the entry's.
                given.add(read(entry.takes().get(at), at + 2));
            }
            // One more parameter than the Souther signature shows: room the boundary writes its
            // JSON through, as a string of the runtime's layout. What the answer is written as is
            // the object's to say, so nothing here depends on the type it was declared at.
            taken.add("const uint8_t **");
            given.add("answered");
            text |= textCrossesHere(entry.takes());
            // What a behavior was constructed with, first: a capability for each dependency, in
            // the order it requires them, or null where it requires none.
            if (entry.requires() != null) {
                taken.addFirst("const capability *const *");
                if (entry.requires().isEmpty()) {
                    given.addFirst("NULL");
                } else {
                    given.addFirst("requires" + number);
                    declared.append("static const capability *const requires%d[] = {%s};\n"
                            .formatted(number, String.join(", ", entry.requires().stream()
                                    .map(it -> "&" + standing.get(it) + "Capability").toList())));
                }
            }

            declared.append("extern uint32_t reached%d(%s) __asm__(\"%s%s$boundary\");\n"
                    .formatted(number, takenIn(taken), PREFIX, entry.symbol()));
            reaching.append("""
                    static uint32_t call%d(char **argv, const uint8_t **answered) {
                        return reached%d(%s);
                    }

                    """.formatted(number, number, String.join(", ", given)));
            chosen.append("""
                        if (strcmp(argv[1], "%s") == 0) {
                            if (argc != %d) {
                                return 2;
                            }
                            status = call%d(argv, &answered);
                        }
                        else\s""".formatted(entry.name(), entry.takes().size() + 2, number));
        }

        return """
                #define _POSIX_C_SOURCE 200809L
                #include <inttypes.h>
                #include <stdint.h>
                #include <stdio.h>
                #include <stdlib.h>
                #include <string.h>

                /* The most words a question to a serving harness is: its entry and what it hands. */
                #define ASKED 64

                /* A capability, as the object lays one out: its code and what the code is handed. */
                typedef struct { void (*invoke)(void); const void *environment; } capability;

                %s%s

                %s
                extern int64_t souther_scope_open(void);
                extern uint8_t souther_scope_close(int64_t);
                extern int64_t souther_string_length(const uint8_t *);
                extern const uint8_t *souther_string_bytes(const uint8_t *);

                /* The scope every question is asked in until it is closed, where the one asking
                   opened one, and nought where each question opens and closes its own; and every
                   answer written in it, read again before it closes. */
                static int64_t held = 0;
                static const uint8_t *kept[ASKED];
                static int keeping = 0;

                %s
                static int run(int argc, char **argv) {
                    int64_t scope = held != 0 ? held : souther_scope_open();
                    const uint8_t *answered;
                    uint32_t status;
                %s
                    {
                        return 2;
                    }
                    printf("%%u\\n", status);
                    if (status == %d) {
                        fwrite(souther_string_bytes(answered), 1,
                                (size_t) souther_string_length(answered), stdout);
                        printf("\\n");
                        if (held != 0) {
                            if (keeping == ASKED) {
                                return 2;
                            }
                            kept[keeping++] = answered;
                        }
                    }
                    if (held == 0) {
                        souther_scope_close(scope);
                    }
                    return 0;
                }

                int main(int argc, char **argv) {
                    if (argc < 2) {
                        return 2;
                    }
                    if (strcmp(argv[1], "%s") != 0) {
                        return run(argc, argv);
                    }
                    char *line = NULL;
                    size_t room = 0;
                    while (getline(&line, &room, stdin) != -1) {
                        /* A scope every question until the next close is asked in. */
                        if (strcmp(line, "%s\\n") == 0 && held == 0) {
                            held = souther_scope_open();
                            keeping = 0;
                            printf("%s\\n");
                            fflush(stdout);
                            continue;
                        }
                        /* Every answer written in it read again, where it still stands, and then
                           whether the scope closed. */
                        if (strcmp(line, "%s\\n") == 0 && held != 0) {
                            printf("%%d\\n", keeping);
                            for (int at = 0; at < keeping; at++) {
                                fwrite(souther_string_bytes(kept[at]), 1,
                                        (size_t) souther_string_length(kept[at]), stdout);
                                printf("\\n");
                            }
                            printf("%%u\\n", souther_scope_close(held));
                            held = 0;
                            keeping = 0;
                            fflush(stdout);
                            continue;
                        }
                        /* Words a space apart, an empty one kept: the empty text is written as
                           nothing. */
                        char *asked[ASKED];
                        int count = 0;
                        asked[count++] = argv[0];
                        asked[count++] = line;
                        for (char *at = line; *at != '\\0'; at++) {
                            if (*at == '\\n') {
                                *at = '\\0';
                                break;
                            }
                            if (*at == ' ') {
                                if (count == ASKED) {
                                    return 2;
                                }
                                *at = '\\0';
                                asked[count++] = at + 1;
                            }
                        }
                        if (run(count, asked) != 0) {
                            printf("refused\\n");
                        }
                        fflush(stdout);
                    }
                    free(line);
                    return 0;
                }
                """.formatted(
                text ? TEXT_CROSSING : "",
                supplied.toString(),
                declared,
                reaching,
                chosen,
                ANSWERED,
                SERVE,
                OPEN,
                OPEN,
                CLOSE);
    }

    /** What `standIns` states `dependency` answers, and null where it states nothing of it. */
    private static @Nullable StandsIn stated(List<StandsIn> standIns, ValueName.Behavior dependency) {
        for (StandsIn standsIn : standIns) {
            if (standsIn.dependency().equals(dependency)) {
                return standsIn;
            }
        }
        return null;
    }

    /**
     * A C function standing in for one dependency as a capability's code, and a capability of it.
     *
     * <p>The row says what the dependency answers, entry by entry, and this is that table. Arguments
     * it was not told about end the run rather than answering something: a stand-in asked for what
     * the row never stated would be this harness deciding what the dependency does, which is the
     * row's to say. A dependency the row is silent about is stood in for all the same, and ends the
     * run the same way wherever it is reached.
     *
     * <p>What it is called in C is handed in, and it is a physical name that means nothing.
     */
    private static String standingIn(CheckedProgram program, String reached,
                                     ValueName.Behavior dependency, @Nullable StandsIn standsIn) {
        CheckedSignature signature = program.behavior(dependency).signature();
        List<Type> takes = signature.takes();
        List<String> taken = new ArrayList<>();
        for (int at = 0; at < takes.size(); at++) {
            taken.add(cType(takes.get(at)) + " a" + at);
        }
        // What a capability's code is handed first, then what the dependency takes, and room for
        // the answer, the same as every generated function: a generated object calls it through
        // the capability, hands it room for the answer and reads a status back.
        taken.addFirst("const void *environment");
        taken.add(cType(signature.answers()) + " *out");
        String parameters = takenIn(taken);

        StringBuilder answering = new StringBuilder();
        String otherwise = "    exit(3);\n";
        if (standsIn != null) {
            StoodIn stated = standsIn.stated();
            for (StoodIn.Entry entry : stated.entries()) {
                List<String> asked = new ArrayList<>();
                for (int at = 0; at < entry.arguments().size(); at++) {
                    asked.add("a" + at + " == " + asC(entry.arguments().get(at)));
                }
                answering.append("    if (%s) { *out = %s; return 0; }\n"
                        .formatted(everyOneOf(asked), asC(entry.answer())));
            }
            otherwise = switch (stated.otherwise()) {
                case StoodIn.Otherwise.Answer it -> "    *out = " + asC(it.value()) + ";\n    return 0;\n";
                case StoodIn.Otherwise.NothingStated it -> "    exit(3);\n";
            };
        }

        return ("static uint32_t %s(%s) {\n%s%s}\n"
                + "static const capability %sCapability = {(void (*)(void)) %s, NULL};")
                .formatted(reached, parameters, answering, otherwise, reached, reached);
    }

    /**
     * A condition that holds where every one of these does.
     *
     * <p>Where there are none it is what holds anyway. A behavior that takes nothing is asked one
     * way and no other, so an entry stating no arguments is the entry for that call — and joining
     * nothing without saying what joining nothing comes to leaves an `if ()` no compiler reads.
     */
    private static String everyOneOf(List<String> asked) {
        if (asked.isEmpty()) {
            return "1";
        }
        return String.join(" && ", asked);
    }

    /**
     * What a C declaration takes, written the way C spells taking nothing.
     *
     * <p>Empty parentheses say a function whose parameters are unspecified rather than one that
     * takes none, which is a different declaration and not the one meant here.
     */
    private static String takenIn(List<String> taken) {
        if (taken.isEmpty()) {
            return "void";
        }
        return String.join(", ", taken);
    }

    /**
     * The symbol a host reaches an operation on a declared type through, as the linker on this
     * platform spells it: {@code operation} is {@code construct}, {@code case}, {@code decode},
     * {@code encode} or {@code field$<name>}.
     *
     * <p>Written a second time for the reason every spelling here is, and only for names that are
     * ASCII letters and digits, which the C name writes as they are: {@code
     * souther_native_abi::host_module} escapes everything else, and a copy of the escaping here
     * would be a second one to keep in step. A name outside that is refused rather than spelt
     * wrongly.
     */
    static String hostSymbol(String module, String type, String operation) {
        StringBuilder symbol = new StringBuilder(PREFIX).append("souther").append(ABI);
        for (String segment : module.split("\\.", -1)) {
            symbol.append("_m_").append(plain(segment));
        }
        symbol.append("_t_").append(plain(type));
        if (operation.startsWith("field$")) {
            symbol.append("_f_").append(plain(operation.substring("field$".length())));
        } else {
            symbol.append('_').append(plain(operation));
        }
        return symbol.toString();
    }

    private static String plain(String name) {
        if (!name.matches("[A-Za-z0-9]+")) {
            throw new IllegalArgumentException(name + " is escaped in a C name, and not spelt here");
        }
        return name;
    }

    /**
     * The hosts these tests link and run on. Any other is refused when this class is loaded,
     * rather than read as whichever of the two it is not.
     */
    enum Host {
        DARWIN, LINUX;

        static Host ofThisMachine() {
            String name = System.getProperty("os.name", "").toLowerCase();
            if (name.contains("mac")) {
                return DARWIN;
            }
            if (name.contains("linux")) {
                return LINUX;
            }
            throw new IllegalStateException("these tests link on macOS and Linux, and not on "
                    + name);
        }
    }

    static final Host HOST = Host.ofThisMachine();

    /**
     * What the linker on this platform calls a symbol the object names.
     *
     * <p>Mach-O writes an underscore before every one and ELF writes none. The object carries
     * whichever its format takes, so what needs saying here is only what a C declaration has to be
     * written with to reach it.
     */
    static final String PREFIX = switch (HOST) {
        case DARWIN -> "_";
        case LINUX -> "";
    };

    /** Whether a primitive is one of the four temporals, each made of the text that names it. */
    private static boolean temporal(Type.Prim prim) {
        return prim == Type.Prim.DATE || prim == Type.Prim.TIME
                || prim == Type.Prim.DATETIME || prim == Type.Prim.INSTANT;
    }

    /** Whether this harness has a string to make, which a `Decimal` is made of too. */
    private static boolean textCrossesHere(List<Type> takes) {
        for (Type taken : takes) {
            if (prim(taken) == Type.Prim.STRING || prim(taken) == Type.Prim.DECIMAL
                    || temporal(prim(taken))) {
                return true;
            }
        }
        return false;
    }

    /**
     * What this harness makes a string with.
     *
     * <p>Hex, which is not for anyone to read. A string is bytes and a Souther one may hold a
     * newline or a nought; handed over as itself on a command line it would be cut short by the
     * first nought, and that would not look like a string being mishandled — it would look like
     * the program having answered something else.
     *
     * <p>The layout is nowhere here. A string is made and taken apart through the runtime, which
     * is the one place besides the {@code abi} crate that says what one is made of.
     */
    private static final String TEXT_CROSSING = """
            extern uint8_t souther_string_of_utf8(const uint8_t *, int64_t, const uint8_t **);

            static const uint8_t *readText(const char *hex) {
                size_t length = strlen(hex) / 2;
                uint8_t *bytes = malloc(length + 1);
                for (size_t at = 0; at < length; at++) {
                    unsigned byte;
                    sscanf(hex + 2 * at, "%2x", &byte);
                    bytes[at] = (uint8_t) byte;
                }
                const uint8_t *held = NULL;
                souther_string_of_utf8(bytes, (int64_t) length, &held);
                free(bytes);
                return held;
            }

            extern uint8_t souther_decimal_of_parts(const uint8_t *, int64_t, int64_t, const void **);

            /* A Decimal handed over as its integer, a colon and its scale, made through the runtime
               as a host makes one: the unscaled digits are bytes and a count, not a String, since
               they are never fallible on what a String holds. */
            static const void *readDecimal(const char *written) {
                const char *colon = strchr(written, ':');
                const void *made = NULL;
                souther_decimal_of_parts((const uint8_t *) written, (int64_t) (colon - written),
                        strtoll(colon + 1, NULL, 10), &made);
                return made;
            }

            extern uint8_t souther_date_of_parts(int64_t, int64_t, int64_t, const void **);
            extern uint8_t souther_time_of_parts(int64_t, int64_t, int64_t, const void **);
            extern uint8_t souther_datetime_of_parts(int64_t, int64_t, int64_t, int64_t, int64_t,
                    int64_t, const void **);
            extern uint8_t souther_instant_of_parts(int64_t, int64_t, const void **);

            /* The colon-separated numbers a temporal is handed over as. */
            static void readParts(const char *written, int64_t *parts, int count) {
                char *at = (char *) written;
                for (int each = 0; each < count; each++) {
                    parts[each] = strtoll(at, &at, 10);
                    if (*at == ':') {
                        at++;
                    }
                }
            }

            /* A temporal handed over as the numbers it means, made through the runtime as a host
               makes one. */
            static const void *readDate(const char *written) {
                int64_t p[3];
                const void *made = NULL;
                readParts(written, p, 3);
                souther_date_of_parts(p[0], p[1], p[2], &made);
                return made;
            }

            static const void *readTime(const char *written) {
                int64_t p[3];
                const void *made = NULL;
                readParts(written, p, 3);
                souther_time_of_parts(p[0], p[1], p[2], &made);
                return made;
            }

            static const void *readDateTime(const char *written) {
                int64_t p[6];
                const void *made = NULL;
                readParts(written, p, 6);
                souther_datetime_of_parts(p[0], p[1], p[2], p[3], p[4], p[5], &made);
                return made;
            }

            static const void *readInstant(const char *written) {
                int64_t p[2];
                const void *made = NULL;
                readParts(written, p, 2);
                souther_instant_of_parts(p[0], p[1], &made);
                return made;
            }

            """;

    private static String cType(Type type) {
        // A value of a declared type is the address of what it is made of. What the harness does
        // with one is take it and hand it on, which needs no layout; a stand-in comparing one
        // against a value its table states would need one, and asC refuses that.
        if (type instanceof Type.Ref) {
            return "const void *";
        }
        return switch (prim(type)) {
            case INT -> "int64_t";
            case BOOL -> "int8_t";
            case STRING -> "const uint8_t *";
            case DECIMAL, DATE, TIME, DATETIME, INSTANT -> "const void *";
            default -> throw new AssertionError("no harness writes a " + type + " yet");
        };
    }

    private static String read(Type type, int at) {
        return switch (prim(type)) {
            case INT -> "strtoll(argv[" + at + "], NULL, 10)";
            case BOOL -> "(int8_t) (strtoll(argv[" + at + "], NULL, 10) != 0)";
            case STRING -> "readText(argv[" + at + "])";
            case DECIMAL -> "readDecimal(argv[" + at + "])";
            case DATE -> "readDate(argv[" + at + "])";
            case TIME -> "readTime(argv[" + at + "])";
            case DATETIME -> "readDateTime(argv[" + at + "])";
            case INSTANT -> "readInstant(argv[" + at + "])";
            default -> throw new AssertionError("no harness reads a " + type + " yet");
        };
    }

    /** A value as the command line carries it, which is where a run is handed what it takes. */
    private static String written(ObservedValue given, Type type) {
        return switch (given) {
            case ObservedValue.Integer it -> Long.toString(it.value());
            case ObservedValue.Bool it -> it.value() ? "1" : "0";
            case ObservedValue.Text it -> hex(it.value().getBytes(StandardCharsets.UTF_8));
            // Its integer and its scale, which is what a host makes one of.
            case ObservedValue.Decimal it -> it.value().unscaledValue() + ":" + it.value().scale();
            // The numbers it means, colon-separated, which is what a host makes one of.
            case ObservedValue.Temporal it -> parts(prim(type), it.iso());
            default -> throw new AssertionError("no harness hands over a " + given + " yet");
        };
    }

    /**
     * The same value as a C expression, which is a different question.
     *
     * <p>A stand-in is a table written into the harness rather than values handed to a process, so
     * what it takes is what C spells and not what a command line carries. The two agree for a
     * number and for a truth, and a string is where they stop agreeing: it is made rather than
     * written, and two of them are compared through the runtime rather than with {@code ==}. No
     * row here needs one yet, and a spelling invented for a row that does not exist would be
     * checked by nothing.
     */
    private static String asC(ObservedValue given) {
        return switch (given) {
            case ObservedValue.Integer it -> Long.toString(it.value());
            case ObservedValue.Bool it -> it.value() ? "1" : "0";
            default -> throw new AssertionError("no harness stands in over a " + given + " yet");
        };
    }

    /** The numbers a temporal of {@code prim}, written as {@code iso}, means, as a host hands them. */
    private static String parts(Type.Prim prim, String iso) {
        return switch (prim) {
            case DATE -> {
                java.time.LocalDate date = java.time.LocalDate.parse(iso);
                yield date.getYear() + ":" + date.getMonthValue() + ":" + date.getDayOfMonth();
            }
            case TIME -> {
                java.time.LocalTime time = java.time.LocalTime.parse(iso);
                yield time.getHour() + ":" + time.getMinute() + ":" + time.getSecond();
            }
            case DATETIME -> {
                java.time.LocalDateTime at = java.time.LocalDateTime.parse(iso);
                yield at.getYear() + ":" + at.getMonthValue() + ":" + at.getDayOfMonth() + ":"
                        + at.getHour() + ":" + at.getMinute() + ":" + at.getSecond();
            }
            case INSTANT -> {
                java.time.Instant at = java.time.Instant.parse(iso);
                yield at.getEpochSecond() + ":" + at.getNano();
            }
            default -> throw new AssertionError("no temporal is a " + prim);
        };
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte each : bytes) {
            out.append("%02x".formatted(each & 0xff));
        }
        return out.toString();
    }

    private static Type.Prim prim(Type type) {
        if (type instanceof Type.Prim it) {
            return it;
        }
        throw new AssertionError("no harness crosses a " + type + " yet");
    }
}
