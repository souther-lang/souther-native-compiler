package souther.bindings.testkit;

import souther.compiler.CompilationSources;
import souther.compiler.CompilationSources.SourceFile;
import souther.compiler.diag.CompileException;
import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;
import souther.nativecode.ManifestReader;
import souther.nativecode.NativeCompiler;
import souther.nativecode.NotLowered;
import souther.nativecode.Refusal;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Souther sources built into a library, for a test of a binding generator: the input the command
 * would hand the generator, and the library and header a host of the binding loads.
 *
 * <p>Built by the compiler and the driver of the release this testkit belongs to, as the command of
 * that release would build them, so a generator tested here is tested against what it will be given.
 * The test says where the library is written; the testkit keeps no directory of its own. What a
 * generator is handed is written first, and the library is linked the first time a test asks for
 * it, so a test that only generates a binding links nothing.
 *
 * <pre>{@code
 * @Test
 * void aBindingIsWritten(@TempDir Path into) throws Exception {
 *     TestLibrary library = SoutherBindingTest.compile(into.resolve("native"), """
 *             module shop exposing ( total )
 *             ...
 *             """);
 *     new MyGenerator().generate(library.bindingInput(), into.resolve("binding"), Map.of(...));
 * }
 * }</pre>
 */
public final class SoutherBindingTest {

    /**
     * The programs being checked, each held until its check is done, so that one asked for while
     * it is being checked is waited for and not checked a second time: host scenarios are prepared
     * at once, and two may be built of one program.
     *
     * <p>Kept apart from {@link #CHECKED}, whose rule for keeping would otherwise drop one still
     * being checked. The compiler's tests keep their programs the same way, through a class of
     * theirs this published testkit cannot depend on.
     */
    private static final Map<List<String>, FutureTask<CheckedProgram>>
            CHECKING = new HashMap<>();

    /**
     * The programs checked most recently, since checking one runs every row it states and a test
     * class often builds one program several times.
     */
    private static final Map<List<String>, CheckedProgram> CHECKED =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<List<String>, CheckedProgram> eldest) {
                    return size() > 16;
                }
            };

    private SoutherBindingTest() {
    }

    /**
     * {@code sources}, one module each, built into a library in {@code into}.
     *
     * @throws IllegalArgumentException where the sources are not a program the language takes, or
     *                                  one the native backend does not write yet
     * @throws IOException              where the driver could not be had or could not build it
     */
    public static TestLibrary compile(Path into, String... sources) throws IOException {
        if (sources.length == 0) {
            throw new IllegalArgumentException("a library is built from at least one module");
        }
        CheckedProgram program = checked(List.of(sources));
        NativeCompiler.Surface surface = driven(into,
                () -> NativeCompiler.surface(program, into, NativeToolchain.driver()));
        return new TestLibrary(ManifestReader.input(surface.manifest(), surface.declarations()),
                surface.header(), () -> driven(into, () -> NativeCompiler.library(
                        program, List.of(), into, NativeToolchain.driver())).library());
    }

    /** What the driver is asked for. */
    private interface Driving<T> {
        T asked() throws IOException, InterruptedException;
    }

    /** What {@code driving} answers, its failures said as a test reads them. */
    private static <T> T driven(Path into, Driving<T> driving) throws IOException {
        try {
            return driving.asked();
        } catch (NotLowered e) {
            throw new IllegalArgumentException("the native backend does not write this yet: "
                    + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while the driver was building " + into, e);
        }
    }

    /**
     * {@code sources} checked: the program kept, the one being checked, waited for, or one checked
     * now. What was checked is kept by the check itself, as it ends, and by nothing else, so it is
     * never put there after a later check of the same sources has begun.
     */
    private static CheckedProgram checked(List<String> sources) {
        FutureTask<CheckedProgram> task;
        synchronized (CHECKED) {
            CheckedProgram kept = CHECKED.get(sources);
            if (kept != null) {
                return kept;
            }
            task = CHECKING.computeIfAbsent(sources,
                    it -> new FutureTask<>(() -> checkedAndKept(it)));
        }
        task.run();
        try {
            return task.get();
        } catch (ExecutionException failed) {
            switch (failed.getCause()) {
                case RuntimeException it -> throw it;
                case Error it -> throw it;
                default -> throw new IllegalStateException(failed.getCause());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static CheckedProgram checkedAndKept(List<String> sources) {
        CheckedProgram checked;
        try {
            checked = checkedNow(sources);
        } catch (RuntimeException | Error failed) {
            synchronized (CHECKED) {
                CHECKING.remove(sources);
            }
            throw failed;
        }
        synchronized (CHECKED) {
            CHECKED.put(sources, checked);
            CHECKING.remove(sources);
        }
        return checked;
    }

    private static CheckedProgram checkedNow(List<String> sources) {
        // A source handed over here has no file, so it is named by its position among the sources,
        // which is how the test that wrote it can find it in a report.
        List<SourceFile> files = new ArrayList<>(sources.size());
        for (int at = 0; at < sources.size(); at++) {
            files.add(new SourceFile("source " + (at + 1), sources.get(at)));
        }
        CompilationSources read = CompilationSources.files(files);
        CheckedProgram checked;
        try {
            checked = CheckedProgram.of(read, ModulePath.EMPTY);
        } catch (CompileException e) {
            throw new IllegalArgumentException("the sources are not a program the language takes:\n"
                    + String.join("\n", Refusal.lines(e, read)), e);
        }
        return checked;
    }
}
