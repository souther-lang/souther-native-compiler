package souther.bindings.php;

import souther.bindings.BindingInput;
import souther.bindings.Declarations;
import souther.bindings.SurfaceFingerprint;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.BindingDirectory;
import souther.nativecode.Generated;
import souther.nativecode.ManifestReader;
import souther.nativecode.NativeCompiler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The PHP binding of a library a test built, generated from what the build wrote beside it. */
final class LibraryBinding {

    private LibraryBinding() {
    }

    static Generated generated(TestLibrary library, Path into, String namespace)
            throws IOException {
        return fromInput(library.bindingInput(), into, namespace);
    }

    /**
     * From a library built by the compiler itself, for a test that reads or changes the manifest the
     * build wrote, or builds from a document no checked program writes: neither is anything the
     * testkit hands over, since the manifest's form is the compiler's own.
     */
    static Generated generated(NativeCompiler.Surface library, Path into, String namespace)
            throws IOException {
        return fromInput(ManifestReader.input(library.manifest(), library.declarations()), into,
                namespace);
    }

    /**
     * From a manifest and declarations at these files that no build wrote together, as a binding of
     * another form of a model is: its surface is the digest of these two, as the command's would be.
     */
    static Generated generated(Path manifest, Path declarations, Path into, String namespace)
            throws IOException {
        return fromInput(ManifestReader.input(manifest, declarations), into, namespace);
    }

    /**
     * From {@code manifest}, a change made by hand to the one {@code library} wrote, standing in for
     * what the compiler does not write from any source yet. The binding keeps the library's own
     * surface, as it would if the compiler had written the change, so that it loads the library it
     * was changed from; a binding generated from the changed bytes would be refused there, as it is
     * of another manifest than the library was linked beside.
     */
    static Generated changed(Path manifest, NativeCompiler.Surface library, Path into,
                             String namespace) throws IOException {
        return fromInput(changed(manifest, library), into, namespace);
    }

    /** What {@link #changed(Path, NativeCompiler.Surface, Path, String)} generates a binding from. */
    static BindingInput changed(Path manifest, NativeCompiler.Surface library) throws IOException {
        byte[] declarations = Files.readAllBytes(library.declarations());
        return new BindingInput(ManifestReader.read(manifest), Declarations.of(declarations),
                SurfaceFingerprint.of(Files.readAllBytes(library.manifest()), declarations));
    }

    /**
     * From {@code input}, written and put in place as the command does: replacing a binding of this
     * generator that was there, and nothing else. The mark says the artifact of no jar, since none
     * was loaded.
     */
    static Generated fromInput(BindingInput input, Path into, String namespace)
            throws IOException {
        return Generated.of(BindingDirectory.written(into, new BindingDirectory.Mark("php",
                        new BindingDirectory.Artifact.Local("0".repeat(64))),
                staging -> PhpBindings.generate(input, staging, namespace)));
    }
}
