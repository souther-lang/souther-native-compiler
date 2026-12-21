package souther.bindings.testkit;

import souther.bindings.BindingInput;
import souther.bindings.Declarations;
import souther.bindings.Manifest;
import souther.bindings.SurfaceFingerprint;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** A library {@link SoutherBindingTest#compile} built: what a generator is handed, and what a host loads. */
public final class TestLibrary {

    private final BindingInput bindingInput;
    private final Path header;
    private final Linking linking;
    private Path library;

    /** How the library is had, the first time it is asked for. */
    interface Linking {
        Path linked() throws IOException;
    }

    TestLibrary(BindingInput bindingInput, Path header, Linking linking) {
        this.bindingInput = bindingInput;
        this.header = header;
        this.linking = linking;
    }

    /** What the command hands a generator for this library. */
    public BindingInput bindingInput() {
        return bindingInput;
    }

    /**
     * What a generator would be handed had the manifest given a host no way to call
     * {@code behavior} of {@code module}, and said everything else as it does: what the behavior
     * requires is still what the manifest says constructing it requires.
     */
    public BindingInput withNoCallTo(String module, String behavior) {
        return withNoCallTo(bindingInput, module, behavior);
    }

    /**
     * {@code input} as {@link #withNoCallTo(String, String)} restates this library's. What tells
     * the cases of a union the behavior answers apart goes with the call, as a manifest holds the
     * two to be there together.
     */
    public static BindingInput withNoCallTo(BindingInput input, String module, String behavior) {
        return saying(input, module, it -> it.behaviors().stream()
                .map(each -> each.name().equals(behavior)
                        ? new Manifest.Behavior(each.name(), each.parameters(),
                                new Manifest.Answer(each.answers().type(),
                                        each.answers().union() == null ? null
                                                : new Manifest.UnionAnswer(
                                                        each.answers().union().cases(), null)),
                                new Manifest.Reach.Unavailable<>())
                        : each)
                .toList(), Manifest.Module::constructions);
    }

    /**
     * What a generator would be handed had the manifest said constructing {@code behavior} of
     * {@code module} requires nothing, and said everything else as it does. The language has a
     * behavior that requires nothing required by none, and a manifest is not held to that: this is
     * how a test asks a generator about the manifest that says otherwise.
     */
    public BindingInput constructedFromNothing(String module, String behavior) {
        return saying(bindingInput, module, Manifest.Module::behaviors,
                it -> it.constructions().stream()
                        .map(each -> each.name().equals(behavior)
                                ? new Manifest.Construction(each.name(), List.of(), each.bind())
                                : each)
                        .toList());
    }

    /**
     * {@code input} with one module restated. What comes back is what a generator is asked about
     * and nothing a host loads: the library this was built with says what the manifest said before,
     * so it is a {@link BindingInput} with no library beside it.
     */
    private static BindingInput saying(
            BindingInput input, String module,
            Function<Manifest.Module, List<Manifest.Behavior>> behaviors,
            Function<Manifest.Module, List<Manifest.Construction>> constructions) {
        return restated(input, modules -> modules.stream()
                .map(it -> !it.name().equals(module) ? it
                        : new Manifest.Module(it.name(), behaviors.apply(it),
                                constructions.apply(it), it.injections(), it.values(),
                                it.declarations(), it.lists(), it.functions()))
                .toList());
    }

    /**
     * {@code input} with its modules restated as {@code restating} says, for what no source a test
     * can write says: a function value, which no source publishes, beside a type of some name, or
     * said by two modules. A {@link BindingInput} with no library beside it, as above.
     */
    public static BindingInput restated(BindingInput input,
                                        UnaryOperator<List<Manifest.Module>> restating) {
        Manifest manifest = input.manifest();
        return new BindingInput(Manifest.of(manifest.statuses(), manifest.outcomes(),
                manifest.cases(), restating.apply(manifest.modules())), input.declarations(),
                input.fingerprint());
    }

    /**
     * What a generator would be handed for modules of these names that declare nothing: for a
     * question the names alone decide, such as where each module is written, which no library has
     * to be built to ask.
     */
    public static BindingInput ofModules(String... names) {
        List<Manifest.Module> modules = Arrays.stream(names)
                .map(name -> new Manifest.Module(name, List.of(), List.of(), List.of(), List.of(),
                        List.of(), List.of(), List.of()))
                .toList();
        byte[] nothing = new byte[0];
        return new BindingInput(Manifest.of(Map.of(), Map.of(), List.of(), modules),
                Declarations.of(nothing), SurfaceFingerprint.of(nothing, nothing));
    }

    /**
     * The shared library a host of the binding loads, linked the first time it is asked for. A
     * build writes what the binding was generated from again, the same bytes, beside it.
     */
    public synchronized Path library() {
        if (library == null) {
            try {
                library = linking.linked();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return library;
    }

    /** The C header of the library. */
    public Path header() {
        return header;
    }

    /**
     * Another library of the same build, at {@code into}: the shared library, its header and the
     * declarations the header includes copied there, which a loader takes for another library, as it would a second build of the same
     * model, at the cost of a copy and not a build. A test that needs two libraries of one model,
     * to hold what one made apart from the other, takes this.
     */
    public TestLibrary copiedTo(Path into) throws IOException {
        Files.createDirectories(into);
        Path copiedLibrary = into.resolve(library().getFileName());
        Path copiedHeader = into.resolve(header.getFileName());
        Files.copy(library(), copiedLibrary, StandardCopyOption.COPY_ATTRIBUTES);
        Files.copy(header, copiedHeader, StandardCopyOption.COPY_ATTRIBUTES);
        // The header includes the declarations from beside it.
        Path declarations = header.resolveSibling("souther.ffi.h");
        Files.copy(declarations, into.resolve(declarations.getFileName()),
                StandardCopyOption.COPY_ATTRIBUTES);
        return new TestLibrary(bindingInput, copiedHeader, () -> copiedLibrary);
    }
}
