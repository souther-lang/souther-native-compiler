package souther.bindings.testkit;

import souther.bindings.BindingInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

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
