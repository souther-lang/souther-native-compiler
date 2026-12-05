package souther.bindings.testkit;

import souther.bindings.BindingInput;
import souther.bindings.Manifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.Function;

/** A library {@link SoutherBindingTest#compile} built: what a generator is handed, and what a host loads. */
public final class TestLibrary {

    private final BindingInput bindingInput;
    private final Path library;
    private final Path header;

    TestLibrary(BindingInput bindingInput, Path library, Path header) {
        this.bindingInput = bindingInput;
        this.library = library;
        this.header = header;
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
    public TestLibrary withNoCallTo(String module, String behavior) {
        return saying(module, it -> it.behaviors().stream()
                .map(each -> each.name().equals(behavior)
                        ? new Manifest.Behavior(each.name(), each.parameters(), each.answers(),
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
    public TestLibrary constructedFromNothing(String module, String behavior) {
        return saying(module, Manifest.Module::behaviors, it -> it.constructions().stream()
                .map(each -> each.name().equals(behavior)
                        ? new Manifest.Construction(each.name(), List.of(), each.bind())
                        : each)
                .toList());
    }

    private TestLibrary saying(
            String module, Function<Manifest.Module, List<Manifest.Behavior>> behaviors,
            Function<Manifest.Module, List<Manifest.Construction>> constructions) {
        Manifest manifest = bindingInput.manifest();
        List<Manifest.Module> modules = manifest.modules().stream()
                .map(it -> !it.name().equals(module) ? it
                        : new Manifest.Module(it.name(), behaviors.apply(it),
                                constructions.apply(it), it.injections(), it.values(),
                                it.declarations(), it.lists(), it.functions()))
                .toList();
        return new TestLibrary(new BindingInput(Manifest.of(manifest.statuses(),
                manifest.outcomes(), manifest.cases(), modules), bindingInput.declarations(),
                bindingInput.fingerprint()), library, header);
    }

    /** The shared library a host of the binding loads. */
    public Path library() {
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
        Path copiedLibrary = into.resolve(library.getFileName());
        Path copiedHeader = into.resolve(header.getFileName());
        Files.copy(library, copiedLibrary, StandardCopyOption.COPY_ATTRIBUTES);
        Files.copy(header, copiedHeader, StandardCopyOption.COPY_ATTRIBUTES);
        // The header includes the declarations from beside it.
        Path declarations = header.resolveSibling("souther.ffi.h");
        Files.copy(declarations, into.resolve(declarations.getFileName()),
                StandardCopyOption.COPY_ATTRIBUTES);
        return new TestLibrary(bindingInput, copiedLibrary, copiedHeader);
    }
}
